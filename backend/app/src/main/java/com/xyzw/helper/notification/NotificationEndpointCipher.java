package com.xyzw.helper.notification;

import com.xyzw.helper.security.TokenCipher;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** 通知端点 URL 的 AES-256-GCM 加密封装：复用唯一主密钥，AAD 绑定 userId:endpointId:notification-url。 */
@Component
public class NotificationEndpointCipher {

    static final String FIELD_NAME = "notification-url";

    private final TokenCipher tokenCipher;

    public NotificationEndpointCipher(TokenCipher tokenCipher) {
        this.tokenCipher = tokenCipher;
    }

    public byte[] encrypt(UUID userId, UUID endpointId, String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("通知地址不能为空");
        }
        return tokenCipher.encrypt(userId, endpointId, FIELD_NAME, url.getBytes(StandardCharsets.UTF_8));
    }

    public String decrypt(UUID userId, UUID endpointId, byte[] ciphertext) {
        try {
            byte[] plain = tokenCipher.decrypt(userId, endpointId, FIELD_NAME, ciphertext);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (TokenCipher.TokenDecryptionException e) {
            throw new NotificationCipherException();
        }
    }

    /** 解密失败统一异常，不泄露底层细节。 */
    public static class NotificationCipherException extends RuntimeException {
        public NotificationCipherException() {
            super("通知端点解密失败");
        }
    }
}
