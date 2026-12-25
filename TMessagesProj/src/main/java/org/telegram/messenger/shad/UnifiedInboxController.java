/*
 * xArt Sh — unified inbox controller.
 *
 * One inbox for every connected Shad account: all conversations from all
 * accounts merged, sorted by latest activity, each row carrying its owning
 * account id. Account switching never filters this list. Archive 1/2 are
 * local organization metadata on the account-scoped conversation row.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Merges every account's conversations into one globally sorted inbox. */
public final class UnifiedInboxController {

    public interface Listener {
        void onInboxChanged();
    }

    private static volatile UnifiedInboxController instance;

    public static UnifiedInboxController getInstance() {
        if (instance == null) {
            synchronized (UnifiedInboxController.class) {
                if (instance == null) {
                    instance = new UnifiedInboxController();
                }
            }
        }
        return instance;
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private UnifiedInboxController() {
    }

    private ShadDatabase database() {
        return ShadAccountRegistry.getInstance().getDatabase();
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public void notifyChanged() {
        for (Listener listener : listeners) {
            listener.onInboxChanged();
        }
    }

    /** Main inbox (archive=NONE) across all accounts, newest activity first. */
    public List<ShadModels.ShadConversation> getMainInbox() {
        ShadDatabase db = database();
        return db == null ? new ArrayList<>() : db.getUnifiedInbox(ShadModels.ArchiveType.NONE.value);
    }

    public List<ShadModels.ShadConversation> getArchive(ShadModels.ArchiveType type) {
        ShadDatabase db = database();
        return db == null ? new ArrayList<>() : db.getUnifiedInbox(type.value);
    }

    public List<ShadModels.ShadConversation> searchAllAccounts(String query) {
        ShadDatabase db = database();
        return db == null ? new ArrayList<>() : db.searchConversations(query);
    }

    public int totalUnread() {
        int total = 0;
        for (ShadModels.ShadConversation conv : getMainInbox()) {
            total += conv.unreadCount;
        }
        return total;
    }

    public void moveToArchive(ShadModels.ConversationKey key, ShadModels.ArchiveType type) {
        ShadDatabase db = database();
        if (db == null) {
            return;
        }
        db.setArchive(key, type);
        notifyChanged();
    }

    public void restoreFromArchive(ShadModels.ConversationKey key) {
        moveToArchive(key, ShadModels.ArchiveType.NONE);
    }

    public List<ShadModels.ShadMessage> getConversationMessages(
            ShadModels.ConversationKey key, int limit, String beforeShadMessageId) {
        ShadDatabase db = database();
        if (db == null) {
            return new ArrayList<>();
        }
        return db.getMessages(key.localAccountId, key.shadChatId, limit, beforeShadMessageId);
    }
}
