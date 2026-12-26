package org.telegram.messenger.shadservice.auth;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;
import org.telegram.messenger.shadservice.crypto.WireCrypto;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.messenger.shadservice.transport.ShadTransport;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;

import javax.crypto.Cipher;

/** Offline authentication input and sendCode response tests. */
public class AuthRepositoryTest {

    private static final class FakeTransport extends ShadTransport {
        private final JSONObject response;
        private JSONObject input;
        private String tmpSession;

        FakeTransport(JSONObject response) {
            this.response = response;
        }

        @Override
        public JSONObject handshakeRequest(String method, JSONObject input, String tmpSession) {
            this.input = input;
            this.tmpSession = tmpSession;
            return response;
        }

        @Override
        public JSONObject request(String method, JSONObject input, ShadSession session) {
            if (!"registerDevice".equals(method)) {
                throw new AssertionError("unexpected authenticated request: " + method);
            }
            try {
                return new JSONObject().put("status", "OK").put("status_det", "OK");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }
    }

    @Test
    public void phoneNormalizationSupportsKnownDigitScriptsButRejectsLetters() throws Exception {
        assertEquals("989123456789", AuthRepository.normalizePhone("0912 345 6789"));
        assertEquals("989123456789", AuthRepository.normalizePhone("٠912٣٤٥٦٧٨٩"));
        assertEquals("989123456789", AuthRepository.normalizePhone("+９８９１２３４５６７８９"));
        try {
            AuthRepository.normalizePhone("0912abc34567");
            fail("letters discarded from phone");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.INVALID_INPUT, expected.kind);
        }
    }

    @Test
    public void sendCodeDoesNotSendPublicKeyAndParsesHash() throws Exception {
        FakeTransport fake = new FakeTransport(new JSONObject(
                "{\"data\":{\"phone_code_hash\":\"hash\",\"code_digits_count\":6}}"));
        AuthRepository.CodeResult result = new AuthRepository(fake).requestCode("09123456789", null);
        assertFalse(result.needsPasskey);
        assertEquals("hash", result.attempt.phoneCodeHash);
        assertEquals(6, result.attempt.codeDigitsCount);
        assertFalse(fake.input.has("public_key"));
        assertEquals(32, fake.tmpSession.length());
    }

    @Test
    public void passkeyChallengeIsReturnedAsRetryableState() throws Exception {
        FakeTransport fake = new FakeTransport(new JSONObject(
                "{\"status\":\"SendPassKey\",\"status_det\":\"SendPassKey\"}"));
        AuthRepository.CodeResult result = new AuthRepository(fake).requestCode("09123456789", null);
        assertTrue(result.needsPasskey);
    }

    @Test
    public void otpCannotContainDiscardedLetters() throws Exception {
        try {
            new AuthRepository(new FakeTransport(new JSONObject())).signIn(
                    new AuthRepository.LoginAttempt(), "12ab34");
            fail("OTP letters accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.INVALID_INPUT, expected.kind);
        }
    }

    @Test
    public void sendCodeFindsNestedHashAndCodeLength() throws Exception {
        FakeTransport fake = new FakeTransport(new JSONObject(
                "{\"data\":{\"result\":{\"phone_code_hash\":\"nested-hash\","
                        + "\"code_digits_count\":6}}}"));
        AuthRepository.CodeResult result = new AuthRepository(fake).requestCode("09123456789", null);
        assertEquals("nested-hash", result.attempt.phoneCodeHash);
        assertEquals(6, result.attempt.codeDigitsCount);
    }

    @Test
    public void conflictingNestedHashIsRejected() throws Exception {
        FakeTransport fake = new FakeTransport(new JSONObject(
                "{\"phone_code_hash\":\"outer\",\"data\":{\"phone_code_hash\":\"inner\"}}"));
        try {
            new AuthRepository(fake).requestCode("09123456789", null);
            fail("conflicting phone code hashes accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void signInTriesNestedAuthCandidates() throws Exception {
        KeyPair keyPair = WireCrypto.generateRsaKeyPair2048();
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, keyPair.getPublic());
        String validAuth = WireCrypto.base64Encode(cipher.doFinal(
                "abcdefghijklmnopqrstuvwxyzabcdef".getBytes(StandardCharsets.US_ASCII)));
        JSONObject response = new JSONObject()
                .put("status", "OK")
                .put("auth", "not-a-valid-token")
                .put("data", new JSONObject().put("result", new JSONObject()
                        .put("auth", validAuth)
                        .put("user", new JSONObject().put("user_guid", "u123"))));
        FakeTransport fake = new FakeTransport(response);

        AuthRepository.LoginAttempt attempt = new AuthRepository.LoginAttempt();
        attempt.tmpSession = "abcdefghijklmnopqrstuvwxyzabcdef";
        attempt.phoneNormalized = "989123456789";
        attempt.phoneCodeHash = "hash";
        attempt.codeDigitsCount = 6;
        attempt.keyPair = keyPair;
        attempt.publicKey = WireCrypto.publicKeyForWire(keyPair.getPublic());
        attempt.deviceHash = "web-test";

        ShadSession session = new AuthRepository(fake).signIn(attempt, "123456");
        assertEquals("u123", session.serverUserGuid);
        assertTrue(session.deviceRegistered);
        assertEquals("abcdefghijklmnopqrstuvwxyzabcdef", session.getAuthString());
    }
}
