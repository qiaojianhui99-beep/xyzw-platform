package com.xyzw.helper.notification;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Webhook URL 的 SSRF 安全校验：
 * - 生产仅允许 https；本地联调 profile 可显式允许受控 loopback http；
 * - 拒绝带凭据 URL、fragment 与解析到回环/私网/链路本地/组播/保留地址的主机；
 * - 每次投递都会重新调用本校验（重新解析 DNS），调用方禁止跟随重定向。
 */
@Component
public class WebhookUrlValidator {

    private static final int MAX_URL_LENGTH = 2048;

    private final boolean allowLocalHttp;

    public WebhookUrlValidator(NotificationProperties properties) {
        this.allowLocalHttp = properties.isAllowLocalHttp();
    }

    public URI validate(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw invalid("通知地址不能为空");
        }
        String trimmed = rawUrl.trim();
        if (trimmed.length() > MAX_URL_LENGTH) {
            throw invalid("通知地址过长");
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw invalid("通知地址格式不正确");
        }
        if (!uri.isAbsolute() || uri.getHost() == null || uri.getHost().isBlank()) {
            throw invalid("通知地址缺少主机");
        }
        if (uri.getRawUserInfo() != null) {
            throw invalid("通知地址不允许包含凭据");
        }
        if (uri.getRawFragment() != null) {
            throw invalid("通知地址不允许包含 fragment");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw invalid("通知地址仅支持 HTTPS");
        }
        if ("http".equals(scheme) && !allowLocalHttp) {
            throw invalid("生产环境通知地址仅允许 HTTPS");
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) {
            throw invalid("通知地址端口不合法");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw invalid("通知地址主机无法解析");
        }
        if (addresses.length == 0) {
            throw invalid("通知地址主机无法解析");
        }
        for (InetAddress address : addresses) {
            if ("http".equals(scheme)) {
                if (!address.isLoopbackAddress()) {
                    throw invalid("本地 HTTP 通知仅允许回环地址");
                }
            } else if (isBlockedAddress(address)) {
                throw invalid("通知地址不允许指向内网或保留地址");
            }
        }
        return uri;
    }

    static boolean isBlockedAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xff;
            int b1 = bytes[1] & 0xff;
            int b2 = bytes[2] & 0xff;
            if (b0 == 0) {
                return true; // 0.0.0.0/8
            }
            if (b0 == 100 && (b1 & 0xc0) == 64) {
                return true; // 100.64.0.0/10 CGNAT
            }
            if (b0 == 169 && b1 == 254) {
                return true; // link-local
            }
            if (b0 == 192 && b1 == 0 && b2 == 0) {
                return true; // 192.0.0.0/24
            }
            if (b0 == 198 && (b1 == 18 || b1 == 19)) {
                return true; // 198.18.0.0/15 benchmark
            }
            if (b0 == 198 && b1 == 51 && b2 == 100) {
                return true; // 198.51.100.0/24 documentation
            }
            if (b0 == 203 && b1 == 0 && b2 == 113) {
                return true; // 203.0.113.0/24 documentation
            }
            return b0 >= 224; // multicast + reserved
        }
        if (bytes.length == 16) {
            boolean ipv4Mapped = true;
            for (int i = 0; i < 10; i++) {
                if (bytes[i] != 0) {
                    ipv4Mapped = false;
                    break;
                }
            }
            if (ipv4Mapped && (bytes[10] & 0xff) == 0xff && (bytes[11] & 0xff) == 0xff) {
                byte[] v4 = {bytes[12], bytes[13], bytes[14], bytes[15]};
                try {
                    return isBlockedAddress(InetAddress.getByAddress(v4));
                } catch (UnknownHostException e) {
                    return true;
                }
            }
            int b0 = bytes[0] & 0xff;
            int b1 = bytes[1] & 0xff;
            if ((b0 & 0xfe) == 0xfc) {
                return true; // fc00::/7 ULA
            }
            if (b0 == 0xfe && (b1 & 0xc0) == 0x80) {
                return true; // fe80::/10 link-local
            }
            return b0 == 0xff; // multicast
        }
        return true;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, message);
    }
}
