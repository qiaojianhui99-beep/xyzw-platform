package com.xyzw.helper.integration.wechat;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.gameprotocol.GameEnvelopeCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基于 Spring RestClient 的微信扫码 + Hortor 登录上游实现。
 * 严禁在日志中输出 wxCode、combUser 或角色凭据。
 */
@Component
public class HttpWechatGameGateway implements WechatGameGateway {

    private static final Logger log = LoggerFactory.getLogger(HttpWechatGameGateway.class);

    private static final String WEIXIN_BASE = "https://open.weixin.qq.com";
    private static final String WEIXIN_QR_PATH = "/connect/app/qrconnect"
            + "?appid=wxfb0d5667e5cb1c44"
            + "&bundleid=com.hortor.games.xyzw"
            + "&scope=snsapi_base,snsapi_userinfo,snsapi_friend,snsapi_message"
            + "&state=weixin";
    private static final String WEIXIN_UA = "Mozilla/5.0 (Linux; Android 7.0; Mi-4c Build/NRD90M; wv) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/53.0.2785.49 Mobile "
            + "MQQBrowser/6.2 TBS/043632 Safari/537.36 MicroMessenger/6.6.1.1220(0x26060135) "
            + "NetType/WIFI Language/zh_CN";

    private static final String HORTOR_COMB_BASE = "https://comb-platform.hortorgames.com";
    private static final String HORTOR_GAME_BASE = "https://xxz-xyzw.hortorgames.com";
    private static final String HORTOR_UA = "Mozilla/5.0 (Linux; Android 12; 23117RK66C Build/V417IR; wv) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/95.0.4638.74 Mobile Safari/537.36";

    private static final Pattern QR_IMG_CLASS_PATTERN =
            Pattern.compile("<img[^>]*class=[\"'][^\"']*auth_qrcode[^\"']*[\"'][^>]*src=[\"']([^\"']+)[\"']",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern QR_IMG_SRC_FIRST_PATTERN =
            Pattern.compile("<img[^>]*src=[\"']([^\"']+)[\"'][^>]*class=[\"'][^\"']*auth_qrcode[^\"']*[\"']",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern QR_URL_FALLBACK_PATTERN =
            Pattern.compile("https://[^\"'\\s<>]*qrcode[^\"'\\s<>]*", Pattern.CASE_INSENSITIVE);
    private static final Pattern WX_ERRCODE_PATTERN = Pattern.compile("window\\.wx_errcode\\s*=\\s*(\\d+)");
    private static final Pattern WX_CODE_PATTERN = Pattern.compile("wx_redirecturl='[^']*code=([a-zA-Z0-9_-]+)");
    private static final Pattern WX_NICKNAME_PATTERN = Pattern.compile("window\\.wx_nickname\\s*=\\s*['\"]([^'\"]*)['\"]");

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String weixinBase;
    private final String hortorCombBase;
    private final String hortorGameBase;

    @Autowired
    public HttpWechatGameGateway(ObjectMapper objectMapper) {
        this(objectMapper, buildRestClient(), WEIXIN_BASE, HORTOR_COMB_BASE, HORTOR_GAME_BASE);
    }

    HttpWechatGameGateway(ObjectMapper objectMapper, RestClient restClient,
                          String weixinBase, String hortorCombBase, String hortorGameBase) {
        this.objectMapper = objectMapper;
        this.restClient = restClient;
        this.weixinBase = weixinBase;
        this.hortorCombBase = hortorCombBase;
        this.hortorGameBase = hortorGameBase;
    }

    /**
     * Spring Framework 7.1 的 JdkClientHttpRequestFactory 默认 enableCompression(true)，
     * 会追加两条独立的 Accept-Encoding（gzip、deflate）；微信 qrconnect 在该请求头下
     * 返回的压缩体与 Spring 解压方式不匹配，读响应时抛 ZipException。
     * 上游为普通 HTML/图片/二进制接口，统一关闭自动压缩协商，按 identity 读取。
     */
    static RestClient buildRestClient() {
        return buildRestClient(Duration.ofSeconds(35));
    }

    static RestClient buildRestClient(Duration readTimeout) {
        HttpClient jdkClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdkClient);
        // 微信 /connect/l/qrconnect 为长轮询接口（约 25s 返回 408），readTimeout 须长于单次长轮询周期
        factory.setReadTimeout(readTimeout);
        factory.enableCompression(false);
        return RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public QrFetchResult fetchQrCode() {
        try {
            ResponseEntity<byte[]> htmlResp = restClient.get()
                    .uri(weixinBase + WEIXIN_QR_PATH)
                    .header(HttpHeaders.USER_AGENT, WEIXIN_UA)
                    .header(HttpHeaders.REFERER, weixinBase + "/")
                    .header(HttpHeaders.ACCEPT, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .retrieve()
                    .toEntity(byte[].class);
            String html = decodeBody(htmlResp.getBody(), htmlResp.getHeaders().getContentType());
            String qrUrl = extractQrUrl(html);
            String wxUuid = extractUuid(qrUrl);

            ResponseEntity<byte[]> imageResp = restClient.get()
                    .uri(qrUrl)
                    .header(HttpHeaders.USER_AGENT, WEIXIN_UA)
                    .header(HttpHeaders.REFERER, weixinBase + "/")
                    .retrieve()
                    .toEntity(byte[].class);
            byte[] imgBytes = imageResp.getBody();
            if (imgBytes == null || imgBytes.length == 0) {
                throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "未能获取微信二维码图片");
            }
            MediaType contentType = imageResp.getHeaders().getContentType();
            String mime = contentType != null ? contentType.getType() + "/" + contentType.getSubtype() : "image/png";
            String dataUrl = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(imgBytes);
            return new QrFetchResult(wxUuid, dataUrl);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Failed to fetch WeChat QR code: {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "获取微信二维码失败");
        }
    }

    @Override
    public QrPollResult pollQrStatus(String wxUuid, Integer lastErrCode) {
        try {
            StringBuilder url = new StringBuilder(weixinBase)
                    .append("/connect/l/qrconnect?uuid=").append(wxUuid)
                    .append("&f=url");
            if (lastErrCode != null) {
                url.append("&last=").append(lastErrCode);
            }
            url.append("&_=").append(System.currentTimeMillis());
            ResponseEntity<byte[]> pollResp = restClient.get()
                    .uri(url.toString())
                    .header(HttpHeaders.USER_AGENT, WEIXIN_UA)
                    .header(HttpHeaders.REFERER, weixinBase + "/")
                    .header(HttpHeaders.ACCEPT, "*/*")
                    .retrieve()
                    .toEntity(byte[].class);
            String body = decodeBody(pollResp.getBody(), pollResp.getHeaders().getContentType());
            return parsePollResponse(body);
        } catch (RestClientException e) {
            // 微信 qrconnect 为长轮询接口：读超时说明仍在等待扫码/确认，返回 PENDING 继续下一轮而非报错
            if (isReadTimeout(e)) {
                log.debug("WeChat QR long-poll timed out; keeping session pending");
                return new QrPollResult(PollStatus.PENDING, null, null);
            }
            log.warn("Failed to poll WeChat QR status: {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "查询微信扫码状态失败");
        }
    }

    private static boolean isReadTimeout(Throwable throwable) {
        Throwable cursor = throwable;
        int depth = 0;
        while (cursor != null && depth++ < 10) {
            if (cursor instanceof HttpTimeoutException || cursor instanceof SocketTimeoutException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> loginHortor(String wxCode) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("gameId", "xyzwapp");
            payload.put("code", wxCode);
            payload.put("gameTp", "app");
            payload.put("sysInfo",
                    "{\"system\":\"Android\",\"hortorSDKVersion\":\"4.0.6-cn\",\"model\":\"22081212C\",\"brand\":\"Redmi\"}");
            payload.put("channel", "android");
            payload.put("appFrom", "com.tencent.mm");
            payload.put("noLogin", "2");
            payload.put("distinctId", "DID-a38175b7-14ce-4b36-aa89-3e092ea03ea6");
            payload.put("state", "hortor");
            payload.put("packageName", "com.hortor.games.xyzw");
            payload.put("tp", "app-we");
            payload.put("signPrint", "E6:F7:FE:A9:EC:8E:24:D0:4F:2A:32:50:28:78:E1:C5:5E:70:81:13");

            String encoded = HortorPayloadCodec.encode(objectMapper.writeValueAsString(payload));
            String url = hortorCombBase + "/comb-login-server/api/v1/login"
                    + "?gameId=xyzwapp"
                    + "&timestamp=" + System.currentTimeMillis()
                    + "&version=android-4.2.1-cn-release"
                    + "&cryptVersion=1.1.0"
                    + "&gameTp=app&system=android"
                    + "&deviceUniqueId=DID-0e782e88-2f3b-4f5b-9020-47f5e5a5a026"
                    + "&packageName=com.hortorgames.xyzw";

            ResponseEntity<byte[]> loginResp = restClient.post()
                    .uri(url)
                    .header(HttpHeaders.USER_AGENT, HORTOR_UA)
                    .header(HttpHeaders.ACCEPT, "*/*")
                    .header(HttpHeaders.ORIGIN, weixinBase)
                    .header(HttpHeaders.REFERER, weixinBase + "/")
                    .contentType(MediaType.parseMediaType("text/plain; charset=utf-8"))
                    .body(encoded)
                    .retrieve()
                    .toEntity(byte[].class);

            JsonNode root = objectMapper.readTree(
                    decodeBody(loginResp.getBody(), loginResp.getHeaders().getContentType()));
            JsonNode meta = root.get("meta");
            if (meta == null || meta.path("errCode").asInt(-1) != 0) {
                throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "游戏平台微信登录失败");
            }
            JsonNode combUserNode = root.path("data").get("combUser");
            if (combUserNode == null || !combUserNode.isObject()) {
                throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "游戏平台登录响应结构异常");
            }
            return objectMapper.convertValue(combUserNode, LinkedHashMap.class);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Failed to exchange WeChat code at Hortor: {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "游戏平台登录请求失败");
        }
    }

    @Override
    public List<WechatGameRole> fetchServerRoles(byte[] lxLoginBin) {
        try {
            byte[] respBytes = restClient.post()
                    .uri(hortorGameBase + "/login/serverlist?_seq=3")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(lxLoginBin)
                    .retrieve()
                    .body(byte[].class);
            if (respBytes == null || respBytes.length == 0) {
                throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "角色列表响应为空");
            }
            Map<String, Object> data = GameEnvelopeCodec.parseMessageData(respBytes);
            return extractRoles(data);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Failed to fetch server roles from game login server: {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "获取游戏区服角色列表失败");
        }
    }

    @Override
    public Map<String, Object> exchangeRoleAuth(byte[] lxRoleBin) {
        try {
            byte[] respBytes = restClient.post()
                    .uri(hortorGameBase + "/login/authuser?_seq=1")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(lxRoleBin)
                    .retrieve()
                    .body(byte[].class);
            if (respBytes == null || respBytes.length == 0) {
                throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "角色认证响应为空");
            }
            return GameEnvelopeCodec.parseMessageData(respBytes);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Failed to exchange role authuser token: {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "换取游戏角色凭据失败");
        }
    }

    /**
     * 上游文本响应解码：优先使用响应头 charset；未声明时按 UTF-8 严格解码，
     * 非法 UTF-8 再回退 GB18030。微信轮询响应头常为 text/html 且不带 charset，
     * 若直接交给 RestClient 的 StringHttpMessageConverter 会按 ISO-8859-1 解码，导致中文昵称乱码。
     */
    static String decodeBody(byte[] body, MediaType contentType) {
        if (body == null || body.length == 0) {
            return "";
        }
        Charset charset = contentType != null ? contentType.getCharset() : null;
        if (charset != null) {
            return new String(body, charset);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(body, Charset.forName("GB18030"));
        }
    }

    static String extractQrUrl(String html) {
        if (html == null || html.isBlank()) {
            throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "微信二维码页面响应为空");
        }
        String url = firstGroup(QR_IMG_CLASS_PATTERN, html);
        if (url == null) {
            url = firstGroup(QR_IMG_SRC_FIRST_PATTERN, html);
        }
        if (url == null) {
            Matcher fallback = QR_URL_FALLBACK_PATTERN.matcher(html);
            if (fallback.find()) {
                url = fallback.group();
            }
        }
        if (url == null || url.isBlank()) {
            throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "未解析到微信二维码地址");
        }
        if (url.startsWith("/")) {
            return WEIXIN_BASE + url;
        }
        return url;
    }

    static String extractUuid(String qrUrl) {
        String noQuery = qrUrl.split("\\?", 2)[0];
        int lastSlash = noQuery.lastIndexOf('/');
        String uuid = lastSlash >= 0 ? noQuery.substring(lastSlash + 1) : noQuery;
        if (uuid.isBlank()) {
            throw new BusinessException(ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "未解析到微信二维码 UUID");
        }
        return uuid;
    }

    static QrPollResult parsePollResponse(String body) {
        if (body == null || body.isBlank()) {
            return new QrPollResult(PollStatus.PENDING, null, null);
        }
        String errCode = firstGroup(WX_ERRCODE_PATTERN, body);
        if ("405".equals(errCode)) {
            String code = firstGroup(WX_CODE_PATTERN, body);
            if (code == null || code.isBlank()) {
                return new QrPollResult(PollStatus.PENDING, null, null);
            }
            String nickname = firstGroup(WX_NICKNAME_PATTERN, body);
            return new QrPollResult(PollStatus.CONFIRMED, code, nickname == null ? "" : nickname);
        }
        if ("404".equals(errCode)) {
            return new QrPollResult(PollStatus.SCANNED, null, null);
        }
        // 微信协议：408 为长轮询等待超时（二维码仍有效，继续轮询）；402=过期、403=用户取消、500=系统错误
        if ("408".equals(errCode)) {
            return new QrPollResult(PollStatus.PENDING, null, null);
        }
        if ("402".equals(errCode) || "403".equals(errCode) || "500".equals(errCode)) {
            return new QrPollResult(PollStatus.EXPIRED, null, null);
        }
        return new QrPollResult(PollStatus.PENDING, null, null);
    }

    static List<WechatGameRole> extractRoles(Map<String, Object> serverListData) {
        Object rolesObj = serverListData == null ? null : serverListData.get("roles");
        if (!(rolesObj instanceof Map<?, ?> rolesMap)) {
            return List.of();
        }
        List<WechatGameRole> roles = new ArrayList<>();
        for (Object value : rolesMap.values()) {
            if (!(value instanceof Map<?, ?> roleMap)) {
                continue;
            }
            Object rawRoleId = roleMap.get("roleId");
            Object rawServerId = roleMap.get("serverId");
            if (rawRoleId == null || rawServerId == null) {
                continue;
            }
            String roleId = String.valueOf(rawRoleId);
            long serverId = toLong(rawServerId);
            long normalizedSid = serverId;
            int roleIndex = 0;
            if (normalizedSid >= 2_000_000L) {
                roleIndex = 2;
                normalizedSid -= 2_000_000L;
            } else if (normalizedSid >= 1_000_000L) {
                roleIndex = 1;
                normalizedSid -= 1_000_000L;
            }
            long serverNum = normalizedSid - 27L;
            String serverName = serverNum + "服";
            String name = roleMap.get("name") == null ? "角色_" + roleId : String.valueOf(roleMap.get("name"));
            long power = toLong(roleMap.get("power"));
            roles.add(new WechatGameRole(roleId, serverId, serverNum, roleIndex, serverName, name, power));
        }
        roles.sort(Comparator.comparingLong(WechatGameRole::power).reversed()
                .thenComparing(WechatGameRole::roleId));
        return List.copyOf(roles);
    }

    private static String firstGroup(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static long toLong(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        if (val == null) {
            return 0L;
        }
        try {
            return Long.parseLong(String.valueOf(val));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
