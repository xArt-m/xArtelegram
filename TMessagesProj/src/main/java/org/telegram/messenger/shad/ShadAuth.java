/*
 * xA Sh — Shad authentication.
 *
 * Implements the login flow:
 *   1. enter phone number
 *   2. request an authentication code
 *   3. verify the code
 *   4. handle two-step verification when required
 *   5. establish the authenticated session and fetch the profile
 *
 * The exact request/response field names of the live Shad service must be verified
 * against a real account; this implementation follows the publicly documented Shad
 * client libraries and isolates the differences in {@link #parseLogin(JSONObject)} so
 * they can be adjusted without touching the rest of the app.
 */

package org.telegram.messenger.shad;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

public final class ShadAuth {

    private ShadAuth() {
    }

    /** Normalize a phone number's digits to ASCII (Persian/Arabic -> English). */
    @NonNull
    public static String normalizePhone(@NonNull String phone) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < phone.length(); i++) {
            char c = phone.charAt(i);
            if (c >= '۰' && c <= '۹') {
                sb.append((char) ('0' + (c - '۰')));
            } else if (c >= '٠' && c <= '٩') {
                sb.append((char) ('0' + (c - '٠')));
            } else {
                sb.append(c);
            }
        }
        return sb.toString().replaceAll("[^0-9+]", "");
    }

    @NonNull
    public static ShadSession requestCode(@NonNull Context context, @NonNull ShadSession session, @NonNull String phone)
            throws ShadConfig.ShadException {
        session.phoneNumber = normalizePhone(phone);
        JSONObject params = new JSONObject();
        try {
            params.put("phone_number", session.phoneNumber);
            params.put("api_version", ShadConfig.API_VERSION);
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad request params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.REQUEST_CODE, params, null);
        session.phoneCodeHash = resp.optString("phone_code_hash", resp.optString("code_hash", ""));
        return session;
    }

    @NonNull
    public static ShadSession signIn(@NonNull Context context, @NonNull ShadSession session, @NonNull String code)
            throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("phone_number", session.phoneNumber);
            params.put("phone_code_hash", session.phoneCodeHash);
            params.put("code", normalizePhone(code));
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad request params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.SIGN_IN, params, session);
        parseLogin(resp, session);
        if (!TextUtils.isEmpty(session.auth)) {
            session.authenticated = true;
            session.loginTime = System.currentTimeMillis();
            try {
                session.save(context);
            } catch (Exception ignore) {
            }
        }
        return session;
    }

    @NonNull
    public static ShadSession twoStepVerify(@NonNull Context context, @NonNull ShadSession session, @NonNull String password)
            throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("password", password);
            params.put("phone_code_hash", session.phoneCodeHash);
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad request params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.TWO_STEP_VERIFY, params, session);
        parseLogin(resp, session);
        if (!TextUtils.isEmpty(session.auth)) {
            session.authenticated = true;
            session.loginTime = System.currentTimeMillis();
            try {
                session.save(context);
            } catch (Exception ignore) {
            }
        }
        return session;
    }

    @Nullable
    public static ShadModels.ShadUser getSelf(@NonNull Context context, @NonNull ShadSession session)
            throws ShadConfig.ShadException {
        JSONObject resp = ShadClient.request(ShadConfig.Method.GET_USER_INFO, new JSONObject(), session);
        return ShadModels.ShadUser.fromJson(resp.optJSONObject("user"));
    }

    /** Map the server login payload onto our session object. Adjust when the live API differs. */
    private static void parseLogin(@NonNull JSONObject resp, @NonNull ShadSession session) {
        session.auth = resp.optString("auth", session.auth);
        session.privateKey = resp.optString("private_key", session.privateKey);
        session.publicKey = resp.optString("public_key", session.publicKey);
        session.userGuid = resp.optString("user_guid", resp.optString("guid", session.userGuid));
        session.deviceGuid = resp.optString("device_guid", session.deviceGuid);
        if (TextUtils.isEmpty(session.deviceGuid)) {
            session.deviceGuid = "xart-" + session.accountId;
        }
    }
}
