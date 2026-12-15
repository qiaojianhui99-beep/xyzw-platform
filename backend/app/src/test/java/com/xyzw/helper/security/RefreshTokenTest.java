package com.xyzw.helper.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class RefreshTokenTest {
    @Test
    void randomTokenRoundTripsWithoutExposingSecretInLogs() throws Exception {
        RefreshToken token = RefreshToken.generate();
        assertTrue(token.value().matches("[A-Za-z0-9_-]{43}\\.[A-Za-z0-9_-]{43}"));
        RefreshToken parsed = RefreshToken.parse(token.value()).orElseThrow();
        assertEquals(token.value(), parsed.value());
        assertEquals(token.sid(), parsed.sid());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.value().substring(44).getBytes(StandardCharsets.UTF_8))), token.secretHash());
        assertEquals(64, token.secretHash().length());
        assertFalse(token.toString().contains(token.sid()));
        assertFalse(token.toString().contains(token.value().substring(44)));
        assertNotEquals(token.value(), RefreshToken.generate().value());
    }

    @Test
    void rotationKeepsSidAndReplacesSecretAndHash() {
        RefreshToken token = RefreshToken.generate();
        RefreshToken next = token.rotateSecret();
        assertEquals(token.sid(), next.sid());
        assertNotEquals(token.value(), next.value());
        assertNotEquals(token.secretHash(), next.secretHash());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"abc", "a.b.c", " ", "..", "invalid.secret"})
    void malformedTokenIsRejected(String value) {
        assertTrue(RefreshToken.parse(value).isEmpty());
    }

    @Test
    void rejectsPaddedNonCanonicalAndOversizedValues() {
        RefreshToken token = RefreshToken.generate();
        assertTrue(RefreshToken.parse(token.value() + "=").isEmpty());
        assertTrue(RefreshToken.parse("a".repeat(43) + "." + "b".repeat(43)).isEmpty());
        assertTrue(RefreshToken.parse(token.sid() + "." + "!".repeat(43)).isEmpty());
    }
}
