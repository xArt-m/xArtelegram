package org.telegram.messenger.shadservice.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;
import org.telegram.messenger.shadservice.crypto.WireCrypto;
import org.telegram.messenger.shadservice.errors.ShadException;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** Response-envelope tests use no sockets and no Android runtime. */
public class ShadTransportTest {

    private static final String AUTH = "abcdefghijklmnopqrstuvwxyzabcdef";

    private static String passphrase() {
        return WireCrypto.derivePassphrase(AUTH.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static JSONObject encrypted(JSONObject inner) throws Exception {
        String dataEnc = WireCrypto.base64Encode(WireCrypto.aesEncrypt(
                inner.toString().getBytes(StandardCharsets.UTF_8), passphrase()));
        return new JSONObject().put("data_enc", dataEnc);
    }

    @Test
    public void encryptedPayloadMayOmitInnerStatusWhenOuterStatusIsOk() throws Exception {
        JSONObject outer = encrypted(new JSONObject("{\"data\":{\"chats\":[]}}"));
        outer.put("status", "OK");
        JSONObject result = ShadTransport.unwrap(outer, passphrase(), "getChats");
        assertEquals(0, result.getJSONObject("data").getJSONArray("chats").length());
    }

    @Test
    public void encryptedPayloadWithoutAnyStatusIsNotSuccess() throws Exception {
        JSONObject outer = encrypted(new JSONObject("{\"data\":{\"chats\":[]}}"));
        try {
            ShadTransport.unwrap(outer, passphrase(), "getChats");
            fail("status-less encrypted object accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void plainBareObjectIsNotSuccess() throws Exception {
        try {
            ShadTransport.unwrap(new JSONObject("{\"data\":{}}"), passphrase(), "getChats");
            fail("bare object accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void explicitPlainOkIsAccepted() throws Exception {
        JSONObject result = ShadTransport.unwrap(
                new JSONObject("{\"status\":\"OK\",\"status_det\":\"OK\"}"), passphrase(), "registerDevice");
        assertEquals("OK", result.getString("status"));
    }

    @Test
    public void encryptedInnerAuthErrorIsRejected() throws Exception {
        JSONObject outer = encrypted(new JSONObject(
                "{\"status\":\"ERROR\",\"status_det\":\"INVALID_AUTH\"}"));
        try {
            ShadTransport.unwrap(outer, passphrase(), "getChats");
            fail("auth error accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.INVALID_AUTH, expected.kind);
        }
    }

    @Test
    public void passkeyChallengeIsOnlyAllowedForSendCode() throws Exception {
        JSONObject challenge = new JSONObject("{\"status\":\"SendPassKey\",\"status_det\":\"SendPassKey\"}");
        ShadTransport.unwrap(challenge, passphrase(), "sendCode");
        try {
            ShadTransport.unwrap(challenge, passphrase(), "signIn");
            fail("passkey challenge accepted for signIn");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PASSKEY_REQUIRED, expected.kind);
        }
    }

    @Test
    public void encryptedResponseRetainsOuterPayloadFields() throws Exception {
        JSONObject outer = encrypted(new JSONObject("{\"data\":{\"value\":7}}"));
        outer.put("status", "OK");
        outer.put("outer_field", "retained");
        JSONObject result = ShadTransport.unwrap(outer, passphrase(), "getChats");
        assertEquals("retained", result.getString("outer_field"));
        assertEquals(7, result.getJSONObject("data").getInt("value"));
    }

    @Test
    public void malformedCiphertextAndStatusAreRejected() throws Exception {
        try {
            ShadTransport.unwrap(new JSONObject("{\"data_enc\":\"not base64!\"}"), passphrase(), "getChats");
            fail("malformed data_enc accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
        try {
            ShadTransport.unwrap(new JSONObject("{\"status\":{\"bad\":true}}"), passphrase(), "getChats");
            fail("object status accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void hostAllowlistRejectsRedirectAndNonHttpsDestinations() {
        assertEquals("shadmessenger125.iranlms.ir",
                ShadTransport.normalizeHost("https://shadmessenger125.iranlms.ir/"));
        assertNull(ShadTransport.normalizeHost("https://example.com/"));
        assertNull(ShadTransport.normalizeHost("http://shadmessenger125.iranlms.ir/"));
        assertNull(ShadTransport.normalizeHost("https://iranlms.ir.example.com/"));
        assertNull(ShadTransport.normalizeHost("https://shadmessenger125.iranlms.ir/api"));
        assertNull(ShadTransport.normalizeHost("https://user@shadmessenger125.iranlms.ir/"));
    }

    @Test
    public void discoveryResolvesDcCodesWithoutTreatingSocketOrStorageAsApi() throws Exception {
        JSONObject root = new JSONObject("{\"status\":\"OK\",\"status_det\":\"OK\",\"data\":{"
                + "\"API\":{\"1\":\"https://shadmessenger101.iranlms.ir/\","
                + "\"2\":\"https://shadmessenger102.iranlms.ir/\"},"
                + "\"default_api\":\"2\",\"default_apis\":[\"1\",\"2\"],"
                + "\"socket\":{\"1\":\"wss://shsocket1.iranlms.ir:80\"},"
                + "\"storages\":{\"1\":\"https://shstorage501.iranlms.ir/GetFile.ashx\"}}}");
        List<String> hosts = ShadTransport.parseDiscovery(root);
        assertEquals(Arrays.asList(
                "shadmessenger102.iranlms.ir",
                "shadmessenger101.iranlms.ir"), hosts);
        assertTrue(!hosts.contains("shsocket1.iranlms.ir:80"));
        assertTrue(!hosts.contains("shstorage501.iranlms.ir"));
    }

    @Test
    public void discoveryAcceptsDirectUrlsAndRejectsMissingOrUnsuccessfulData() throws Exception {
        JSONObject direct = new JSONObject("{\"status\":\"OK\",\"data\":{"
                + "\"default_api_urls\":[\"https://shadmessenger125.iranlms.ir\"]}}");
        assertEquals(Arrays.asList("shadmessenger125.iranlms.ir"),
                ShadTransport.parseDiscovery(direct));
        try {
            ShadTransport.parseDiscovery(new JSONObject(
                    "{\"status\":\"ERROR\",\"status_det\":\"INVALID_INPUT\",\"data\":{}}"));
            fail("unsuccessful discovery response accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.SERVER, expected.kind);
        }
        try {
            ShadTransport.parseDiscovery(new JSONObject(
                    "{\"status\":\"OK\",\"data\":{\"API\":{}}}"));
            fail("empty discovery host list accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void requestHostOrderingIsStickyAndMutatingCallsDoNotFailover() {
        List<String> discovered = Arrays.asList(
                "shadmessenger101.iranlms.ir", "shadmessenger102.iranlms.ir");
        assertEquals(Arrays.asList("shadmessenger102.iranlms.ir"),
                ShadTransport.hostsForRequest(discovered, "shadmessenger102.iranlms.ir", false));
        assertEquals(Arrays.asList("shadmessenger102.iranlms.ir", "shadmessenger101.iranlms.ir"),
                ShadTransport.hostsForRequest(discovered, "shadmessenger102.iranlms.ir", true));
        assertEquals(Arrays.asList("shadmessenger101.iranlms.ir"),
                ShadTransport.hostsForRequest(discovered, "not-discovered.invalid", false));
    }

    @Test
    public void dataEnvelopeStatusIsValidated() throws Exception {
        JSONObject challenge = new JSONObject(
                "{\"data\":{\"status\":\"SendPassKey\",\"status_det\":\"SendPassKey\"}}");
        ShadTransport.unwrap(challenge, passphrase(), "sendCode");
        try {
            ShadTransport.unwrap(challenge, passphrase(), "signIn");
            fail("nested passkey challenge accepted for signIn");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PASSKEY_REQUIRED, expected.kind);
        }

        JSONObject error = new JSONObject(
                "{\"status\":\"OK\",\"data\":{\"status\":\"ERROR\","
                        + "\"status_det\":\"INVALID_AUTH\"}}");
        try {
            ShadTransport.unwrap(error, passphrase(), "getChats");
            fail("inner auth error hidden by outer OK");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.INVALID_AUTH, expected.kind);
        }

        JSONObject encryptedError = encrypted(new JSONObject(
                "{\"data\":{\"status\":\"ERROR\",\"status_det\":\"INVALID_AUTH\"}}"));
        encryptedError.put("status", "OK");
        try {
            ShadTransport.unwrap(encryptedError, passphrase(), "getChats");
            fail("decrypted data auth error hidden by outer OK");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.INVALID_AUTH, expected.kind);
        }
    }
}
