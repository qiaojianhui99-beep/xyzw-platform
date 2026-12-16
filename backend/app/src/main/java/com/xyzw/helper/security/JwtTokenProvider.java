package com.xyzw.helper.security;

import com.xyzw.helper.config.XyzwSecurityProperties;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Access Token 签发与验签（T4）：HS256 算法白名单，claims 包含
 * sub(userId)/sid/jti/roles/av/iss/aud/iat/exp。密钥长度在构造期校验，不达标启动失败。
 */
@Component
public class JwtTokenProvider {

    public static final String ISSUER = "xyzw-helper-api";
    public static final String AUDIENCE = "xyzw-helper-web";
    private static final Pattern SID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final XyzwSecurityProperties properties;
    private final MACVerifier verifier;

    public JwtTokenProvider(XyzwSecurityProperties properties) {
        byte[] secret = properties.secretBytes();
        if (secret.length < 32) {
            throw new IllegalStateException("XYZW_JWT_SECRET 必须 ≥32 字节（当前 " + secret.length + "）");
        }
        this.properties = properties;
        this.verifier = createVerifier(secret);
    }

    /** 验签器构造失败属于致命配置错误，不包装为受检异常。 */
    private MACVerifier createVerifier(byte[] secret) {
        try {
            return new MACVerifier(secret);
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException("MACVerifier 初始化失败", e);
        }
    }

    /** 签发 Access Token；roles/av 来自数据库当前值，禁止信任客户端 claims。 */
    public String issue(UUID userId, String sid, long authVersion, List<String> roles) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(userId.toString())
                .issuer(ISSUER)
                .audience(AUDIENCE)
                .jwtID(UUID.randomUUID().toString())
                .claim("sid", sid)
                .claim("av", authVersion)
                .claim("roles", roles)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(properties.accessTokenTtl())))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        try {
            jwt.sign(new MACSigner(properties.secretBytes()));
            return jwt.serialize();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException("Access Token 签发失败", e);
        }
    }

    /**
     * 验签并解析；验签只接受 HS256（白名单）。过期抛 {@link TokenExpiredException}，
     * 其他任何无效情况抛 {@link TokenInvalidException}。
     */
    public AccessTokenClaims verify(String token) {
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (ParseException e) {
            throw new TokenInvalidException();
        }
        if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())) {
            throw new TokenInvalidException();
        }
        try {
            if (!jwt.verify(verifier)) {
                throw new TokenInvalidException();
            }
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new TokenInvalidException();
        }
        JWTClaimsSet claims;
        try {
            claims = jwt.getJWTClaimsSet();
            Date exp = claims.getExpirationTime();
            if (exp == null || !exp.toInstant().isAfter(Instant.now())) {
                throw new TokenExpiredException();
            }
            if (!ISSUER.equals(claims.getIssuer())
                    || claims.getAudience() == null
                    || !claims.getAudience().contains(AUDIENCE)) {
                throw new TokenInvalidException();
            }
            List<String> roles = claims.getStringListClaim("roles");
            Long av = claims.getLongClaim("av");
            String sid = claims.getStringClaim("sid");
            if (roles == null || av == null || sid == null || claims.getSubject() == null
                    || !SID_PATTERN.matcher(sid).matches()) {
                throw new TokenInvalidException();
            }
            return new AccessTokenClaims(UUID.fromString(claims.getSubject()), sid, av, List.copyOf(roles));
        } catch (ParseException | IllegalArgumentException e) {
            throw new TokenInvalidException();
        }
    }

    public long accessTokenTtlSeconds() {
        return properties.accessTokenTtl().toSeconds();
    }

    /** jti 生成器：当前仅登出路径需要区分凭证，保留随机 UUID。 */
    public static String randomJti() {
        return new UUID(RANDOM.nextLong(), RANDOM.nextLong()).toString();
    }

    public record AccessTokenClaims(UUID userId, String sid, long authVersion, List<String> roles) {}

    public static class TokenExpiredException extends RuntimeException {}

    public static class TokenInvalidException extends RuntimeException {}
}
