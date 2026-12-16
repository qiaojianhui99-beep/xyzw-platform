package com.xyzw.helper.security;

import com.xyzw.helper.config.XyzwTokenCryptoProperties;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TokenCipherTest {

    private static final String TEST_KEY = Base64.getEncoder().encodeToString(
            "test-only-token-master-key-01234".getBytes(StandardCharsets.UTF_8));

    private final TokenCipher cipher = new TokenCipher(new XyzwTokenCryptoProperties(TEST_KEY));
    private final UUID userId = UUID.randomUUID();
    private final UUID tokenId = UUID.randomUUID();
    private final byte[] plaintext = "game-credential-plaintext".getBytes(StandardCharsets.UTF_8);

    @Test
    void encryptsWithVersionedEnvelopeAndRoundTrips() {
        byte[] envelope = cipher.encrypt(userId, tokenId, "credential", plaintext);

        assertEquals(TokenCipher.FORMAT_VERSION, envelope[0]);
        assertEquals(1 + 12 + plaintext.length + 16, envelope.length);
        assertArrayEquals(plaintext, cipher.decrypt(userId, tokenId, "credential", envelope));
        assertFalse(new String(envelope, StandardCharsets.ISO_8859_1).contains("game-credential-plaintext"));
    }

    @Test
    void changingAnyAadComponentFailsDecryption() {
        byte[] envelope = cipher.encrypt(userId, tokenId, "credential", plaintext);

        assertThrows(TokenCipher.TokenDecryptionException.class,
                () -> cipher.decrypt(UUID.randomUUID(), tokenId, "credential", envelope));
        assertThrows(TokenCipher.TokenDecryptionException.class,
                () -> cipher.decrypt(userId, UUID.randomUUID(), "credential", envelope));
        assertThrows(TokenCipher.TokenDecryptionException.class,
                () -> cipher.decrypt(userId, tokenId, "otherField", envelope));
    }

    @Test
    void tamperedTagCiphertextOrVersionFailsDecryption() {
        byte[] original = cipher.encrypt(userId, tokenId, "credential", plaintext);

        byte[] tamperedTag = Arrays.copyOf(original, original.length);
        tamperedTag[tamperedTag.length - 1] ^= 0x01;
        assertThrows(TokenCipher.TokenDecryptionException.class,
                () -> cipher.decrypt(userId, tokenId, "credential", tamperedTag));

        byte[] tamperedCiphertext = Arrays.copyOf(original, original.length);
        tamperedCiphertext[1 + 12] ^= 0x01;
        assertThrows(TokenCipher.TokenDecryptionException.class,
                () -> cipher.decrypt(userId, tokenId, "credential", tamperedCiphertext));

        byte[] unsupportedVersion = Arrays.copyOf(original, original.length);
        unsupportedVersion[0] = 0x02;
        assertThrows(TokenCipher.TokenDecryptionException.class,
                () -> cipher.decrypt(userId, tokenId, "credential", unsupportedVersion));
    }

    @Test
    void nonceIsUniqueAcrossEncryptionsOfSamePlaintext() {
        byte[] first = cipher.encrypt(userId, tokenId, "credential", plaintext);
        byte[] second = cipher.encrypt(userId, tokenId, "credential", plaintext);

        assertFalse(Arrays.equals(first, second));
        assertFalse(Arrays.equals(Arrays.copyOfRange(first, 1, 13), Arrays.copyOfRange(second, 1, 13)),
                "两次加密的 12 字节 nonce 必须不同");
        assertArrayEquals(plaintext, cipher.decrypt(userId, tokenId, "credential", second));
    }

    @Test
    void rejectsMalformedEnvelope() {
        assertThrows(TokenCipher.TokenDecryptionException.class,
                () -> cipher.decrypt(userId, tokenId, "credential", new byte[0]));
        assertThrows(TokenCipher.TokenDecryptionException.class,
                () -> cipher.decrypt(userId, tokenId, "credential", new byte[1 + 12 + 15]));
    }

    @Test
    void rejectsShortOrInvalidMasterKeyAtStartup() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThrows(IllegalStateException.class, () -> new TokenCipher(new XyzwTokenCryptoProperties(shortKey)));
        assertThrows(IllegalStateException.class, () -> new TokenCipher(new XyzwTokenCryptoProperties("not-base64!!")));
    }

    @Test
    void rejectsMissingArguments() {
        assertThrows(IllegalArgumentException.class,
                () -> cipher.encrypt(null, tokenId, "credential", plaintext));
        assertThrows(IllegalArgumentException.class,
                () -> cipher.encrypt(userId, tokenId, " ", plaintext));
        assertThrows(IllegalArgumentException.class,
                () -> cipher.decrypt(userId, tokenId, "credential", null));
    }
}
