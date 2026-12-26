/*
 * xA Sh — unified inbox.
 *
 * Aggregates private conversations from ALL connected Shad accounts into one list.
 * Every entry forever keeps its owning accountId; opening/replying always goes through
 * that exact account, never a merged/global session. Sorting is by last message time.
 */

package org.telegram.messenger.xart;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.shad.ShadAccount;
import org.telegram.messenger.shad.ShadAccountManager;
import org.telegram.messenger.shad.ShadMessaging;
import org.telegram.messenger.shad.ShadModels;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class UnifiedInbox {

    /** One row of the main screen: a chat plus the account that owns it. */
    public static final class Entry {
        @NonNull
        public final String accountId;
        @NonNull
        public final ShadModels.ShadChat chat;
        public int archiveState = ArchiveManager.ACTIVE;

        public Entry(@NonNull String accountId, @NonNull ShadModels.ShadChat chat) {
            this.accountId = accountId;
            this.chat = chat;
        }
    }

    private final ArchiveManager archives;
    private final List<Entry> entries = new ArrayList<>();

    public UnifiedInbox(@NonNull Context context) {
        this.archives = new ArchiveManager(context);
    }

    /** Refresh every account's chat list into the unified list. Failures are isolated per account. */
    public synchronized void refreshAll(@NonNull Context context) {
        entries.clear();
        ShadAccountManager manager = ShadAccountManager.getInstance(context);
        for (ShadAccount account : manager.getAll()) {
            if (account.status == ShadAccount.Status.ERROR) {
                continue;
            }
            try {
                for (ShadModels.ShadChat chat : ShadMessaging.getChats(account)) {
                    Entry e = new Entry(account.getId(), chat);
                    e.archiveState = archives.getState(account.getId(), chat.chatGuid != null ? chat.chatGuid : "");
                    entries.add(e);
                }
            } catch (Exception ignore) {
                // one failing account must not break the unified inbox
            }
        }
        entries.sort(Comparator.comparingLong((Entry e) -> e.chat.lastMessageDate).reversed());
    }

    public synchronized void addOrUpdate(@NonNull String accountId, @NonNull ShadModels.ShadChat chat) {
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e.accountId.equals(accountId) && java.util.Objects.equals(e.chat.chatGuid, chat.chatGuid)) {
                entries.set(i, new Entry(accountId, chat));
                return;
            }
        }
        Entry e = new Entry(accountId, chat);
        e.archiveState = archives.getState(accountId, chat.chatGuid != null ? chat.chatGuid : "");
        entries.add(e);
    }

    @NonNull
    public synchronized List<Entry> getAll() {
        return new ArrayList<>(entries);
    }

    @NonNull
    public synchronized List<Entry> getActive() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.archiveState == ArchiveManager.ACTIVE) {
                out.add(e);
            }
        }
        return out;
    }

    @NonNull
    public synchronized List<Entry> getArchived(int archive) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.archiveState == archive) {
                out.add(e);
            }
        }
        return out;
    }

    @NonNull
    public synchronized List<Entry> search(@Nullable String query) {
        String q = query == null ? "" : DigitNormalizer.normalize(query).toLowerCase();
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (q.isEmpty()
                    || (e.chat.title != null && e.chat.title.toLowerCase().contains(q))
                    || (e.chat.lastMessageText != null && DigitNormalizer.normalize(e.chat.lastMessageText).toLowerCase().contains(q))) {
                out.add(e);
            }
        }
        return out;
    }

    public synchronized int totalUnread() {
        int sum = 0;
        for (Entry e : entries) {
            sum += e.chat.unreadCount;
        }
        return sum;
    }

    public void moveToArchive(@NonNull Entry entry, int archive) {
        archives.moveTo(entry.accountId, entry.chat.chatGuid != null ? entry.chat.chatGuid : "", archive);
        entry.archiveState = archive;
    }
}
