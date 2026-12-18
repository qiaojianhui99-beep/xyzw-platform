package com.xyzw.helper.security;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.UserEntity;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Bearer Access Token 过滤器（T4）：提取 → 验签/过期 → 回源 DB 校验 status 与 auth_version，
 * 通过后写入 SecurityContext。无 Bearer 直接放行为匿名，由 AuthorizationFilter 决定 401。
 * 每请求一次主键单行查询，保证改密/踢人/禁用即时生效。
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider tokenProvider;
    private final UserMapper userMapper;
    private final SecurityResponses responses;

    public JwtAuthenticationFilter(JwtTokenProvider tokenProvider, UserMapper userMapper,
                                   SecurityResponses responses) {
        this.tokenProvider = tokenProvider;
        this.userMapper = userMapper;
        this.responses = responses;
    }

    /** SSE 等异步请求在完成/出错时会以 ASYNC/ERROR 分发再次进入过滤链，需重新认证避免已提交响应被 403 覆盖。 */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            chain.doFilter(request, response);
            return;
        }
        JwtTokenProvider.AccessTokenClaims claims;
        try {
            claims = tokenProvider.verify(header.substring(BEARER_PREFIX.length()).trim());
        } catch (JwtTokenProvider.TokenExpiredException e) {
            responses.write(request, response, ErrorCode.AUTH_ACCESS_EXPIRED,
                    ErrorCode.AUTH_ACCESS_EXPIRED.getMessage());
            return;
        } catch (JwtTokenProvider.TokenInvalidException | IllegalArgumentException e) {
            responses.write(request, response, ErrorCode.AUTH_UNAUTHENTICATED,
                    ErrorCode.AUTH_UNAUTHENTICATED.getMessage());
            return;
        }
        // 回源 DB：用户不存在/禁用或 av 不符 → 会话已失效。
        UserEntity user = userMapper.findById(claims.userId());
        if (user == null || !"ACTIVE".equals(user.getStatus())
                || user.getAuthVersion() == null || user.getAuthVersion() != claims.authVersion()) {
            responses.write(request, response, ErrorCode.AUTH_SESSION_REVOKED,
                    ErrorCode.AUTH_SESSION_REVOKED.getMessage());
            return;
        }
        AuthPrincipal principal = new AuthPrincipal(claims.userId(), claims.sid(), claims.roles());
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                principal, null,
                claims.roles().stream().map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
