package com.xyzw.helper.web;

import com.xyzw.helper.gameprotocol.BonCodec;
import com.xyzw.helper.integration.game.OfficialConfigFetcher;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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
import java.time.ZoneOffset;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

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
@Import(GameSessionAndWorkerIntegrationTest.TestConfig.class)
class GameSessionAndWorkerIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final List<String> CONFIG_FETCH_VERSIONS = new CopyOnWriteArrayList<>();
    private static final Map<String, Object> TEST_OFFICIAL_CONFIG = buildOfficialConfig();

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
        registry.add("xyzw.worker.lease-duration", () -> "900ms");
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
        CONFIG_FETCH_VERSIONS.clear();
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

    @Test
    void invalidOfficialConfigVersionStopsBeforeAnyGameWrite() throws Exception {
        UserEntity alice = createUser("alice_bad_bundle");
        UUID tokenId = insertEncryptedToken(alice, "坏配置号", "{\"token\":\"wx-bad-config-secret\"}");
        wsServer.configVersion = "../not-allowed";
        String config = """
                {
                  "share": true, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": false, "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-bad-config"));
        assertEquals("FAILED", runMapper.findById(runId).getStatus());
        assertEquals("FAILED", stepMapper.findByRunId(runId).get(0).getStatus());
        assertTrue(CONFIG_FETCH_VERSIONS.isEmpty(), "非法版本号不得触发 CDN 请求");
        assertTrue(wsServer.receivedMessages.stream().anyMatch(m -> "system_getdatabundlever".equals(m.cmd())));
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "role_getroleinfo".equals(m.cmd())));
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "system_mysharecallback".equals(m.cmd())));
    }
    @Test
    void dailyRoutineUsesOfficialConfigForServerProgressSupplementsAndRewards() throws Exception {
        UserEntity alice = createUser("alice_daily_closure");
        String secret = "wx-daily-closure-secret-445566";
        UUID tokenId = insertEncryptedToken(alice, "日常闭环号",
                "{\"token\":\"" + secret + "\"}");
        Map<String, Object> complete = new LinkedHashMap<>();
        complete.put("2", -1);
        complete.put("3", -1);
        complete.put("4", -1);
        complete.put("5", -1);
        complete.put("6", 1);
        complete.put("7", -1);
        complete.put("12", -1);
        complete.put("13", 1);
        complete.put("14", -1);
        wsServer.configVersion = "test-daily-closure-v1";
        wsServer.dailyComplete = complete;
        wsServer.dailyPoint = 40L;
        wsServer.dailyReward = new LinkedHashMap<>(Map.of("1", true));
        wsServer.weekPoint = 60L;
        wsServer.weekReward = new LinkedHashMap<>();
        String config = """
                {
                  "share": true,
                  "friendGold": false,
                  "buyGold": true,
                  "buyGoldTimes": 3,
                  "freeRecruit": false,
                  "claimHangUp": false,
                  "claimBottle": false,
                  "openBox": false,
                  "blackMarket": false,
                  "claimCollection": false,
                  "clubSignIn": false,
                  "claimMail": false,
                  "arenaEnable": false,
                  "bossTimes": 0,
                  "dailyBossTimes": 0,
                  "claimDailyTaskPoints": true,
                  "claimDailyPointRewards": true,
                  "claimWeeklyPointRewards": true
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-daily-closure"));
        assertEquals("SUCCEEDED", runMapper.findById(runId).getStatus());
        assertEquals("SUCCEEDED", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(List.of("test-daily-closure-v1"), CONFIG_FETCH_VERSIONS);

        List<GameMessage> commands = wsServer.receivedMessages.stream()
                .filter(m -> !"_sys/ack".equals(m.cmd())).toList();
        assertTrue(commands.stream().anyMatch(m -> "system_getdatabundlever".equals(m.cmd())));
        Map<String, Object> bundleParams = commandBody(commands.stream()
                .filter(m -> "system_getdatabundlever".equals(m.cmd())).findFirst().orElseThrow());
        assertEquals(false, bundleParams.get("isAudit"));

        assertEquals(0, commands.stream().filter(m -> "system_mysharecallback".equals(m.cmd())).count(),
                "已领任务 -1 必须跳过补差");
        assertEquals(2, commands.stream().filter(m -> "system_buygold".equals(m.cmd())).count(),
                "点金进度 1/3 且上限 3 时应只补 2 次");
        assertTrue(commands.stream().noneMatch(m -> "fight_startareaarena".equals(m.cmd())),
                "已完成待领的竞技场任务不应重复战斗");

        List<Integer> claimedTasks = commands.stream()
                .filter(m -> "task_claimdailypoint".equals(m.cmd()))
                .map(m -> ((Number) commandBody(m).get("taskId")).intValue()).toList();
        assertEquals(List.of(113), claimedTasks);
        List<Integer> dailyRewards = commands.stream()
                .filter(m -> "task_claimdailyreward".equals(m.cmd()))
                .map(m -> ((Number) commandBody(m).get("rewardId")).intValue()).toList();
        assertEquals(List.of(2), dailyRewards);
        List<Integer> weeklyRewards = commands.stream()
                .filter(m -> "task_claimweekreward".equals(m.cmd()))
                .map(m -> ((Number) commandBody(m).get("rewardId")).intValue()).toList();
        assertEquals(List.of(1), weeklyRewards);

        String logs = allLogs(runId);
        assertTrue(logs.contains("官方任务配置就绪 version=test-daily-closure-v1"), logs);
        assertTrue(logs.contains("服务端日常状态"), logs);
        assertFalse(logs.contains(secret), "任务日志严禁泄露游戏凭据明文");
        assertPersistenceHasNoCredentialLeak(secret);
    }

    @Test
    void arenaSwitchesToFormationUsesExtractedTargetAndRestoresOriginal() throws Exception {
        UserEntity alice = createUser("alice_arena");
        String secret = "wx-arena-secret-778899";
        UUID tokenId = insertEncryptedToken(alice, "竞技场号", "{\"token\":\"" + secret + "\"}");
        wsServer.serverResponseTimeMs = serverMillis(10, 0);
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        wsServer.presetTeamId = 1;
        wsServer.arenaTargetBody = Map.of("rankList", List.of(Map.of("roleId", "7001", "id", 7002)));
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": true, "arenaFormation": 2, "arenaMaxBattles": 2,
                  "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-arena"));
        assertEquals("SUCCEEDED", runMapper.findById(runId).getStatus());
        assertEquals(List.of(2L, 1L), saveteamTargets(wsServer));

        List<String> commandNames = wsServer.receivedMessages.stream()
                .filter(m -> !"_sys/ack".equals(m.cmd())).map(GameMessage::cmd).toList();
        int switchIndex = commandNames.indexOf("presetteam_saveteam");
        int arenaStartIndex = commandNames.indexOf("arena_startarea");
        int targetIndex = commandNames.indexOf("arena_getareatarget");
        int fightIndex = commandNames.indexOf("fight_startareaarena");
        int restoreIndex = commandNames.lastIndexOf("presetteam_saveteam");
        assertTrue(switchIndex >= 0 && switchIndex < arenaStartIndex
                && arenaStartIndex < targetIndex && targetIndex < fightIndex && fightIndex < restoreIndex,
                commandNames.toString());

        GameMessage targetCommand = wsServer.receivedMessages.stream()
                .filter(m -> "arena_getareatarget".equals(m.cmd())).findFirst().orElseThrow();
        assertEquals(false, commandBody(targetCommand).get("refresh"));
        GameMessage fightCommand = wsServer.receivedMessages.stream()
                .filter(m -> "fight_startareaarena".equals(m.cmd())).findFirst().orElseThrow();
        assertEquals(7001L, ((Number) commandBody(fightCommand).get("targetId")).longValue());
        assertEquals(1, wsServer.receivedMessages.stream()
                .filter(m -> "fight_startareaarena".equals(m.cmd())).count(), "剩余次数 1 时只战斗一次");
        assertFalse(allLogs(runId).contains(secret));
    }

    @Test
    void arenaSkipsWhenServerTimeOutsideWindow() throws Exception {
        UserEntity alice = createUser("alice_arena_closed");
        UUID tokenId = insertEncryptedToken(alice, "竞技场时间号", "{\"token\":\"wx-arena-time-secret\"}");
        wsServer.serverResponseTimeMs = serverMillis(22, 0);
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": true, "arenaFormation": 2, "arenaMaxBattles": 3,
                  "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-arena-closed"));
        assertEquals("SUCCEEDED", runMapper.findById(runId).getStatus());
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "arena_startarea".equals(m.cmd())));
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "presetteam_saveteam".equals(m.cmd())));
        assertTrue(allLogs(runId).contains("不在竞技场开放窗口"));
    }

    @Test
    void formationLookupRetriesOnceThenSkipsArenaWithoutUsingCache() throws Exception {
        UserEntity alice = createUser("alice_formation_missing");
        UUID tokenId = insertEncryptedToken(alice, "阵容缺失号", "{\"token\":\"wx-formation-secret\"}");
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        wsServer.presetTeamPayload = Map.of("presetTeamInfo", Map.of("1", Map.of("teamId", 1)));
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": true, "arenaFormation": 2, "arenaMaxBattles": 3,
                  "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-formation-missing"));
        assertEquals("SUCCEEDED", runMapper.findById(runId).getStatus());
        assertEquals(2, wsServer.receivedMessages.stream()
                .filter(m -> "presetteam_getinfo".equals(m.cmd())).count());
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "presetteam_saveteam".equals(m.cmd())));
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "arena_startarea".equals(m.cmd())));
        assertTrue(allLogs(runId).contains("重试后仍无法确认当前阵容"));
    }
    @Test
    void bossesUseServerRemainingAndDailyTimeMapThenRestoreFormation() throws Exception {
        UserEntity alice = createUser("alice_bosses");
        UUID tokenId = insertEncryptedToken(alice, "BOSS号", "{\"token\":\"wx-boss-secret-556677\"}");
        long sundayLocal = OffsetDateTime.of(2026, 12, 20, 0, 0, 0, 0, ZoneOffset.ofHours(8))
                .toEpochSecond();
        wsServer.dailyTime = sundayLocal;
        wsServer.statistics = new LinkedHashMap<>(Map.of("legion:boss", 2));
        wsServer.statisticsTime = new LinkedHashMap<>(Map.of("legion:boss", sundayLocal + 100));
        wsServer.presetTeamId = 1;
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": false, "bossTimes": 4, "bossFormation": 2, "dailyBossTimes": 2,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-bosses"));
        assertEquals("SUCCEEDED", runMapper.findById(runId).getStatus());
        assertEquals(List.of(2L, 1L), saveteamTargets(wsServer));
        assertEquals(2, wsServer.receivedMessages.stream()
                .filter(m -> "fight_startlegionboss".equals(m.cmd())).count(),
                "bossTimes=4 且今日已有 2 次时只补 2 次");
        List<GameMessage> dailyBosses = wsServer.receivedMessages.stream()
                .filter(m -> "fight_startboss".equals(m.cmd())).toList();
        assertEquals(2, dailyBosses.size());
        assertTrue(dailyBosses.stream().allMatch(m ->
                ((Number) commandBody(m).get("bossId")).intValue() == 9904), "周日应映射 9904");
    }

    @Test
    void businessFailureInsideArenaStillRestoresFormationOnce() throws Exception {
        UserEntity alice = createUser("alice_arena_failure");
        UUID tokenId = insertEncryptedToken(alice, "竞技场失败号", "{\"token\":\"wx-arena-fail-secret\"}");
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        wsServer.errorCodeByCmd.put("fight_startareaarena", 200760);
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": true, "arenaFormation": 2, "arenaMaxBattles": 3,
                  "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-arena-failure"));
        assertEquals("FAILED", runMapper.findById(runId).getStatus());
        assertEquals("FAILED", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(List.of(2L, 1L), saveteamTargets(wsServer));
        assertEquals(1, wsServer.receivedMessages.stream()
                .filter(m -> "fight_startareaarena".equals(m.cmd())).count());
        assertTrue(allLogs(runId).contains("200760"));
    }

    @Test
    void restoreFailurePreventsStepFromBeingMarkedSucceeded() throws Exception {
        UserEntity alice = createUser("alice_restore_failure");
        UUID tokenId = insertEncryptedToken(alice, "恢复失败号", "{\"token\":\"wx-restore-fail-secret\"}");
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        wsServer.saveteamErrorByTeamId.put(1, 200330);
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": true, "arenaFormation": 2, "arenaMaxBattles": 3,
                  "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-restore-failure"));
        assertEquals("FAILED", runMapper.findById(runId).getStatus());
        assertEquals("FAILED", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(List.of(2L, 1L), saveteamTargets(wsServer));
        assertTrue(allLogs(runId).contains("formationRestore=failed"));
    }

    @Test
    void cancellationDuringArenaStillRestoresFormation() throws Exception {
        UserEntity alice = createUser("alice_arena_cancel");
        UUID tokenId = insertEncryptedToken(alice, "竞技场取消号", "{\"token\":\"wx-arena-cancel-secret\"}");
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": true, "arenaFormation": 2, "arenaMaxBattles": 1,
                  "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);
        wsServer.commandHook = cmd -> {
            if ("fight_startareaarena".equals(cmd)) {
                jdbc.update("UPDATE scheduled_task_runs SET status = 'CANCELED' WHERE id = ?", runId);
                try {
                    Thread.sleep(550);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };

        assertTrue(workerService.runOnce("worker-game-arena-cancel"));
        assertEquals("CANCELED", runMapper.findById(runId).getStatus());
        assertEquals("CANCELED", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(List.of(2L, 1L), saveteamTargets(wsServer));
        assertEquals(1, wsServer.receivedMessages.stream()
                .filter(m -> "fight_startareaarena".equals(m.cmd())).count());
    }

    @Test
    void unknownArenaTimeoutStillRestoresFormationWithoutResendingBattle() throws Exception {
        UserEntity alice = createUser("alice_arena_unknown");
        UUID tokenId = insertEncryptedToken(alice, "竞技场未知号", "{\"token\":\"wx-arena-unknown-secret\"}");
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        wsServer.dropResponseForCmd = "fight_startareaarena";
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": true, "arenaFormation": 2, "arenaMaxBattles": 3,
                  "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-arena-unknown"));
        assertEquals("FAILED", runMapper.findById(runId).getStatus());
        assertEquals("UNKNOWN", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(List.of(2L, 1L), saveteamTargets(wsServer));
        assertEquals(1, wsServer.receivedMessages.stream()
                .filter(m -> "fight_startareaarena".equals(m.cmd())).count(),
                "写后超时严禁重发战斗命令");
    }

    @Test
    void legionBossTargetAlreadyReachedSendsNoBattleAndNoFormationSwitch() throws Exception {
        UserEntity alice = createUser("alice_boss_reached");
        UUID tokenId = insertEncryptedToken(alice, "BOSS已达标号", "{\"token\":\"wx-boss-reached-secret\"}");
        long dailyTime = dailyTimeAtMidnight();
        wsServer.dailyTime = dailyTime;
        wsServer.statistics = new LinkedHashMap<>(Map.of("legion:boss", 2));
        wsServer.statisticsTime = new LinkedHashMap<>(Map.of("legion:boss", dailyTime + 1));
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": false, "bossTimes": 2, "bossFormation": 2, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-boss-reached"));
        assertEquals("SUCCEEDED", runMapper.findById(runId).getStatus());
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "fight_startlegionboss".equals(m.cmd())));
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "presetteam_getinfo".equals(m.cmd())));
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "presetteam_saveteam".equals(m.cmd())));
    }

    @Test
    void unknownRestoreMarksStepUnknownWithoutResendingRestore() throws Exception {
        UserEntity alice = createUser("alice_restore_unknown");
        UUID tokenId = insertEncryptedToken(alice, "恢复未知号", "{\"token\":\"wx-restore-unknown-secret\"}");
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        wsServer.dropSaveteamOnCall = 2;
        String config = """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": true, "arenaFormation": 2, "arenaMaxBattles": 3,
                  "bossTimes": 0, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """;
        UUID runId = createRoutineRun(alice, tokenId, config);

        assertTrue(workerService.runOnce("worker-game-restore-unknown"));
        assertEquals("FAILED", runMapper.findById(runId).getStatus());
        assertEquals("UNKNOWN", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(List.of(2L, 1L), saveteamTargets(wsServer));
        String logs = allLogs(runId);
        assertTrue(logs.contains("formationRestore=unknown"), logs);
        assertFalse(logs.contains("wx-restore-unknown-secret"));
    }
    @Test
    void invalidDailyTaskProgressMarksStepFailedWithServerStateMessageAndNoWrites() throws Exception {
        UserEntity alice = createUser("alice_invalid_progress");
        String secret = "wx-invalid-progress-secret-121212";
        UUID tokenId = insertEncryptedToken(alice, "非法进度号", "{\"token\":\"" + secret + "\"}");
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("6", -2));
        UUID runId = createRoutineRun(alice, tokenId, dailyRoutineConfig(false, "1", "3", "0", "1"));

        assertTrue(workerService.runOnce("worker-game-invalid-progress"));
        assertEquals("FAILED", runMapper.findById(runId).getStatus());
        assertEquals("FAILED", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(List.of("system_getdatabundlever", "role_getroleinfo"), gameCommands(),
                "服务端进度无效时只允许读取查询，不得发送任何写命令");
        String logs = allLogs(runId);
        assertTrue(logs.contains("[非法进度号] 服务器状态异常: 服务器任务进度无效，停止执行"), logs);
        assertFalse(logs.contains("internal error"), logs);
        assertFalse(logs.contains(secret));
    }

    @Test
    void invalidRewardClaimStateMarksStepFailedWithServerStateMessageAndNoClaimWrites() throws Exception {
        UserEntity alice = createUser("alice_invalid_reward");
        String secret = "wx-invalid-reward-secret-343434";
        UUID tokenId = insertEncryptedToken(alice, "非法奖励号", "{\"token\":\"" + secret + "\"}");
        wsServer.dailyPoint = 20L;
        wsServer.dailyReward = new LinkedHashMap<>(Map.of("1", "yes"));
        UUID runId = createRoutineRun(alice, tokenId, dailyRoutineConfig(false, "1", "3", "0", "1")
                .replace("\"claimDailyPointRewards\": false", "\"claimDailyPointRewards\": true"));

        assertTrue(workerService.runOnce("worker-game-invalid-reward"));
        assertEquals("FAILED", runMapper.findById(runId).getStatus());
        assertEquals("FAILED", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(List.of("system_getdatabundlever", "role_getroleinfo", "role_getroleinfo"), gameCommands(),
                "奖励状态非法时不得发送任何领奖命令");
        String logs = allLogs(runId);
        assertTrue(logs.contains("[非法奖励号] 服务器状态异常: 服务器积分奖励领取状态不是布尔值"), logs);
        assertFalse(logs.contains("internal error"), logs);
        assertFalse(logs.contains(secret));
    }

    @Test
    void invalidDailyRoutineOptionValuesFailBeforeAnyGameCommandOrFormationSwitch() throws Exception {
        String[][] cases = {
                {"0", "1", "true", "0", "3", "参数 arenaFormation 必须在 1..6 之间"},
                {"7", "1", "true", "0", "3", "参数 arenaFormation 必须在 1..6 之间"},
                {"2.5", "1", "true", "0", "3", "参数 arenaFormation 必须为有限整数"},
                {"1", "9", "false", "2", "3", "参数 bossFormation 必须在 1..6 之间"},
                {"2", "1", "true", "0", "1.5", "参数 arenaMaxBattles 必须为有限整数"}
        };
        for (int i = 0; i < cases.length; i++) {
            wsServer.reset();
            CONFIG_FETCH_VERSIONS.clear();
            UserEntity owner = createUser("alice_invalid_option_" + i);
            UUID tokenId = insertEncryptedToken(owner, "非法参数号" + i,
                    "{\"token\":\"wx-invalid-option-secret-" + i + "\"}");
            String[] c = cases[i];
            String config = dailyRoutineConfig(
                    Boolean.parseBoolean(c[2]), c[0], c[4], c[3], c[1]);
            UUID runId = createRoutineRun(owner, tokenId, config);

            assertTrue(workerService.runOnce("worker-invalid-option-" + i));
            assertEquals("FAILED", runMapper.findById(runId).getStatus(), "case=" + i);
            assertEquals("FAILED", stepMapper.findByRunId(runId).get(0).getStatus(), "case=" + i);
            assertTrue(gameCommands().isEmpty(), "参数非法时不得发送游戏命令: " + gameCommands());
            String logs = allLogs(runId);
            assertTrue(logs.contains(c[5]), logs);
            assertFalse(logs.contains("internal error"), logs);
        }
    }

    @Test
    void cancellationBeforeFormationSwitchDoesNotSendSpuriousRestore() throws Exception {
        UserEntity alice = createUser("alice_cancel_before_switch");
        UUID tokenId = insertEncryptedToken(alice, "切换前取消号", "{\"token\":\"wx-cancel-before-switch-secret\"}");
        wsServer.dailyComplete = new LinkedHashMap<>(Map.of("13", 0));
        wsServer.items = new LinkedHashMap<>(Map.of("1007", Map.of("quantity", 3)));
        UUID runId = createRoutineRun(alice, tokenId, dailyRoutineConfig(true, "2", "3", "0", "1"));
        wsServer.commandHook = cmd -> {
            if ("presetteam_getinfo".equals(cmd)) {
                jdbc.update("UPDATE scheduled_task_runs SET status = 'CANCELED' WHERE id = ?", runId);
                try {
                    Thread.sleep(550);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };

        assertTrue(workerService.runOnce("worker-game-cancel-before-switch"));
        assertEquals("CANCELED", runMapper.findById(runId).getStatus());
        assertEquals("CANCELED", stepMapper.findByRunId(runId).get(0).getStatus());
        assertEquals(1, wsServer.receivedMessages.stream()
                .filter(m -> "presetteam_getinfo".equals(m.cmd())).count());
        assertTrue(saveteamTargets(wsServer).isEmpty(),
                "取消发生在目标阵容写命令之前时，不得补发恢复命令");
        assertTrue(wsServer.receivedMessages.stream().noneMatch(m -> "arena_startarea".equals(m.cmd())));
    }

    private static String dailyRoutineConfig(boolean arenaEnable,
                                             String arenaFormation,
                                             String arenaMaxBattles,
                                             String bossTimes,
                                             String bossFormation) {
        return """
                {
                  "share": false, "friendGold": false, "buyGold": false, "freeRecruit": false,
                  "claimHangUp": false, "claimBottle": false, "openBox": false,
                  "blackMarket": false, "claimCollection": false, "clubSignIn": false, "claimMail": false,
                  "arenaEnable": %s, "arenaFormation": %s, "arenaMaxBattles": %s,
                  "bossTimes": %s, "bossFormation": %s, "dailyBossTimes": 0,
                  "claimDailyTaskPoints": false, "claimDailyPointRewards": false, "claimWeeklyPointRewards": false
                }
                """.formatted(arenaEnable, arenaFormation, arenaMaxBattles, bossTimes, bossFormation);
    }

    private List<String> gameCommands() {
        return wsServer.receivedMessages.stream()
                .filter(m -> !"_sys/ack".equals(m.cmd()))
                .map(GameMessage::cmd)
                .toList();
    }
    private UUID createRoutineRun(UserEntity owner, UUID tokenId, String config) throws Exception {
        UUID templateId = createTemplate(owner, "核心日常闭环", "daily_routine", config);
        UUID taskId = createTask(owner, templateId, "0 0 8 * * *", tokenId);
        return triggerRun(owner, taskId);
    }

    private void assertPersistenceHasNoCredentialLeak(String secret) {
        String taskLogs = jdbc.queryForObject(
                "SELECT coalesce(string_agg(message, E'\\n'), '') FROM task_logs", String.class);
        String auditLogs = jdbc.queryForObject(
                "SELECT coalesce(string_agg(coalesce(detail::text, ''), ' '), '') FROM audit_logs", String.class);
        assertNotNull(taskLogs);
        assertNotNull(auditLogs);
        assertFalse(taskLogs.contains(secret), "task_logs 不得包含游戏凭据");
        assertFalse(taskLogs.contains("?p="), "task_logs 不得包含凭据查询串");
        assertFalse(auditLogs.contains(secret), "audit_logs 不得包含游戏凭据");
        assertFalse(auditLogs.contains("?p="), "audit_logs 不得包含凭据查询串");
    }
    private String allLogs(UUID runId) {
        return logMapper.findAfterSeq(runId, 0L, 300).stream()
                .map(TaskLogEntity::getMessage)
                .reduce("", (a, b) -> a + "\n" + b);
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

    private static long serverMillis(int hour, int minute) {
        return OffsetDateTime.of(2026, 12, 18, hour, minute, 0, 0, ZoneOffset.ofHours(8))
                .toInstant().toEpochMilli();
    }

    private static long dailyTimeAtMidnight() {
        return OffsetDateTime.of(2026, 12, 18, 0, 0, 0, 0, ZoneOffset.ofHours(8))
                .toInstant().getEpochSecond();
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class TestConfig {
        @Bean
        @org.springframework.context.annotation.Primary
        OfficialConfigFetcher testOfficialConfigFetcher() {
            return version -> {
                CONFIG_FETCH_VERSIONS.add(version);
                return TEST_OFFICIAL_CONFIG;
            };
        }
    }

    private static Map<String, Object> buildOfficialConfig() {
        Map<String, Object> tasks = new LinkedHashMap<>();
        tasks.put("101", taskDefinition(101, 2, 1));
        tasks.put("103", taskDefinition(103, 3, 1));
        tasks.put("104", taskDefinition(104, 4, 1));
        tasks.put("105", taskDefinition(105, 5, 1));
        tasks.put("106", taskDefinition(106, 6, 3));
        tasks.put("107", taskDefinition(107, 7, 1));
        tasks.put("112", taskDefinition(112, 12, 1));
        tasks.put("113", taskDefinition(113, 13, 1));
        tasks.put("114", taskDefinition(114, 14, 1));
        Map<String, Object> dailyRewards = new LinkedHashMap<>();
        dailyRewards.put("1", rewardDefinition(1, 20));
        dailyRewards.put("2", rewardDefinition(2, 40));
        Map<String, Object> weeklyRewards = new LinkedHashMap<>();
        weeklyRewards.put("1", rewardDefinition(1, 60));
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("DailyTaskConf", tasks);
        config.put("DayLimitConf", dailyRewards);
        config.put("WeekLimitConf", weeklyRewards);
        config.put("ConstantConf", Map.of("stayRewardTime", 1800));
        return Map.copyOf(config);
    }

    private static Map<String, Object> taskDefinition(int id, int condition, int completeValue) {
        return Map.of("id", id, "completeCondition", condition, "completeValue", completeValue);
    }

    private static Map<String, Object> rewardDefinition(int id, Number limit) {
        return Map.of("id", id, "limit", limit);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> commandBody(GameMessage message) {
        Object body = message.bodyData();
        if (body instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    private static List<Long> saveteamTargets(EmbeddedGameWsServer server) {
        return server.receivedMessages.stream()
                .filter(m -> "presetteam_saveteam".equals(m.cmd()))
                .map(TestAccess::teamId)
                .toList();
    }

    private static final class TestAccess {
        private static long teamId(GameMessage message) {
            Object value = commandBody(message).get("teamId");
            return value instanceof Number n ? n.longValue() : -1L;
        }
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
        final Map<String, Integer> errorCodeByCmd = new ConcurrentHashMap<>();
        final Map<Integer, Integer> saveteamErrorByTeamId = new ConcurrentHashMap<>();
        volatile String dropResponseForCmd = null;
        volatile int dropSaveteamOnCall = 0;
        volatile Consumer<String> commandHook = null;
        volatile String lastHandshakePath = "";
        volatile String configVersion = "test-v1";
        volatile long serverResponseTimeMs = serverMillis(10, 0);
        volatile long dailyTime = dailyTimeAtMidnight();
        volatile Map<String, Object> dailyComplete = new LinkedHashMap<>();
        volatile long dailyPoint = 0L;
        volatile Map<String, Object> dailyReward = new LinkedHashMap<>();
        volatile long weekPoint = 0L;
        volatile Map<String, Object> weekReward = new LinkedHashMap<>();
        volatile Map<String, Object> statistics = new LinkedHashMap<>();
        volatile Map<String, Object> statisticsTime = new LinkedHashMap<>();
        volatile Map<String, Object> items = new LinkedHashMap<>();
        volatile int presetTeamId = 1;
        volatile Map<String, Object> presetTeamPayload = null;
        volatile Map<String, Object> arenaTargetBody = Map.of(
                "rankList", List.of(Map.of("roleId", "7001", "id", 7002)));
        private final AtomicLong serverSeq = new AtomicLong(10L);
        private final AtomicInteger saveteamCalls = new AtomicInteger(0);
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
            saveteamErrorByTeamId.clear();
            dropResponseForCmd = null;
            dropSaveteamOnCall = 0;
            saveteamCalls.set(0);
            commandHook = null;
            lastHandshakePath = "";
            configVersion = "test-v1";
            serverResponseTimeMs = serverMillis(10, 0);
            dailyTime = dailyTimeAtMidnight();
            dailyComplete = new LinkedHashMap<>();
            dailyComplete.put("2", 0);
            dailyComplete.put("3", 0);
            dailyComplete.put("4", 0);
            dailyComplete.put("5", 0);
            dailyComplete.put("6", 0);
            dailyComplete.put("7", 0);
            dailyComplete.put("12", 0);
            dailyComplete.put("13", -1);
            dailyComplete.put("14", 0);
            dailyPoint = 0L;
            dailyReward = new LinkedHashMap<>();
            weekPoint = 0L;
            weekReward = new LinkedHashMap<>();
            statistics = new LinkedHashMap<>();
            statistics.put("legion:boss", 0);
            statisticsTime = new LinkedHashMap<>();
            items = new LinkedHashMap<>();
            presetTeamId = 1;
            presetTeamPayload = null;
            arenaTargetBody = Map.of("rankList", List.of(Map.of("roleId", "7001", "id", 7002)));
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
                    if ("presetteam_saveteam".equals(cmd)
                            && saveteamCalls.incrementAndGet() == dropSaveteamOnCall) {
                        // 仅丢弃指定次序的阵容恢复响应，验证恢复 UNKNOWN 不重发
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
            long nowMs = serverResponseTimeMs;

            Consumer<String> hook = commandHook;
            if (hook != null) {
                hook.accept(cmd);
            }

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
                sendResponse(out, "system_mysharecallbackresp", req.seq(), nextSeq, nowMs, 0,
                        Map.of("ok", true), false);
                return;
            }
            if ("system_getdatabundlever".equals(cmd)) {
                sendResponse(out, "system_getdatabundleverresp", req.seq(), nextSeq, nowMs, 0,
                        Map.of("dataBundleVer", configVersion), false);
                return;
            }
            if ("presetteam_getinfo".equals(cmd)) {
                Map<String, Object> payload = presetTeamPayload;
                if (payload == null) {
                    Map<String, Object> inner = new LinkedHashMap<>();
                    inner.put("useTeamId", presetTeamId);
                    inner.put("presetTeamInfo", Map.of(
                            String.valueOf(presetTeamId), Map.of("teamId", presetTeamId)));
                    payload = Map.of("presetTeamInfo", inner);
                }
                sendResponse(out, "presetteam_getinforesp", req.seq(), nextSeq, nowMs, 0, payload, false);
                return;
            }
            if ("presetteam_saveteam".equals(cmd)) {
                Object body = req.bodyData();
                long teamId = body instanceof Map<?, ?> map && map.get("teamId") instanceof Number n
                        ? n.longValue() : -1L;
                Integer saveError = saveteamErrorByTeamId.get((int) teamId);
                if (saveError != null) {
                    sendResponse(out, "presetteam_saveteamresp", req.seq(), nextSeq, nowMs,
                            saveError, Map.of(), false);
                } else {
                    sendResponse(out, "presetteam_saveteamresp", req.seq(), nextSeq, nowMs,
                            0, Map.of("ok", true), false);
                }
                return;
            }
            if ("arena_getareatarget".equals(cmd)) {
                sendResponse(out, "arena_getareatargetresp", req.seq(), nextSeq, nowMs, 0,
                        arenaTargetBody, false);
                return;
            }
            if ("role_getroleinfo".equals(cmd)) {
                int filled = Math.min(4, 2 + helpSlotFilled.get());
                List<Map<String, Object>> helpers = new ArrayList<>();
                for (int i = 0; i < filled; i++) {
                    helpers.add(Map.of("slot", i, "helpTime", 10_000L));
                }
                Map<String, Object> dailyTask = new LinkedHashMap<>();
                dailyTask.put("dailyTime", dailyTime);
                dailyTask.put("complete", new LinkedHashMap<>(dailyComplete));
                dailyTask.put("dailyPoint", dailyPoint);
                dailyTask.put("dailyReward", new LinkedHashMap<>(dailyReward));
                dailyTask.put("weekPoint", weekPoint);
                dailyTask.put("weekReward", new LinkedHashMap<>(weekReward));
                Map<String, Object> role = new LinkedHashMap<>();
                role.put("name", "咸鱼大王");
                role.put("level", 4000);
                role.put("power", 987654321L);
                role.put("hangUp", Map.of(
                        "checkTime", (nowMs / 1000L) - 10L,
                        "helpFriend", helpers));
                role.put("dailyTask", dailyTask);
                role.put("statistics", new LinkedHashMap<>(statistics));
                role.put("statisticsTime", new LinkedHashMap<>(statisticsTime));
                role.put("items", new LinkedHashMap<>(items));
                Map<String, Object> roleBody = Map.of("role", role);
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
