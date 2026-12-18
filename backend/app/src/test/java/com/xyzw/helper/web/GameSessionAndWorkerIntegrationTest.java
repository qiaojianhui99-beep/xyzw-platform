package com.xyzw.helper.web;

import com.xyzw.helper.gameprotocol.BonCodec;
import com.xyzw.helper.gameprotocol.Channel;
import com.xyzw.helper.gameprotocol.GameEnvelopeCodec;
import com.xyzw.helper.gameprotocol.GameMessage;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.mapper.TaskLogMapper;
import com.xyzw.helper.mapper.TaskRunStepMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.ScheduledTaskRunEntity;
import com.xyzw.helper.model.entity.TaskLogEntity;
import com.xyzw.helper.model.entity.TaskRunStepEntity;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RefreshToken;
import com.xyzw.helper.security.TokenCipher;
import com.xyzw.helper.task.TaskWorkerService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 7 真实 WebSocket 会话 + Worker 游戏业务执行端到端集成测试：
 * 启动本地 RFC 6455 二进制 WebSocket 测试服务器（使用真实 BON + x 通道加解密），
 * 验证从 TokenVault 解密 → JDK WebSocket 建连 → 多帧重组 / ack / 心跳 → 日常动作执行 →
 * 幂等错误码跳过 → 超时 UNKNOWN 不重发 → 日志零凭据泄露全链路。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class GameSessionAndWorkerIntegrationTest {

    private static final String AUTH = "Authorization";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.2-alpine"))
            .withExposedPorts(6379);

    static EmbeddedGameWsServer wsServer;

    @BeforeAll
    static void startWsServer() throws IOException {
        wsServer = new EmbeddedGameWsServer();
        wsServer.start();
    }

    @AfterAll
    static void stopWsServer() {
        if (wsServer != null) {
            wsServer.close();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("xyzw.game.ws-base-url", () -> "ws://127.0.0.1:" + wsServer.port() + "/agent");
        registry.add("xyzw.game.allowed-ws-hosts[0]", () -> "127.0.0.1");
        registry.add("xyzw.game.connect-timeout", () -> "3s");
        registry.add("xyzw.game.command-timeout", () -> "1200ms");
        registry.add("xyzw.game.heartbeat-initial-delay", () -> "150ms");
        registry.add("xyzw.game.heartbeat-interval", () -> "250ms");
        registry.add("xyzw.game.command-delay", () -> "10ms");
        registry.add("xyzw.game.max-concurrent-sessions", () -> "2");
    }

    @Autowired MockMvc mvc;
    @Autowired UserMapper users;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Autowired TokenCipher tokenCipher;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired TaskWorkerService workerService;
    @Autowired ScheduledTaskRunMapper runMapper;
    @Autowired TaskRunStepMapper stepMapper;
    @Autowired TaskLogMapper logMapper;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE users CASCADE");
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
        wsServer.reset();
    }

    @Test
    void workerExecutesDailyRoutineOverRealBinaryWsWithFragmentedResponsesAndZeroSecretLeak() throws Exception {
        UserEntity alice = createUser("alice_game");
        String secretCredential = "wx-super-secret-game-credential-998877";
        UUID tokenId = insertEncryptedToken(alice, "主力大号",
                "{\"token\":\"" + secretCredential + "\",\"sessId\":1001,\"connId\":1002,\"isRestore\":0}");

        // 使用内置 daily_routine 预设（开启全部常用开关并关闭开箱），同时测试多帧分片与已签到跳过
        String config = """
                {
                  "share": true,
                  "friendGold": true,
                  "buyGold": true,
                  "buyGoldTimes": 1,
                  "freeRecruit": true,
                  "claimHangUp": true,
                  "claimBottle": true,
                  "openBox": false,
                  "blackMarket": true,
                  "claimCollection": true,
                  "clubSignIn": true,
                  "claimMail": true
                }
                """;
        UUID templateId = createTemplate(alice, "每日全套日常", "daily_routine", config);
        UUID taskId = createTask(alice, templateId, "0 0 8 * * *", tokenId);
        UUID runId = triggerRun(alice, taskId);

        assertTrue(workerService.runOnce("worker-game-1"));

        ScheduledTaskRunEntity run = runMapper.findById(runId);
        assertEquals("SUCCEEDED", run.getStatus());

        List<TaskRunStepEntity> steps = stepMapper.findByRunId(runId);
        assertEquals(1, steps.size());
        assertEquals("SUCCEEDED", steps.get(0).getStatus());

        // 验证客户端真实建立了 1 条复用连接、传递了正确 token 查询串、并且按严格连续 seq 发出业务命令
        assertEquals(1, wsServer.acceptedConnections.get(), "同一 Run 内多命令应复用同一条 WSS 连接");
        assertTrue(wsServer.lastHandshakePath.contains("p=" + secretCredential + "&e=x&lang=chinese"));

        List<String> nonHbCmds = wsServer.receivedMessages.stream()
                .map(GameMessage::cmd)
                .filter(c -> !"_sys/ack".equals(c))
                .toList();
        assertTrue(nonHbCmds.contains("role_getroleinfo"));
        assertTrue(nonHbCmds.contains("system_mysharecallback"));
        assertTrue(nonHbCmds.contains("friend_batch"));
        assertTrue(nonHbCmds.contains("system_buygold"));
        assertTrue(nonHbCmds.contains("hero_recruit"));
        assertTrue(nonHbCmds.contains("system_claimhangupreward"));
        assertTrue(nonHbCmds.contains("bottlehelper_claim"));
        assertTrue(nonHbCmds.contains("store_purchase"));
        assertTrue(nonHbCmds.contains("collection_claimfreereward"));
        assertTrue(nonHbCmds.contains("legion_signin"));
        assertTrue(nonHbCmds.contains("mail_claimallattachment"));
        // 挂机槽位初始 2/4，应精准补加钟 2 次（加上分享 1 次，共 3 次 system_mysharecallback）
        long shareCalls = nonHbCmds.stream().filter("system_mysharecallback"::equals).count();
        assertEquals(3, shareCalls);

        // 验证业务序号连续递增，且服务端 ack 随着响应推进而增大
        List<Long> seqs = wsServer.receivedMessages.stream()
                .filter(m -> !"_sys/ack".equals(m.cmd()))
                .map(GameMessage::seq)
                .toList();
        for (int i = 0; i < seqs.size(); i++) {
            assertEquals(i + 1L, seqs.get(i), "业务命令 wireSeq 必须严格连续递增");
        }
        assertTrue(wsServer.receivedMessages.stream().anyMatch(m -> m.ack() > 0), "后续命令必须携带推进后的服务端 ack");

        // 验证日志含角色同步、加钟、已签到跳过，且绝不泄露凭据明文
        List<TaskLogEntity> logs = logMapper.findAfterSeq(runId, 0L, 200);
        String allLogs = logs.stream().map(TaskLogEntity::getMessage).reduce("", (a, b) -> a + "\n" + b);
        assertTrue(allLogs.contains("角色同步成功"), allLogs);
        assertTrue(allLogs.contains("精准补加钟 2 次"), allLogs);
        assertTrue(allLogs.contains("已跳过 (code=2300190)"), allLogs);
        assertFalse(allLogs.contains(secretCredential), "任务日志严禁泄露游戏凭据明文");
    }

    @Test
    void timeoutAfterSendMarksStepUnknownAndNeverAutoRetries() throws Exception {
        UserEntity alice = createUser("alice_timeout");
        UUID tokenId = insertEncryptedToken(alice, "超时测试号",
                "{\"token\":\"wx-timeout-secret-token-778899\"}");
        wsServer.dropResponseForCmd = "item_openbox";

        String config = """
                {"steps":[
                  {"name":"open-boxes","type":"game","cmd":"item_openbox","params":{"itemId":2001,"number":10},"timeoutMs":400}
                ]}
                """;
        UUID templateId = createTemplate(alice, "开箱超时测试", "custom", config);
        UUID taskId = createTask(alice, templateId, "0 0 9 * * *", tokenId);
        UUID runId = triggerRun(alice, taskId);

        assertTrue(workerService.runOnce("worker-game-timeout"));

        ScheduledTaskRunEntity run = runMapper.findById(runId);
        assertEquals("FAILED", run.getStatus());
        List<TaskRunStepEntity> steps = stepMapper.findByRunId(runId);
        assertEquals(1, steps.size());
        assertEquals("UNKNOWN", steps.get(0).getStatus(), "报文已发出但响应超时必须标记 UNKNOWN");

        long openBoxSent = wsServer.receivedMessages.stream()
                .filter(m -> "item_openbox".equals(m.cmd()))
                .count();
        assertEquals(1, openBoxSent, "副作用命令超时后严禁自动重发");
    }

    @Test
    void fatalServerErrorMarksStepFailedWithChineseErrorDescription() throws Exception {
        UserEntity alice = createUser("alice_fatal");
        UUID tokenId = insertEncryptedToken(alice, "会话过期号",
                "{\"token\":\"wx-fatal-secret-token-112233\"}");
        wsServer.errorCodeByCmd.put("store_purchase", 200760);

        UUID templateId = createTemplate(alice, "黑市采购", "black_market", "{}");
        UUID taskId = createTask(alice, templateId, "0 0 10 * * *", tokenId);
        UUID runId = triggerRun(alice, taskId);

        assertTrue(workerService.runOnce("worker-game-fatal"));

        ScheduledTaskRunEntity run = runMapper.findById(runId);
        assertEquals("FAILED", run.getStatus());
        List<TaskRunStepEntity> steps = stepMapper.findByRunId(runId);
        assertEquals("FAILED", steps.get(0).getStatus());

        String allLogs = logMapper.findAfterSeq(runId, 0L, 100).stream()
                .map(TaskLogEntity::getMessage).reduce("", (a, b) -> a + "\n" + b);
        assertTrue(allLogs.contains("200760") && allLogs.contains("重新登录"), allLogs);
        assertFalse(allLogs.contains("wx-fatal-secret-token-112233"));
    }

    private UserEntity createUser(String username) {
        UserEntity u = new UserEntity();
        u.setId(UUID.randomUUID());
        u.setUsername(username);
        u.setPasswordHash("$2a$10$Tk9umcXW3nGAW.B9kdzdIu7p0rD5lSiCrntOshyjTTWN9HnNCXGZu");
        u.setDisplayName(username);
        u.setAuthVersion(0L);
        u.setStatus("ACTIVE");
        users.insertSelective(u);
        jdbc.update("""
                INSERT INTO user_user_roles (user_id, role_id)
                SELECT ?, id FROM user_roles WHERE name = 'ROLE_USER'
                """, u.getId());
        return u;
    }

    private String bearer(UserEntity user) {
        return "Bearer " + jwtTokenProvider.issue(
                user.getId(), RefreshToken.generate().sid(), user.getAuthVersion(), List.of("ROLE_USER"));
    }

    private UUID insertEncryptedToken(UserEntity owner, String accountName, String rawCredential) {
        UUID tokenId = UUID.randomUUID();
        byte[] encrypted = tokenCipher.encrypt(owner.getId(), tokenId, "credential",
                rawCredential.getBytes(StandardCharsets.UTF_8));
        String fingerprint = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
        jdbc.update("""
                INSERT INTO game_tokens (id, user_id, platform, account_name, credential,
                                         credential_fingerprint, masked_hint, status)
                VALUES (?, ?, 'wechat', ?, ?, ?, 'wx-***999', 'ACTIVE')
                """, tokenId, owner.getId(), accountName, encrypted, fingerprint);
        return tokenId;
    }

    private UUID createTemplate(UserEntity owner, String name, String kind, String configJson) throws Exception {
        String body = mapper.writeValueAsString(Map.of(
                "name", name, "kind", kind, "config", mapper.readTree(configJson)));
        MvcResult res = mvc.perform(post("/api/v1/task-templates")
                        .header(AUTH, bearer(owner))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode node = mapper.readTree(res.getResponse().getContentAsString());
        return UUID.fromString(node.at("/data/id").asString());
    }

    private UUID createTask(UserEntity owner, UUID templateId, String cron, UUID tokenId) throws Exception {
        String body = mapper.writeValueAsString(Map.of(
                "templateId", templateId.toString(),
                "cron", cron,
                "targetTokenIds", List.of(tokenId.toString())));
        MvcResult res = mvc.perform(post("/api/v1/scheduled-tasks")
                        .header(AUTH, bearer(owner))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode node = mapper.readTree(res.getResponse().getContentAsString());
        return UUID.fromString(node.at("/data/id").asString());
    }

    private UUID triggerRun(UserEntity owner, UUID taskId) throws Exception {
        String body = mapper.writeValueAsString(Map.of("scheduledFor", OffsetDateTime.now().minusSeconds(1).toString()));
        MvcResult res = mvc.perform(post("/api/v1/scheduled-tasks/" + taskId + "/runs")
                        .header(AUTH, bearer(owner))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode node = mapper.readTree(res.getResponse().getContentAsString());
        return UUID.fromString(node.at("/data/id").asString());
    }

    /**
     * 轻量级嵌入式 RFC 6455 二进制 WebSocket 测试服务器（零额外依赖）：
     * 使用真实 BON + x 通道信封响应游戏命令，并故意将 role_getroleinfo 拆分为 2 个 WebSocket 帧测试分片重组。
     */
    static final class EmbeddedGameWsServer implements AutoCloseable {

        private final ServerSocket serverSocket;
        private final ExecutorService pool = Executors.newCachedThreadPool();
        private volatile boolean running = true;

        final AtomicInteger acceptedConnections = new AtomicInteger();
        final List<GameMessage> receivedMessages = new CopyOnWriteArrayList<>();
        final Map<String, Integer> errorCodeByCmd = new LinkedHashMap<>();
        volatile String dropResponseForCmd = null;
        volatile String lastHandshakePath = "";
        private final AtomicLong serverSeq = new AtomicLong(10L);
        private final AtomicInteger helpSlotFilled = new AtomicInteger(0);

        EmbeddedGameWsServer() throws IOException {
            this.serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        }

        int port() {
            return serverSocket.getLocalPort();
        }

        void reset() {
            acceptedConnections.set(0);
            receivedMessages.clear();
            errorCodeByCmd.clear();
            dropResponseForCmd = null;
            lastHandshakePath = "";
            serverSeq.set(10L);
            helpSlotFilled.set(0);
        }

        void start() {
            pool.submit(() -> {
                while (running) {
                    try {
                        Socket client = serverSocket.accept();
                        pool.submit(() -> handleClient(client));
                    } catch (IOException e) {
                        if (running) {
                            break;
                        }
                    }
                }
            });
        }

        @Override
        public void close() {
            running = false;
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // ignore
            }
            pool.shutdownNow();
        }

        private void handleClient(Socket socket) {
            try (socket) {
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();
                if (!performHandshake(in, out)) {
                    return;
                }
                acceptedConnections.incrementAndGet();

                while (running && !socket.isClosed()) {
                    WsFrame frame = readFrame(in);
                    if (frame == null || frame.opcode == 8) {
                        break;
                    }
                    if (frame.opcode == 9) { // ping -> pong
                        writeFrame(out, 10, frame.payload, true);
                        continue;
                    }
                    if (frame.opcode != 2) {
                        continue;
                    }
                    GameMessage req = GameEnvelopeCodec.parseMessage(frame.payload);
                    receivedMessages.add(req);
                    String cmd = req.cmd();
                    if ("_sys/ack".equals(cmd)) {
                        continue;
                    }
                    if (cmd != null && cmd.equals(dropResponseForCmd)) {
                        // 故意丢弃响应，验证超时 UNKNOWN 保护
                        continue;
                    }
                    handleCommand(out, req);
                }
            } catch (Exception ignored) {
                // client disconnected
            }
        }

        private void handleCommand(OutputStream out, GameMessage req) throws IOException {
            String cmd = req.cmd();
            long nextSeq = serverSeq.incrementAndGet();
            long nowMs = 1_700_000_000_000L;

            Integer forcedError = errorCodeByCmd.get(cmd);
            if (forcedError != null) {
                sendResponse(out, cmd + "resp", req.seq(), nextSeq, nowMs, forcedError, Map.of(), false);
                return;
            }
            if ("legion_signin".equals(cmd)) {
                // 模拟今天已签到（2300190），验证幂等跳过
                sendResponse(out, "legion_signinresp", req.seq(), nextSeq, nowMs, 2300190, Map.of(), false);
                return;
            }
            if ("system_mysharecallback".equals(cmd)) {
                Object body = req.bodyData();
                if (body instanceof Map<?, ?> m && Integer.valueOf(2).equals(m.get("type"))) {
                    helpSlotFilled.incrementAndGet();
                }
                sendResponse(out, "system_mysharecallbackresp", req.seq(), nextSeq, nowMs, 0, Map.of("ok", true), false);
                return;
            }
            if ("role_getroleinfo".equals(cmd)) {
                int filled = Math.min(4, 2 + helpSlotFilled.get());
                List<Map<String, Object>> helpers = new ArrayList<>();
                for (int i = 0; i < filled; i++) {
                    helpers.add(Map.of("slot", i, "helpTime", 10_000L));
                }
                Map<String, Object> roleBody = Map.of(
                        "role", Map.of(
                                "name", "咸鱼大王",
                                "level", 4000,
                                "power", 987654321L,
                                "hangUp", Map.of(
                                        "checkTime", (nowMs / 1000L) - 10L,
                                        "helpFriend", helpers
                                )
                        )
                );
                // 故意拆为 2 帧发送，验证 JdkWebSocketGameSession 的二进制分片重组能力
                sendResponse(out, "role_getroleinforesp", req.seq(), nextSeq, nowMs, 0, roleBody, true);
                return;
            }
            sendResponse(out, cmd + "resp", req.seq(), nextSeq, nowMs, 0, Map.of("ok", true), false);
        }

        private void sendResponse(OutputStream out, String respCmd, long respToSeq, long seq, long time,
                                  int code, Map<String, Object> bodyMap, boolean fragment) throws IOException {
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("cmd", respCmd);
            raw.put("resp", respToSeq);
            raw.put("seq", seq);
            raw.put("time", time);
            raw.put("code", code);
            raw.put("body", BonCodec.encode(bodyMap));
            byte[] encoded = GameEnvelopeCodec.encode(raw, Channel.X);
            if (fragment && encoded.length > 8) {
                int split = encoded.length / 2;
                byte[] part1 = new byte[split];
                byte[] part2 = new byte[encoded.length - split];
                System.arraycopy(encoded, 0, part1, 0, split);
                System.arraycopy(encoded, split, part2, 0, part2.length);
                writeFrame(out, 2, part1, false);
                writeFrame(out, 0, part2, true);
            } else {
                writeFrame(out, 2, encoded, true);
            }
        }

        private boolean performHandshake(InputStream in, OutputStream out) throws Exception {
            ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
            int state = 0;
            int b;
            while ((b = in.read()) != -1) {
                headerBuf.write(b);
                if (state == 0 && b == '\r') state = 1;
                else if (state == 1 && b == '\n') state = 2;
                else if (state == 2 && b == '\r') state = 3;
                else if (state == 3 && b == '\n') break;
                else state = 0;
            }
            String req = headerBuf.toString(StandardCharsets.UTF_8);
            String[] lines = req.split("\r\n");
            if (lines.length == 0 || !lines[0].startsWith("GET ")) {
                return false;
            }
            String[] parts = lines[0].split(" ");
            if (parts.length >= 2) {
                lastHandshakePath = parts[1];
            }
            String wsKey = null;
            for (String line : lines) {
                if (line.toLowerCase().startsWith("sec-websocket-key:")) {
                    wsKey = line.substring("sec-websocket-key:".length()).trim();
                }
            }
            if (wsKey == null) {
                return false;
            }
            String accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest(
                            (wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.UTF_8)));
            String resp = "HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
            out.write(resp.getBytes(StandardCharsets.UTF_8));
            out.flush();
            return true;
        }

        private record WsFrame(int opcode, byte[] payload) {
        }

        private static WsFrame readFrame(InputStream in) throws IOException {
            int b1 = in.read();
            if (b1 == -1) return null;
            int b2 = in.read();
            if (b2 == -1) return null;
            int opcode = b1 & 0x0F;
            boolean masked = (b2 & 0x80) != 0;
            long len = b2 & 0x7F;
            if (len == 126) {
                len = ((in.read() & 0xFF) << 8) | (in.read() & 0xFF);
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) {
                    len = (len << 8) | (in.read() & 0xFF);
                }
            }
            byte[] mask = new byte[4];
            if (masked) {
                in.readNBytes(mask, 0, 4);
            }
            byte[] payload = in.readNBytes((int) len);
            if (masked) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] = (byte) (payload[i] ^ mask[i % 4]);
                }
            }
            return new WsFrame(opcode, payload);
        }

        private static synchronized void writeFrame(OutputStream out, int opcode, byte[] payload, boolean fin)
                throws IOException {
            out.write((fin ? 0x80 : 0x00) | (opcode & 0x0F));
            if (payload.length < 126) {
                out.write(payload.length);
            } else if (payload.length < 65536) {
                out.write(126);
                out.write((payload.length >>> 8) & 0xFF);
                out.write(payload.length & 0xFF);
            } else {
                out.write(127);
                for (int i = 7; i >= 0; i--) {
                    out.write((int) ((payload.length >>> (8 * i)) & 0xFF));
                }
            }
            out.write(payload);
            out.flush();
        }
    }
}
