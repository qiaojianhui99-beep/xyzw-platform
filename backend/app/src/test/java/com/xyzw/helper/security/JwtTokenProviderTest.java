package com.xyzw.helper.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.xyzw.helper.config.XyzwSecurityProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokenProviderTest {

    private static final String SECRET = "test-only-jwt-secret-0123456789abcdef";

    private static JwtTokenProvider provider() {
        return new JwtTokenProvider(new XyzwSecurityProperties(SECRET, Duration.ofMinutes(15), true, false));
    }

    @Test
    void issuedTokenRoundTripsAndContainsExpectedClaims() {
        JwtTokenProvider provider = provider();
        UUID userId = UUID.randomUUID();
        String sid = RefreshToken.generate().sid();

        String token = provider.issue(userId, sid, 7L, List.of("ROLE_ADMIN", "ROLE_USER"));

        JwtTokenProvider.AccessTokenClaims claims = provider.verify(token);
        assertEquals(userId, claims.userId());
        assertEquals(sid, claims.sid());
        assertEquals(7L, claims.authVersion());
        assertEquals(List.of("ROLE_ADMIN", "ROLE_USER"), claims.roles());
        assertEquals(900L, provider.accessTokenTtlSeconds());
    }

    @Test
    void rejectsWrongIssuerAndAudience() throws JOSEException {
        JwtTokenProvider provider = provider();
        String validSid = RefreshToken.generate().sid();

        SignedJWT wrongIssuer = signed(claims("other-issuer", JwtTokenProvider.AUDIENCE, validSid,
                Instant.now().plusSeconds(60)));
        assertThrows(JwtTokenProvider.TokenInvalidException.class,
                () -> provider.verify(wrongIssuer.serialize()));

        SignedJWT wrongAudience = signed(claims(JwtTokenProvider.ISSUER, "other-audience", validSid,
                Instant.now().plusSeconds(60)));
        assertThrows(JwtTokenProvider.TokenInvalidException.class,
                () -> provider.verify(wrongAudience.serialize()));
    }

    @Test
    void rejectsExpiredTokenAndMalformedSid() throws JOSEException {
        JwtTokenProvider provider = provider();

        SignedJWT expired = signed(claims(JwtTokenProvider.ISSUER, JwtTokenProvider.AUDIENCE,
                RefreshToken.generate().sid(), Instant.now().minusSeconds(1)));
        assertThrows(JwtTokenProvider.TokenExpiredException.class,
                () -> provider.verify(expired.serialize()));

        SignedJWT badSid = signed(claims(JwtTokenProvider.ISSUER, JwtTokenProvider.AUDIENCE,
                "not-a-valid-sid", Instant.now().plusSeconds(60)));
        assertThrows(JwtTokenProvider.TokenInvalidException.class,
                () -> provider.verify(badSid.serialize()));
    }

    @Test
    void rejectsShortSecretAtStartup() {
        XyzwSecurityProperties properties = new XyzwSecurityProperties(
                "short-secret", Duration.ofMinutes(15), true, false);
        assertThrows(IllegalStateException.class, () -> new JwtTokenProvider(properties));
    }

    private static JWTClaimsSet claims(String issuer, String audience, String sid, Instant expiration) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString())
                .issuer(issuer)
                .audience(audience)
                .jwtID(UUID.randomUUID().toString())
                .claim("sid", sid)
                .claim("av", 0L)
                .claim("roles", List.of("ROLE_USER"))
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiration))
                .build();
    }

    private static SignedJWT signed(JWTClaimsSet claims) throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(SECRET));
        return jwt;
    }
}
