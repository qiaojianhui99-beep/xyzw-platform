package com.xyzw.helper.notification;

import com.xyzw.helper.config.XyzwTokenCryptoProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.UUID;

/** 生成通知正文中的不可逆账号引用 acct_<16hex>（HMAC-SHA256，主密钥派生），绝非 tokenId 或账号名。 */
@Component
public class NotificationAccountRefHasher {

    private final byte[] key;

    public NotificationAccountRefHasher(XyzwTokenCryptoProperties properties) {
        this.key = Base64.getDecoder().decode(properties.masterKey().trim());
    }

    public String ref(UUID id) {
        if (id == null) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] digest = mac.doFinal(id.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder("acct_");
            for (int i = 0; i < 8; i++) {
                builder.append(String.format("%02x", digest[i]));
            }
            return builder.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("账号引用生成失败", e);
        }
    }
}
