/*
 * xA Sh — Shad API v6 transport.
 *
 * Implements the wire format shared by the inspected public reference
 * implementations (Python "shadism", PHP "shad-serializer-laravel"):
 *
 *  Inner payload (JSON, AES-256-CBC encrypted, IV = 16 zero bytes, PKCS#7):
 *    {"client": {app_name, app_version, platform, package, lang_code},
 *     "method": "<rpc method>", "input": {...}}
 *
 *  Handshake envelope (sendCode / signIn, before auth exists):
 *    {"api_version": "6", "tmp_session": "<32-char tmp session>", "data_enc": "<b64>"}
 *
 *  Authenticated envelope:
 *    {"api_version": "6", "auth": transformV6(auth), "data_enc": "<b64>",
 *     "sign": RSA-SHA256 signature over data_enc (or sha256 fallback)}
 *
 *  POST https://<messenger-host>/  (root path), hosts fail over on
 *  408/429/5xx and transport errors; a healthy host replaces the stored one.
 *
 *  Response: {"status": "OK"|..., "status_det": ..., "data_enc": "<b64>"}
 *  is decrypted with the session key and merged over the plain top-level fields.
 *  Non-OK statuses are mapped to typed FailureKinds (auth expired, rate limit,
 *  server, network…) so per-account health reporting never confuses a dead
 *  account with a dead network.
 *
 * Not yet verified against a live Shad account from this environment.
 * See API_DOCUMENTATION.md.
 */

package org.telegram.messenger.shad;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class ShadClient {

    private static final int CONNECT_TIMEOUT_MS = (int) TimeUnit.SECONDS.toMillis(15);
    private static final int READ_TIMEOUT_MS = (int) TimeUnit.SECONDS.toMillis(30);
    private static final byte[] ZERO_IV = new byte[16];

    private ShadClient() {
    }

    /** Authenticated API call (envelope A). */
    @NonNull
    public static JSONObject request(@NonNull String method, @Nullable JSONObject input, @NonNull ShadSession session)
            throws ShadConfig.ShadException {
        return execute(method, input, session, false);
    }

    /** Login-handshake API call (envelope B, tmp_session). Used for sendCode/signIn. */
    @NonNull
    public static JSONObject handshakeRequest(@NonNull String method, @Nullable JSONObject input, @NonNull ShadSession session)
            throws ShadConfig.ShadException {
        return execute(method, input, session, true);
    }

    @NonNull
    private static JSONObject execute(@NonNull String method, @Nullable JSONObject input,
                                      @NonNull ShadSession session, boolean handshake)
            throws ShadConfig.ShadException {
        byte[] key = resolveEncryptionKey(session, handshake);

        JSONObject inner = new JSONObject();
        try {
            inner.put("client", clientMeta());
            inner.put("method", method);
            inner.put("input", input != null ? input : new JSONObject());
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad request payload", null);
        }

        String dataEnc;
        try {
            byte[] iv = resolveIv(session);
            dataEnc = ShadWireCrypto.encryptPayload(key, iv, inner.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "encrypt failed: " + e.getMessage(), null);
        }

        JSONObject envelope = new JSONObject();
        try {
            envelope.put("api_version", String.valueOf(ShadConfig.API_VERSION));
            envelope.put("data_enc", dataEnc);
            if (handshake) {
                if (TextUtils.isEmpty(session.tmpSession)) {
                    throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "tmp_session is missing for handshake", null);
                }
                envelope.put("tmp_session", session.tmpSession);
            } else {
                if (TextUtils.isEmpty(session.auth)) {
                    throw new ShadConfig.ShadException(ShadConfig.FailureKind.AUTH_EXPIRED, "no auth in session", null);
                }
                String wireAuth = !TextUtils.isEmpty(session.decodeAuth)
                        ? session.decodeAuth : ShadWireCrypto.transformV6(session.auth);
                envelope.put("auth", wireAuth);
                String sign;
                try {
                    if (!TextUtils.isEmpty(session.privateKey)) {
                        sign = ShadWireCrypto.rsaSignSha256(session.privateKey, dataEnc);
                    } else {
                        sign = ShadWireCrypto.computeSignFallback(key, dataEnc);
                    }
                } catch (Exception e) {
                    throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "signing failed: " + e.getMessage(), null);
                }
                envelope.put("sign", sign);
            }
        } catch (ShadConfig.ShadException e) {
            throw e;
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad envelope: " + e.getMessage(), null);
        }

        return postWithFailover(envelope.toString().getBytes(StandardCharsets.UTF_8), session, method);
    }

    @NonNull
    private static JSONObject clientMeta() {
        JSONObject client = new JSONObject();
        try {
            client.put("app_name", ShadConfig.CLIENT_APP_NAME);
            client.put("app_version", ShadConfig.CLIENT_APP_VERSION);
            client.put("platform", ShadConfig.CLIENT_PLATFORM);
            client.put("package", ShadConfig.CLIENT_PACKAGE);
            client.put("lang_code", ShadConfig.CLIENT_LANG_CODE);
        } catch (Exception ignore) {
        }
        return client;
    }

    @NonNull
    private static byte[] resolveEncryptionKey(@NonNull ShadSession session, boolean handshake)
            throws ShadConfig.ShadException {
        // Derive fresh every time, exactly like the reference clients: the AES
        // key is the passphrase bytes of tmp_session (handshake) or auth
        // (authenticated). A stored keyHex from an older derivation must never
        // shadow this, or the server receives undecryptable payloads and
        // answers INVALID INPUT.
        try {
            String basis = handshake ? session.tmpSession : session.auth;
            if (basis != null && basis.length() >= 32) {
                return ShadWireCrypto.deriveAesKey(basis);
            }
        } catch (Exception ignore) {
        }
        if (!TextUtils.isEmpty(session.keyHex)) {
            try {
                byte[] key = ShadWireCrypto.fromHex(session.keyHex);
                if (key.length == 16 || key.length == 24 || key.length == 32) {
                    return key;
                }
            } catch (Exception ignore) {
            }
        }
        try {
            if (handshake) {
                return ShadWireCrypto.deriveAesKey(session.tmpSession != null ? session.tmpSession : "");
            }
            return ShadWireCrypto.deriveAesKey(session.auth != null ? session.auth : "");
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "cannot derive session key: " + e.getMessage(), null);
        }
    }

    @NonNull
    private static byte[] resolveIv(@NonNull ShadSession session) {
        if (!TextUtils.isEmpty(session.ivHex)) {
            try {
                byte[] iv = ShadWireCrypto.fromHex(session.ivHex);
                if (iv.length == 16) {
                    return iv;
                }
            } catch (Exception ignore) {
            }
        }
        return ZERO_IV.clone();
    }

    // ------------------------------------------------------------ DC discovery
    // GET https://shgetdcmess.iranlms.ir/ -> {data:{API:{code:url}, default_api, default_apis}}
    // (structure verified in the maintained MAXRubika client). Best-effort:
    // any failure silently falls back to the built-in host list.
    private static volatile List<String> discoveredCache;
    private static volatile long discoveredAtMs;

    @NonNull
    private static List<String> discoveredHosts() {
        List<String> cached = discoveredCache;
        if (cached != null && System.currentTimeMillis() - discoveredAtMs < 30 * 60 * 1000L) {
            return cached;
        }
        synchronized (ShadClient.class) {
            cached = discoveredCache;
            if (cached != null && System.currentTimeMillis() - discoveredAtMs < 30 * 60 * 1000L) {
                return cached;
            }
            List<String> hosts = fetchDiscoveredHosts();
            discoveredCache = hosts;
            discoveredAtMs = System.currentTimeMillis();
            return hosts;
        }
    }

    @NonNull
    private static List<String> fetchDiscoveredHosts() {
        List<String> out = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://shgetdcmess.iranlms.ir/").openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/153.0.0.0 Safari/537.36");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return out;
            }
            String text = readAll(conn.getInputStream());
            JSONObject root = new JSONObject(text);
            JSONObject data = root.optJSONObject("data");
            if (data == null) {
                return out;
            }
            JSONObject api = data.optJSONObject("API");
            if (api == null) {
                return out;
            }
            LinkedHashSet<String> ordered = new LinkedHashSet<>();
            String def = data.optString("default_api", "");
            if (!def.isEmpty()) {
                addDiscoveredHost(ordered, api.optString(def, ""));
            }
            JSONArray defs = data.optJSONArray("default_apis");
            if (defs != null) {
                for (int i = 0; i < defs.length(); i++) {
                    addDiscoveredHost(ordered, api.optString(defs.optString(i, ""), ""));
                }
            }
            Iterator<String> it = api.keys();
            while (it.hasNext()) {
                addDiscoveredHost(ordered, api.optString(it.next(), ""));
            }
            out.addAll(ordered);
        } catch (Exception ignore) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return out;
    }

    private static void addDiscoveredHost(@NonNull Set<String> into, @Nullable String url) {
        if (TextUtils.isEmpty(url)) {
            return;
        }
        try {
            String host = new URL(url).getHost();
            if (!TextUtils.isEmpty(host)) {
                into.add(host);
            }
        } catch (Exception ignore) {
        }
    }

    /**
     * Connectivity check against the SHAD infrastructure only (never Telegram
     * proxy/MTProto): verifies DC discovery reachability and refreshes the
     * host list. On failure the cached discovery is dropped so the next
     * request rotates through the remaining hosts. Returns true when Shad
     * servers look reachable.
     */
    public static boolean checkShadConnectivity() {
        List<String> hosts = fetchDiscoveredHosts();
        if (!hosts.isEmpty()) {
            discoveredCache = hosts;
            discoveredAtMs = System.currentTimeMillis();
            return true;
        }
        synchronized (ShadClient.class) {
            discoveredCache = null;
            discoveredAtMs = 0;
        }
        return false;
    }

    @NonNull
    /**
     * xA Sh (2026-12-26): candidates now come from the shared {@link HostRegistry}
     * in this order — the session's last-good host, the pinned host, real
     * discovery results, then the static list as LAST RESORT. Previously the
     * known-good host was third and every request restarted from the first
     * candidate, so one unreachable host cost a full timeout on every call and
     * the client "rotated" endlessly (the reported "Cannot reach Shad servers").
     */
    private static List<String> candidateHosts(@NonNull ShadSession session) {
        org.telegram.messenger.shadservice.transport.HostRegistry registry =
                org.telegram.messenger.shadservice.transport.HostRegistry.get();
        if (registry.needsDiscovery(org.telegram.messenger.shadservice.config.ShadServiceConfig.DISCOVERY_CACHE_MS)) {
            try {
                new org.telegram.messenger.shadservice.transport.ShadTransport().ensureDiscovery();
            } catch (Throwable ignore) {
            }
        }
        return registry.orderedHosts(session.messengerHost, ShadConfig.DEFAULT_HOSTS);
    }

    @NonNull
    private static JSONObject postWithFailover(@NonNull byte[] body, @NonNull ShadSession session, @NonNull String method)
            throws ShadConfig.ShadException {
        ShadConfig.ShadException last = null;
        for (String host : candidateHosts(session)) {
            String url = "https://" + host + "/";
            try {
                HttpResult r = postOnce(url, body);
                if (isHandshakeMethod(method) || r.code != 200) {
                    ShadDiagnostics.log("http", "method=" + method + " host=" + host + " code=" + r.code
                            + " ct=" + (r.contentType != null ? r.contentType : "-")
                            + " respLen=" + (r.text != null ? r.text.length() : 0)
                            + " apiVersion=" + ShadConfig.API_VERSION);
                }
                if (r.code == 200) {
                    if (!host.equals(session.messengerHost)) {
                        session.messengerHost = host;
                    }
                    // Sticky host: stop rotating once a host actually answered.
                    org.telegram.messenger.shadservice.transport.HostRegistry.get().pin(host);
                    return unwrap(r.json, session, method);
                }
                if (isRetryable(r.code)) {
                    last = new ShadConfig.ShadException(kindForHttp(r.code),
                            "HTTP " + r.code + " from " + host, String.valueOf(r.code));
                    continue;
                }
                throw new ShadConfig.ShadException(kindForHttp(r.code),
                        "HTTP " + r.code + ": " + truncate(r.text), String.valueOf(r.code));
            } catch (IOException e) {
                // Classified transport failure: put this host in cooldown so the
                // next request does not pay its timeout again.
                org.telegram.messenger.shadservice.transport.HostRegistry.get().markFailed(host);
                last = new ShadConfig.ShadException(ShadConfig.FailureKind.NETWORK,
                        "transport error via " + host + ": " + e.getMessage(), null);
            }
        }
        throw last != null ? last
                : new ShadConfig.ShadException(ShadConfig.FailureKind.NETWORK, "no host available", null);
    }

    private static boolean isRetryable(int code) {
        return code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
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

    @NonNull
    private static HttpResult postOnce(@NonNull String url, @NonNull byte[] body) throws IOException {
        String currentUrl = url;
        for (int redirects = 0; ; redirects++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(currentUrl).openConnection(Proxy.NO_PROXY);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Origin", "https://web.shad.ir");
            conn.setRequestProperty("Referer", "https://web.shad.ir/");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/153.0.0.0 Safari/537.36");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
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
            try {
                InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
                text = readAll(is);
            } finally {
                conn.disconnect();
            }
            JSONObject json = null;
            try {
                json = new JSONObject(text);
            } catch (Exception ignore) {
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
        } catch (Exception ignore) {
        }
    }

    @NonNull
    private static String readAll(@Nullable InputStream is) throws IOException {
        if (is == null) {
            return "";
        }
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toString("UTF-8");
        }
    }

    private static boolean isHandshakeMethod(@NonNull String method) {
        return ShadConfig.Method.SEND_CODE.equals(method)
                || ShadConfig.Method.SIGN_IN.equals(method)
                || ShadConfig.Method.REGISTER_DEVICE.equals(method);
    }

    /** JSON field NAMES only (never values) — safe for diagnostics. */
    @NonNull
    private static String keyNames(@NonNull JSONObject o) {
        StringBuilder sb = new StringBuilder();
        Iterator<String> it = o.keys();
        int count = 0;
        while (it.hasNext() && count < 16) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(it.next());
            count++;
        }
        return sb.toString();
    }

    /** Decrypt + merge a server response envelope. Throws typed errors on non-OK status. */
    @NonNull
    private static JSONObject unwrap(@Nullable JSONObject response, @NonNull ShadSession session, @NonNull String method)
            throws ShadConfig.ShadException {
        if (response == null) {
            ShadDiagnostics.log("unwrap", "method=" + method + " empty/non-JSON response");
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "empty/non-JSON response", null);
        }
        String outerKeys = keyNames(response);
        ShadDiagnostics.setKeys(outerKeys, null);
        if (isHandshakeMethod(method)) {
            ShadDiagnostics.log("unwrap", "method=" + method + " outerKeys=[" + outerKeys + "]"
                    + " outerStatus=" + response.optString("status", "")
                    + " outerDet=" + response.optString("status_det", "")
                    + " dataEncLen=" + response.optString("data_enc", "").length());
        }
        checkStatus(response.optString("status", ""), response.optString("status_det", ""));

        JSONObject result = new JSONObject();
        overlayExcept(result, response, "data_enc", "status", "status_det");

        String dataEnc = response.optString("data_enc", "");
        if (TextUtils.isEmpty(dataEnc)) {
            JSONObject data = response.optJSONObject("data");
            if (data != null) {
                overlay(result, data);
            }
            return result;
        }

        byte[] plain = decryptResponse(session, dataEnc, method);
        JSONObject inner;
        try {
            String text = new String(plain, StandardCharsets.UTF_8);
            // The server occasionally emits `"time":,` / `"size":,` — the
            // reference clients fix these before JSON parsing. Implemented
            // without regex (semantics identical; the whole Shad auth path
            // is now free of any Android ICU pattern dependency).
            text = fixEmptyNumericField(text, "\"time\"");
            text = fixEmptyNumericField(text, "\"size\"");
            inner = new JSONObject(text);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "decrypted response is not JSON", null);
        }
        String innerKeys = keyNames(inner);
        ShadDiagnostics.setKeys(null, innerKeys);
        if (isHandshakeMethod(method)) {
            ShadDiagnostics.log("unwrap-inner", "method=" + method + " innerKeys=[" + innerKeys + "]"
                    + " innerStatus=" + inner.optString("status", "")
                    + " innerDet=" + inner.optString("status_det", ""));
        }
        checkStatus(inner.optString("status", ""), inner.optString("status_det", ""));
        overlay(result, inner);
        return result;
    }

    private static void checkStatus(@Nullable String status, @Nullable String detail)
            throws ShadConfig.ShadException {
        if (TextUtils.isEmpty(status) || "OK".equals(status) || "SendCode".equals(status)) {
            return;
        }
        String message = status + (!TextUtils.isEmpty(detail) ? ": " + detail : "");
        throw new ShadConfig.ShadException(kindForStatus(status), message, status);
    }

    /**
     * Fixes malformed `"key":,` (missing numeric value) to `"key":0,`,
     * equivalent to the reference regex `"key"\s*:\s*,` -> `"key":0,` but
     * implemented with plain scanning (no regex, ICU-safe by construction).
     */
    @NonNull
    private static String fixEmptyNumericField(@NonNull String text, @NonNull String quotedKey) {
        StringBuilder sb = new StringBuilder(text.length() + 8);
        int i = 0;
        boolean changed = false;
        while (i < text.length()) {
            int idx = text.indexOf(quotedKey, i);
            if (idx < 0) {
                sb.append(text, i, text.length());
                break;
            }
            int p = idx + quotedKey.length();
            int q = p;
            while (q < text.length() && isJsonSpace(text.charAt(q))) {
                q++;
            }
            boolean fixed = false;
            int r = q;
            if (q < text.length() && text.charAt(q) == ':') {
                r = q + 1;
                while (r < text.length() && isJsonSpace(text.charAt(r))) {
                    r++;
                }
                fixed = r < text.length() && text.charAt(r) == ',';
            }
            if (fixed) {
                sb.append(text, i, idx);
                sb.append(quotedKey).append(":0,");
                i = r + 1;
                changed = true;
            } else {
                sb.append(text, i, p);
                i = p;
            }
        }
        return changed ? sb.toString() : text;
    }

    private static boolean isJsonSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    @NonNull
    private static byte[] decryptResponse(@NonNull ShadSession session, @NonNull String dataEnc, @NonNull String method)
            throws ShadConfig.ShadException {
        List<byte[][]> tries = new ArrayList<>();

        try {
            byte[] primary = resolveEncryptionKey(session, false);
            tries.add(new byte[][]{primary, resolveIv(session)});
        } catch (Exception ignore) {
        }
        if (!TextUtils.isEmpty(session.tmpSession) && session.tmpSession.length() >= 32) {
            tries.addAll(ShadWireCrypto.candidateKeyIvPairs(session.tmpSession));
        }
        if (!TextUtils.isEmpty(session.auth) && session.auth.length() >= 32) {
            tries.addAll(ShadWireCrypto.candidateKeyIvPairs(session.auth));
        }

        Exception last = null;
        for (byte[][] candidate : tries) {
            try {
                return ShadWireCrypto.decryptPayload(candidate[0], candidate[1], dataEnc);
            } catch (Exception e) {
                last = e;
            }
        }
        ShadDiagnostics.log("decryptResponse", "method=" + method + " candidates=" + tries.size()
                + " error=" + (last != null ? last.getClass().getSimpleName() : "none")
                + " " + ShadDiagnostics.keysSummary());
        throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                "response decryption failed: " + (last != null ? last.getMessage() : "no key candidates"), null);
    }

    @NonNull
    public static ShadConfig.FailureKind kindForStatus(@NonNull String status) {
        String s = status.toUpperCase();
        if (s.contains("CODEISEXPIRED") || s.contains("CODE_EXPIRED")) {
            return ShadConfig.FailureKind.CODE_EXPIRED;
        }
        if (s.contains("CODEISINVALID") || s.contains("CODE_IS_INVALID")) {
            return ShadConfig.FailureKind.CODE_IS_INVALID;
        }
        if (s.contains("SENDPASSKEY") || s.contains("SENDPASSWORD") || s.contains("PASSWORD_REQUIRED")) {
            return ShadConfig.FailureKind.PASSWORD_REQUIRED;
        }
        if (s.contains("INVALIDPASSKEY") || s.contains("INVALID_PASSKEY") || s.contains("INVALIDPASSWORD")) {
            return ShadConfig.FailureKind.INVALID_PASSKEY;
        }
        if (s.contains("INVALID_INPUT")) {
            return ShadConfig.FailureKind.INVALID_INPUT;
        }
        if (s.contains("INVALID_AUTH") || s.contains("AUTH") || s.contains("UNAUTHORIZED") || s.contains("TOKEN")) {
            return ShadConfig.FailureKind.AUTH_EXPIRED;
        }
        if (s.contains("FLOOD") || s.contains("RATE") || s.contains("LIMIT") || s.contains("TOO_MANY")) {
            return ShadConfig.FailureKind.RATE_LIMIT;
        }
        if (s.contains("ERROR") || s.contains("FAIL") || s.contains("SERVER")) {
            return ShadConfig.FailureKind.SERVER;
        }
        return ShadConfig.FailureKind.PROTOCOL;
    }

    @NonNull
    public static ShadConfig.FailureKind kindForHttp(int code) {
        if (code == 429) {
            return ShadConfig.FailureKind.RATE_LIMIT;
        }
        if (code == 401) {
            return ShadConfig.FailureKind.AUTH_EXPIRED;
        }
        if (code == 408) {
            return ShadConfig.FailureKind.NETWORK;
        }
        if (code >= 500) {
            return ShadConfig.FailureKind.SERVER;
        }
        return ShadConfig.FailureKind.PROTOCOL;
    }

    private static void overlay(@NonNull JSONObject dst, @NonNull JSONObject src) {
        Iterator<String> it = src.keys();
        while (it.hasNext()) {
            String k = it.next();
            try {
                dst.put(k, src.get(k));
            } catch (Exception ignore) {
            }
        }
    }

    private static void overlayExcept(@NonNull JSONObject dst, @NonNull JSONObject src, @NonNull String... except) {
        Iterator<String> it = src.keys();
        while (it.hasNext()) {
            String k = it.next();
            boolean skip = false;
            for (String e : except) {
                if (e.equals(k)) {
                    skip = true;
                    break;
                }
            }
            if (skip) {
                continue;
            }
            try {
                dst.put(k, src.get(k));
            } catch (Exception ignore) {
            }
        }
    }

    /** Find an array either at the top level or under "data". */
    @Nullable
    public static JSONArray findArray(@NonNull JSONObject resp, @NonNull String key) {
        JSONArray arr = resp.optJSONArray(key);
        if (arr != null) {
            return arr;
        }
        JSONObject data = resp.optJSONObject("data");
        return data != null ? data.optJSONArray(key) : null;
    }

    @NonNull
    public static String truncate(@Nullable String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) : s;
    }
}
