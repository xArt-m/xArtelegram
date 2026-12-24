/*
 * xA Sh — Shad HTTP transport.
 *
 * Thin JSON-over-HTTPS client for the Shad API. It builds the request envelope,
 * attaches the authenticated session headers when available, POSTs the payload and
 * returns the parsed server response. The exact wire format (encryption/serialization
 * the real Shad servers expect) must be confirmed against a live account; the
 * {@code serializeRequest} / {@code parseResponse} hooks are where that adaptation
 * belongs so the rest of the app never deals with transport details.
 */

package org.telegram.messenger.shad;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

public final class ShadClient {

    private static final int CONNECT_TIMEOUT = (int) TimeUnit.SECONDS.toMillis(15);
    private static final int READ_TIMEOUT = (int) TimeUnit.SECONDS.toMillis(30);

    private ShadClient() {
    }

    public interface Serializer {
        /** Convert a method + params into the body the server expects. Default: plain JSON. */
        @NonNull
        String serialize(@NonNull String method, @NonNull JSONObject params);
    }

    private static Serializer serializer = (method, params) -> params.toString();

    public static void setSerializer(@NonNull Serializer s) {
        serializer = s;
    }

    /**
     * Perform a Shad API call.
     *
     * @param method  Shad method name (see {@link ShadConfig.Method}).
     * @param params  request parameters (already normalized to ASCII digits where relevant).
     * @param session authenticated session, or null for login calls.
     */
    @NonNull
    public static JSONObject request(@NonNull String method, @NonNull JSONObject params, @Nullable ShadSession session)
            throws ShadConfig.ShadException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(ShadConfig.getBaseUrl() + method);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("platform", ShadConfig.PLATFORM);
            conn.setRequestProperty("api_version", String.valueOf(ShadConfig.API_VERSION));
            conn.setRequestProperty("app_version", ShadConfig.APP_VERSION);
            if (session != null && !TextUtils.isEmpty(session.userGuid)) {
                conn.setRequestProperty("user_guid", session.userGuid);
                if (!TextUtils.isEmpty(session.auth)) {
                    conn.setRequestProperty("auth", session.auth);
                }
                if (!TextUtils.isEmpty(session.deviceGuid)) {
                    conn.setRequestProperty("device_guid", session.deviceGuid);
                }
            }

            String body = serializer.serialize(method, params);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            String response = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new ShadConfig.ShadException("HTTP " + code + ": " + response, code);
            }
            JSONObject json = new JSONObject(response);
            if (json.has("error") && !json.isNull("error")) {
                JSONObject err = json.optJSONObject("error");
                throw new ShadConfig.ShadException(err != null ? err.optString("message", "shad error") : "shad error",
                        err != null ? err.optInt("code", -1) : -1);
            }
            return json;
        } catch (ShadConfig.ShadException e) {
            throw e;
        } catch (Exception e) {
            throw new ShadConfig.ShadException("transport error: " + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @NonNull
    private static String readStream(@Nullable InputStream is) {
        if (is == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line);
            }
        } catch (Exception ignore) {
        }
        return sb.toString();
    }
}
