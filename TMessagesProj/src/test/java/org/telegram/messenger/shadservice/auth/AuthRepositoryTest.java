package org.telegram.messenger.shadservice.auth;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.messenger.shadservice.transport.ShadTransport;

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
            throw new AssertionError("unexpected authenticated request");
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
}
