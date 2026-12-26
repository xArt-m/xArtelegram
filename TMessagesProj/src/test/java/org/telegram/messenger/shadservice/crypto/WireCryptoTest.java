package org.telegram.messenger.shadservice.crypto;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.util.Arrays;

import javax.crypto.Cipher;

/** Offline tests for pure v6 algorithms; no network or Android Keystore. */
public class WireCryptoTest {

    private static final String AUTH = "abcdefghijklmnopqrstuvwxyzabcdef";

    @Test
    public void passphraseUsesReferenceChunkOrderAndLetterRotation() {
        assertEquals(32, AUTH.length());
        assertEquals("zabcdefgjklmnopqhijklmnorstuvwxy",
                WireCrypto.derivePassphrase(AUTH.getBytes(StandardCharsets.ISO_8859_1)));
        String withDigits = "0123456789abcdef0123456789abcdef";
        assertEquals("567890125678901234jklmno34jklmno",
                WireCrypto.derivePassphrase(withDigits.getBytes(StandardCharsets.ISO_8859_1)));
    }

    @Test
    public void wireAuthTransformMatchesReference() {
        assertEquals("gfedcbazyxwvutsrqponmlkjihgfedcb", WireCrypto.transformV6(AUTH));
    }

    @Test
    public void temporarySessionIsThirtyTwoLowercaseLetters() {
        String value = WireCrypto.generateTmpSession();
        assertEquals(32, value.length());
        for (int i = 0; i < value.length(); i++) {
            assertTrue(value.charAt(i) >= 'a' && value.charAt(i) <= 'z');
        }
    }

    @Test
    public void authShapeRejectsWrongLengthWhitespaceAndUppercase() {
        assertTrue(WireCrypto.isPlausibleAuth(AUTH.getBytes(StandardCharsets.ISO_8859_1)));
        assertFalse(WireCrypto.isPlausibleAuth(new byte[31]));
        String withSpace = AUTH.substring(0, 10) + " " + AUTH.substring(11);
        assertFalse(WireCrypto.isPlausibleAuth(withSpace.getBytes(StandardCharsets.ISO_8859_1)));
        assertFalse(WireCrypto.isPlausibleAuth((AUTH + "A").getBytes(StandardCharsets.ISO_8859_1)));
        String upper = "A" + AUTH.substring(1);
        assertFalse(WireCrypto.isPlausibleAuth(upper.getBytes(StandardCharsets.ISO_8859_1)));
    }

    @Test
    public void strictBase64AcceptsCanonicalStandardAndUrlForms() {
        assertArrayEquals("Man".getBytes(StandardCharsets.US_ASCII),
                WireCrypto.decodeBase64Strict("TWFu"));
        assertArrayEquals("Ma".getBytes(StandardCharsets.US_ASCII),
                WireCrypto.decodeBase64Strict("TWE="));
        assertArrayEquals("Ma".getBytes(StandardCharsets.US_ASCII),
                WireCrypto.decodeBase64Strict("TWE"));
        byte[] bytes = new byte[256];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        String encoded = WireCrypto.base64Encode(bytes);
        assertArrayEquals(bytes, WireCrypto.decodeBase64Strict(encoded));
        String url = encoded.replace('+', '-').replace('/', '_').replace("=", "");
        assertArrayEquals(bytes, WireCrypto.decodeBase64Strict(url));
    }

    @Test
    public void strictBase64RejectsMalformedInputInsteadOfFiltering() {
        String[] invalid = {"A", "A===", "AA=A", "AA==AA", "AA\n", "AB", "AA+_", "===="};
        for (String value : invalid) {
            assertNull("accepted malformed base64: " + value, WireCrypto.decodeBase64Strict(value));
        }
        assertNull(WireCrypto.decodeBase64Strict(""));
    }

    @Test
    public void aesAndOaepRoundTrip() throws Exception {
        String passphrase = WireCrypto.derivePassphrase(AUTH.getBytes(StandardCharsets.ISO_8859_1));
        byte[] encrypted = WireCrypto.aesEncrypt("payload".getBytes(StandardCharsets.UTF_8), passphrase);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                WireCrypto.aesDecrypt(encrypted, passphrase));

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, pair.getPublic());
        String wire = WireCrypto.base64Encode(cipher.doFinal(AUTH.getBytes(StandardCharsets.ISO_8859_1)));
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + WireCrypto.base64Encode(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        PrivateKey parsed = WireCrypto.parsePrivateKey(pem);
        assertNotNull(parsed);
        assertArrayEquals(AUTH.getBytes(StandardCharsets.ISO_8859_1),
                WireCrypto.decryptAuth(wire, parsed));
        assertNull(WireCrypto.decryptAuth(AUTH, parsed));
    }
}
