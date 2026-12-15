package com.xyzw.helper.security;

import com.xyzw.helper.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.InvalidCsrfTokenException;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 403 统一 JSON：CSRF 校验失败返回 AUTH_CSRF_INVALID，其余返回 AUTH_FORBIDDEN。
 * 注意：MissingCsrfTokenException / InvalidCsrfTokenException 是 AccessDeniedException 的直接子类，
 * 需对异常本体与 cause 同时判断。
 */
@Component
public class RestAccessDeniedHandler implements AccessDeniedHandler {

    private final SecurityResponses responses;

    public RestAccessDeniedHandler(SecurityResponses responses) {
        this.responses = responses;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        boolean csrfFailure = accessDeniedException instanceof MissingCsrfTokenException
                || accessDeniedException instanceof InvalidCsrfTokenException
                || accessDeniedException.getCause() instanceof MissingCsrfTokenException
                || accessDeniedException.getCause() instanceof InvalidCsrfTokenException;
        if (csrfFailure) {
            responses.write(request, response, ErrorCode.AUTH_CSRF_INVALID,
                    "CSRF 校验失败，请重新获取 CSRF Cookie");
        } else {
            responses.write(request, response, ErrorCode.AUTH_FORBIDDEN,
                    ErrorCode.AUTH_FORBIDDEN.getMessage());
        }
    }
}
