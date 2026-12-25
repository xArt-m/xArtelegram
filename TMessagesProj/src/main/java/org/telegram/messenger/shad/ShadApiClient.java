/*
 * xArt Sh — real Shad messenger API client (wire protocol v6).
 *
 * Verified against the reference client implementations (see
 * SHAD_API_MATRIX.md for method-by-method sources):
 *  - DC discovery: GET https://shgetdcmess.iranlms.ir/ returns API/socket maps.
 *  - Requests: POST JSON {api_version:"6", auth|tmp_session, data_enc, sign}
 *    where data_enc = AES-CBC(passphrase(auth)) of {method, input, client},
 *    auth on the wire is decodeAuth(auth), and sign is SHA256withRSA over the
 *    Base64 data_enc string (signed requests only).
 *  - Platform identity: Android / ir.medu.shad (the official Shad Android
 *    package name used by the reference Shad clients).
 *
 * No endpoint, method name, or response field in this file is invented:
 * every method below mirrors a method in the reference implementations.
 * Nothing here talks to Telegram/MTProto.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Per-account Shad API client. One instance per connected Shad account. */
public final class ShadApiClient {

    public static final String SHAD_DC_URL = "https://shgetdcmess.iranlms.ir/";
    public static final String SHAD_STORAGE_PREFIX = "shstorage";
    public static final String USER_AGENT = "okhttp/3.12.1";

    public interface ProgressCallback {
        void onProgress(long total, long done);
    }

    public static final class ShadApiException extends Exception {
        public final String statusDet;

        public ShadApiException(String statusDet, String message) {
            super(message);
            this.statusDet = statusDet;
        }
    }

    // Session state (set after signIn or restored from SecureSessionStore).
    private String auth;
    private String privateKeyPkcs8B64;
    private String guid;
    private String phoneNumber;

    // Temporary (pre-login) session token.
    private final String tmpAuth = ShadCipher.newSecret(32);

    // Keys generated for an in-progress signIn.
    private KeyPair pendingKeyPair;

    // Discovered endpoints.
    private String apiUrl;
    private String wssUrl;
    private final List<String> apiCandidates = new ArrayList<>();

    private final Random random = new Random();

    // ---------- session accessors ----------

    public synchronized String getAuth() {
        return auth;
    }

    public synchronized void setAuth(String auth) {
        this.auth = auth;
    }

    public synchronized String getGuid() {
        return guid;
    }

    public synchronized void setGuid(String guid) {
        this.guid = guid;
    }

    public synchronized String getPhoneNumber() {
        return phoneNumber;
    }

    public synchronized void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

    public synchronized String getPrivateKeyPkcs8B64() {
        return privateKeyPkcs8B64;
    }

    public synchronized JSONObject snapshotSessionJson() throws Exception {
        JSONObject session = new JSONObject();
        session.put("auth", auth == null ? JSONObject.NULL : auth);
        session.put("guid", guid == null ? JSONObject.NULL : guid);
        session.put("phone", phoneNumber == null ? JSONObject.NULL : phoneNumber);
        session.put("private_key_pkcs8_b64",
                privateKeyPkcs8B64 == null ? JSONObject.NULL : privateKeyPkcs8B64);
        session.put("api_version", 6);
        return session;
    }

    public synchronized void restoreSessionJson(JSONObject session) {
        if (session == null) {
            return;
        }
        auth = session.optString("auth", null);
        guid = session.optString("guid", null);
        phoneNumber = session.optString("phone", null);
        privateKeyPkcs8B64 = session.optString("private_key_pkcs8_b64", null);
    }

    public synchronized boolean isLoggedIn() {
        return auth != null && auth.length() == 32 && guid != null;
    }

    // ---------- DC discovery ----------

    /** Discovers Shad API/socket endpoints. Safe to call repeatedly. */
    public synchronized void ensureDcs() throws Exception {
        if (apiUrl != null) {
            return;
        }
        Exception lastError = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                JSONObject root = httpGetJson(SHAD_DC_URL);
                JSONObject data = root.optJSONObject("data");
                if (data == null) {
                    throw new ShadApiException("INVALID_DC_RESPONSE", "DC response has no data object");
                }
                JSONObject apiMap = data.optJSONObject("API");
                if (apiMap == null || apiMap.length() == 0) {
                    throw new ShadApiException("INVALID_DC_RESPONSE", "DC response has no API map");
                }
                apiCandidates.clear();
                String defaultApi = data.optString("default_api", null);
                if (defaultApi != null && apiMap.has(defaultApi)) {
                    apiCandidates.add(withTrailingSlash(apiMap.optString(defaultApi)));
                }
                JSONArray defaults = data.optJSONArray("default_apis");
                if (defaults != null) {
                    for (int i = 0; i < defaults.length(); i++) {
                        String code = defaults.optString(i);
                        if (apiMap.has(code)) {
                            String url = withTrailingSlash(apiMap.optString(code));
                            if (!apiCandidates.contains(url)) {
                                apiCandidates.add(url);
                            }
                        }
                    }
                }
                Iterator<String> keys = apiMap.keys();
                while (keys.hasNext()) {
                    String url = withTrailingSlash(apiMap.optString(keys.next()));
                    if (!apiCandidates.contains(url)) {
                        apiCandidates.add(url);
                    }
                }
                JSONObject socketMap = data.optJSONObject("socket");
                String defaultSocket = data.optString("default_socket", null);
                if (socketMap != null && defaultSocket != null) {
                    wssUrl = socketMap.optString(defaultSocket, null);
                }
                if (!apiCandidates.isEmpty()) {
                    apiUrl = apiCandidates.get(0);
                    return;
                }
                throw new ShadApiException("INVALID_DC_RESPONSE", "DC response has no API endpoints");
            } catch (Exception e) {
                lastError = e;
                Thread.sleep(1000L * (attempt + 1));
            }
        }
        throw lastError == null ? new ShadApiException("DC_DISCOVERY_FAILED", "DC discovery failed") : lastError;
    }

    public synchronized String getWssUrl() {
        return wssUrl;
    }

    private static String withTrailingSlash(String url) {
        if (url == null) {
            return null;
        }
        return url.endsWith("/") ? url : url + "/";
    }

    // ---------- core request ----------

    /**
     * Sends one encrypted Shad API request.
     *
     * @param method      wire method name, e.g. "sendMessage"
     * @param input       method input object (may be null)
     * @param tmpSession  true before login (sendCode/signIn)
     * @return the response "data" object (empty object when Shad returns none)
     */
    public synchronized JSONObject request(String method, JSONObject input, boolean tmpSession) throws Exception {
        ensureDcs();
        String effectiveAuth = tmpSession ? tmpAuth : auth;
        if (effectiveAuth == null || effectiveAuth.length() != 32) {
            throw new ShadApiException("NOT_LOGGED_IN", "No valid Shad session for method " + method);
        }
        String key = ShadCipher.passphrase(effectiveAuth);

        JSONObject inner = new JSONObject();
        inner.put("method", method);
        inner.put("input", input == null ? new JSONObject() : input);
        inner.put("client", platformJson());
        String dataEnc = ShadCipher.encrypt(inner.toString(), key);

        JSONObject envelope = new JSONObject();
        envelope.put("api_version", "6");
        if (tmpSession) {
            envelope.put("tmp_session", effectiveAuth);
        } else {
            envelope.put("auth", ShadCipher.decodeAuth(effectiveAuth));
        }
        envelope.put("data_enc", dataEnc);
        if (!tmpSession) {
            if (privateKeyPkcs8B64 == null) {
                throw new ShadApiException("NO_PRIVATE_KEY", "Session has no RSA private key");
            }
            PrivateKey privateKey = ShadCipher.privateKeyFromPkcs8B64(privateKeyPkcs8B64);
            envelope.put("sign", ShadCipher.sign(privateKey, dataEnc));
        }

        Exception lastError = null;
        List<String> candidates = new ArrayList<>(apiCandidates);
        if (apiUrl != null && !candidates.contains(apiUrl)) {
            candidates.add(0, apiUrl);
        }
        for (String candidate : candidates) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    JSONObject result = httpPostJson(candidate, envelope);
                    apiUrl = candidate;
                    return unwrapResult(result, key);
                } catch (ShadApiException e) {
                    // Server-side rejection (auth, invalid input, ...): do not
                    // retry on other DCs and never fabricate a success.
                    throw e;
                } catch (Exception e) {
                    lastError = e;
                    Thread.sleep(700L * (attempt + 1));
                }
            }
        }
        throw lastError == null
                ? new ShadApiException("NETWORK_ERROR", "Request failed: " + method)
                : lastError;
    }

    private JSONObject unwrapResult(JSONObject result, String key) throws Exception {
        JSONObject node = result;
        String dataEnc = node.optString("data_enc", null);
        if (dataEnc != null && !dataEnc.isEmpty()) {
            node = new JSONObject(ShadCipher.decrypt(dataEnc, key));
        }
        String status = node.optString("status", null);
        String statusDet = node.optString("status_det", null);
        if (status != null || statusDet != null) {
            if ("OK".equals(status) && "OK".equals(statusDet)) {
                JSONObject data = node.optJSONObject("data");
                return data == null ? new JSONObject() : data;
            }
            String effectiveDet = statusDet != null ? statusDet : (status != null ? status : "ERROR");
            throw new ShadApiException(effectiveDet,
                    "Shad error " + effectiveDet + ": " + node.optString("message", ""));
        }
        JSONObject data = node.optJSONObject("data");
        return data == null ? node : data;
    }

    private JSONObject platformJson() {
        JSONObject client = new JSONObject();
        try {
            client.put("app_name", "Main");
            client.put("app_version", new SimpleDateFormat("yy.MM.dd", Locale.US).format(new Date()));
            client.put("platform", "Android");
            client.put("package", "ir.medu.shad");
            client.put("lang_code", "fa");
        } catch (Exception ignored) {
        }
        return client;
    }

    // ---------- authentication ----------

    /** Starts the server-side login flow: requests an SMS/internal/call code. */
    public JSONObject sendCode(String phoneE164, String passKey) throws Exception {
        JSONObject input = new JSONObject();
        input.put("phone_number", phoneE164);
        input.put("pass_key", passKey == null ? JSONObject.NULL : passKey);
        input.put("send_type", "SMS");
        return request("sendCode", input, true);
    }

    /** Generates the RSA keypair used by the next signIn call. */
    public synchronized String newLoginPublicKey() throws Exception {
        pendingKeyPair = ShadCipher.generateKeyPair();
        return ShadCipher.publicKeyForSignIn(pendingKeyPair.getPublic());
    }

    /**
     * Completes login. On success this client adopts the decrypted auth token
     * and private key (keep pendingKeyPair only until here).
     */
    public synchronized JSONObject signIn(String phoneE164, String phoneCode,
                                          String phoneCodeHash) throws Exception {
        if (pendingKeyPair == null) {
            throw new ShadApiException("NO_PENDING_KEY", "Call newLoginPublicKey() before signIn()");
        }
        JSONObject input = new JSONObject();
        input.put("phone_number", phoneE164);
        input.put("phone_code", phoneCode);
        input.put("phone_code_hash", phoneCodeHash);
        input.put("public_key", ShadCipher.publicKeyForSignIn(pendingKeyPair.getPublic()));
        JSONObject data = request("signIn", input, true);

        String encryptedAuth = data.optString("auth", null);
        if (encryptedAuth == null || encryptedAuth.isEmpty()) {
            throw new ShadApiException("SIGN_IN_NO_AUTH", "signIn response contains no auth token");
        }
        String decryptedAuth = ShadCipher.decryptAuth(pendingKeyPair.getPrivate(), encryptedAuth);
        this.auth = decryptedAuth;
        this.phoneNumber = phoneE164;
        this.privateKeyPkcs8B64 = ShadCipher.base64Encode(pendingKeyPair.getPrivate().getEncoded());
        pendingKeyPair = null;
        String maybeGuid = data.optString("user_guid", null);
        if (maybeGuid != null && !maybeGuid.isEmpty()) {
            this.guid = maybeGuid;
        }
        return data;
    }

    /** getUserInfo for self (input {}) — used to validate/restore a session. */
    public JSONObject getMe() throws Exception {
        return request("getUserInfo", new JSONObject(), false);
    }

    public JSONObject getUserInfo(String userGuid) throws Exception {
        JSONObject input = new JSONObject();
        if (userGuid != null) {
            input.put("user_guid", userGuid);
        }
        return request("getUserInfo", input, false);
    }

    // ---------- chats ----------

    /** One page of getChats. */
    public JSONObject getChatsPage(String startId) throws Exception {
        JSONObject input = new JSONObject();
        input.put("start_id", startId == null ? JSONObject.NULL : startId);
        return request("getChats", input, false);
    }

    /** All chats of this account (paginated, de-duplicated by object_guid). */
    public List<JSONObject> getAllChats() throws Exception {
        List<JSONObject> all = new ArrayList<>();
        java.util.Set<String> seenGuids = new java.util.HashSet<>();
        String startId = null;
        while (true) {
            JSONObject data = getChatsPage(startId);
            JSONArray chats = data.optJSONArray("chats");
            if (chats == null || chats.length() == 0) {
                break;
            }
            for (int i = 0; i < chats.length(); i++) {
                JSONObject chat = chats.optJSONObject(i);
                if (chat == null) {
                    continue;
                }
                String guid = chat.optString("object_guid", null);
                if (guid != null && !seenGuids.add(guid)) {
                    continue;
                }
                all.add(chat);
            }
            if (!data.optBoolean("has_continue", false)) {
                break;
            }
            String next = data.optString("next_start_id", null);
            if (next == null || next.isEmpty() || next.equals(startId)) {
                break;
            }
            startId = next;
        }
        return all;
    }

    public JSONObject getChatsUpdates(long stateEpochSeconds) throws Exception {
        JSONObject input = new JSONObject();
        input.put("state", stateEpochSeconds);
        return request("getChatsUpdates", input, false);
    }

    public JSONObject getMessagesUpdates(String chatGuid, long stateEpochSeconds) throws Exception {
        JSONObject input = new JSONObject();
        input.put("object_guid", chatGuid);
        input.put("state", stateEpochSeconds);
        return request("getMessagesUpdates", input, false);
    }

    // ---------- messages ----------

    /** One page of getMessages (limit is fixed to 25 by the reference client). */
    public JSONObject getMessagesPage(String chatGuid, String sort,
                                      String maxId, String minId, String filterType) throws Exception {
        JSONObject input = new JSONObject();
        input.put("object_guid", chatGuid);
        input.put("sort", sort == null ? "FromMax" : sort);
        input.put("limit", 25);
        if (maxId != null) {
            input.put("max_id", maxId);
        }
        if (minId != null) {
            input.put("min_id", minId);
        }
        if (filterType != null) {
            input.put("filter_type", filterType);
        }
        return request("getMessages", input, false);
    }

    /** Newest-first history page walk used by sync (bounded by maxMessages). */
    public List<JSONObject> getRecentMessages(String chatGuid, int maxMessages) throws Exception {
        List<JSONObject> all = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        String maxId = null;
        while (all.size() < maxMessages) {
            JSONObject data = getMessagesPage(chatGuid, "FromMax", maxId, null, null);
            JSONArray messages = data.optJSONArray("messages");
            if (messages == null || messages.length() == 0) {
                break;
            }
            for (int i = 0; i < messages.length(); i++) {
                JSONObject msg = messages.optJSONObject(i);
                if (msg == null) {
                    continue;
                }
                String id = msg.optString("message_id", null);
                if (id != null && !seen.add(id)) {
                    continue;
                }
                all.add(msg);
                if (all.size() >= maxMessages) {
                    break;
                }
            }
            if (!data.optBoolean("has_continue", false)) {
                break;
            }
            String next = data.optString("new_max_id", null);
            if (next == null || next.isEmpty() || next.equals(maxId)) {
                break;
            }
            maxId = next;
        }
        return all;
    }

    public JSONObject sendTextMessage(String chatGuid, String text, String replyToMessageId) throws Exception {
        if (text == null || text.trim().isEmpty()) {
            throw new ShadApiException("INVALID_INPUT", "text must be non-empty");
        }
        JSONObject input = new JSONObject();
        input.put("object_guid", chatGuid);
        if (replyToMessageId != null) {
            input.put("reply_to_message_id", replyToMessageId);
        }
        input.put("rnd", 100000 + random.nextInt(900000));
        input.put("text", text);
        return request("sendMessage", input, false);
    }

    /** sendMessage with a pre-uploaded file object ({@code file_inline}). */
    public JSONObject sendFileMessage(String chatGuid, JSONObject fileInline,
                                      String text, String replyToMessageId) throws Exception {
        JSONObject input = new JSONObject();
        input.put("object_guid", chatGuid);
        if (replyToMessageId != null) {
            input.put("reply_to_message_id", replyToMessageId);
        }
        input.put("rnd", 100000 + random.nextInt(900000));
        if (text != null && !text.isEmpty()) {
            input.put("text", text);
        }
        input.put("file_inline", fileInline);
        return request("sendMessage", input, false);
    }

    public JSONObject editMessage(String chatGuid, String messageId, String text) throws Exception {
        JSONObject input = new JSONObject();
        input.put("object_guid", chatGuid);
        input.put("message_id", messageId);
        input.put("text", text);
        return request("editMessage", input, false);
    }

    /** @param type "Global" | "Local" | "Scheduled" */
    public JSONObject deleteMessages(String chatGuid, List<String> messageIds, String type) throws Exception {
        JSONObject input = new JSONObject();
        input.put("object_guid", chatGuid);
        JSONArray ids = new JSONArray();
        for (String id : messageIds) {
            ids.put(id);
        }
        input.put("message_ids", ids);
        input.put("type", type == null ? "Global" : type);
        return request("deleteMessages", input, false);
    }

    public JSONObject forwardMessages(String fromChatGuid, String toChatGuid,
                                      List<String> messageIds, boolean hideAuthor) throws Exception {
        JSONObject input = new JSONObject();
        input.put("from_object_guid", fromChatGuid);
        input.put("to_object_guid", toChatGuid);
        input.put("drop_author", hideAuthor);
        JSONArray ids = new JSONArray();
        for (String id : messageIds) {
            ids.put(id);
        }
        input.put("message_ids", ids);
        input.put("rnd", 100000 + random.nextInt(900000));
        return request("forwardMessages", input, false);
    }

    /** @param action "Pin" | "Unpin" */
    public JSONObject setPinMessage(String chatGuid, String messageId, String action) throws Exception {
        JSONObject input = new JSONObject();
        input.put("object_guid", chatGuid);
        input.put("message_id", messageId);
        input.put("action", action);
        return request("setPinMessage", input, false);
    }

    /**
     * Real server-side reaction. The returned JSONObject is the server
     * response; callers must update UI only after this returns successfully.
     */
    public JSONObject actionOnMessageReaction(String chatGuid, String messageId,
                                              String reactionId, boolean add) throws Exception {
        JSONObject input = new JSONObject();
        input.put("object_guid", chatGuid);
        input.put("message_id", messageId);
        input.put("reaction_id", reactionId);
        input.put("action", add ? "Add" : "Remove");
        return request("actionOnMessageReaction", input, false);
    }

    /** seenChats with a {chatGuid: lastSeenMessageId} map. */
    public JSONObject markSeen(String chatGuid, String messageId) throws Exception {
        JSONObject seenList = new JSONObject();
        seenList.put(chatGuid, messageId);
        JSONObject input = new JSONObject();
        input.put("seen_list", seenList);
        return request("seenChats", input, false);
    }

    // ---------- media ----------

    private JSONObject requestSendFile(String fileName, long size, String mime) throws Exception {
        JSONObject input = new JSONObject();
        input.put("file_name", fileName);
        input.put("size", size);
        input.put("mime", mime);
        return request("requestSendFile", input, false);
    }

    /**
     * Uploads a file in 1 MiB chunks (reference protocol) and returns the
     * file object {dc_id, file_id, access_hash_rec, mime, size, file_name}.
     */
    public JSONObject uploadFile(File file, String mime, ProgressCallback progress) throws Exception {
        if (auth == null) {
            throw new ShadApiException("NOT_LOGGED_IN", "uploadFile requires a session");
        }
        String fileName = file.getName();
        String effectiveMime = mime;
        if (effectiveMime == null) {
            int dot = fileName.lastIndexOf('.');
            effectiveMime = dot > 0 ? fileName.substring(dot + 1) : "bin";
        }
        long size = file.length();
        final int chunkSize = 1024 * 1024;

        JSONObject requestData = requestSendFile(fileName, size, effectiveMime);
        String fileId = firstString(requestData, "id", "file_id");
        String dcId = firstString(requestData, "dc_id");
        String uploadUrl = requestData.optString("upload_url", null);
        String accessHashSend = requestData.optString("access_hash_send", null);
        if (fileId == null || uploadUrl == null || accessHashSend == null) {
            throw new ShadApiException("UPLOAD_INIT_FAILED", "requestSendFile response incomplete: " + requestData);
        }

        long done = 0;
        JSONObject lastResponse = new JSONObject();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[chunkSize];
            int index = 0;
            while (true) {
                int read = in.read(buffer);
                if (read <= 0) {
                    break;
                }
                index++;
                int totalParts = (int) Math.max(1, (size + chunkSize - 1) / chunkSize);
                byte[] chunk = read == buffer.length ? buffer : java.util.Arrays.copyOf(buffer, read);
                lastResponse = uploadChunk(uploadUrl, fileId, totalParts, index, accessHashSend, chunk);
                if ("ERROR_TRY_AGAIN".equals(lastResponse.optString("status", null))) {
                    requestData = requestSendFile(fileName, size, effectiveMime);
                    fileId = firstString(requestData, "id", "file_id");
                    dcId = firstString(requestData, "dc_id");
                    uploadUrl = requestData.optString("upload_url", null);
                    accessHashSend = requestData.optString("access_hash_send", null);
                    in.getChannel().position(0);
                    index = 0;
                    done = 0;
                    continue;
                }
                done += read;
                if (progress != null) {
                    progress.onProgress(size, done);
                }
            }
        }

        JSONObject result = new JSONObject();
        result.put("mime", effectiveMime);
        result.put("size", size);
        result.put("dc_id", dcId == null ? JSONObject.NULL : Long.parseLong(dcId));
        result.put("file_id", fileId == null ? JSONObject.NULL : Long.parseLong(fileId));
        result.put("file_name", fileName);
        String accessHashRec = lastResponse.optString("access_hash_rec", null);
        if (accessHashRec == null) {
            accessHashRec = requestData.optString("access_hash_rec", null);
        }
        result.put("access_hash_rec", accessHashRec == null ? JSONObject.NULL : accessHashRec);
        return result;
    }

    private JSONObject uploadChunk(String uploadUrl, String fileId, int totalParts, int partNumber,
                                   String accessHashSend, byte[] chunk) throws Exception {
        Exception lastError = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(uploadUrl).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                conn.setDoOutput(true);
                conn.setRequestProperty("auth", auth);
                conn.setRequestProperty("file-id", fileId);
                conn.setRequestProperty("total-part", String.valueOf(totalParts));
                conn.setRequestProperty("part-number", String.valueOf(partNumber));
                conn.setRequestProperty("chunk-size", String.valueOf(chunk.length));
                conn.setRequestProperty("access-hash-send", accessHashSend);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(chunk);
                }
                int code = conn.getResponseCode();
                String body = readBody(conn, code);
                conn.disconnect();
                if (code >= 500) {
                    throw new ShadApiException("UPLOAD_SERVER_ERROR", "Upload chunk HTTP " + code);
                }
                return body.isEmpty() ? new JSONObject() : new JSONObject(body);
            } catch (ShadApiException e) {
                lastError = e;
            } catch (Exception e) {
                lastError = e;
            }
            Thread.sleep(800L * (attempt + 1));
        }
        throw lastError == null ? new ShadApiException("UPLOAD_FAILED", "Upload chunk failed") : lastError;
    }

    /** Downloads a Shad file range-by-range (GetFile.ashx protocol). */
    public void downloadFile(long dcId, long fileId, String accessHashRec, long size,
                             File outFile, ProgressCallback progress) throws Exception {
        if (auth == null) {
            throw new ShadApiException("NOT_LOGGED_IN", "downloadFile requires a session");
        }
        String baseUrl = "https://" + SHAD_STORAGE_PREFIX + dcId + ".iranlms.ir/GetFile.ashx";
        final int chunk = 131072;
        try (FileOutputStream out = new FileOutputStream(outFile)) {
            for (long start = 0; start < size; start += chunk) {
                long end = Math.min(start + chunk, size) - 1;
                byte[] data = fetchChunk(baseUrl, fileId, accessHashRec, start, end);
                if (data.length == 0) {
                    break;
                }
                out.write(data);
                if (progress != null) {
                    progress.onProgress(size, end + 1);
                }
            }
        }
    }

    private byte[] fetchChunk(String baseUrl, long fileId, String accessHashRec,
                              long start, long end) throws Exception {
        Exception lastError = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(baseUrl).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                conn.setDoOutput(true);
                conn.setRequestProperty("auth", auth);
                conn.setRequestProperty("access-hash-rec", accessHashRec);
                conn.setRequestProperty("file-id", String.valueOf(fileId));
                conn.setRequestProperty("user-agent", USER_AGENT);
                conn.setRequestProperty("start-index", String.valueOf(start));
                conn.setRequestProperty("last-index", String.valueOf(end));
                conn.setRequestProperty("Content-Length", "0");
                int code = conn.getResponseCode();
                if (code == 200) {
                    try (InputStream in = conn.getInputStream()) {
                        byte[] data = readAll(in);
                        conn.disconnect();
                        return data;
                    }
                }
                String body = readBody(conn, code);
                conn.disconnect();
                if (code >= 500) {
                    throw new ShadApiException("DOWNLOAD_SERVER_ERROR", "Download HTTP " + code);
                }
                throw new ShadApiException("DOWNLOAD_FAILED",
                        "Download chunk HTTP " + code + ": " + body);
            } catch (ShadApiException e) {
                lastError = e;
                if (lastError instanceof ShadApiException
                        && "DOWNLOAD_FAILED".equals(((ShadApiException) lastError).statusDet)) {
                    break;
                }
            } catch (Exception e) {
                lastError = e;
            }
            Thread.sleep(800L * (attempt + 1));
        }
        throw lastError == null ? new ShadApiException("DOWNLOAD_FAILED", "Download failed") : lastError;
    }

    // ---------- HTTP helpers ----------

    private JSONObject httpGetJson(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("user-agent", USER_AGENT);
        conn.setRequestProperty("content-type", "application/json");
        int code = conn.getResponseCode();
        String body = readBody(conn, code);
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new ShadApiException("HTTP_" + code, "GET " + url + " -> " + code + ": " + body);
        }
        return new JSONObject(body);
    }

    private JSONObject httpPostJson(String url, JSONObject payload) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setDoOutput(true);
        conn.setRequestProperty("user-agent", USER_AGENT);
        conn.setRequestProperty("content-type", "application/json");
        conn.setRequestProperty("connection", "keep-alive");
        byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        conn.setRequestProperty("Content-Length", String.valueOf(bytes.length));
        try (OutputStream out = conn.getOutputStream()) {
            out.write(bytes);
        }
        int code = conn.getResponseCode();
        String body = readBody(conn, code);
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new ShadApiException("HTTP_" + code, "POST " + url + " -> " + code + ": " + body);
        }
        return new JSONObject(body);
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int read;
        while ((read = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private static String readBody(HttpURLConnection conn, int code) throws Exception {
        InputStream in = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
        if (in == null) {
            return "";
        }
        try (InputStream closeable = in) {
            return new String(readAll(closeable), StandardCharsets.UTF_8);
        }
    }

    private static String firstString(JSONObject obj, String... keys) {
        for (String key : keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                return obj.optString(key, null);
            }
        }
        return null;
    }
}
