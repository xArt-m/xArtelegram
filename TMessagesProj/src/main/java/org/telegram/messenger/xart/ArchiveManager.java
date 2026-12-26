/*
 * xA Sh — conversation archive system.
 *
 * Two independent archive folders (Archive 1 and Archive 2) plus the active list. A
 * conversation moved to an archive disappears from the main list but keeps receiving
 * messages, keeps its history and its account ownership, and can be opened, replied to,
 * moved between archives or restored. Archiving never deletes the Shad conversation.
 */

package org.telegram.messenger.xart;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ArchiveManager {

    public static final int ACTIVE = 0;
    public static final int ARCHIVE_1 = 1;
    public static final int ARCHIVE_2 = 2;

    private static final String PREFS = "xart_archives";

    private final SharedPreferences prefs;

    public ArchiveManager(@NonNull Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @NonNull
    private static String key(@NonNull String accountId, @NonNull String chatGuid) {
        return accountId + ":" + chatGuid;
    }

    public void moveTo(@NonNull String accountId, @NonNull String chatGuid, int archive) {
        prefs.edit().putInt(key(accountId, chatGuid), archive).apply();
    }

    public int getState(@NonNull String accountId, @NonNull String chatGuid) {
        return prefs.getInt(key(accountId, chatGuid), ACTIVE);
    }

    public boolean isArchived(@NonNull String accountId, @NonNull String chatGuid) {
        int s = getState(accountId, chatGuid);
        return s == ARCHIVE_1 || s == ARCHIVE_2;
    }

    public void restore(@NonNull String accountId, @NonNull String chatGuid) {
        moveTo(accountId, chatGuid, ACTIVE);
    }

    /** Returns "accountId:chatGuid" keys currently in the given archive (1 or 2). */
    @NonNull
    public List<String> getChatKeys(int archive) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            Object v = e.getValue();
            if (v instanceof Integer && (int) v == archive) {
                out.add(e.getKey());
            }
        }
        return out;
    }
}
