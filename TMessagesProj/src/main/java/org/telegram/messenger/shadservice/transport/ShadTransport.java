package org.telegram.messenger.shadservice.transport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.shadservice.config.ShadServiceConfig;
import org.telegram.messenger.shadservice.crypto.WireCrypto;
import org.telegram.messenger.shadservice.diag.ShadDiagnostics;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.session.ShadSession;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Stateless Shad v6 transport.
 *
 * <p>Design rules (condition 6): no session state is kept here — every call
 * receives the caller's {@link ShadSession} explicitly, so accounts can never
 * leak into each other through this class. All connections use
 * {@link Proxy#NO_PROXY}: Shad traffic never consults device/system proxy or
 * VPN configuration (Telegram proxy paths are tgnet-only and untouched).</p>
 *
 * <p>Security: outer AND inner status fields are validated on every response;
 * crypto is never skipped or weakened. Diagnostics log method/host/HTTP-code
 * only — never bodies, never secrets.</p>
 */
public final class ShadTransport {

    private static final int MAX_BODY_BYTES = 16 * 1024 * 1024;

    @NonNull
    private static JSONObject clientMeta() {
        JSONObject client = new JSONObject();
        try {
            client.put("app_name", ShadServiceConfig.CLIENT_APP_NAME);
            client.put("app_version", ShadServiceConfig.CLIENT_APP_VERSION);
            client.put("platform", ShadServiceConfig.CLIENT_PLATFORM);
            client.put("package", ShadServiceConfig.CLIENT_PACKAGE);
            client.put("lang_code", ShadServiceConfig.CLIENT_LANG_CODE);
        } catch (Exception ignored) {
        }
        return client;
    }

    // ------------------------------------------------------------- discovery

    /**
     * Trigger discovery only when the cached host list is missing or stale.
     * Safe (and cheap) to call before every request: no network happens while
     * the cached list is fresh, so the client stops re-discovering constantly.
     */
    public void ensureDiscovery() {
        HostRegistry registry = HostRegistry.get();
        if (registry.needsDiscovery(ShadServiceConfig.DISCOVERY_CACHE_MS)) {
            discoverHosts();
        }
    }

    /**
     * Ordered candidates: pinned/last-good host first, then real discovery
     * results, then the static last-resort list. Hosts in cooldown go last.
     */
    @NonNull
    public synchronized List<String> candidateHosts() {
        ensureDiscovery();
        return HostRegistry.get().orderedHosts(null, ShadServiceConfig.FALLBACK_HOSTS);
    }

    /**
     * Real getDCs discovery: POST + plain envelope (api_version "4"). Parses the
     * documented keys (default_api_urls / default_sockets / storages) and stores
     * the result in {@link HostRegistry}, which is the single source of truth for
     * every request in both stacks (login + runtime).
     */
    @NonNull
    private List<String> discoverHosts() {
        List<String> out = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            JSONObject request = new JSONObject();
            request.put("api_version", ShadServiceConfig.DISCOVERY_API_VERSION);
            request.put("method", ShadServiceConfig.DISCOVERY_METHOD);
            request.put("data", new JSONObject());
            request.put("client", clientMeta());
            byte[] body = request.toString().getBytes(StandardCharsets.UTF_8);

            conn = (HttpURLConnection) new URL(ShadServiceConfig.DC_DISCOVERY_URL)
                    .openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(ShadServiceConfig.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(ShadServiceConfig.READ_TIMEOUT_MS);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            OutputStream os = conn.getOutputStream();
            try {
                os.write(body);
                os.flush();
            } finally {
                os.close();
            }
            int code = conn.getResponseCode();
            ShadDiagnostics.log("dc-discovery", "http=" + code);
            if (code != 200) {
                return out;
            }
            String text = readBody(conn.getInputStream());
            JSONObject root = new JSONObject(text);
            JSONObject data = root.optJSONObject("data");
            JSONObject src = data != null ? data : root;

            addHosts(out, src.optJSONArray("default_api_urls"));
            addHosts(out, src.optJSONArray("default_apis"));
            addHosts(out, src.optJSONArray("APIs"));
            addHost(out, src.opt("default_api"));
            addHost(out, src.opt("api"));
            addHost(out, src.opt("API"));

            // Sockets and storages are captured for later phases (live updates,
            // media transfer). They never influence API host selection.
            List<String> sockets = new ArrayList<>();
            addRaw(sockets, src.optJSONArray("default_sockets"));
            addRaw(sockets, src.optJSONArray("default_websockets"));
            Map<String, String> storages = new HashMap<>();
            JSONObject storageObj = src.optJSONObject("storages");
            if (storageObj != null) {
                java.util.Iterator<String> keys = storageObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    String v = storageObj.optString(k, "");
                    if (v != null && !v.isEmpty()) {
                        storages.put(k, v);
                    }
                }
            }

            HostRegistry.get().setDiscovery(out, sockets, storages);
            ShadDiagnostics.log("dc-discovery", "hosts=" + out.size()
                    + " sockets=" + sockets.size() + " storages=" + storages.size());
        } catch (Exception e) {
            ShadDiagnostics.logError("dc-discovery", e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return out;
    }

    private static void addRaw(List<String> out, JSONArray arr) {
        if (arr == null) {
            return;
        }
        for (int i = 0; i < arr.length(); i++) {
            String v = arr.optString(i, "");
            if (v != null && !v.isEmpty() && !out.contains(v)) {
                out.add(v);
            }
        }
    }

    private static void addHost(List<String> out, Object v) {
        if (v instanceof String) {
            String h = hostOf((String) v);
            if (h != null && !out.contains(h)) {
                out.add(h);
            }
        } else if (v instanceof JSONArray) {
            addHosts(out, (JSONArray) v);
        } else if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            addHost(out, o.opt("host"));
            addHost(out, o.opt("url"));
            addHost(out, o.opt("address"));
        }
    }

    private static void addHosts(List<String> out, JSONArray arr) {
        if (arr == null) {
            return;
        }
        for (int i = 0; i < arr.length(); i++) {
            addHost(out, arr.opt(i));
        }
    }

    /** Extract a bare hostname from a URL or host-ish string. */
    @Nullable
    private static String hostOf(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        int scheme = t.indexOf("://");
        if (scheme >= 0) {
            t = t.substring(scheme + 3);
        }
        int slash = t.indexOf('/');
        if (slash >= 0) {
            t = t.substring(0, slash);
        }
        int colon = t.indexOf(':');
        if (colon >= 0) {
            t = t.substring(0, colon);
        }
        return t.isEmpty() ? null : t;
    }

    // ------------------------------------------------------- authenticated RPC

    /**
     * Send one authenticated v6 request and return the decrypted inner
     * payload. Host rotation happens only on network-level failures; a
     * server/protocol answer is authoritative and never retried blindly.
     */
    @NonNull
    public JSONObject request(@NonNull String method, @NonNull JSONObject input,
                              @NonNull ShadSession session) throws ShadException {
        PrivateKey key = session.getPrivateKey();
        if (key == null) {
            throw new ShadException(ShadException.FailureKind.PROTOCOL,
                    "session private key unavailable");
        }
        String passphrase;
        try {
            passphrase = WireCrypto.derivePassphrase(session.getAuthKey());
        } catch (Exception e) {
            throw new ShadException(ShadException.FailureKind.PROTOCOL,
                    "session auth material invalid");
        }
        ShadException lastNet = null;
        for (String host : candidateHosts()) {
            try {
                JSONObject inner = new JSONObject();
                inner.put("client", clientMeta());
                inner.put("method", method);
                inner.put("input", input);
                byte[] dataEnc = WireCrypto.aesEncrypt(
                        inner.toString().getBytes(StandardCharsets.UTF_8), passphrase);
                String dataEncB64 = WireCrypto.base64Encode(dataEnc);
                JSONObject outer = new JSONObject();
                outer.put("api_version", ShadServiceConfig.API_VERSION);
                outer.put("auth", WireCrypto.transformV6(
                        WireCrypto.authBytesToString(session.getAuthKey())));
                outer.put("data_enc", dataEncB64);
                // Signature is over the base64 STRING bytes (device-proven).
                outer.put("sign", WireCrypto.base64Encode(
                        WireCrypto.rsaSignSha256(
                                dataEncB64.getBytes(StandardCharsets.UTF_8), key)));
                JSONObject respOuter = postJson(host, outer);
                JSONObject respInner = unwrap(respOuter, passphrase, method);
                ShadDiagnostics.log("rpc", "method=" + method + " host=" + host + " result=ok");
                // Sticky host: the next request goes here first (rotation stops).
                HostRegistry.get().pin(host);
                return respInner;
            } catch (ShadException e) {
                if (e.kind == ShadException.FailureKind.NETWORK) {
                    lastNet = e;
                    HostRegistry.get().markFailed(host);
                    ShadDiagnostics.log("rpc", "method=" + method + " host=" + host + " result=network-fail");
                    continue;
                }
                throw e;
            } catch (Exception e) {
                // Checked exceptions from org.json / JCA (JSONException, crypto
                // provider failures) are LOCAL protocol faults: never rotate the
                // host and never retried blindly (see class doc above).
                throw ShadException.protocol("request build failed: " + e.getClass().getSimpleName());
            }
        }
        if (lastNet != null) {
            throw lastNet;
        }
        throw ShadException.network("no candidate hosts", null);
    }

    /**
     * Pre-authentication request (sendCode/signIn): temporary-session
     * envelope {@code {api_version, tmp_session, data_enc}} with NO signature,
     * encrypted with the passphrase derived from the 32-char tmp session.
     * Response is decrypted with the same passphrase. Host rotation on
     * network failures only, same as authenticated requests.
     */
    @NonNull
    public JSONObject handshakeRequest(@NonNull String method, @NonNull JSONObject input,
                                       @NonNull String tmpSession) throws ShadException {
        String passphrase;
        try {
            passphrase = WireCrypto.derivePassphrase(
                    tmpSession.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw ShadException.protocol("bad tmp session");
        }
        ShadException lastNet = null;
        for (String host : candidateHosts()) {
            try {
                JSONObject inner = new JSONObject();
                inner.put("client", clientMeta());
                inner.put("method", method);
                inner.put("input", input);
                byte[] dataEnc = WireCrypto.aesEncrypt(
                        inner.toString().getBytes(StandardCharsets.UTF_8), passphrase);
                JSONObject outer = new JSONObject();
                outer.put("api_version", ShadServiceConfig.API_VERSION);
                outer.put("tmp_session", tmpSession);
                outer.put("data_enc", WireCrypto.base64Encode(dataEnc));
                JSONObject respOuter = postJson(host, outer);
                JSONObject respInner = unwrap(respOuter, passphrase, method);
                ShadDiagnostics.log("handshake", "method=" + method + " host=" + host + " result=ok");
                HostRegistry.get().pin(host);
                return respInner;
            } catch (ShadException e) {
                if (e.kind == ShadException.FailureKind.NETWORK) {
                    lastNet = e;
                    HostRegistry.get().markFailed(host);
                    continue;
                }
                throw e;
            } catch (Exception e) {
                throw ShadException.protocol("handshake build failed: " + e.getClass().getSimpleName());
            }
        }
        if (lastNet != null) {
            throw lastNet;
        }
        throw ShadException.network("no candidate hosts", null);
    }

    /** Decrypt + validate an outer response envelope. */
    @NonNull
    private JSONObject unwrap(@NonNull JSONObject outer, @NonNull String passphrase,
                              @NonNull String method) throws ShadException {
        checkStatusFields(outer, method);
        String dataEnc = outer.optString("data_enc", "");
        if (dataEnc.isEmpty()) {
            // Some endpoints may answer with a plain inner payload; accept only
            // when it carries the OK status shape, otherwise protocol error.
            if (outer.has("status")) {
                return outer;
            }
            throw ShadException.protocol("missing data_enc for method=" + method);
        }
        byte[] enc = WireCrypto.decodeBase64Lenient(dataEnc);
        if (enc == null) {
            throw ShadException.protocol("bad data_enc encoding");
        }
        byte[] plain;
        try {
            plain = WireCrypto.aesDecrypt(enc, passphrase);
        } catch (Exception e) {
            throw ShadException.protocol("response decrypt failed");
        }
        JSONObject inner;
        try {
            inner = new JSONObject(new String(plain, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw ShadException.protocol("response payload not json");
        }
        checkStatusFields(inner, method);
        return inner;
    }

    /**
     * Validate status/status_det when present. Inner success contract:
     * status must be exactly "OK"; status_det, when present, must be "OK".
     */
    private void checkStatusFields(@NonNull JSONObject o, @NonNull String method) throws ShadException {
        if (!o.has("status") && !o.has("status_det")) {
            return;
        }
        String status = o.optString("status", "");
        String det = o.optString("status_det", "");
        if ("OK".equals(status) && (det.isEmpty() || "OK".equals(det))) {
            return;
        }
        String combined = (status + "/" + det).trim();
        ShadException.FailureKind kind;
        if (combined.contains("AUTH")) {
            kind = ShadException.FailureKind.INVALID_AUTH;
        } else if (combined.contains("INVALID_INPUT") || combined.contains("INVALID INPUT")) {
            kind = ShadException.FailureKind.INVALID_INPUT;
        } else {
            kind = ShadException.FailureKind.SERVER;
        }
        ShadDiagnostics.log("rpc-status", "method=" + method + " status=" + status + " det=" + det);
        throw new ShadException(kind, "server status=" + status + " det=" + det, -1,
                status.isEmpty() ? det : status);
    }

    // ------------------------------------------------------------------- HTTP

    /** POST one outer JSON object to a DC host (root path), return parsed reply. */
    @NonNull
    public JSONObject postJson(@NonNull String host, @NonNull JSONObject outer) throws ShadException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://" + host + "/");
            conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(ShadServiceConfig.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(ShadServiceConfig.READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] body = outer.toString().getBytes(StandardCharsets.UTF_8);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(body);
                os.flush();
            } finally {
                os.close();
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                ShadDiagnostics.log("http", "host=" + host + " http=" + code);
                throw new ShadException(ShadException.FailureKind.NETWORK,
                        "http " + code, code, null);
            }
            String text = readBody(conn.getInputStream());
            return new JSONObject(text);
        } catch (ShadException e) {
            throw e;
        } catch (Exception e) {
            ShadDiagnostics.logError("http", e);
            throw ShadException.network("transport failure: " + e.getClass().getSimpleName(), e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @NonNull
    private static String readBody(@Nullable InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        InputStream src = in;
        while ((n = src.read(buf)) > 0) {
            total += n;
            if (total > MAX_BODY_BYTES) {
                throw new IllegalArgumentException("body too large");
            }
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
