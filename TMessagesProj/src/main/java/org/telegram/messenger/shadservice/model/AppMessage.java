package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Application-level message model, shaped exactly by shadism
 * {@code types/message.py} {@code Message.from_dict} evidence:
 * {@code message_id} (string), {@code text}, {@code author_object_guid},
 * {@code object_guid} (chat), {@code type} (default "Text"),
 * {@code reply_to_message_id}, {@code is_edited} — each read from the top
 * level or the nested {@code message} object, in that precedence.
 *
 * <p>{@code timeMillis} and {@code attachment} are populated only when a real
 * payload carries them (tolerant numeric/object reads); otherwise -1/null.
 * {@code rawJson} preserves the server payload verbatim so later phases can
 * map newly-evidenced fields without data loss.</p>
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
        JSONObject inner = data.optJSONObject("message");
        AppMessage m = new AppMessage();
        m.accountId = accountId;
        m.rawJson = data.toString();
        m.messageId = firstStr(data, inner, "message_id");
        String text = firstStr(data, inner, "text");
        m.text = text != null ? text : "";
        m.authorGuid = firstStr(data, inner, "author_object_guid");
        m.chatGuid = firstStr(data, inner, "object_guid");
        String type = firstStr(data, inner, "type");
        m.type = type != null ? type : "Text";
        m.replyToMessageId = firstStr(data, inner, "reply_to_message_id");
        m.edited = AppUser.optBool(data, "is_edited") || (inner != null && AppUser.optBool(inner, "is_edited"));
        m.timeMillis = parseTimeMillis(data, inner);
        JSONObject file = data.optJSONObject("file");
        if (file == null && inner != null) {
            file = inner.optJSONObject("file");
        }
        m.attachment = AppAttachment.fromJson(file);
        return m;
    }

    @Nullable
    private static String firstStr(@NonNull JSONObject data, @Nullable JSONObject inner, @NonNull String key) {
        String v = AppUser.str(data, key);
        if (v == null && inner != null) {
            v = AppUser.str(inner, key);
        }
        return v;
    }

    /**
     * Tolerant timestamp read: only when the payload carries a numeric
     * time/date/timestamp. Values below 10^12 are treated as seconds.
     * Evidence-light by design — Phase 5 confirms against live payloads.
     */
    private static long parseTimeMillis(@NonNull JSONObject data, @Nullable JSONObject inner) {
        String[] keys = {"time", "date", "timestamp"};
        for (String k : keys) {
            long v = AppAttachment.optLong(data, k, -1L);
            if (v < 0 && inner != null) {
                v = AppAttachment.optLong(inner, k, -1L);
            }
            if (v >= 0) {
                return v < 1000000000000L ? v * 1000L : v;
            }
        }
        return -1L;
    }
}
