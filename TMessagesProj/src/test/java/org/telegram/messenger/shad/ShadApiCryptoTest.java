package org.telegram.messenger.shad;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ShadApiCryptoTest {
    @Test
    public void obfuscationIsReversibleForTheShadWireAlphabet() {
        String[] samples = {"abcXYZ019+/=", "SGVsbG8gV29ybGQ=", "a1b2c3", ""};
        for (String sample : samples) {
            assertEquals(sample, ShadApiCrypto.obfuscate(ShadApiCrypto.obfuscate(sample)));
        }
    }

    @Test
    public void passphraseMatchesTheUnverifiedResearchSnapshot() {
        assertEquals("jjjjjjjjjjjjjjjjjjjjjjjjjjjjjjjj", ascii(ShadApiCrypto.passphrase("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")));
        assertEquals("567890125678901234jklmno34jklmno", ascii(ShadApiCrypto.passphrase("0123456789abcdef0123456789abcdef")));
    }

    @Test
    public void temporarySessionUsesThirtyTwoLowercaseCharacters() {
        String value = ShadApiCrypto.newTemporarySession();
        assertEquals(32, value.length());
        for (int i = 0; i < value.length(); i++) {
            assertTrue(value.charAt(i) >= 'a' && value.charAt(i) <= 'z');
        }
    }

    private static String ascii(byte[] bytes) {
        return new String(bytes, java.nio.charset.StandardCharsets.US_ASCII);
    }
}
