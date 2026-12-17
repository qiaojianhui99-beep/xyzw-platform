package com.xyzw.helper.web;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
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
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 认证全链路 HTTP 集成测试（Safe Refactor 第 2 步行为锁定基线，规划文档 §6.2-1）。
 * 锁定当前已实现的行为契约：CSRF 双提交边界、注册/登录/改密/刷新/退出的 Cookie 属性、
 * 401 精确分级（BAD_CREDENTIALS / AUTH_REFRESH_INVALID / AUTH_SESSION_REVOKED）与
 * 刷新轮换一次性语义。全部断言描述“现状”，不预设 R1~R10 整改后的目标行为。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class AuthApiIntegrationTest {

    private static final String REFRESH_COOKIE = "xyzw_refresh";
    private static final String REFRESH_COOKIE_PATH = "/api/v1/auth";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.2-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void resetState() {
        jdbc.execute("TRUNCATE users CASCADE");
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    /** CSRF 契约：GET /auth/csrf 下发可读 Cookie（双提交），data 只回显 header/cookie 名。 */
    @Test
    void csrfEndpointIssuesReadableDoubleSubmitCookieAndContractFields() throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.headerName").value("X-XSRF-TOKEN"))
                .andExpect(jsonPath("$.data.cookieName").value("XSRF-TOKEN"))
                .andReturn();

        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "GET /auth/csrf 必须下发 XSRF-TOKEN Cookie");
        assertFalse(xsrf.isHttpOnly(), "双提交 Cookie 必须允许 JS 读取");
        assertFalse(xsrf.getValue().isBlank());
    }

    /** /api/v1/auth/** 的 POST 无 CSRF 头时固定 403 AUTH_CSRF_INVALID。 */
    @Test
    void authPostWithoutCsrfTokenReturnsAuthCsrfInvalid() throws Exception {
        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"nobody\",\"password\":\"Passw0rd123\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
    }

    /** 注册 → 重复注册 → 错误密码 → 登录 Cookie 属性 → /users/me 会话补偿查询。 */
    @Test
    void registerLoginChainPinsCredentialsErrorsCookieAttributesAndMe() throws Exception {
        register("alice", "Alice");

        // 重复注册：409 USERNAME_TAKEN
        postAuth("/api/v1/auth/register",
                "{\"username\":\"alice\",\"password\":\"Passw0rd123\",\"displayName\":\"Alice\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));

        // 密码错误：401 BAD_CREDENTIALS（不区分账号是否存在）
        postAuth("/api/v1/auth/login",
                "{\"username\":\"alice\",\"password\":\"WrongPass9\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"));

        // 登录成功：Bearer + Refresh Cookie 双 Token
        LoginOutcome login = login("alice", "Passw0rd123");
        assertFalse(login.accessToken().isBlank());
        assertEquals(900L, login.expiresIn(), "Access Token TTL 固定 15m");
        assertEquals("alice", login.username());
        String setCookie = login.refreshCookieHeader();
        assertTrue(setCookie.contains("HttpOnly"), "Refresh Cookie 必须 HttpOnly: " + setCookie);
        assertTrue(setCookie.contains("SameSite=Lax"), "Refresh Cookie 必须 SameSite=Lax: " + setCookie);
        assertTrue(setCookie.contains("Path=" + REFRESH_COOKIE_PATH),
                "Refresh Cookie 路径限定 /api/v1/auth: " + setCookie);
        assertTrue(setCookie.contains("Max-Age="), "Refresh Cookie 必须带 Max-Age: " + setCookie);
        assertTrue(setCookie.contains("; Secure"), "默认 cookie-secure=true 时必须带 Secure: " + setCookie);

        // 会话补偿查询
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + login.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.roles[0]").value("ROLE_USER"));
    }

    /** 刷新轮换：旧 Cookie 一次性；重放 401 AUTH_REFRESH_INVALID；无 Cookie 401 并清 Cookie。 */
    @Test
    void refreshRotatesCookieAndRejectsReplay() throws Exception {
        register("bob01", "Bob");
        LoginOutcome first = login("bob01", "Passw0rd123");

        // 第一次刷新：轮换出新 Cookie 与新 Access Token
        LoginOutcome second = refreshWithCookie(first.refreshValue());
        assertFalse(second.accessToken().isBlank());
        assertNotEquals(first.refreshValue(), second.refreshValue(), "刷新必须轮换 Refresh Cookie");

        // 旧 Cookie 重放：401 AUTH_REFRESH_INVALID，且 Lua 轮换脚本检测到重放会整会话删除
        refreshExpecting(first.refreshValue(), status().isUnauthorized(), "AUTH_REFRESH_INVALID");

        // 轮换后的新 Cookie 随会话一起失效
        refreshExpecting(second.refreshValue(), status().isUnauthorized(), "AUTH_REFRESH_INVALID");

        // 无 Cookie 刷新：401 AUTH_REFRESH_INVALID 且清除 Cookie（Max-Age=0）
        MvcResult result = mvc.perform(authPost("/api/v1/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REFRESH_INVALID"))
                .andReturn();
        String clearCookie = refreshSetCookie(result.getResponse());
        assertTrue(clearCookie.contains("Max-Age=0"), "无效刷新必须清除 Cookie: " + clearCookie);
    }

    /** 改密：错误原密码 400；改密后旧 Access Token 即刻 AUTH_SESSION_REVOKED，旧 Refresh Cookie 失效。 */
    @Test
    void changePasswordRevokesOldAccessAndRefreshTokens() throws Exception {
        register("carol01", "Carol");
        LoginOutcome old = login("carol01", "Passw0rd123");

        // 原密码错误：400 OLD_PASSWORD_INCORRECT
        mvc.perform(post("/api/v1/users/me/password")
                        .header("Authorization", "Bearer " + old.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"WrongPass9\",\"newPassword\":\"NewPass456\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OLD_PASSWORD_INCORRECT"));

        // 改密成功：返回新 accessToken + 新 Refresh Cookie（当前会话续期）
        MvcResult result = mvc.perform(post("/api/v1/users/me/password")
                        .header("Authorization", "Bearer " + old.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"Passw0rd123\",\"newPassword\":\"NewPass456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andReturn();
        MockHttpServletResponse response = result.getResponse();
        String newAccessToken = mapper.readTree(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .get("data").get("accessToken").asString();
        String newCookie = refreshSetCookie(response);
        assertNotEquals(old.refreshValue(), cookieValueOf(newCookie), "改密必须重建会话 Cookie");

        // 旧 Access Token：下一次请求即 AUTH_SESSION_REVOKED
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + old.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_REVOKED"));

        // 新 Access Token 可用
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + newAccessToken))
                .andExpect(status().isOk());

        // 旧 Refresh Cookie：会话已被撤销，401 AUTH_REFRESH_INVALID
        refreshExpecting(old.refreshValue(), status().isUnauthorized(), "AUTH_REFRESH_INVALID");
    }

    /** 退出：清 Cookie（Max-Age=0）+ 撤销会话；匿名/无 Cookie 退出幂等 OK。 */
    @Test
    void logoutClearsCookieRevokesSessionAndIsIdempotent() throws Exception {
        register("dave01", "Dave");
        LoginOutcome session = login("dave01", "Passw0rd123");

        MvcResult result = mvc.perform(authPost("/api/v1/auth/logout", new Cookie(REFRESH_COOKIE, session.refreshValue()))
                        .header("Authorization", "Bearer " + session.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andReturn();
        String clearCookie = refreshSetCookie(result.getResponse());
        assertTrue(clearCookie.contains("Max-Age=0"), "退出必须清除 Refresh Cookie: " + clearCookie);

        // 退出后旧 Refresh Cookie 不可再刷新
        refreshExpecting(session.refreshValue(), status().isUnauthorized(), "AUTH_REFRESH_INVALID");

        // 无凭据退出：幂等 200 且仍清 Cookie
        MvcResult anon = mvc.perform(authPost("/api/v1/auth/logout"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andReturn();
        assertTrue(refreshSetCookie(anon.getResponse()).contains("Max-Age=0"));
    }

    // ------------------------------------------------------------------ helpers

    private record CsrfPair(String value) {
        Cookie cookie() {
            return new Cookie("XSRF-TOKEN", value);
        }
    }

    private record LoginOutcome(String accessToken, long expiresIn, String username,
                                String refreshValue, MockHttpServletResponse raw) {
        String refreshCookieHeader() {
            return refreshSetCookie(raw());
        }
    }

    private CsrfPair csrf() throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(cookie, "CSRF Cookie 必须先经 GET /auth/csrf 下发");
        return new CsrfPair(cookie.getValue());
    }

    private Cookie csrfCookie() throws Exception {
        return csrf().cookie();
    }

    private String csrfValue() throws Exception {
        return csrf().value();
    }

    private void register(String username, String displayName) throws Exception {
        postAuth("/api/v1/auth/register", "{\"username\":\"" + username
                + "\",\"password\":\"Passw0rd123\",\"displayName\":\"" + displayName + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.username").value(username));
    }

    /** 带 CSRF 双提交头的 POST /api/v1/auth/**。 */
    private org.springframework.test.web.servlet.ResultActions postAuth(String url, String json)
            throws Exception {
        CsrfPair csrf = csrf();
        return mvc.perform(post(url)
                .cookie(csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.value())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private LoginOutcome login(String username, String password) throws Exception {
        MvcResult result = postAuth("/api/v1/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andReturn();
        return outcome(result);
    }


    private void refreshExpecting(String refreshValue,
                                  org.springframework.test.web.servlet.ResultMatcher statusMatcher,
                                  String errorCode) throws Exception {
        mvc.perform(authPost("/api/v1/auth/refresh", new Cookie(REFRESH_COOKIE, refreshValue)))
                .andExpect(statusMatcher)
                .andExpect(jsonPath("$.code").value(errorCode));
    }

    private LoginOutcome refreshWithCookie(String refreshValue) throws Exception {
        MvcResult result = mvc.perform(authPost("/api/v1/auth/refresh", new Cookie(REFRESH_COOKIE, refreshValue)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andReturn();
        return outcome(result);
    }

    /** 同一次 CSRF 双提交：Cookie 与 Header 必须取自同一次 GET /auth/csrf 下发的令牌。 */
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder authPost(
            String url, Cookie... extraCookies) throws Exception {
        CsrfPair csrf = csrf();
        var builder = post(url)
                .cookie(csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.value());
        for (Cookie extra : extraCookies) {
            builder = builder.cookie(extra);
        }
        return builder;
    }

    private LoginOutcome outcome(MvcResult result) throws Exception {
        MockHttpServletResponse response = result.getResponse();
        var data = mapper.readTree(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).get("data");
        return new LoginOutcome(
                data.get("accessToken").asString(),
                data.get("expiresIn").asLong(),
                data.get("user").get("username").asString(),
                cookieValueOf(refreshSetCookie(response)),
                response);
    }

    private static String refreshSetCookie(MockHttpServletResponse response) {
        return response.getHeaders("Set-Cookie").stream()
                .filter(v -> v.startsWith(REFRESH_COOKIE + "="))
                .findFirst().orElseThrow();
    }

    private static String cookieValueOf(String setCookieHeader) {
        String value = setCookieHeader.substring(REFRESH_COOKIE.length() + 1);
        int end = value.indexOf(';');
        return end < 0 ? value : value.substring(0, end);
    }
}