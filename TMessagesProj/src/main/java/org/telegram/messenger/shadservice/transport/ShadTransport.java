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
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Stateless Shad v6 HTTP transport. Every authenticated call receives the
 * owning account's session explicitly; no session is stored here.
 *
 * <p>Only HTTPS destinations on iranlms.ir are accepted and sockets use
 * {@link Proxy#NO_PROXY}. There is no Telegram host, MTProto connection, proxy
 * fallback, or cleartext response fallback. The wire format remains a
 * candidate until a real server/device test confirms it.</p>
 */
public class ShadTransport {

    public ShadTransport() {
    }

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

    private volatile List<String> discoveredHosts;
    private volatile long discoveredAtMs;
    /** Last host which returned a valid API response; reused until it fails. */
    private volatile String selectedHost;

    // ------------------------------------------------------------- discovery

    /**
     * Return only hosts obtained from the current Discovery response. A healthy
     * selected host stays first; callers use failover only after a network error.
     */
    @NonNull
    public synchronized List<String> candidateHosts() throws ShadException {
        long now = System.currentTimeMillis();
        List<String> hosts = discoveredHosts;
        if (hosts == null || hosts.isEmpty() || now - discoveredAtMs > ShadServiceConfig.DISCOVERY_CACHE_MS) {
            List<String> refreshed = discoverHosts();
            if (!refreshed.isEmpty() || hosts == null) {
                hosts = refreshed;
                discoveredHosts = hosts;
                discoveredAtMs = now;
            }
        }
        Set<String> all = new LinkedHashSet<>();
        if (hosts != null) {
            if (selectedHost != null) {
                String normalized = normalizeHost(selectedHost);
                if (normalized != null && hosts.contains(normalized)) {
                    all.add(normalized);
                }
            }
            all.addAll(hosts);
        }
        return new ArrayList<>(all);
    }

    @NonNull
    private List<String> discoverHosts() throws ShadException {
        List<String> out = new ArrayList<>();
        ShadException lastError = null;
        // Use the reference POST envelope with a bounded retry/backoff. The
        // endpoint is fixed by Discovery itself, not by a server-list fallback.
        for (int attempt = 0; attempt < ShadServiceConfig.DISCOVERY_MAX_ATTEMPTS; attempt++) {
            try {
                JSONObject request = new JSONObject();
                request.put("api_version", "4");
                request.put("method", "getDCs");
                request.put("data", new JSONObject());
                request.put("client", clientMeta());
                String discoveryHost = normalizeHost(ShadServiceConfig.DC_DISCOVERY_URL);
                if (discoveryHost == null) {
                    throw ShadException.protocol("invalid discovery host");
                }
                JSONObject response = postJson(discoveryHost, request);
                out = parseDiscovery(response);
                ShadDiagnostics.log("dc-discovery", "transport=post hosts=" + out.size());
                lastError = null;
                break;
            } catch (Exception postError) {
                lastError = asShadException(postError);
                ShadDiagnostics.logError("dc-discovery-post", postError);
                if (lastError.kind != ShadException.FailureKind.NETWORK) {
                    // A definitive protocol/server response is not a network
                    // failure and must not be retried as though it were one.
                    throw lastError;
                }
                if (attempt + 1 < ShadServiceConfig.DISCOVERY_MAX_ATTEMPTS) {
                    sleepBackoff(attempt);
                }
            }
        }
        // Do not invent a GET discovery variant: the reference envelope is a
        // POST with method=getDCs. A different method is not silently guessed.
        // getBaseInfo is independent metadata discovery. Its failure must not
        // be hidden, but it also must not be mistaken for a working API RPC.
        try {
            getBaseInfo();
            ShadDiagnostics.log("base-info", "result=OK");
        } catch (Exception baseInfoError) {
            ShadDiagnostics.logError("base-info", baseInfoError);
        }
        if (out.isEmpty() && lastError != null) {
            throw lastError;
        }
        return out;
    }

    /** Plain getBaseInfo request from the public IranLMS reference envelope. */
    @NonNull
    public JSONObject getBaseInfo() throws ShadException {
        try {
            JSONObject request = new JSONObject();
            request.put("method", "getBaseInfo");
            request.put("api_version", "0");
            request.put("data", new JSONObject());
            request.put("client", clientMeta());
            String host = normalizeHost(ShadServiceConfig.SERVICE_BASE_INFO_URL);
            if (host == null) {
                throw ShadException.protocol("invalid base-info host");
            }
            JSONObject response = postJson(host, request);
            checkPlainStatus(response, "getBaseInfo");
            return response;
        } catch (ShadException e) {
            throw e;
        } catch (Exception e) {
            throw ShadException.protocol("could not build getBaseInfo request");
        }
    }

    @NonNull
    private static ShadException asShadException(@NonNull Exception error) {
        if (error instanceof ShadException) {
            return (ShadException) error;
        }
        return ShadException.network("discovery transport failure: " + error.getClass().getSimpleName(), error);
    }

    private static void sleepBackoff(int attempt) {
        try {
            Thread.sleep(ShadServiceConfig.DISCOVERY_BACKOFF_MS * (1L << Math.min(attempt, 3)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Parse both observed getDCs shapes without confusing DC codes with URLs.
     * `default_api`/`default_apis` select entries from the API map; direct URL
     * lists are accepted as well. Socket and storage entries are never added to
     * this API host list.
     */
    @NonNull
    static List<String> parseDiscovery(@NonNull JSONObject root) throws ShadException {
        checkPlainStatus(root, "getDCs");
        // Discovery has appeared both as {status, data:{...}} and as a
        // plain {status, default_api_urls:[...]} envelope.  Keep the explicit
        // status check above, but do not reject the latter shape merely because
        // it has no nested data object.
        JSONObject data = root.optJSONObject("data");
        if (data == null) {
            if (root.has("data")) {
                throw ShadException.protocol("getDCs data must be an object");
            }
            data = root;
        }
        JSONObject apiMap = data.optJSONObject("API");
        if (apiMap == null) {
            apiMap = data.optJSONObject("api");
        }
        List<String> out = new ArrayList<>();
        addResolvedHost(out, data.opt("default_api"), apiMap);
        addResolvedHosts(out, data.opt("default_apis"), apiMap);
        addHosts(out, data.optJSONArray("default_api_urls"));
        addResolvedHosts(out, data.opt("apis"), apiMap);
        if (apiMap != null) {
            Iterator<String> keys = apiMap.keys();
            while (keys.hasNext()) {
                addHost(out, apiMap.opt(keys.next()));
            }
        }
        if (out.isEmpty()) {
            throw ShadException.protocol("getDCs returned no usable API hosts");
        }
        return out;
    }

    private static void addResolvedHosts(@NonNull List<String> out, @Nullable Object value,
                                         @Nullable JSONObject apiMap) throws ShadException {
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                addResolvedHost(out, array.opt(i), apiMap);
            }
        } else {
            addResolvedHost(out, value, apiMap);
        }
    }

    private static void addResolvedHost(@NonNull List<String> out, @Nullable Object value,
                                        @Nullable JSONObject apiMap) throws ShadException {
        if (value == null || value == JSONObject.NULL) {
            return;
        }
        if (apiMap != null) {
            // DC codes can be JSON strings or numbers.  Never pass the code
            // itself to addHost: only the mapped HTTPS endpoint is a host.
            String code = null;
            if (value instanceof String) {
                code = (String) value;
            } else if (value instanceof Number) {
                code = String.valueOf(value);
            }
            if (code != null && apiMap.has(code)) {
                addHost(out, apiMap.opt(code));
                return;
            }
            // A scalar which is not a usable HTTPS hostname is a DC code, not
            // a host.  Silently dropping it and using another API entry would
            // select a server the server did not designate as default.
            if (code != null && normalizeHost(String.valueOf(value)) == null) {
                throw ShadException.protocol("unresolved DC code in getDCs response: " + code);
            }
        }
        addHost(out, value);
    }

    private static void addHost(@NonNull List<String> out, @Nullable Object value) {
        if (value instanceof String) {
            String host = normalizeHost((String) value);
            if (host != null && !out.contains(host)) {
                out.add(host);
            }
        } else if (value instanceof JSONArray) {
            addHosts(out, (JSONArray) value);
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            addHost(out, object.opt("host"));
            addHost(out, object.opt("url"));
            addHost(out, object.opt("address"));
            addHost(out, object.opt("endpoint"));
        }
    }

    private static void addHosts(@NonNull List<String> out, @Nullable JSONArray array) {
        if (array == null) {
            return;
        }
        for (int i = 0; i < array.length(); i++) {
            addHost(out, array.opt(i));
        }
    }

    /**
     * Accept only HTTPS Shad/IranLMS API destinations. Discovery cannot redirect
     * credentials or message payloads to Telegram or an arbitrary host.
     */
    @Nullable
    static String normalizeHost(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            URL url = new URL(text.contains("://") ? text : "https://" + text);
            if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getUserInfo() != null
                    || url.getQuery() != null || url.getRef() != null) {
                return null;
            }
            String path = url.getPath();
            if (path != null && !path.isEmpty() && !"/".equals(path)) {
                return null;
            }
            String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.US);
            if (!host.equals("iranlms.ir") && !host.endsWith(".iranlms.ir")) {
                return null;
            }
            int port = url.getPort();
            if (port >= 0 && (port <= 0 || port > 65535)) {
                return null;
            }
            return port >= 0 && port != 443 ? host + ":" + port : host;
        } catch (Exception ignored) {
            return null;
        }
    }

    // ------------------------------------------------------- authenticated RPC

    /** Send one authenticated v6 request and return its validated inner payload. */
    @NonNull
    public JSONObject request(@NonNull String method, @NonNull JSONObject input,
                              @NonNull ShadSession session) throws ShadException {
        if (method == null || method.isEmpty() || input == null || session == null) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "missing RPC argument");
        }
        if (!session.deviceRegistered && !"registerDevice".equals(method)) {
            throw new ShadException(ShadException.FailureKind.INVALID_AUTH,
                    "device registration is pending; registerDevice must be retried first");
        }
        PrivateKey key = session.getPrivateKey();
        if (key == null) {
            throw ShadException.protocol("session private key unavailable");
        }
        final String passphrase;
        final String dataEnc;
        final String signature;
        try {
            passphrase = WireCrypto.derivePassphrase(session.getAuthKey());
            JSONObject inner = new JSONObject();
            inner.put("client", clientMeta());
            inner.put("method", method);
            inner.put("input", input);
            dataEnc = WireCrypto.base64Encode(WireCrypto.aesEncrypt(
                    inner.toString().getBytes(StandardCharsets.UTF_8), passphrase));
            signature = WireCrypto.base64Encode(WireCrypto.rsaSignSha256(
                    dataEnc.getBytes(StandardCharsets.UTF_8), key));
        } catch (Exception e) {
            throw ShadException.protocol("request build failed: " + e.getClass().getSimpleName());
        }

        JSONObject outer = new JSONObject();
        try {
            outer.put("api_version", ShadServiceConfig.API_VERSION);
            outer.put("auth", WireCrypto.transformV6(session.getAuthString()));
            outer.put("data_enc", dataEnc);
            outer.put("sign", signature);
        } catch (Exception e) {
            throw ShadException.protocol("request envelope build failed");
        }

        return executeRpc("rpc", method, outer, passphrase, allowsFailover(method));
    }

    /** Pre-authentication sendCode/signIn envelope using tmp_session. */
    @NonNull
    public JSONObject handshakeRequest(@NonNull String method, @NonNull JSONObject input,
                                       @NonNull String tmpSession) throws ShadException {
        if (method == null || method.isEmpty() || input == null || tmpSession == null) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "missing handshake argument");
        }
        if (tmpSession.length() != 32) {
            throw ShadException.protocol("bad tmp session");
        }
        final String passphrase;
        final String dataEnc;
        try {
            passphrase = WireCrypto.derivePassphrase(tmpSession.getBytes(StandardCharsets.US_ASCII));
            JSONObject inner = new JSONObject();
            inner.put("client", clientMeta());
            inner.put("method", method);
            inner.put("input", input);
            dataEnc = WireCrypto.base64Encode(WireCrypto.aesEncrypt(
                    inner.toString().getBytes(StandardCharsets.UTF_8), passphrase));
        } catch (Exception e) {
            throw ShadException.protocol("handshake build failed: " + e.getClass().getSimpleName());
        }
        JSONObject outer = new JSONObject();
        try {
            outer.put("api_version", ShadServiceConfig.API_VERSION);
            outer.put("tmp_session", tmpSession);
            outer.put("data_enc", dataEnc);
        } catch (Exception e) {
            throw ShadException.protocol("handshake envelope build failed");
        }

        // Authentication requests are never replayed on another DC after an
        // ambiguous network failure: the server may already have processed them.
        return executeRpc("handshake", method, outer, passphrase, false);
    }

    private static boolean allowsFailover(@NonNull String method) {
        return method.startsWith("get") || "getDCs".equals(method);
    }

    /** Execute against the sticky discovered host, with bounded read failover. */
    @NonNull
    private JSONObject executeRpc(@NonNull String stage, @NonNull String method,
                                  @NonNull JSONObject outer, @NonNull String passphrase,
                                  boolean failover) throws ShadException {
        List<String> allHosts = candidateHosts();
        if (allHosts.isEmpty()) {
            throw ShadException.network("no discovery-provided Shad API hosts", null);
        }
        List<String> hosts = hostsForRequest(allHosts, selectedHost, failover);
        ShadException lastNetwork = null;
        for (int i = 0; i < hosts.size(); i++) {
            String host = hosts.get(i);
            try {
                JSONObject response = unwrap(postJson(host, outer), passphrase, method);
                selectedHost = host;
                ShadDiagnostics.log(stage, "method=" + method + " host=" + host + " result=ok");
                return response;
            } catch (ShadException e) {
                if (e.kind == ShadException.FailureKind.NETWORK) {
                    lastNetwork = e;
                    ShadDiagnostics.log(stage, "method=" + method + " host=" + host + " result=network-fail");
                    if (!failover || i + 1 >= hosts.size()) {
                        throw e;
                    }
                    sleepBackoff(i);
                    continue;
                }
                // A JSON protocol/server response is a valid API response. Do
                // not rotate servers merely because the RPC returned an error.
                throw e;
            }
        }
        if (lastNetwork != null) {
            throw lastNetwork;
        }
        throw ShadException.network("no candidate Shad hosts", null);
    }

    /** Pure host-ordering rule, separated for offline regression tests. */
    @NonNull
    static List<String> hostsForRequest(@NonNull List<String> allHosts,
                                        @Nullable String selected, boolean failover) {
        List<String> hosts = new ArrayList<>();
        if (allHosts.isEmpty()) {
            return hosts;
        }
        Set<String> seen = new LinkedHashSet<>();
        String preferred = selected != null ? normalizeHost(selected) : null;
        if (preferred != null && allHosts.contains(preferred)) {
            hosts.add(preferred);
            seen.add(preferred);
        }
        if (failover) {
            for (String host : allHosts) {
                if (seen.add(host)) {
                    hosts.add(host);
                }
            }
        } else if (hosts.isEmpty()) {
            // An auth/mutating call may use the first host only before any
            // host has been selected.  If a previously healthy host vanished
            // from Discovery, do not silently turn this into a host failover.
            if (selected == null) {
                hosts.add(allHosts.get(0));
            }
        }
        return hosts;
    }

    /**
     * Decrypt and validate an outer response envelope. This is package-visible
     * deliberately so offline tests can exercise response parsing without a
     * network or Android runtime.
     */
    @NonNull
    static JSONObject unwrap(@NonNull JSONObject outer, @NonNull String passphrase,
                             @NonNull String method) throws ShadException {
        boolean outerHasStatus = checkStatusContainers(outer, method);
        Object encValue = outer.opt("data_enc");
        if (encValue != null && encValue != JSONObject.NULL) {
            if (!(encValue instanceof String) || ((String) encValue).isEmpty()) {
                throw ShadException.protocol("data_enc must be a nonempty string");
            }
            byte[] encrypted = WireCrypto.decodeBase64Strict((String) encValue);
            if (encrypted == null || encrypted.length == 0 || (encrypted.length & 15) != 0) {
                throw ShadException.protocol("bad data_enc encoding or ciphertext length");
            }
            final byte[] plain;
            try {
                plain = WireCrypto.aesDecrypt(encrypted, passphrase);
            } catch (Exception e) {
                throw ShadException.protocol("response decrypt failed");
            }
            final JSONObject inner;
            try {
                inner = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw ShadException.protocol("response payload not json");
            }
            boolean innerHasStatus = checkStatusContainers(inner, method);
            if (!innerHasStatus && !outerHasStatus) {
                // Both encrypted references require an explicit success status;
                // a decrypted object without one is not proof of an RPC result.
                throw ShadException.protocol("encrypted response has no success status");
            }
            return mergeResponse(outer, inner);
        }
        if (outer.has("data_enc")) {
            throw ShadException.protocol("data_enc must not be null");
        }
        if (!outerHasStatus) {
            throw ShadException.protocol("response has neither a validated status nor data_enc");
        }
        // An explicit OK/SendCode status is required for a plain response.
        // A bare JSON object is never treated as a successful RPC.
        return outer;
    }

    @NonNull
    private static JSONObject mergeResponse(@NonNull JSONObject outer, @NonNull JSONObject inner)
            throws ShadException {
        JSONObject merged = new JSONObject();
        copyExcept(outer, merged, "data_enc");
        copyExcept(inner, merged, "data_enc");
        return merged;
    }

    private static void copyExcept(@NonNull JSONObject source, @NonNull JSONObject target,
                                   @NonNull String excluded) throws ShadException {
        Iterator<String> keys = source.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!excluded.equals(key)) {
                try {
                    target.put(key, source.opt(key));
                } catch (Exception e) {
                    throw ShadException.protocol("could not merge response payload");
                }
            }
        }
    }

    private static boolean hasStatusFields(@NonNull JSONObject object) {
        return object.has("status") || object.has("status_det");
    }

    /** Validate the explicit status of a plain discovery/metadata response. */
    static void checkPlainStatus(@NonNull JSONObject object, @NonNull String method)
            throws ShadException {
        if (!hasStatusFields(object)) {
            throw ShadException.protocol("plain response has no status for method=" + method);
        }
        checkStatusFields(object, method);
    }

    /**
     * Check status at the envelope root and in its documented data object.
     * Both levels are independent: an outer OK must never hide an inner error.
     * Returns false only when neither level carries a status.
     */
    private static boolean checkStatusContainers(@NonNull JSONObject object,
                                                  @NonNull String method) throws ShadException {
        boolean found = false;
        if (hasStatusFields(object)) {
            checkStatusFields(object, method);
            found = true;
        }
        JSONObject data = object.optJSONObject("data");
        if (data != null && hasStatusFields(data)) {
            checkStatusFields(data, method);
            found = true;
        }
        return found;
    }

    /** Require OK (or an explicitly documented sendCode challenge). */
    static void checkStatusFields(@NonNull JSONObject object, @NonNull String method) throws ShadException {
        if (!hasStatusFields(object)) {
            return;
        }
        String status = statusString(object, "status");
        String detail = statusString(object, "status_det");
        if (status.isEmpty() && detail.isEmpty()) {
            throw ShadException.protocol("empty response status for method=" + method);
        }
        if (isPasskeyChallenge(status) || isPasskeyChallenge(detail)) {
            if ("sendCode".equals(method)) {
                return;
            }
            throw new ShadException(ShadException.FailureKind.PASSKEY_REQUIRED,
                    "passkey required for method=" + method, -1,
                    detail.isEmpty() ? status : detail);
        }
        if ("SendCode".equals(status) && "sendCode".equals(method)
                && (detail.isEmpty() || "OK".equals(detail))) {
            return;
        }
        if ("OK".equals(status) && (detail.isEmpty() || "OK".equals(detail))) {
            return;
        }
        String combined = (status + " " + detail).toUpperCase(Locale.US);
        ShadException.FailureKind kind = ShadException.FailureKind.SERVER;
        if (combined.contains("CODE_IS_INVALID") || combined.contains("CODEISINVALID")) {
            kind = ShadException.FailureKind.CODE_INVALID;
        } else if (combined.contains("CODE_IS_EXPIRED") || combined.contains("CODEISEXPIRED")) {
            kind = ShadException.FailureKind.CODE_EXPIRED;
        } else if (combined.contains("INVALID_AUTH") || combined.contains("AUTH_EXPIRED")
                || combined.contains("NOT_REGISTERED") || combined.contains("INVALIDPASSKEY")) {
            kind = ShadException.FailureKind.INVALID_AUTH;
        } else if (combined.contains("INVALID_INPUT") || combined.contains("INVALID INPUT")) {
            kind = ShadException.FailureKind.INVALID_INPUT;
        }
        String serverStatus = detail.isEmpty() ? status : detail;
        ShadDiagnostics.log("rpc-status", "method=" + method + " status=" + status + " det=" + detail);
        throw new ShadException(kind, "server status=" + status + " det=" + detail, -1, serverStatus);
    }

    @NonNull
    private static String statusString(@NonNull JSONObject object, @NonNull String key) throws ShadException {
        if (!object.has(key)) {
            return "";
        }
        Object value = object.opt(key);
        if (value instanceof String) {
            return (String) value;
        }
        if (value instanceof Number) {
            return String.valueOf(value);
        }
        throw ShadException.protocol("response status field must be a string: " + key);
    }

    private static boolean isPasskeyChallenge(@NonNull String value) {
        String upper = value.toUpperCase(Locale.US);
        return upper.contains("SENDPASSKEY") || upper.contains("SENDPASSWORD")
                || upper.contains("PASSKEY_REQUIRED") || upper.contains("PASSWORD_REQUIRED")
                || upper.contains("PASSKEYREQUIRED") || upper.contains("PASSWORDREQUIRED");
    }

    // ------------------------------------------------------------------- HTTP

    /** POST one outer JSON object to a validated Shad API host. */
    @NonNull
    public JSONObject postJson(@NonNull String host, @NonNull JSONObject outer) throws ShadException {
        if (outer == null) {
            throw ShadException.protocol("missing JSON request body");
        }
        String normalized = normalizeHost(host);
        if (normalized == null) {
            throw ShadException.protocol("unapproved network destination");
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://" + normalized + "/");
            conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(ShadServiceConfig.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(ShadServiceConfig.READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Origin", "https://web.shad.ir");
            conn.setRequestProperty("Referer", "https://web.shad.ir/");
            conn.setRequestProperty("User-Agent", ShadServiceConfig.USER_AGENT);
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
                ShadDiagnostics.log("http", "host=" + normalized + " http=" + code);
                if (code == 401 || code == 403) {
                    throw new ShadException(ShadException.FailureKind.INVALID_AUTH,
                            "http " + code, code, null);
                }
                // An HTTP response is a server result, not a socket/network
                // failure.  In particular, do not make a read RPC fail over
                // merely because one DC returned 500/408/429.
                throw new ShadException(ShadException.FailureKind.SERVER,
                        "http " + code, code, null);
            }
            String text = readBody(conn.getInputStream());
            try {
                return new JSONObject(text);
            } catch (Exception e) {
                throw ShadException.protocol("invalid JSON response");
            }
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
    private static String readBody(@Nullable InputStream input) throws Exception {
        if (input == null) {
            return "";
        }
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) > 0) {
                total += count;
                if (total > MAX_BODY_BYTES) {
                    throw new IllegalArgumentException("body too large");
                }
                output.write(buffer, 0, count);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            input.close();
        }
    }
}
