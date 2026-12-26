/*
 * xA Sh — Shad media upload/download (API v6).
 *
 * Upload follows the documented reference flow:
 *   1. RPC requestSendFile {file_name, size, mime}
 *      -> {id/file_id, dc_id, upload_url, access_hash_send}
 *   2. Chunked POSTs to <upload_url>/UploadFile.ashx (128 KiB chunks) with
 *      headers auth / file-id / access-hash-send / chunk-size / part-number /
 *      total-part. NOT_REGISTERED triggers device re-registration + a fresh
 *      slot, exactly like the reference client.
 *   3. Final chunk returns access_hash_rec; the resulting file_inline
 *      {dc_id, file_id, file_name, size, mime, access_hash_rec, type, is_spoil}
 *      is attached via sendMessage.
 *
 * Download follows the documented reference flow:
 *   GET https://shadmessenger<dc_id>.iranlms.ir/GetFile.ashx in 128 KiB
 *   range chunks with headers auth / file-id / access-hash-rec /
 *   start-index / last-index.
 *
 * Documented-but-untested until verified on a live account
 * (see API_DOCUMENTATION.md).
 */

package org.telegram.messenger.shad;

import android.text.TextUtils;
import android.webkit.MimeTypeMap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ShadMedia {

    private static final int CHUNK_SIZE = 131072;
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 60000;

    public interface Progress {
        void onProgress(long doneBytes, long totalBytes);
    }

    /** Reference to an uploaded file, as needed by file_inline download/send. */
    public static final class FileRef {
        public long dcId;
        public String fileId;
        public String accessHashRec;
        public long size;
        public String mime;
        public String fileName;

        @NonNull
        public JSONObject toFileInline(@NonNull String type) {
            JSONObject o = new JSONObject();
            try {
                o.put("dc_id", dcId);
                o.put("file_id", parseIdOrString(fileId));
                o.put("file_name", fileName);
                o.put("size", size);
                o.put("mime", mime);
                o.put("access_hash_rec", accessHashRec);
                o.put("type", type);
                o.put("is_spoil", false);
            } catch (Exception ignore) {
            }
            return o;
        }
    }

    private static Object parseIdOrString(@Nullable String id) {
        if (id == null) {
            return "";
        }
        try {
            return Long.parseLong(id);
        } catch (Exception e) {
            return id;
        }
    }

    private ShadMedia() {
    }

    @Nullable
    private static String guessMime(@NonNull File file, @Nullable String mimeType) {
        if (!TextUtils.isEmpty(mimeType)) {
            return mimeType;
        }
        String ext = "";
        int dot = file.getName().lastIndexOf('.');
        if (dot >= 0) {
            ext = file.getName().substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return mime != null ? mime : "application/octet-stream";
    }

    /** Upload a file and return its FileRef (dc/file/access-hash triple). */
    @NonNull
    public static FileRef uploadFile(@NonNull ShadAccount account, @NonNull File file, @Nullable String mimeType,
                                     @Nullable Progress progress) throws ShadConfig.ShadException {
        String mime = guessMime(file, mimeType);
        long size = file.length();

        JSONObject slot = requestSendFileSlot(account, file.getName(), size, mime);
        String uploadUrl = normalizeUploadUrl(slot.optString("upload_url", ""));
        String fileId = firstNonEmpty(slot, "id", "file_id");
        String accessHashSend = slot.optString("access_hash_send", "");
        long dcId = parseLong(slot.optString("dc_id", "0"));
        if (TextUtils.isEmpty(uploadUrl) || TextUtils.isEmpty(fileId) || TextUtils.isEmpty(accessHashSend)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "upload slot incomplete: " + ShadClient.truncate(slot.toString()), null);
        }

        long totalParts = size > 0 ? (size + CHUNK_SIZE - 1) / CHUNK_SIZE : 1;
        JSONObject lastResp = null;
        boolean reRegistered = false;

        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buffer = new byte[CHUNK_SIZE];
            long sent = 0;
            for (long part = 1; part <= totalParts; part++) {
                int read = readFully(fis, buffer);
                if (read <= 0 && size > 0) {
                    break;
                }
                byte[] chunk = read == buffer.length ? buffer : java.util.Arrays.copyOf(buffer, Math.max(read, 0));
                while (true) {
                    try {
                        lastResp = uploadChunkWithAuthFallback(account, uploadUrl, fileId, accessHashSend,
                                chunk, part, totalParts);
                        break;
                    } catch (ShadConfig.ShadException e) {
                        if (!reRegistered && e.serverStatus != null && e.serverStatus.contains("NOT_REGISTERED")) {
                            reRegistered = true;
                            try {
                                ShadClient.request(ShadConfig.Method.REGISTER_DEVICE, ShadAuth.deviceInput(), account.session);
                            } catch (Exception ignore) {
                            }
                            JSONObject fresh = requestSendFileSlot(account, file.getName(), size, mime);
                            String freshUrl = normalizeUploadUrl(fresh.optString("upload_url", ""));
                            String freshId = firstNonEmpty(fresh, "id", "file_id");
                            String freshHash = fresh.optString("access_hash_send", "");
                            if (!TextUtils.isEmpty(freshUrl)) uploadUrl = freshUrl;
                            if (!TextUtils.isEmpty(freshId)) fileId = freshId;
                            if (!TextUtils.isEmpty(freshHash)) accessHashSend = freshHash;
                            continue;
                        }
                        throw e;
                    }
                }
                sent += Math.max(read, 0);
                if (progress != null) {
                    progress.onProgress(sent, size);
                }
            }
        } catch (ShadConfig.ShadException e) {
            throw e;
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.NETWORK, "upload failed: " + e.getMessage(), null);
        }

        JSONObject respData = lastResp != null ? lastResp.optJSONObject("data") : null;
        JSONObject src = respData != null ? respData : lastResp;
        String accessHashRec = src != null ? src.optString("access_hash_rec", "") : "";
        if (TextUtils.isEmpty(accessHashRec)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "upload did not return access_hash_rec: " + ShadClient.truncate(String.valueOf(lastResp)), null);
        }

        FileRef ref = new FileRef();
        ref.dcId = dcId;
        ref.fileId = fileId;
        ref.accessHashRec = accessHashRec;
        ref.size = size;
        ref.mime = mime;
        ref.fileName = file.getName();
        return ref;
    }

    /** Attach a previously uploaded file to a message in a chat. */
    @NonNull
    public static ShadModels.ShadMessage sendUploadedFile(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                          @NonNull FileRef ref, @NonNull String type,
                                                          @Nullable String caption, @Nullable String replyToMessageId)
            throws ShadConfig.ShadException {
        return ShadMessaging.sendFileInline(account, chatGuid, ref.toFileInline(type), caption, replyToMessageId);
    }

    /** Download a file by FileRef into dest (chunked GetFile.ashx). */
    public static void downloadFile(@NonNull ShadAccount account, @NonNull FileRef ref, @NonNull File dest,
                                    @Nullable Progress progress) throws ShadConfig.ShadException {
        downloadRange(account, ref.dcId, ref.fileId, ref.accessHashRec, ref.size, dest, progress);
    }

    /** Download the file attached to a received ShadMessage. */
    public static void downloadFile(@NonNull ShadAccount account, @NonNull ShadModels.ShadMessage msg, @NonNull File dest,
                                    @Nullable Progress progress) throws ShadConfig.ShadException {
        downloadRange(account, parseLong(msg.dcId), msg.fileId, msg.accessHashRec, msg.fileSize, dest, progress);
    }

    private static void downloadRange(@NonNull ShadAccount account, long dcId, @Nullable String fileId,
                                      @Nullable String accessHashRec, long size, @NonNull File dest,
                                      @Nullable Progress progress) throws ShadConfig.ShadException {
        if (TextUtils.isEmpty(fileId) || TextUtils.isEmpty(accessHashRec)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "file_inline incomplete for download", null);
        }
        String urlStr = "https://shadmessenger" + dcId + ".iranlms.ir/GetFile.ashx";
        try (OutputStream os = new FileOutputStream(dest)) {
            if (size <= 0) {
                long written = downloadChunk(account, urlStr, fileId, accessHashRec, 0, 0, os);
                if (progress != null) {
                    progress.onProgress(written, written);
                }
                return;
            }
            long done = 0;
            for (long start = 0; start < size; start += CHUNK_SIZE) {
                long last = Math.min(start + CHUNK_SIZE, size);
                done += downloadChunk(account, urlStr, fileId, accessHashRec, start, last, os);
                if (progress != null) {
                    progress.onProgress(done, size);
                }
            }
        } catch (ShadConfig.ShadException e) {
            throw e;
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.NETWORK, "download failed: " + e.getMessage(), null);
        }
    }

    private static long downloadChunk(@NonNull ShadAccount account, @NonNull String urlStr,
                                      @NonNull String fileId, @NonNull String accessHashRec,
                                      long startIndex, long lastIndex, @NonNull OutputStream out)
            throws ShadConfig.ShadException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("auth", account.session.auth != null ? account.session.auth : "");
            conn.setRequestProperty("file-id", fileId);
            conn.setRequestProperty("access-hash-rec", accessHashRec);
            conn.setRequestProperty("start-index", String.valueOf(startIndex));
            conn.setRequestProperty("last-index", String.valueOf(lastIndex));
            conn.setRequestProperty("client-app-version", ShadConfig.CLIENT_APP_VERSION);
            conn.setRequestProperty("client-platform", "Android");
            conn.setRequestProperty("client-app-name", ShadConfig.CLIENT_APP_NAME);
            conn.setRequestProperty("client-package", "com.xart.sh.manager");
            if (!TextUtils.isEmpty(account.session.userGuid)) {
                conn.setRequestProperty("client-user-guid", account.session.userGuid);
            }
            conn.setRequestProperty("User-Agent", "xA-Sh/" + ShadConfig.APP_VERSION);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new ShadConfig.ShadException(ShadClient.kindForHttp(code),
                        "download HTTP " + code, String.valueOf(code));
            }
            long written = 0;
            try (InputStream is = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    written += n;
                }
            }
            return written;
        } catch (ShadConfig.ShadException e) {
            throw e;
        } catch (IOException e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.NETWORK, "download transport: " + e.getMessage(), null);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @NonNull
    private static JSONObject requestSendFileSlot(@NonNull ShadAccount account, @NonNull String fileName,
                                                  long size, @NonNull String mime) throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("file_name", fileName);
            input.put("size", size);
            input.put("mime", mime);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad requestSendFile input", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.REQUEST_SEND_FILE, input, account.session);
        JSONObject data = resp.optJSONObject("data");
        return data != null ? data : resp;
    }

    @NonNull
    private static JSONObject uploadChunkWithAuthFallback(@NonNull ShadAccount account, @NonNull String uploadUrl,
                                                          @NonNull String fileId, @NonNull String accessHashSend,
                                                          @NonNull byte[] chunk, long partNumber, long totalParts)
            throws ShadConfig.ShadException {
        List<String> authCandidates = new ArrayList<>();
        if (!TextUtils.isEmpty(account.session.auth)) {
            authCandidates.add(account.session.auth);
        }
        if (!TextUtils.isEmpty(account.session.decodeAuth) && !account.session.decodeAuth.equals(account.session.auth)) {
            authCandidates.add(account.session.decodeAuth);
        }
        if (authCandidates.isEmpty()) {
            authCandidates.add("");
        }

        ShadConfig.ShadException last = null;
        for (String auth : authCandidates) {
            try {
                return uploadChunkOnce(uploadUrl, auth, fileId, accessHashSend, chunk, partNumber, totalParts);
            } catch (ShadConfig.ShadException e) {
                last = e;
                if (e.serverStatus == null || !e.serverStatus.contains("NOT_REGISTERED")) {
                    throw e;
                }
                // try next auth candidate; caller re-registers if all fail with NOT_REGISTERED
            }
        }
        throw last != null ? last
                : new ShadConfig.ShadException(ShadConfig.FailureKind.NETWORK, "upload chunk failed", null);
    }

    @NonNull
    private static JSONObject uploadChunkOnce(@NonNull String uploadUrl, @NonNull String auth,
                                              @NonNull String fileId, @NonNull String accessHashSend,
                                              @NonNull byte[] chunk, long partNumber, long totalParts)
            throws ShadConfig.ShadException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(uploadUrl).openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("auth", auth);
            conn.setRequestProperty("file-id", fileId);
            conn.setRequestProperty("access-hash-send", accessHashSend);
            conn.setRequestProperty("chunk-size", String.valueOf(chunk.length));
            conn.setRequestProperty("part-number", String.valueOf(partNumber));
            conn.setRequestProperty("total-part", String.valueOf(totalParts));
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Origin", "https://web.shad.ir");
            conn.setRequestProperty("Referer", "https://web.shad.ir/");
            conn.setRequestProperty("User-Agent", "xA-Sh/" + ShadConfig.APP_VERSION);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(chunk);
            }
            int code = conn.getResponseCode();
            InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String text = "";
            if (is != null) {
                try (InputStream in = is) {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                    }
                    text = bos.toString("UTF-8");
                }
            }
            if (code < 200 || code >= 300) {
                throw new ShadConfig.ShadException(ShadClient.kindForHttp(code),
                        "upload HTTP " + code + ": " + ShadClient.truncate(text), String.valueOf(code));
            }
            JSONObject json;
            try {
                json = new JSONObject(text);
            } catch (Exception e) {
                throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                        "upload response is not JSON: " + ShadClient.truncate(text), null);
            }
            String status = json.optString("status", "");
            String statusDet = json.optString("status_det", "");
            if (!status.isEmpty() && !"OK".equals(status)) {
                String serverStatus = !statusDet.isEmpty() ? statusDet : status;
                throw new ShadConfig.ShadException(ShadClient.kindForStatus(serverStatus),
                        "upload error " + serverStatus + ": " + ShadClient.truncate(text), serverStatus);
            }
            return json;
        } catch (ShadConfig.ShadException e) {
            throw e;
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.NETWORK, "upload transport: " + e.getMessage(), null);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @NonNull
    private static String normalizeUploadUrl(@NonNull String url) {
        String u = url.trim();
        if (u.isEmpty()) {
            return u;
        }
        if (!u.startsWith("http")) {
            u = "https://" + u;
        }
        if (!u.endsWith(".ashx")) {
            while (u.endsWith("/")) {
                u = u.substring(0, u.length() - 1);
            }
            u = u + "/UploadFile.ashx";
        }
        return u;
    }

    private static String firstNonEmpty(@NonNull JSONObject o, @NonNull String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (!v.isEmpty()) {
                return v;
            }
        }
        return "";
    }

    private static long parseLong(@Nullable String s) {
        try {
            return s != null ? Long.parseLong(s.trim()) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static int readFully(@NonNull InputStream in, @NonNull byte[] buffer) throws IOException {
        int total = 0;
        while (total < buffer.length) {
            int n = in.read(buffer, total, buffer.length - total);
            if (n < 0) {
                break;
            }
            total += n;
        }
        return total;
    }
}
