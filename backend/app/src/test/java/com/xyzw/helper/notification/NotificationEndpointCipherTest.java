package com.xyzw.helper.notification;

import com.xyzw.helper.config.XyzwTokenCryptoProperties;
import com.xyzw.helper.security.TokenCipher;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class NotificationEndpointCipherTest {

    private final TokenCipher tokenCipher = new TokenCipher(new XyzwTokenCryptoProperties(
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes())));
    private final NotificationEndpointCipher cipher = new NotificationEndpointCipher(tokenCipher);

    @Test
    void roundTripsAndBindsUserIdAndEndpointId() {
        UUID userId = UUID.randomUUID();
        UUID endpointId = UUID.randomUUID();
        String url = "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=secret";
        byte[] encrypted = cipher.encrypt(userId, endpointId, url);
        assertFalse(new String(encrypted).contains("qyapi"));
        assertEquals(url, cipher.decrypt(userId, endpointId, encrypted));
        assertThrows(NotificationEndpointCipher.NotificationCipherException.class,
                () -> cipher.decrypt(UUID.randomUUID(), endpointId, encrypted));
        assertThrows(NotificationEndpointCipher.NotificationCipherException.class,
                () -> cipher.decrypt(userId, UUID.randomUUID(), encrypted));
    }
}
