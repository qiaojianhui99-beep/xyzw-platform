package com.xyzw.helper.security;

import com.xyzw.helper.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** 未认证（无 Token / Token 无效）时的 401 JSON 输出；T4 将扩展：携带过期 Bearer 时返回 AUTH_ACCESS_EXPIRED。 */
@Component
public class AuthEntryPoint implements AuthenticationEntryPoint {

    private final SecurityResponses responses;

    public AuthEntryPoint(SecurityResponses responses) {
        this.responses = responses;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        responses.write(request, response, ErrorCode.AUTH_UNAUTHENTICATED, ErrorCode.AUTH_UNAUTHENTICATED.getMessage());
    }
}
