package com.xyzw.helper.security;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.common.RequestIds;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Security 过滤链复用统一响应结构与应用的 Jackson 配置，禁止手工拼接 JSON。 */
@Component
final class SecurityResponses {

    private final ObjectMapper objectMapper;

    SecurityResponses(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    void write(HttpServletRequest request, HttpServletResponse response,
               ErrorCode errorCode, String message) throws IOException {
        response.setStatus(errorCode.getHttpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Object requestId = request.getAttribute(RequestIds.ATTRIBUTE);
        ApiResponse<Void> body = new ApiResponse<>(errorCode.name(),
                message == null ? errorCode.getMessage() : message, null,
                requestId == null ? null : requestId.toString());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
