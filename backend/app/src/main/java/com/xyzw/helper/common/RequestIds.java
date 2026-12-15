package com.xyzw.helper.common;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 请求级上下文工具：从 RequestIdFilter 写入的 request attribute 中读取 requestId。
 */
public final class RequestIds {

    public static final String ATTRIBUTE = "xyzw.requestId";

    private RequestIds() {
    }

    public static String current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            Object value = attrs.getRequest().getAttribute(ATTRIBUTE);
            return value == null ? null : value.toString();
        }
        return null;
    }
}
