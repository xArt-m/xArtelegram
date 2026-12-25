/*
 * xArt Sh — local Shad database (account-scoped).
 *
 * Tables: accounts, conversations, messages, templates, meta (sync cursors).
 * Primary keys always include the local account id so accounts can never
 * mix: conversations PK (account, chat), messages PK (account, chat, msg).
 * Archives and quick templates are local organization metadata; archiving
 * never deletes or alters server-side Shad data.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** SQLite storage for accounts, unified inbox, messages and templates. */
public final class ShadDatabase extends SQLiteOpenHelper {

    private static final String DB_NAME = "xart_sh.db";
    private static final int DB_VERSION = 1;

    public ShadDatabase(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE accounts ("
                + "local_id TEXT PRIMARY KEY,"
                + "shad_guid TEXT UNIQUE,"
                + "phone TEXT,"
                + "display_name TEXT,"
                + "username TEXT,"
                + "avatar_url TEXT,"
                + "conn_state INT NOT NULL DEFAULT 0,"
                + "last_sync INT NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE conversations ("
                + "local_account_id TEXT NOT NULL,"
                + "shad_chat_id TEXT NOT NULL,"
                + "chat_type TEXT,"
                + "title TEXT,"
                + "username TEXT,"
                + "avatar_url TEXT,"
                + "last_message_text TEXT,"
                + "last_shad_message_id TEXT,"
                + "last_message_time INT NOT NULL DEFAULT 0,"
                + "unread_count INT NOT NULL DEFAULT 0,"
                + "archive_type INT NOT NULL DEFAULT 0,"
                + "pinned INT NOT NULL DEFAULT 0,"
                + "muted INT NOT NULL DEFAULT 0,"
                + "PRIMARY KEY (local_account_id, shad_chat_id))");
        db.execSQL("CREATE TABLE messages ("
                + "local_account_id TEXT NOT NULL,"
                + "shad_chat_id TEXT NOT NULL,"
                + "shad_message_id TEXT NOT NULL,"
                + "sender_guid TEXT,"
                + "type TEXT,"
                + "text TEXT,"
                + "ts INT NOT NULL DEFAULT 0,"
                + "reply_to TEXT,"
                + "media_json TEXT,"
                + "delivery_state TEXT,"
                + "edited INT NOT NULL DEFAULT 0,"
                + "reactions_json TEXT,"
                + "PRIMARY KEY (local_account_id, shad_chat_id, shad_message_id))");
        db.execSQL("CREATE INDEX idx_messages_chat ON messages (local_account_id, shad_chat_id, ts)");
        db.execSQL("CREATE INDEX idx_conv_activity ON conversations (archive_type, last_message_time DESC)");
        db.execSQL("CREATE TABLE templates ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "kind INT NOT NULL DEFAULT 0,"
                + "title TEXT,"
                + "body TEXT,"
                + "enabled INT NOT NULL DEFAULT 1,"
                + "sort_order INT NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE meta ("
                + "key TEXT PRIMARY KEY,"
                + "value TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // v1 is the first schema; future migrations must preserve sessions metadata.
        // No destructive drop: keep data and let new columns be added incrementally.
    }

    // ---------- accounts ----------

    public synchronized void upsertAccount(ShadModels.ShadAccount account) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("local_id", account.localId);
        v.put("shad_guid", account.shadGuid);
        v.put("phone", account.phoneNumber);
        v.put("display_name", account.displayName);
        v.put("username", account.username);
        v.put("avatar_url", account.profilePhotoUrl);
        v.put("conn_state", account.connectionState.ordinal());
        v.put("last_sync", account.lastSyncTime);
        db.insertWithOnConflict("accounts", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized List<ShadModels.ShadAccount> listAccounts() {
        List<ShadModels.ShadAccount> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("accounts", null, null, null, null, null, "last_sync ASC");
        try {
            while (c.moveToNext()) {
                ShadModels.ShadAccount a = new ShadModels.ShadAccount();
                a.localId = c.getString(c.getColumnIndexOrThrow("local_id"));
                a.shadGuid = c.getString(c.getColumnIndexOrThrow("shad_guid"));
                a.phoneNumber = c.getString(c.getColumnIndexOrThrow("phone"));
                a.displayName = c.getString(c.getColumnIndexOrThrow("display_name"));
                a.username = c.getString(c.getColumnIndexOrThrow("username"));
                a.profilePhotoUrl = c.getString(c.getColumnIndexOrThrow("avatar_url"));
                int ord = c.getInt(c.getColumnIndexOrThrow("conn_state"));
                ShadModels.ConnectionState[] states = ShadModels.ConnectionState.values();
                a.connectionState = ord >= 0 && ord < states.length ? states[ord] : ShadModels.ConnectionState.DISCONNECTED;
                a.lastSyncTime = c.getLong(c.getColumnIndexOrThrow("last_sync"));
                out.add(a);
            }
        } finally {
            c.close();
        }
        return out;
    }

    public synchronized void deleteAccount(String localAccountId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("accounts", "local_id=?", new String[]{localAccountId});
            db.delete("conversations", "local_account_id=?", new String[]{localAccountId});
            db.delete("messages", "local_account_id=?", new String[]{localAccountId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ---------- conversations / unified inbox ----------

    public synchronized void upsertConversation(ShadModels.ShadConversation conv) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("local_account_id", conv.localAccountId);
        v.put("shad_chat_id", conv.shadChatId);
        v.put("chat_type", conv.chatType);
        v.put("title", conv.title);
        v.put("username", conv.username);
        v.put("avatar_url", conv.avatarUrl);
        v.put("last_message_text", conv.lastMessageText);
        v.put("last_shad_message_id", conv.lastShadMessageId);
        v.put("last_message_time", conv.lastMessageTime);
        v.put("unread_count", conv.unreadCount);
        v.put("archive_type", conv.archiveType.value);
        v.put("pinned", conv.pinned ? 1 : 0);
        v.put("muted", conv.muted ? 1 : 0);
        // Preserve local archive metadata when the server refreshes the row.
        Cursor existing = db.query("conversations",
                new String[]{"archive_type", "pinned", "muted"},
                "local_account_id=? AND shad_chat_id=?",
                new String[]{conv.localAccountId, conv.shadChatId}, null, null, null);
        boolean exists = existing.moveToFirst();
        if (exists) {
            v.put("archive_type", existing.getInt(0));
            v.put("pinned", existing.getInt(1));
            v.put("muted", existing.getInt(2));
        }
        existing.close();
        db.insertWithOnConflict("conversations", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private ShadModels.ShadConversation readConversation(Cursor c) {
        ShadModels.ShadConversation conv = new ShadModels.ShadConversation();
        conv.localAccountId = c.getString(c.getColumnIndexOrThrow("local_account_id"));
        conv.shadChatId = c.getString(c.getColumnIndexOrThrow("shad_chat_id"));
        conv.chatType = c.getString(c.getColumnIndexOrThrow("chat_type"));
        conv.title = c.getString(c.getColumnIndexOrThrow("title"));
        conv.username = c.getString(c.getColumnIndexOrThrow("username"));
        conv.avatarUrl = c.getString(c.getColumnIndexOrThrow("avatar_url"));
        conv.lastMessageText = c.getString(c.getColumnIndexOrThrow("last_message_text"));
        conv.lastShadMessageId = c.getString(c.getColumnIndexOrThrow("last_shad_message_id"));
        conv.lastMessageTime = c.getLong(c.getColumnIndexOrThrow("last_message_time"));
        conv.unreadCount = c.getInt(c.getColumnIndexOrThrow("unread_count"));
        conv.archiveType = ShadModels.ArchiveType.fromValue(c.getInt(c.getColumnIndexOrThrow("archive_type")));
        conv.pinned = c.getInt(c.getColumnIndexOrThrow("pinned")) != 0;
        conv.muted = c.getInt(c.getColumnIndexOrThrow("muted")) != 0;
        return conv;
    }

    /**
     * Unified inbox across ALL accounts, newest activity first.
     * archiveValue: 0 = main inbox, 1 = Archive 1, 2 = Archive 2.
     */
    public synchronized List<ShadModels.ShadConversation> getUnifiedInbox(int archiveValue) {
        List<ShadModels.ShadConversation> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("conversations", null, "archive_type=?",
                new String[]{String.valueOf(archiveValue)}, null, null,
                "pinned DESC, last_message_time DESC");
        try {
            while (c.moveToNext()) {
                out.add(readConversation(c));
            }
        } finally {
            c.close();
        }
        return out;
    }

    public synchronized ShadModels.ShadConversation getConversation(
            String localAccountId, String shadChatId) {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("conversations", null,
                "local_account_id=? AND shad_chat_id=?",
                new String[]{localAccountId, shadChatId}, null, null, null);
        try {
            return c.moveToFirst() ? readConversation(c) : null;
        } finally {
            c.close();
        }
    }

    public synchronized void setArchive(ShadModels.ConversationKey key, ShadModels.ArchiveType type) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("archive_type", type.value);
        db.update("conversations", v,
                "local_account_id=? AND shad_chat_id=?",
                new String[]{key.localAccountId, key.shadChatId});
    }

    public synchronized void setUnreadCount(ShadModels.ConversationKey key, int unread) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("unread_count", unread);
        db.update("conversations", v,
                "local_account_id=? AND shad_chat_id=?",
                new String[]{key.localAccountId, key.shadChatId});
    }

    public synchronized List<ShadModels.ShadConversation> searchConversations(String query) {
        List<ShadModels.ShadConversation> out = new ArrayList<>();
        if (query == null || query.isEmpty()) {
            return out;
        }
        String like = "%" + query + "%";
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("conversations", null,
                "title LIKE ? OR username LIKE ? OR shad_chat_id LIKE ? OR last_message_text LIKE ?",
                new String[]{like, like, like, like}, null, null,
                "last_message_time DESC");
        try {
            while (c.moveToNext()) {
                out.add(readConversation(c));
            }
        } finally {
            c.close();
        }
        return out;
    }

    // ---------- messages ----------

    /** Inserts a message; duplicates (same account+chat+id) are ignored. Returns true if newly inserted. */
    public synchronized boolean insertMessageIfAbsent(ShadModels.ShadMessage msg) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("local_account_id", msg.localAccountId);
        v.put("shad_chat_id", msg.shadChatId);
        v.put("shad_message_id", msg.shadMessageId);
        v.put("sender_guid", msg.senderGuid);
        v.put("type", msg.type);
        v.put("text", msg.text);
        v.put("ts", msg.timestamp);
        v.put("reply_to", msg.replyToMessageId);
        v.put("media_json", msg.mediaJson);
        v.put("delivery_state", msg.deliveryState.name());
        v.put("edited", msg.edited ? 1 : 0);
        v.put("reactions_json", msg.reactionsJson);
        long rowId = db.insertWithOnConflict("messages", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        return rowId != -1;
    }

    public synchronized void updateMessageDeliveryState(ShadModels.MessageKey key,
                                                        ShadModels.DeliveryState state) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("delivery_state", state.name());
        db.update("messages", v,
                "local_account_id=? AND shad_chat_id=? AND shad_message_id=?",
                new String[]{key.localAccountId, key.shadChatId, key.shadMessageId});
    }

    public synchronized List<ShadModels.ShadMessage> getMessages(
            String localAccountId, String shadChatId, int limit, String beforeShadMessageId) {
        List<ShadModels.ShadMessage> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String selection = "local_account_id=? AND shad_chat_id=?";
        String[] args;
        if (beforeShadMessageId != null) {
            selection += " AND CAST(shad_message_id AS INTEGER) < CAST(? AS INTEGER)";
            args = new String[]{localAccountId, shadChatId, beforeShadMessageId};
        } else {
            args = new String[]{localAccountId, shadChatId};
        }
        Cursor c = db.query("messages", null, selection, args, null, null,
                "CAST(shad_message_id AS INTEGER) DESC", String.valueOf(Math.max(1, limit)));
        try {
            while (c.moveToNext()) {
                ShadModels.ShadMessage msg = new ShadModels.ShadMessage();
                msg.localAccountId = c.getString(c.getColumnIndexOrThrow("local_account_id"));
                msg.shadChatId = c.getString(c.getColumnIndexOrThrow("shad_chat_id"));
                msg.shadMessageId = c.getString(c.getColumnIndexOrThrow("shad_message_id"));
                msg.senderGuid = c.getString(c.getColumnIndexOrThrow("sender_guid"));
                msg.type = c.getString(c.getColumnIndexOrThrow("type"));
                msg.text = c.getString(c.getColumnIndexOrThrow("text"));
                msg.timestamp = c.getLong(c.getColumnIndexOrThrow("ts"));
                msg.replyToMessageId = c.getString(c.getColumnIndexOrThrow("reply_to"));
                msg.mediaJson = c.getString(c.getColumnIndexOrThrow("media_json"));
                String ds = c.getString(c.getColumnIndexOrThrow("delivery_state"));
                try {
                    msg.deliveryState = ds == null
                            ? ShadModels.DeliveryState.UNKNOWN
                            : ShadModels.DeliveryState.valueOf(ds);
                } catch (IllegalArgumentException e) {
                    msg.deliveryState = ShadModels.DeliveryState.UNKNOWN;
                }
                msg.edited = c.getInt(c.getColumnIndexOrThrow("edited")) != 0;
                msg.reactionsJson = c.getString(c.getColumnIndexOrThrow("reactions_json"));
                out.add(msg);
            }
        } finally {
            c.close();
        }
        return out;
    }

    // ---------- templates ----------

    public synchronized long addTemplate(ShadModels.QuickTemplate template) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("kind", template.kind);
        v.put("title", template.title);
        v.put("body", template.body);
        v.put("enabled", template.enabled ? 1 : 0);
        v.put("sort_order", template.sortOrder);
        return db.insert("templates", null, v);
    }

    public synchronized void updateTemplate(ShadModels.QuickTemplate template) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("kind", template.kind);
        v.put("title", template.title);
        v.put("body", template.body);
        v.put("enabled", template.enabled ? 1 : 0);
        v.put("sort_order", template.sortOrder);
        db.update("templates", v, "id=?", new String[]{String.valueOf(template.id)});
    }

    public synchronized void deleteTemplate(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("templates", "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized List<ShadModels.QuickTemplate> listTemplates(int kind, boolean enabledOnly) {
        List<ShadModels.QuickTemplate> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String selection = "kind=?";
        String[] args = {String.valueOf(kind)};
        if (enabledOnly) {
            selection += " AND enabled=1";
        }
        Cursor c = db.query("templates", null, selection, args, null, null,
                "sort_order ASC, id ASC");
        try {
            while (c.moveToNext()) {
                ShadModels.QuickTemplate t = new ShadModels.QuickTemplate();
                t.id = c.getLong(c.getColumnIndexOrThrow("id"));
                t.kind = c.getInt(c.getColumnIndexOrThrow("kind"));
                t.title = c.getString(c.getColumnIndexOrThrow("title"));
                t.body = c.getString(c.getColumnIndexOrThrow("body"));
                t.enabled = c.getInt(c.getColumnIndexOrThrow("enabled")) != 0;
                t.sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order"));
                out.add(t);
            }
        } finally {
            c.close();
        }
        return out;
    }

    public synchronized void setTemplateSortOrder(long id, int sortOrder) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("sort_order", sortOrder);
        db.update("templates", v, "id=?", new String[]{String.valueOf(id)});
    }

    // ---------- meta / sync cursors ----------

    public synchronized void setMeta(String key, String value) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("key", key);
        v.put("value", value);
        db.insertWithOnConflict("meta", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized String getMeta(String key) {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("meta", new String[]{"value"}, "key=?",
                new String[]{key}, null, null, null);
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }
}
