package com.xyzw.helper.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/** 256 位 sid + 256 位 secret；只有写 Cookie 时使用 value()，日志输出始终隐藏凭证。 */
public final class RefreshToken {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Pattern PART = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final String sid;
    private final String secret;

    private RefreshToken(String sid, String secret) {
        this.sid = sid;
        this.secret = secret;
    }

    public static RefreshToken generate() {
        return new RefreshToken(randomPart(), randomPart());
    }

    public static Optional<RefreshToken> parse(String value) {
        if (value == null || value.length() != 87 || value.charAt(43) != '.') {
            return Optional.empty();
        }
        String sid = value.substring(0, 43);
        String secret = value.substring(44);
        return validPart(sid) && validPart(secret)
                ? Optional.of(new RefreshToken(sid, secret)) : Optional.empty();
    }

    public RefreshToken rotateSecret() {
        return new RefreshToken(sid, randomPart());
    }

    /** 为已认证的当前会话生成新 secret；sid 必须来自已验证的 Access Token。 */
    public static RefreshToken renewSecret(String sid) {
        if (sid == null || !validPart(sid)) {
            throw new IllegalArgumentException("Invalid session identifier");
        }
        return new RefreshToken(sid, randomPart());
    }

    public String sid() {
        return sid;
    }

    public String value() {
        return sid + "." + secret;
    }

    public String secretHash() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    @Override
    public String toString() {
        return "RefreshToken[redacted]";
    }

    private static String randomPart() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    private static boolean validPart(String value) {
        return PART.matcher(value).matches()
                && ENCODER.encodeToString(Base64.getUrlDecoder().decode(value)).equals(value);
    }
}
