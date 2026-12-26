package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Application-level attachment model.
 *
 * <p>Evidence discipline (condition 5): the transport-level identities
 * ({@code file_id}, {@code access_hash_rec}) are evidenced by the Shad file
 * endpoints. Display metadata (name/mime/size/dimensions) is populated ONLY
 * when a real server payload provides it; otherwise it stays null/-1 and the
 * UI layer must degrade honestly (never invent placeholder metadata).
 * Sub-field confirmation against live payloads is a Phase 7 device gate.</p>
 */
public final class AppAttachment {

    public String fileId;
    public String accessHashRec;
    public String fileName;
    public String mimeType;
    public long sizeBytes = -1;
    public int width = -1;
    public int height = -1;

    @Nullable
    public static AppAttachment fromJson(@Nullable JSONObject o) {
        if (o == null) {
            return null;
        }
        AppAttachment a = new AppAttachment();
        a.fileId = AppUser.str(o, "file_id", "fileId", "id");
        a.accessHashRec = AppUser.str(o, "access_hash_rec", "accessHashRec");
        a.fileName = AppUser.str(o, "file_name", "name", "fileName");
        a.mimeType = AppUser.str(o, "mime", "mime_type", "mimeType");
        a.sizeBytes = optLong(o, "size", "file_size", -1L);
        a.width = (int) optLong(o, "width", null, -1L);
        a.height = (int) optLong(o, "height", null, -1L);
        if (a.fileId == null && a.fileName == null && a.sizeBytes < 0) {
            return null;
        }
        return a;
    }

    static long optLong(@NonNull JSONObject o, @NonNull String k1, @Nullable String k2, long def) {
        long v = optLong(o, k1, def);
        return v != def ? v : (k2 != null ? optLong(o, k2, def) : def);
    }

    static long optLong(@NonNull JSONObject o, @NonNull String key, long def) {
        Object v = o.opt(key);
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (Exception ignored) {
                return def;
            }
        }
        return def;
    }
}
