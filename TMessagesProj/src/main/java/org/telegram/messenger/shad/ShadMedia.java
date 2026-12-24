/*
 * xA Sh — Shad media upload/download adapter.
 *
 * Uploads bytes to the Shad uploadFile endpoint and downloads by file id, with progress
 * callbacks. The exact multipart/field layout of the live service must be verified
 * against a real account (see API_DOCUMENTATION.md); this class isolates that adaptation
 * in one place so sendPhoto/sendVideo/sendVoice/sendDocument share one code path.
 */

package org.telegram.messenger.shad;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class ShadMedia {

    public interface Progress {
        void onProgress(long sentBytes, long totalBytes);
    }

    private ShadMedia() {
    }

    /** Upload a file and return its server file_id. */
    @NonNull
    public static String uploadFile(@NonNull ShadAccount account, @NonNull File file, @Nullable String mimeType,
                                    @Nullable Progress progress) throws ShadConfig.ShadException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(ShadConfig.getBaseUrl() + ShadConfig.Method.UPLOAD_FILE);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("user_guid", account.session.userGuid != null ? account.session.userGuid : "");
            if (account.session.auth != null) {
                conn.setRequestProperty("auth", account.session.auth);
            }
            String boundary = "----xart" + UUID.randomUUID().toString().replace("-", "");
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

            byte[] head = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                    + file.getName() + "\"\r\nContent-Type: " + (mimeType != null ? mimeType : "application/octet-stream")
                    + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
            byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
            long total = head.length + file.length() + tail.length;
            conn.setFixedLengthStreamingMode((int) Math.min(total, Integer.MAX_VALUE));

            try (OutputStream os = conn.getOutputStream(); FileInputStream fis = new FileInputStream(file)) {
                os.write(head);
                byte[] buf = new byte[8192];
                long sent = head.length;
                int n;
                while ((n = fis.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    sent += n;
                    if (progress != null) {
                        progress.onProgress(sent, total);
                    }
                }
                os.write(tail);
            }
            int code = conn.getResponseCode();
            java.io.InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String response = "";
            if (is != null) {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] rb = new byte[8192];
                int rn;
                while ((rn = is.read(rb)) > 0) {
                    bos.write(rb, 0, rn);
                }
                response = bos.toString("UTF-8");
            }
            if (code < 200 || code >= 300) {
                throw new ShadConfig.ShadException("upload HTTP " + code + ": " + response, code);
            }
            JSONObject json = new JSONObject(response);
            String fileId = json.optString("file_id", json.optString("id", ""));
            if (fileId.isEmpty()) {
                throw new ShadConfig.ShadException("upload: server returned no file_id (verify API layout)");
            }
            return fileId;
        } catch (ShadConfig.ShadException e) {
            throw e;
        } catch (Exception e) {
            throw new ShadConfig.ShadException("upload error: " + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** Send a previously uploaded file as a message in a chat. */
    @NonNull
    public static ShadModels.ShadMessage sendUploadedFile(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                          @NonNull String fileId, @Nullable String caption,
                                                          @Nullable String replyToMessageId)
            throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("chat_guid", chatGuid);
            params.put("file_id", fileId);
            if (caption != null) {
                params.put("caption", caption);
            }
            if (replyToMessageId != null) {
                params.put("reply_to_message_id", replyToMessageId);
            }
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.SEND_FILE, params, account.session);
        return ShadModels.ShadMessage.fromJson(resp.optJSONObject("message"));
    }

    /** Download a file by id into {@code dest}. */
    public static void downloadFile(@NonNull ShadAccount account, @NonNull String fileId, @NonNull File dest,
                                    @Nullable Progress progress) throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("file_id", fileId);
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.DOWNLOAD_FILE, params, account.session);
        String urlStr = resp.optString("url", resp.optString("download_url", ""));
        if (urlStr.isEmpty()) {
            throw new ShadConfig.ShadException("download: server returned no url (verify API layout)");
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            long total = conn.getContentLengthLong();
            try (java.io.InputStream is = conn.getInputStream(); OutputStream os = new java.io.FileOutputStream(dest)) {
                byte[] buf = new byte[8192];
                long done = 0;
                int n;
                while ((n = is.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    done += n;
                    if (progress != null) {
                        progress.onProgress(done, total);
                    }
                }
            }
        } catch (Exception e) {
            throw new ShadConfig.ShadException("download error: " + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
