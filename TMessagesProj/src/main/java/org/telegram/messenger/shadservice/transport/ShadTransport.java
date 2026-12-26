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
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Stateless-per-request Shad v6 transport with REAL discovery.
 *
 * <p>Discovery (directive §2/§8): first the bundle-verified POST
 * {@code getDCs} (api_version 4) to {@code shgetdcmess.iranlms.ir}, whose
 * {@code data.default_api_urls} is the authoritative API list (socket/storage
 * lists are captured when present). If that yields nothing, the legacy GET
 * form ({@code data.API:{code:url}} + default_api/default_apis) is tried.
 * Static fallbacks are used only when discovery is unreachable. Rotation
 * happens only within the discovered set; a successful host is sticky
 * ({@link #lastGoodHost}) and is tried first on later requests.</p>
 *
 * <p>Every stage is logged safely (stage, host, HTTP code, exception class —
 * never bodies or secrets): discovery result counts, per-attempt host+code,
 * and the connection-state machine transitions. All connections use
 * {@link Proxy#NO_PROXY}; TLS and response validation are never weakened.</p>
 */
public final class ShadTransport {

    private static final int MAX_BODY_BYTES = 16 * 1024 * 1024;
    private static final String WEB_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/153.0.0.0 Safari/537.36";
    private static final int DISCOVERY_CONNECT_MS = 10000;
    private static final int DISCOVERY_READ_MS = 15000;

    private final ShadConnectionStateManager connectionState;

    private volatile DiscoveryInfo discovered;
    private volatile long discoveredAtMs;
    private volatile String lastGoodHost;

    public ShadTransport(@NonNull ShadConnectionStateManager connectionState) {
        this.connectionState = connectionState;
    }

    /** Discovery snapshot: API hosts (bare), socket URLs, storage URLs. */
    public static final class DiscoveryInfo {
        public final List<String> apiHosts = new ArrayList<>();
        public final List<String> socketUrls = new ArrayList<>();
        public final List<String> storageUrls = new ArrayList<>();
    }

    // ------------------------------------------------------------- discovery

    @NonNull
    public List<String> candidateHosts() {
        DiscoveryInfo info = discovery();
        Set<String> all = new LinkedHashSet<>();
        if (lastGoodHost != null) {
            all.add(lastGoodHost);
        }
        all.addAll(info.apiHosts);
        all.add(ShadServiceConfig.DEFAULT_HOST);
        for (String h : ShadServiceConfig.FALLBACK_HOSTS) {
            all.add(h);
        }
        return new ArrayList<>(all);
    }

    @NonNull
    public DiscoveryInfo discovery() {
        long now = System.currentTimeMillis();
        DiscoveryInfo cached = discovered;
        if (cached != null && !cached.apiHosts.isEmpty()
                && now - discoveredAtMs < ShadServiceConfig.DISCOVERY_CACHE_MS) {
            return cached;
        }
        synchronized (this) {
            cached = discovered;
            if (cached != null && !cached.apiHosts.isEmpty()
                    && System.currentTimeMillis() - discoveredAtMs < ShadServiceConfig.DISCOVERY_CACHE_MS) {
                return cached;
            }
            connectionState.onDiscoveryStart();
            DiscoveryInfo fresh = fetchDiscoveryPost();
            if (fresh.apiHosts.isEmpty()) {
                fresh = fetchDiscoveryGetLegacy();
            }
            ShadDiagnostics.log("dc-discovery", "result apiHosts=" + fresh.apiHosts.size()
                    + " sockets=" + fresh.socketUrls.size()
                    + " storage=" + fresh.storageUrls.size()
                    + " hosts=" + String.join(",", fresh.apiHosts));
            connectionState.onDiscoveryResult(fresh.apiHosts.size());
            if (!fresh.apiHosts.isEmpty()) {
                discovered = fresh;
                discoveredAtMs = System.currentTimeMillis();
            }
            return fresh;
        }
    }

    /** Bundle-verified discovery: POST getDCs (api_version 4). */
    @NonNull
    private DiscoveryInfo fetchDiscoveryPost() {
        DiscoveryInfo out = new DiscoveryInfo();
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            body.put("api_version", "4");
            body.put("method", "getDCs");
            body.put("data", new JSONObject());
            body.put("client", clientMeta());
            conn = (HttpURLConnection) new URL(ShadServiceConfig.DC_DISCOVERY_URL)
                    .openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(DISCOVERY_CONNECT_MS);
            conn.setReadTimeout(DISCOVERY_READ_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Origin", "https://web.shad.ir");
            conn.setRequestProperty("Referer", "https://web.shad.ir/");
            conn.setRequestProperty("User-Agent", WEB_UA);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                os.flush();
            } finally {
                os.close();
            }
            int code = conn.getResponseCode();
            ShadDiagnostics.log("dc-discovery-post", "stage=http code=" + code);
            if (code < 200 || code >= 300) {
                return out;
            }
            JSONObject root = new JSONObject(readBody(conn.getInputStream()));
            JSONObject data = root.optJSONObject("data");
            if (data == null) {
                data = root;
            }
            collectUrls(out.apiHosts, data.opt("default_api_urls"));
            collectUrls(out.apiHosts, data.opt("api_urls"));
            collectUrls(out.socketUrls, data.opt("default_socket_urls"));
            collectUrls(out.socketUrls, data.opt("socket_urls"));
            collectUrls(out.socketUrls, data.opt("sockets"));
            collectUrls(out.storageUrls, data.opt("default_storage_urls"));
            collectUrls(out.storageUrls, data.opt("storage_urls"));
            collectUrls(out.storageUrls, data.opt("storages"));
            // Legacy shape inside the same payload, just in case:
            JSONObject apiMap = data.optJSONObject("API");
            if (apiMap != null) {
                collectApiMap(out, data, apiMap);
            }
        } catch (Exception e) {
            ShadDiagnostics.log("dc-discovery-post", "stage=fail exception=" + e.getClass().getSimpleName());
            connectionState.onAttemptFailure("discovery-post exception=" + e.getClass().getSimpleName());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return out;
    }

    /** Legacy discovery form (device-proven): GET {@code {data:{API:{code:url},default_api,default_apis}}}. */
    @NonNull
    private DiscoveryInfo fetchDiscoveryGetLegacy() {
        DiscoveryInfo out = new DiscoveryInfo();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(ShadServiceConfig.DC_DISCOVERY_URL)
                    .openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", WEB_UA);
            int code = conn.getResponseCode();
            ShadDiagnostics.log("dc-discovery-get", "stage=http code=" + code);
            if (code < 200 || code >= 300) {
                return out;
            }
            JSONObject root = new JSONObject(readBody(conn.getInputStream()));
            JSONObject data = root.optJSONObject("data");
            if (data == null) {
                return out;
            }
            JSONObject api = data.optJSONObject("API");
            if (api == null) {
                return out;
            }
            collectApiMap(out, data, api);
        } catch (Exception e) {
            ShadDiagnostics.log("dc-discovery-get", "stage=fail exception=" + e.getClass().getSimpleName());
            connectionState.onAttemptFailure("discovery-get exception=" + e.getClass().getSimpleName());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return out;
    }

    private static void collectApiMap(@NonNull DiscoveryInfo out, @NonNull JSONObject data,
                                      @NonNull JSONObject api) {
        Set<String> ordered = new LinkedHashSet<>(out.apiHosts);
        String def = data.optString("default_api", "");
        if (!def.isEmpty()) {
            addHostOfUrl(ordered, api.optString(def, ""));
        }
        JSONArray defs = data.optJSONArray("default_apis");
        if (defs != null) {
            for (int i = 0; i < defs.length(); i++) {
                String code = defs.optString(i, "");
                addHostOfUrl(ordered, api.optString(code, ""));
                // default_apis entries may also be full URLs directly:
                addHostOfUrl(ordered, code);
            }
        }
        Iterator<String> it = api.keys();
        while (it.hasNext()) {
            addHostOfUrl(ordered, api.optString(it.next(), ""));
        }
        out.apiHosts.clear();
        out.apiHosts.addAll(ordered);
    }

    private static void collectUrls(@NonNull List<String> into, @Nullable Object v) {
        if (v instanceof JSONArray) {
            JSONArray arr = (JSONArray) v;
            for (int i = 0; i < arr.length(); i++) {
                collectUrls(into, arr.opt(i));
            }
        } else if (v instanceof String) {
            String s = ((String) v).trim();
            if (!s.isEmpty() && !into.contains(s)) {
                into.add(s);
            }
        } else if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            collectUrls(into, o.opt("url"));
            collectUrls(into, o.opt("host"));
            collectUrls(into, o.opt("address"));
        }
    }

    private static void addHostOfUrl(@NonNull Set<String> into, @Nullable String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        String host = null;
        try {
            host = new URL(url).getHost();
        } catch (Exception ignored) {
        }
        if (host == null || host.isEmpty()) {
            host = hostOf(url);
        }
        if (host != null && host.contains(".")) {
            into.add(host);
        }
    }

    /** Bare hostname from a URL or host-ish string. */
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
     * Send one authenticated v6 request and return the decrypted inner payload.
     * The envelope is built once (valid for every DC); failover rotates only
     * on transport-level failures within the discovered/fallback candidate set.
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
        byte[] body;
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
            // Signature over the base64 STRING bytes (bundle + legacy proven).
            outer.put("sign", WireCrypto.base64Encode(
                    WireCrypto.rsaSignSha256(dataEncB64.getBytes(StandardCharsets.UTF_8), key)));
            body = outer.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw ShadException.protocol("request build failed: " + e.getClass().getSimpleName());
        }
        JSONObject respOuter = postWithFailover(body, method);
        try {
            return unwrap(respOuter, passphrase, method);
        } catch (ShadException e) {
            if (e.kind == ShadException.FailureKind.INVALID_AUTH) {
                connectionState.onAuthError();
            } else if (e.kind == ShadException.FailureKind.PROTOCOL) {
                connectionState.onProtocolError();
            }
            throw e;
        }
    }

    /**
     * Pre-authentication request (sendCode/signIn): tmp_session envelope, no
     * signature, encrypted with the passphrase derived from the tmp session.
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
        byte[] body;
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
            body = outer.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw ShadException.protocol("handshake build failed: " + e.getClass().getSimpleName());
        }
        JSONObject respOuter = postWithFailover(body, method);
        try {
            return unwrap(respOuter, passphrase, method);
        } catch (ShadException e) {
            if (e.kind == ShadException.FailureKind.INVALID_AUTH) {
                connectionState.onAuthError();
            } else if (e.kind == ShadException.FailureKind.PROTOCOL) {
                connectionState.onProtocolError();
            }
            throw e;
        }
    }

    // ---------------------------------------------------------------- failover

    @NonNull
    private JSONObject postWithFailover(@NonNull byte[] body, @NonNull String method) throws ShadException {
        ShadException last = null;
        connectionState.onConnectAttempt();
        for (String host : candidateHosts()) {
            String url = "https://" + host + "/";
            HttpResult r;
            try {
                r = postOnce(url, body);
            } catch (IOException e) {
                String detail = "transport error via " + host + ": " + e.getClass().getSimpleName();
                ShadDiagnostics.log("http", "method=" + method + " host=" + host + " stage=io exception=" + e.getClass().getSimpleName());
                connectionState.onAttemptFailure(detail);
                last = ShadException.network(detail, e);
                continue;
            }
            ShadDiagnostics.log("http", "method=" + method + " host=" + host + " code=" + r.code
                    + " ct=" + (r.contentType != null ? r.contentType : "-")
                    + " respLen=" + (r.text != null ? r.text.length() : 0));
            if (r.code == 200) {
                if (r.json == null) {
                    throw ShadException.protocol("non-json 200 response from " + host);
                }
                lastGoodHost = host;
                connectionState.onRequestSuccess(host);
                return r.json;
            }
            ShadException httpErr = new ShadException(kindForHttp(r.code),
                    "HTTP " + r.code + " from " + host, r.code, null);
            if (isRetryable(r.code)) {
                last = httpErr;
                connectionState.onAttemptFailure("http=" + r.code + " host=" + host);
                continue;
            }
            throw httpErr;
        }
        if (last != null) {
            connectionState.onAllHostsFailed(last.getMessage());
            throw last;
        }
        connectionState.onAllHostsFailed("no host available");
        throw ShadException.network("no host available", null);
    }

    private static boolean isRetryable(int code) {
        return code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
    }

    private static ShadException.FailureKind kindForHttp(int code) {
        if (code == 429) {
            return ShadException.FailureKind.RATE_LIMIT;
        }
        if (code == 401 || code == 403) {
            return ShadException.FailureKind.INVALID_AUTH;
        }
        if (code == 408) {
            return ShadException.FailureKind.NETWORK;
        }
        if (code >= 500) {
            return ShadException.FailureKind.SERVER;
        }
        return ShadException.FailureKind.PROTOCOL;
    }

    private static final class HttpResult {
        final int code;
        final JSONObject json;
        final String text;
        final String contentType;

        HttpResult(int code, JSONObject json, String text, String contentType) {
            this.code = code;
            this.json = json;
            this.text = text;
            this.contentType = contentType;
        }
    }

    /**
     * One POST with the web-client header set and manual redirect following
     * (HttpURLConnection does not follow POST redirects by default).
     */
    @NonNull
    private HttpResult postOnce(@NonNull String url, @NonNull byte[] body) throws IOException {
        String currentUrl = url;
        for (int redirects = 0; ; redirects++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(currentUrl).openConnection(Proxy.NO_PROXY);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(ShadServiceConfig.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(ShadServiceConfig.READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Origin", "https://web.shad.ir");
            conn.setRequestProperty("Referer", "https://web.shad.ir/");
            conn.setRequestProperty("User-Agent", WEB_UA);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(body);
                os.flush();
            } finally {
                os.close();
            }
            int code = conn.getResponseCode();
            String contentType = conn.getContentType();
            if ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && redirects < 3) {
                String loc = conn.getHeaderField("Location");
                drainQuietly(conn);
                conn.disconnect();
                if (loc == null) {
                    return new HttpResult(code, null, "", contentType);
                }
                currentUrl = new URL(new URL(currentUrl), loc).toString();
                continue;
            }
            String text;
            InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            try {
                text = readBody(is);
            } finally {
                conn.disconnect();
            }
            JSONObject json = null;
            try {
                json = new JSONObject(text);
            } catch (Exception ignored) {
            }
            return new HttpResult(code, json, text, contentType);
        }
    }

    private static void drainQuietly(@NonNull HttpURLConnection conn) {
        try {
            InputStream is = conn.getErrorStream() != null ? conn.getErrorStream() : conn.getInputStream();
            if (is != null) {
                is.skip(8192);
                is.close();
            }
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ unwrap

    @NonNull
    private JSONObject clientMeta() {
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

    /** Decrypt + validate an outer response envelope. */
    @NonNull
    private JSONObject unwrap(@NonNull JSONObject outer, @NonNull String passphrase,
                              @NonNull String method) throws ShadException {
        checkStatusFields(outer, method);
        String dataEnc = outer.optString("data_enc", "");
        if (dataEnc.isEmpty()) {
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

    @NonNull
    private static String readBody(@Nullable InputStream in) throws IOException {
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
