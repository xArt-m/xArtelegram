package org.telegram.messenger.shadservice.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;
import org.telegram.messenger.shadservice.crypto.WireCrypto;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.session.ShadSession;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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

    /** A socket-free transport double; no Android or network runtime is needed. */
    private static final class ScriptedTransport extends ShadTransport {
        private final List<String> hosts;
        private final Set<String> failingHosts;
        private final List<String> calls = new ArrayList<>();

        ScriptedTransport(List<String> hosts, String... failingHosts) {
            this.hosts = hosts;
            this.failingHosts = new HashSet<>(Arrays.asList(failingHosts));
        }

        @Override
        public List<String> candidateHosts() {
            return hosts;
        }

        @Override
        public JSONObject postJson(String host, JSONObject outer) throws ShadException {
            calls.add(host);
            if (failingHosts.contains(host)) {
                throw ShadException.network("simulated socket failure", null);
            }
            try {
                return new JSONObject().put("status", "OK").put("status_det", "OK");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }
    }

    private static final class DiscoveryTransport extends ShadTransport {
        private int discoveryCalls;

        @Override
        public JSONObject getBaseInfo() {
            return new JSONObject();
        }

        @Override
        public JSONObject postJson(String host, JSONObject outer) throws ShadException {
            if ("shgetdcmess.iranlms.ir".equals(host)) {
                discoveryCalls++;
                throw ShadException.network("simulated discovery failure", null);
            }
            throw new AssertionError("unexpected destination: " + host);
        }
    }

    private static ShadSession session() throws Exception {
        KeyPair keyPair = WireCrypto.generateRsaKeyPair2048();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + WireCrypto.base64Encode(keyPair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        return new ShadSession("user-guid", "989123456789", "test-agent", pem,
                AUTH.getBytes(StandardCharsets.ISO_8859_1), "device-hash", true);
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
            assertEquals(ShadException.FailureKind.INVALID_INPUT, expected.kind);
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
        assertTrue(ShadTransport.hostsForRequest(discovered, "not-discovered.invalid", false).isEmpty());
        assertTrue(ShadTransport.hostsForRequest(discovered, "shadmessenger103.iranlms.ir", false).isEmpty());
        assertEquals(Arrays.asList("shadmessenger101.iranlms.ir"),
                ShadTransport.hostsForRequest(discovered, null, false));
    }

    @Test
    public void discoverySupportsRootUrlsAndNumericDcCodes() throws Exception {
        JSONObject rootUrls = new JSONObject("{\"status\":\"OK\",\"status_det\":\"OK\","
                + "\"default_api_urls\":[\"https://shadmessenger125.iranlms.ir\"]}");
        assertEquals(Arrays.asList("shadmessenger125.iranlms.ir"),
                ShadTransport.parseDiscovery(rootUrls));

        JSONObject numericCodes = new JSONObject("{\"status\":\"OK\",\"data\":{"
                + "\"API\":{\"1\":\"https://shadmessenger101.iranlms.ir\","
                + "\"2\":\"https://shadmessenger102.iranlms.ir\"},"
                + "\"default_api\":2,\"default_apis\":[1]}}");
        assertEquals(Arrays.asList(
                "shadmessenger102.iranlms.ir",
                "shadmessenger101.iranlms.ir"), ShadTransport.parseDiscovery(numericCodes));

        JSONObject unresolvedCode = new JSONObject("{\"status\":\"OK\",\"data\":{"
                + "\"API\":{\"1\":\"https://shadmessenger101.iranlms.ir\"},"
                + "\"default_api\":2}}");
        try {
            ShadTransport.parseDiscovery(unresolvedCode);
            fail("unresolved default DC code was accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void discoveryRetriesOnlyBoundedNetworkAttempts() throws Exception {
        DiscoveryTransport transport = new DiscoveryTransport();
        try {
            transport.candidateHosts();
            fail("discovery without hosts was accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.NETWORK, expected.kind);
        }
        assertEquals(2, transport.discoveryCalls);
    }

    @Test
    public void readRpcMayFailOverButMutatingRpcDoesNotReplay() throws Exception {
        List<String> hosts = Arrays.asList(
                "shadmessenger101.iranlms.ir", "shadmessenger102.iranlms.ir");
        ScriptedTransport read = new ScriptedTransport(hosts, hosts.get(0));
        read.request("getChats", new JSONObject(), session());
        assertEquals(Arrays.asList(hosts.get(0), hosts.get(1)), read.calls);

        ScriptedTransport mutation = new ScriptedTransport(hosts, hosts.get(0));
        try {
            mutation.request("sendMessage", new JSONObject(), session());
            fail("mutating RPC was replayed on another host");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.NETWORK, expected.kind);
        }
        assertEquals(Arrays.asList(hosts.get(0)), mutation.calls);
    }

    @Test
    public void authHandshakeDoesNotFailOverAfterNetworkError() throws Exception {
        List<String> hosts = Arrays.asList(
                "shadmessenger101.iranlms.ir", "shadmessenger102.iranlms.ir");
        ScriptedTransport auth = new ScriptedTransport(hosts, hosts.get(0));
        try {
            auth.handshakeRequest("signIn", new JSONObject(), AUTH);
            fail("auth handshake was replayed on another host");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.NETWORK, expected.kind);
        }
        assertEquals(Arrays.asList(hosts.get(0)), auth.calls);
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
