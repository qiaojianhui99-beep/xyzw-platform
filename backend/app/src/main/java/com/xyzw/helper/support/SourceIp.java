package com.xyzw.helper.support;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;

/** 来源 IP 解析：仅在显式信任反向代理时采用 X-Forwarded-For 首跳。 */
public final class SourceIp {

    private SourceIp() {
    }

    public static String of(HttpServletRequest request, boolean trustForwardedFor) {
        if (trustForwardedFor) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (StringUtils.hasText(forwarded)) {
                int comma = forwarded.indexOf(',');
                return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
            }
        }
        return request.getRemoteAddr();
    }
}
