package com.xyzw.helper.security;

import com.xyzw.helper.config.XyzwTokenCryptoProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/**
 * 全项目唯一 Token 加解密入口（Phase 3 T2）。
 * AES-256-GCM，密文信封格式：version(1B) || nonce(12B) || ciphertext || tag(16B)。
 * AAD = userId:tokenId:fieldName，密文与归属、字段强绑定。
 */
@Component
public class TokenCipher {

    public static final byte FORMAT_VERSION = 0x01;

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private static final int TAG_BITS = TAG_BYTES * 8;
    private static final int HEADER_BYTES = 1 + NONCE_BYTES;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public TokenCipher(XyzwTokenCryptoProperties properties) {
        this.key = parseKey(properties.masterKey());
    }

    private static SecretKeySpec parseKey(String base64Key) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("XYZW_TOKEN_MASTER_KEY 必须是合法 Base64", e);
        }
        if (decoded.length != KEY_BYTES) {
            throw new IllegalStateException("XYZW_TOKEN_MASTER_KEY 必须解码为 32 字节（当前 " + decoded.length + "）");
        }
        return new SecretKeySpec(decoded, "AES");
    }

    /** 加密明文；同一明文每次产生随机 nonce，输出可直接作为 BYTEA 入库。 */
    public byte[] encrypt(UUID userId, UUID tokenId, String fieldName, byte[] plaintext) {
        requireArgs(userId, tokenId, fieldName, plaintext);
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(userId, tokenId, fieldName));
            // JCE GCM doFinal 输出 ciphertext || tag
            byte[] ciphertextAndTag = cipher.doFinal(plaintext);
            byte[] envelope = new byte[HEADER_BYTES + ciphertextAndTag.length];
            envelope[0] = FORMAT_VERSION;
            System.arraycopy(nonce, 0, envelope, 1, NONCE_BYTES);
            System.arraycopy(ciphertextAndTag, 0, envelope, HEADER_BYTES, ciphertextAndTag.length);
            return envelope;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Token 加密失败", e);
        }
    }

    /** 解密信封；版本不支持、长度不足、AAD 不符或 tag 篡改统一抛 TokenDecryptionException（不泄露底层原因）。 */
    public byte[] decrypt(UUID userId, UUID tokenId, String fieldName, byte[] envelope) {
        requireArgs(userId, tokenId, fieldName, envelope);
        if (envelope.length < HEADER_BYTES + TAG_BYTES || envelope[0] != FORMAT_VERSION) {
            throw new TokenDecryptionException();
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, envelope, 1, NONCE_BYTES));
            cipher.updateAAD(aad(userId, tokenId, fieldName));
            return cipher.doFinal(envelope, HEADER_BYTES, envelope.length - HEADER_BYTES);
        } catch (GeneralSecurityException e) {
            throw new TokenDecryptionException();
        }
    }

    private static byte[] aad(UUID userId, UUID tokenId, String fieldName) {
        return (userId + ":" + tokenId + ":" + fieldName).getBytes(StandardCharsets.UTF_8);
    }

    private static void requireArgs(UUID userId, UUID tokenId, String fieldName, byte[] payload) {
        if (userId == null || tokenId == null || fieldName == null || fieldName.isBlank() || payload == null) {
            throw new IllegalArgumentException("TokenCipher 参数不完整");
        }
    }

    /** 解密失败统一异常；消息不包含凭据、密钥或底层密码学错误细节。 */
    public static class TokenDecryptionException extends RuntimeException {
        public TokenDecryptionException() {
            super("Token 凭据解密失败");
        }
    }
}
