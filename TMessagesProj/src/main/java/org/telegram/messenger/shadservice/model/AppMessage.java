package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Application-level message model. Known Shad shapes are read from a direct
 * message, a {@code message} wrapper, or a {@code message_update} wrapper;
 * no arbitrary deep search is used to invent identity fields.
 *
 * <p>{@code rawJson} preserves the original payload. Missing optional fields
 * stay empty/null/-1; callers must validate required identity before use.</p>
 */
public final class AppMessage {

    public String accountId;
    public String chatGuid;
    public String messageId;
    public String authorGuid;
    public String text = "";
    public String type = "Text";
    public String replyToMessageId;
    public boolean edited;
    public long timeMillis = -1;
    public AppAttachment attachment;
    public String rawJson;

    @Nullable
    public static AppMessage fromJson(@Nullable JSONObject data) {
        return fromJson(data, null);
    }

    @Nullable
    public static AppMessage fromJson(@Nullable JSONObject data, @Nullable String accountId) {
        if (data == null) {
            return null;
        }
        JSONObject update = data.optJSONObject("message_update");
        JSONObject inner = data.optJSONObject("message");
        if (inner == null && update != null) {
            inner = update.optJSONObject("message");
        }
        JSONObject[] sources = inner != null
                ? new JSONObject[]{data, inner, update}
                : new JSONObject[]{data, update};
        if (!consistentIdentity(sources, "message_id")
                || !consistentIdentity(sources, "object_guid")
                || !consistentIdentity(sources, "author_object_guid")
                || !accountMatches(sources, accountId)) {
            return null;
        }
        AppMessage m = new AppMessage();
        m.accountId = accountId;
        m.rawJson = data.toString();
        m.messageId = firstStr(sources, "message_id");
        String text = firstStr(sources, "text");
        m.text = text != null ? text : "";
        m.authorGuid = firstStr(sources, "author_object_guid");
        m.chatGuid = firstStr(sources, "object_guid");
        String type = firstStr(sources, "type");
        m.type = type != null ? type : "Text";
        m.replyToMessageId = firstStr(sources, "reply_to_message_id");
        for (JSONObject source : sources) {
            if (source != null && AppUser.optBool(source, "is_edited")) {
                m.edited = true;
            }
        }
        m.timeMillis = parseTimeMillis(sources);
        // file_inline is the primary attachment identity. Prefer it over the
        // legacy file alias across all known wrappers, then use file as fallback.
        JSONObject file = findAttachment(sources, "file_inline");
        if (file == null) {
            file = findAttachment(sources, "file");
        }
        m.attachment = AppAttachment.fromJson(file);
        return m;
    }

    private static boolean consistentIdentity(@NonNull JSONObject[] sources, @NonNull String key) {
        String expected = null;
        for (JSONObject source : sources) {
            if (source == null) {
                continue;
            }
            String value = AppUser.str(source, key);
            if (value == null) {
                continue;
            }
            if (expected != null && !expected.equals(value)) {
                return false;
            }
            expected = value;
        }
        return true;
    }

    private static boolean accountMatches(@NonNull JSONObject[] sources, @Nullable String accountId) {
        if (accountId == null) {
            return true;
        }
        for (JSONObject source : sources) {
            if (source == null) {
                continue;
            }
            String value = AppUser.str(source, "account_id", "accountId");
            if (value != null && !accountId.equals(value)) {
                return false;
            }
        }
        return true;
    }

    @Nullable
    private static String firstStr(@NonNull JSONObject[] sources, @NonNull String key) {
        for (JSONObject source : sources) {
            String value = source != null ? AppUser.str(source, key) : null;
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    @Nullable
    private static JSONObject findAttachment(@NonNull JSONObject[] sources, @NonNull String key) {
        for (JSONObject source : sources) {
            if (source != null) {
                JSONObject value = source.optJSONObject(key);
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    /** Read only numeric time/date/timestamp fields; seconds are scaled to ms. */
    private static long parseTimeMillis(@NonNull JSONObject[] sources) {
        String[] keys = {"time", "date", "timestamp"};
        for (String key : keys) {
            for (JSONObject source : sources) {
                if (source == null) {
                    continue;
                }
                long value = AppAttachment.optLong(source, key, -1L);
                if (value >= 0) {
                    return value < 1000000000000L ? value * 1000L : value;
                }
            }
        }
        return -1L;
    }
}
