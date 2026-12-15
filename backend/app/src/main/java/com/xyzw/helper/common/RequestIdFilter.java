package com.xyzw.helper.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 请求 ID 过滤器：注册为最高优先级（在 Security 过滤链之前）。
 * 入口生成/透传 X-Request-Id，写入 request attribute（供 ApiResponse 带出）、MDC（供日志关联）与响应头；finally 中清理 MDC。
 */
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";

    // 限制客户端输入，避免异常字符污染日志；合法的上游请求 ID 继续透传。
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,128}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String requestId = (incoming == null || !SAFE_REQUEST_ID.matcher(incoming).matches())
                ? "req_" + UUID.randomUUID().toString().replace("-", "")
                : incoming;
        request.setAttribute(RequestIds.ATTRIBUTE, requestId);
        response.setHeader(HEADER, requestId);
        MDC.put("requestId", requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove("requestId");
        }
    }
}
