/*
 * Shad v6 API adapter for xArt Sh.
 * This adapter follows a community reverse-engineered reference, not an official SDK.
 * Live account operations remain unverified in this environment; see SHAD_API_STATUS_FA.md.
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.telegram.messenger.shad;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.utils.ShadTextUtils;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Synchronous adapter based on public community documentation for the Shad web client, not an
 * official SDK. Network calls must run on a worker thread. Each instance is bound to one Shad session.
 */
public final class ShadApiClient {
    private static final String WEB_APP_VERSION = "4.4.26";
    private static final String WEB_CLIENT_VERSION = "WB_" + WEB_APP_VERSION;

    private final ShadSession session;
    private final ShadApiTransport transport;
    private final PrivateKey privateKey;

    public static final class LoginChallenge {
        private final String phoneNumber;
        private final String temporarySession;
        private final String phoneCodeHash;
        private final String publicKey;
        private final KeyPair keyPair;
        private final ShadApiTransport transport;

        private LoginChallenge(String phoneNumber, String temporarySession, String phoneCodeHash,
                               String publicKey, KeyPair keyPair, ShadApiTransport transport) {
            this.phoneNumber = phoneNumber;
            this.temporarySession = temporarySession;
            this.phoneCodeHash = phoneCodeHash;
            this.publicKey = publicKey;
            this.keyPair = keyPair;
            this.transport = transport;
        }

        public String getMaskedPhoneNumber() {
            if (phoneNumber.length() < 7) {
                return phoneNumber;
            }
            return phoneNumber.substring(0, 4) + "••••" + phoneNumber.substring(phoneNumber.length() - 3);
        }
    }

    private ShadApiClient(ShadSession session, ShadApiTransport transport)
            throws GeneralSecurityException {
        this.session = session;
        this.transport = transport;
        this.privateKey = ShadApiCrypto.privateKeyFromStorage(session.privateKeyBase64);
    }

    /** Reopens an encrypted session; call on a worker thread because DC discovery performs I/O. */
    public static ShadApiClient fromSession(ShadSession session)
            throws IOException, GeneralSecurityException {
        if (session == null) {
            throw new IllegalArgumentException("A Shad session is required");
        }
        return new ShadApiClient(session, ShadApiTransport.discover());
    }

    public static LoginChallenge requestSmsCode(String enteredPhoneNumber) throws IOException, GeneralSecurityException {
        String phoneNumber = normalizePhoneForApi(enteredPhoneNumber);
        ShadApiTransport transport = ShadApiTransport.discover();
        KeyPair keyPair = ShadApiCrypto.generateLoginKeyPair();
        String temporarySession = ShadApiCrypto.newTemporarySession();
        String publicKey = ShadApiCrypto.publicKeyForServer(keyPair);

        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", phoneNumber);
            input.put("send_type", "SMS");
            input.put("public_key", publicKey);
        } catch (JSONException e) {
            throw new IOException("Could not create Shad login request", e);
        }

        JSONObject response = transport.call("sendCode", input, temporarySession,
                null, null, temporarySession);
        String codeHash = response.optString("phone_code_hash", "");
        if (TextUtils.isEmpty(codeHash)) {
            throw new ShadApiException("INVALID_RESPONSE", "Shad did not return a phone code challenge");
        }
        return new LoginChallenge(phoneNumber, temporarySession, codeHash, publicKey, keyPair, transport);
    }

    /** Verifies the code and registers the device before returning a persistable account session. */
    public static ShadSession verifySmsCode(LoginChallenge challenge, String code)
            throws IOException, GeneralSecurityException {
        if (challenge == null || TextUtils.isEmpty(code)) {
            throw new IllegalArgumentException("A pending Shad login challenge and SMS code are required");
        }
        String normalizedCode = ShadTextUtils.toLatinDigits(code).replaceAll("[^0-9]", "");
        if (normalizedCode.isEmpty()) {
            throw new IllegalArgumentException("SMS code must contain digits");
        }

        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", challenge.phoneNumber);
            input.put("phone_code_hash", challenge.phoneCodeHash);
            input.put("phone_code", normalizedCode);
            input.put("public_key", challenge.publicKey);
        } catch (JSONException e) {
            throw new IOException("Could not create Shad verification request", e);
        }

        JSONObject result = challenge.transport.call("signIn", input, challenge.temporarySession,
                null, null, challenge.temporarySession);
        String encryptedAuth = result.optString("auth", "");
        if (TextUtils.isEmpty(encryptedAuth)) {
            throw new ShadApiException("INVALID_RESPONSE", "Shad did not return a session token");
        }
        String authToken = ShadApiCrypto.decryptLoginAuth(encryptedAuth, challenge.keyPair.getPrivate());
        if (authToken.length() < 32) {
            throw new ShadApiException("INVALID_RESPONSE", "Shad returned an invalid session token");
        }

        String deviceHash = ShadApiCrypto.newDeviceHash();
        JSONObject user = result.optJSONObject("user");
        String userGuid = user == null ? "" : user.optString("user_guid", "");
        String displayName = user == null ? "" : joinedName(user);
        ShadSession session = new ShadSession(challenge.phoneNumber, authToken,
                ShadApiCrypto.privateKeyForStorage(challenge.keyPair.getPrivate()),
                challenge.transport.getApiUrls().get(0), deviceHash, userGuid, displayName);

        ShadApiClient client = new ShadApiClient(session, challenge.transport);
        client.registerDevice();
        return session;
    }

    /** Returns the authenticated user's profile, or another profile when a supported user GUID is supplied. */
    public JSONObject getUserInfo(String userGuid) throws IOException {
        JSONObject input = new JSONObject();
        try {
            if (!TextUtils.isEmpty(userGuid)) {
                input.put("user_guid", userGuid);
            }
        } catch (JSONException e) {
            throw new IOException("Could not create Shad profile request", e);
        }
        JSONObject result = invoke("getUserInfo", input);
        JSONObject user = result.optJSONObject("user");
        return user == null ? result : user;
    }

    public JSONObject getUserInfo() throws IOException {
        return getUserInfo("");
    }

    /** Fetches a single conversation through the documented getChatsByID wrapper. */
    public JSONObject getChat(String objectGuid) throws IOException {
        if (TextUtils.isEmpty(objectGuid)) {
            throw new IllegalArgumentException("Conversation ID is required");
        }
        JSONObject input = new JSONObject();
        JSONArray objectGuids = new JSONArray();
        objectGuids.put(objectGuid);
        try {
            input.put("object_guids", objectGuids);
        } catch (JSONException e) {
            throw new IOException("Could not create Shad conversation request", e);
        }
        JSONObject result = invoke("getChatsByID", input);
        JSONArray chats = result.optJSONArray("chats");
        if (chats == null || chats.length() == 0) {
            return new JSONObject();
        }
        JSONObject chat = chats.optJSONObject(0);
        return chat == null ? new JSONObject() : chat;
    }

    public JSONObject getContacts(String startId) throws IOException {
        JSONObject input = new JSONObject();
        try {
            if (!TextUtils.isEmpty(startId)) {
                input.put("start_id", startId);
            }
        } catch (JSONException e) {
            throw new IOException("Could not create Shad contacts request", e);
        }
        return invoke("getContacts", input);
    }

    public JSONObject getChats(String startId) throws IOException {
        JSONObject input = new JSONObject();
        try {
            if (!TextUtils.isEmpty(startId)) {
                input.put("start_id", startId);
            }
        } catch (JSONException e) {
            throw new IOException("Could not create Shad chats request", e);
        }
        return invoke("getChats", input);
    }

    /** Reads every available page without imposing a local chat-count cap. */
    public JSONArray getAllChats() throws IOException {
        JSONArray allChats = new JSONArray();
        Set<String> seenChatGuids = new HashSet<>();
        Set<String> seenCursors = new HashSet<>();
        String cursor = "";
        while (true) {
            JSONObject page = getChats(cursor);
            JSONArray chats = page.optJSONArray("chats");
            if (chats != null) {
                for (int i = 0; i < chats.length(); i++) {
                    JSONObject chat = chats.optJSONObject(i);
                    if (chat == null) {
                        continue;
                    }
                    String guid = chat.optString("object_guid", "");
                    if (guid.isEmpty() || seenChatGuids.add(guid)) {
                        allChats.put(chat);
                    }
                }
            }
            String next = nextPageCursor(page, cursor, seenCursors);
            if (next.isEmpty()) {
                return allChats;
            }
            cursor = next;
        }
    }

    /** Reads every available contact page without imposing a local contact-count cap. */
    public JSONArray getAllContacts() throws IOException {
        JSONArray allContacts = new JSONArray();
        Set<String> seenUserGuids = new HashSet<>();
        Set<String> seenCursors = new HashSet<>();
        String cursor = "";
        while (true) {
            JSONObject page = getContacts(cursor);
            JSONArray users = page.optJSONArray("users");
            if (users != null) {
                for (int i = 0; i < users.length(); i++) {
                    JSONObject user = users.optJSONObject(i);
                    if (user == null) {
                        continue;
                    }
                    String guid = user.optString("user_guid", "");
                    if (guid.isEmpty() || seenUserGuids.add(guid)) {
                        allContacts.put(user);
                    }
                }
            }
            String next = nextPageCursor(page, cursor, seenCursors);
            if (next.isEmpty()) {
                return allContacts;
            }
            cursor = next;
        }
    }

    private static String nextPageCursor(JSONObject page, String current, Set<String> seenCursors) {
        if (!page.optBoolean("has_continue")) {
            return "";
        }
        String next = page.optString("next_start_id", "");
        if (next.isEmpty() || next.equals(current) || !seenCursors.add(next)) {
            return "";
        }
        return next;
    }

    public JSONObject getMessages(String objectGuid, String sort, String cursor, int limit) throws IOException {
        return getMessages(objectGuid, sort, cursor, limit, "");
    }

    public JSONObject getMessages(String objectGuid, String sort, String cursor, int limit,
                                  String filterType) throws IOException {
        if (TextUtils.isEmpty(objectGuid)) {
            throw new IllegalArgumentException("Conversation ID is required");
        }
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("sort", "FromMin".equals(sort) ? "FromMin" : "FromMax");
            input.put("limit", Math.max(1, Math.min(limit, 100)));
            if (!TextUtils.isEmpty(cursor)) {
                input.put("max_id", cursor);
            }
            if (!TextUtils.isEmpty(filterType)) {
                input.put("filter_type", filterType);
            }
        } catch (JSONException e) {
            throw new IOException("Could not create Shad message history request", e);
        }
        return invoke("getMessages", input);
    }

    public JSONObject sendMessage(String objectGuid, String text, String replyToMessageId) throws IOException {
        if (TextUtils.isEmpty(objectGuid) || text == null || text.isEmpty()) {
            throw new IllegalArgumentException("Conversation and message text are required");
        }
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("rnd", ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE));
            input.put("text", text);
            if (!TextUtils.isEmpty(replyToMessageId)) {
                input.put("message_id", replyToMessageId);
            }
        } catch (JSONException e) {
            throw new IOException("Could not create Shad send request", e);
        }
        return invoke("sendMessage", input);
    }

    public JSONObject deleteMessages(String objectGuid, String[] messageIds, boolean deleteForAll) throws IOException {
        if (TextUtils.isEmpty(objectGuid) || messageIds == null || messageIds.length == 0) {
            throw new IllegalArgumentException("Conversation and message IDs are required");
        }
        JSONObject input = new JSONObject();
        org.json.JSONArray ids = new org.json.JSONArray();
        try {
            for (String id : messageIds) {
                if (!TextUtils.isEmpty(id)) {
                    ids.put(id);
                }
            }
            if (ids.length() == 0) {
                throw new IllegalArgumentException("At least one message ID is required");
            }
            input.put("object_guid", objectGuid);
            input.put("message_ids", ids);
            input.put("type", deleteForAll ? "Global" : "Local");
        } catch (JSONException e) {
            throw new IOException("Could not create Shad delete request", e);
        }
        return invoke("deleteMessages", input);
    }

    public JSONObject getTwoPasscodeStatus() throws IOException {
        return invoke("getTwoPasscodeStatus", new JSONObject());
    }

    public JSONObject checkTwoPasscode(String password) throws IOException {
        requireText(password, "2-step verification password");
        return invoke("checkTwoPasscode", jsonInput("2FA check", "password", password));
    }

    public JSONObject setupTwoStepVerification(String password, String hint,
                                               String recoveryEmail) throws IOException {
        requireText(password, "2-step verification password");
        requireText(hint, "2-step verification hint");
        JSONObject input = jsonInput("2FA setup", "password", password, "hint", hint);
        if (!TextUtils.isEmpty(recoveryEmail)) {
            put(input, "recovery_email", recoveryEmail, "2FA setup");
        }
        return invoke("setupTwoStepVerification", input);
    }

    public JSONObject changeTwoStepPassword(String password, String newPassword,
                                            String newHint) throws IOException {
        requireText(password, "current 2-step verification password");
        requireText(newPassword, "new 2-step verification password");
        requireText(newHint, "new 2-step verification hint");
        return invoke("changePassword", jsonInput("2FA password update",
                "password", password, "new_password", newPassword, "new_hint", newHint));
    }

    public JSONObject turnOffTwoStep(String password) throws IOException {
        requireText(password, "2-step verification password");
        return invoke("turnOffTwoStep", jsonInput("2FA disable", "password", password));
    }

    public JSONObject abortTwoStepSetup() throws IOException {
        return invoke("abortTwoStepSetup", new JSONObject());
    }

    public JSONObject requestRecoveryEmail(String password, String email) throws IOException {
        requireText(password, "2-step verification password");
        requireText(email, "recovery email");
        return invoke("requestRecoveryEmail", jsonInput("recovery email request",
                "password", password, "recovery_email", email));
    }

    public JSONObject verifyRecoveryEmail(String code, String password) throws IOException {
        requireText(code, "recovery email code");
        JSONObject input = jsonInput("recovery email verification", "code", code);
        if (!TextUtils.isEmpty(password)) {
            put(input, "password", password, "recovery email verification");
        }
        return invoke("verifyRecoveryEmail", input);
    }

    public JSONObject resendRecoveryEmailCode(String password) throws IOException {
        requireText(password, "2-step verification password");
        return invoke("resendCodeRecoveryEmail", jsonInput("recovery email resend", "password", password));
    }

    public JSONObject abortRecoveryEmail(String password) throws IOException {
        requireText(password, "2-step verification password");
        return invoke("abortSetRecoveryEmail", jsonInput("recovery email cancellation", "password", password));
    }

    public JSONObject getMySessions() throws IOException {
        return invoke("getMySessions", new JSONObject());
    }

    public JSONObject terminateSession(String sessionKey) throws IOException {
        requireText(sessionKey, "session key");
        return invoke("terminateSession", jsonInput("session termination", "session_key", sessionKey));
    }

    public JSONObject terminateOtherSessions() throws IOException {
        return invoke("terminateOtherSessions", new JSONObject());
    }

    public JSONObject getUnconfirmedSessions() throws IOException {
        return invoke("getUnconfirmedSessions", new JSONObject());
    }

    public JSONObject actionOnUnconfirmedSession(String sessionKey, String action) throws IOException {
        requireText(sessionKey, "unconfirmed session key");
        if (!"Approve".equals(action) && !"Reject".equals(action)) {
            throw new IllegalArgumentException("Action must be Approve or Reject");
        }
        return invoke("actionOnUnconfirmedSession", jsonInput("unconfirmed session action",
                "unconfirmed_session_key", sessionKey, "action", action));
    }

    private static JSONObject jsonInput(String description, Object... keyValues) throws IOException {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("JSON input fields must be key/value pairs");
        }
        JSONObject input = new JSONObject();
        for (int i = 0; i < keyValues.length; i += 2) {
            if (!(keyValues[i] instanceof String)) {
                throw new IllegalArgumentException("JSON input keys must be strings");
            }
            put(input, (String) keyValues[i], keyValues[i + 1], description);
        }
        return input;
    }

    private static void put(JSONObject input, String name, Object value, String description) throws IOException {
        try {
            input.put(name, value);
        } catch (JSONException e) {
            throw new IOException("Could not create Shad " + description + " request", e);
        }
    }

    private static void requireText(String value, String field) {
        if (TextUtils.isEmpty(value)) {
            throw new IllegalArgumentException(field + " is required");
        }
    }

    /** Internal dispatcher for the public-reference operations above. */
    private JSONObject invoke(String method, JSONObject input) throws IOException {
        try {
            return transport.call(method, input, session.authToken, session.authToken,
                    privateKey, null);
        } catch (IllegalArgumentException e) {
            throw new IOException("Could not prepare Shad request", e);
        }
    }

    private void registerDevice() throws IOException {
        JSONObject input = new JSONObject();
        try {
            input.put("token_type", "Web");
            input.put("token", "");
            input.put("app_version", WEB_CLIENT_VERSION);
            input.put("lang_code", "fa");
            input.put("system_version", "Android");
            input.put("device_model", "xArt Sh");
            input.put("device_hash", session.deviceHash);
        } catch (JSONException e) {
            throw new IOException("Could not create Shad device registration request", e);
        }
        invoke("registerDevice", input);
    }

    private static String normalizePhoneForApi(String phone) {
        if (phone == null) {
            throw new IllegalArgumentException("Phone number is required");
        }
        String digits = ShadTextUtils.toLatinDigits(phone).replaceAll("[^0-9]", "");
        if (digits.startsWith("00")) {
            digits = digits.substring(2);
        }
        if (digits.startsWith("0")) {
            digits = "98" + digits.substring(1);
        } else if (!digits.startsWith("98")) {
            digits = "98" + digits;
        }
        if (digits.length() < 11 || digits.length() > 15) {
            throw new IllegalArgumentException("Enter a valid Shad phone number");
        }
        return digits;
    }

    private static String joinedName(JSONObject user) {
        String first = user.optString("first_name", "").trim();
        String last = user.optString("last_name", "").trim();
        if (first.isEmpty()) {
            return last;
        }
        return last.isEmpty() ? first : String.format(Locale.ROOT, "%s %s", first, last);
    }
}
