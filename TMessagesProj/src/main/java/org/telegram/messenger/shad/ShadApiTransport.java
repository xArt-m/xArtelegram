/*
 * Shad HTTP transport for xArt Sh.
 * Endpoint and envelope behavior is based on a community reverse-engineered reference;
 * see THIRD_PARTY_NOTICES.md and SHAD_API_STATUS_FA.md.
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.telegram.messenger.shad;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Synchronous transport for the publicly documented web.shad.ir IranLMS protocol. The public
 * reference is unofficial, so use only operations covered by that reference. No payloads are logged.
 */
public final class ShadApiTransport {
    private static final String DISCOVERY_URL = "https://shgetdcmess.iranlms.ir";
    private static final String CLIENT_VERSION = "4.4.26";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 25_000;
    private static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final Set<String> SUPPORTED_METHODS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "sendCode", "signIn", "registerDevice", "getUserInfo", "getChatsByID", "getContacts",
            "getChats", "getMessages", "sendMessage", "deleteMessages", "getTwoPasscodeStatus",
            "checkTwoPasscode", "setupTwoStepVerification", "changePassword", "turnOffTwoStep",
            "abortTwoStepSetup", "requestRecoveryEmail", "verifyRecoveryEmail", "resendCodeRecoveryEmail",
            "abortSetRecoveryEmail", "getMySessions", "terminateSession", "terminateOtherSessions",
            "getUnconfirmedSessions", "actionOnUnconfirmedSession")));
    private static final Set<String> READ_ONLY_METHODS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "getUserInfo", "getChatsByID", "getContacts", "getChats", "getMessages",
            "getTwoPasscodeStatus", "getMySessions", "getUnconfirmedSessions")));

    private final List<String> apiUrls;
    private int endpointIndex;

    private ShadApiTransport(List<String> apiUrls) {
        this.apiUrls = Collections.unmodifiableList(new ArrayList<>(apiUrls));
    }

    public static ShadApiTransport discover() throws IOException {
        JSONObject request = new JSONObject();
        try {
            request.put("api_version", "4");
            request.put("method", "getDCs");
            request.put("data", new JSONObject());
            request.put("client", clientInfo());
        } catch (JSONException e) {
            throw new IOException("Could not create Shad discovery request", e);
        }

        JSONObject response = postJson(DISCOVERY_URL, request, "application/json; charset=utf-8");
        JSONObject data = response.optJSONObject("data");
        if (data == null) {
            data = response;
        }
        JSONArray endpoints = data.optJSONArray("default_api_urls");
        if (endpoints == null || endpoints.length() == 0) {
            throw new ShadApiException(response.optString("status", "INVALID_RESPONSE"),
                    "Shad discovery did not return API endpoints");
        }

        ArrayList<String> safeEndpoints = new ArrayList<>();
        for (int i = 0; i < endpoints.length(); i++) {
            String endpoint = endpoints.optString(i, "");
            if (isTrustedApiUrl(endpoint) && !safeEndpoints.contains(endpoint)) {
                safeEndpoints.add(endpoint);
            }
        }
        if (safeEndpoints.isEmpty()) {
            throw new IOException("Shad discovery returned no HTTPS IranLMS API endpoints");
        }
        return new ShadApiTransport(safeEndpoints);
    }

    public List<String> getApiUrls() {
        return apiUrls;
    }

    /**
     * Makes an encrypted API v6 call. Only read-only methods are retried against another host;
     * send/edit/delete methods are never silently replayed because that could duplicate an action.
     */
    JSONObject call(String method, JSONObject input, String secret, String authToken,
                    PrivateKey privateKey, String temporarySession) throws IOException {
        if (!isSupportedMethod(method) || secret == null || secret.length() < 32) {
            throw new IllegalArgumentException("Unsupported Shad method or missing session secret");
        }
        final boolean unauthenticated = temporarySession != null;
        if (unauthenticated && temporarySession.length() < 32) {
            throw new IllegalArgumentException("Invalid temporary Shad session");
        }
        if (!unauthenticated && (authToken == null || privateKey == null)) {
            throw new IllegalArgumentException("An authenticated Shad session is required");
        }

        JSONObject inner = new JSONObject();
        JSONObject request = new JSONObject();
        try {
            inner.put("method", method);
            inner.put("input", input == null ? new JSONObject() : input);
            inner.put("client", clientInfo());
            String encrypted = ShadApiCrypto.encryptJson(inner, secret);
            request.put("api_version", "6");
            request.put("data_enc", encrypted);
            if (unauthenticated) {
                request.put("tmp_session", temporarySession);
            } else {
                request.put("auth", ShadApiCrypto.obfuscate(authToken));
                request.put("sign", ShadApiCrypto.signData(encrypted, privateKey));
            }
        } catch (JSONException | GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("Could not prepare Shad API request", e);
        }

        int attempts = isReadOnly(method) ? apiUrls.size() : 1;
        IOException lastError = null;
        for (int attempt = 0; attempt < attempts; attempt++) {
            String endpoint = nextEndpoint();
            try {
                JSONObject outer = postJson(endpoint, request, "text/plain; charset=utf-8");
                if (outer.has("data_enc")) {
                    String decodedJson;
                    try {
                        decodedJson = ShadApiCrypto.decryptToJson(outer.getString("data_enc"), secret);
                    } catch (GeneralSecurityException | JSONException e) {
                        throw new IOException("Could not decode Shad API response", e);
                    }
                    final JSONObject decoded;
                    try {
                        decoded = new JSONObject(decodedJson);
                    } catch (JSONException e) {
                        throw new IOException("Shad API returned an invalid encrypted response", e);
                    }
                    ensureOk(decoded);
                    JSONObject result = decoded.optJSONObject("data");
                    return result == null ? new JSONObject() : result;
                }
                ensureOk(outer);
                JSONObject result = outer.optJSONObject("data");
                return result == null ? new JSONObject() : result;
            } catch (IOException e) {
                lastError = e;
                if (attempt + 1 >= attempts) {
                    break;
                }
            }
        }
        throw lastError == null ? new IOException("Shad API request failed") : lastError;
    }

    private synchronized String nextEndpoint() {
        String endpoint = apiUrls.get(endpointIndex % apiUrls.size());
        endpointIndex = (endpointIndex + 1) % apiUrls.size();
        return endpoint;
    }

    static boolean isSupportedMethod(String method) {
        return method != null && SUPPORTED_METHODS.contains(method);
    }

    private static boolean isReadOnly(String method) {
        return READ_ONLY_METHODS.contains(method);
    }

    private static void ensureOk(JSONObject result) throws ShadApiException {
        String status = result.optString("status", "");
        if (!"OK".equalsIgnoreCase(status)) {
            throw new ShadApiException(status.isEmpty() ? "INVALID_RESPONSE" : status,
                    result.optString("status_det", ""));
        }
    }

    private static JSONObject clientInfo() throws JSONException {
        JSONObject client = new JSONObject();
        client.put("app_name", "Main");
        client.put("app_version", CLIENT_VERSION);
        client.put("platform", "Web");
        client.put("package", "web.shad.ir");
        client.put("lang_code", "fa");
        return client;
    }

    static boolean isTrustedApiUrl(String value) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            int port = uri.getPort();
            String normalizedHost = host == null ? "" : host.toLowerCase(java.util.Locale.ROOT);
            return "https".equalsIgnoreCase(uri.getScheme()) && !normalizedHost.isEmpty()
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && (port == -1 || port == 443)
                    && (uri.getPath().isEmpty() || "/".equals(uri.getPath()))
                    && ("iranlms.ir".equals(normalizedHost) || normalizedHost.endsWith(".iranlms.ir"));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static JSONObject postJson(String endpoint, JSONObject body, String contentType) throws IOException {
        if (!isTrustedApiUrl(endpoint)) {
            throw new IOException("Refusing non-HTTPS or non-IranLMS Shad endpoint");
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", contentType);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Origin", "https://web.shad.ir");
            connection.setRequestProperty("Referer", "https://web.shad.ir/");
            connection.setRequestProperty("User-Agent", USER_AGENT);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload);
            }

            int statusCode = connection.getResponseCode();
            InputStream stream = statusCode >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (stream == null) {
                throw new IOException("Shad API returned HTTP " + statusCode + " without a response body");
            }
            byte[] responseBytes;
            try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_RESPONSE_BYTES) {
                        throw new IOException("Shad API response exceeded the 8 MiB safety limit");
                    }
                    output.write(buffer, 0, count);
                }
                responseBytes = output.toByteArray();
            }
            if (statusCode < 200 || statusCode >= 300) {
                throw new IOException("Shad API returned HTTP " + statusCode);
            }
            try {
                return new JSONObject(new String(responseBytes, StandardCharsets.UTF_8));
            } catch (JSONException e) {
                throw new IOException("Shad API returned invalid JSON", e);
            }
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
