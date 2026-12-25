/*
 * xArt Sh — Shad data models. Local identifiers are kept strictly separate
 * from Shad server identifiers:
 *  - ConversationKey = localAccountId + shadChatId (GUID)
 *  - MessageKey      = localAccountId + shadChatId + shadMessageId
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import java.util.Objects;

/** Core data types for the Shad backend. */
public final class ShadModels {

    private ShadModels() {
    }

    public enum ArchiveType {
        NONE(0), ARCHIVE_1(1), ARCHIVE_2(2);

        public final int value;

        ArchiveType(int value) {
            this.value = value;
        }

        public static ArchiveType fromValue(int value) {
            for (ArchiveType t : values()) {
                if (t.value == value) {
                    return t;
                }
            }
            return NONE;
        }
    }

    /** Truthful delivery states only; UNKNOWN when Shad exposes no state. */
    public enum DeliveryState {
        SENDING, SENT, DELIVERED, SEEN, FAILED, UNKNOWN
    }

    public enum ConnectionState {
        DISCONNECTED, CONNECTING, CONNECTED, SESSION_EXPIRED, ERROR
    }

    /** accountId + shadChatId — the only valid conversation identity. */
    public static final class ConversationKey {
        public final String localAccountId;
        public final String shadChatId;

        public ConversationKey(String localAccountId, String shadChatId) {
            this.localAccountId = localAccountId;
            this.shadChatId = shadChatId;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof ConversationKey)) {
                return false;
            }
            ConversationKey other = (ConversationKey) o;
            return Objects.equals(localAccountId, other.localAccountId)
                    && Objects.equals(shadChatId, other.shadChatId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(localAccountId, shadChatId);
        }

        @Override
        public String toString() {
            return localAccountId + ":" + shadChatId;
        }
    }

    /** accountId + shadChatId + shadMessageId. */
    public static final class MessageKey {
        public final String localAccountId;
        public final String shadChatId;
        public final String shadMessageId;

        public MessageKey(String localAccountId, String shadChatId, String shadMessageId) {
            this.localAccountId = localAccountId;
            this.shadChatId = shadChatId;
            this.shadMessageId = shadMessageId;
        }

        public ConversationKey conversationKey() {
            return new ConversationKey(localAccountId, shadChatId);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof MessageKey)) {
                return false;
            }
            MessageKey other = (MessageKey) o;
            return Objects.equals(localAccountId, other.localAccountId)
                    && Objects.equals(shadChatId, other.shadChatId)
                    && Objects.equals(shadMessageId, other.shadMessageId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(localAccountId, shadChatId, shadMessageId);
        }
    }

    /** One connected Shad account (registry entry; session stays encrypted). */
    public static final class ShadAccount {
        public String localId;
        public String shadGuid;
        public String phoneNumber;
        public String displayName;
        public String username;
        public String profilePhotoUrl;
        public ConnectionState connectionState = ConnectionState.DISCONNECTED;
        public long lastSyncTime;

        public ShadAccount() {
        }

        public ShadAccount(String localId, String shadGuid, String phoneNumber) {
            this.localId = localId;
            this.shadGuid = shadGuid;
            this.phoneNumber = phoneNumber;
        }
    }

    /** A conversation owned by exactly one Shad account. */
    public static final class ShadConversation {
        public String localAccountId;
        public String shadChatId;
        public String chatType;
        public String title;
        public String username;
        public String avatarUrl;
        public String lastMessageText;
        public String lastShadMessageId;
        public long lastMessageTime;
        public int unreadCount;
        public ArchiveType archiveType = ArchiveType.NONE;
        public boolean pinned;
        public boolean muted;

        public ConversationKey key() {
            return new ConversationKey(localAccountId, shadChatId);
        }
    }

    /** A single message; server ids are strings (Shad ids exceed 32-bit int). */
    public static final class ShadMessage {
        public String localAccountId;
        public String shadChatId;
        public String shadMessageId;
        public String senderGuid;
        public String type;
        public String text;
        public long timestamp;
        public String replyToMessageId;
        /** Raw Shad file object JSON (dc_id/file_id/access_hash_rec/...) or null. */
        public String mediaJson;
        /** Stable Telegram-facing local id assigned by ShadDatabase (per conversation). */
        public int localIntId;
        public DeliveryState deliveryState = DeliveryState.UNKNOWN;
        public boolean edited;
        /** Raw reactions JSON from Shad, or null when Shad reports none. */
        public String reactionsJson;

        public MessageKey key() {
            return new MessageKey(localAccountId, shadChatId, shadMessageId);
        }
    }

    /** A quick-reply template. kind: 0 = general, 1 = phone-specific. */
    public static final class QuickTemplate {
        public long id;
        public int kind;
        public String title;
        public String body;
        public boolean enabled = true;
        public int sortOrder;

        /** Replaces {phone} with the normalized number when present. */
        public String applyTo(String phoneNormalized) {
            if (body == null) {
                return "";
            }
            if (phoneNormalized == null) {
                return body;
            }
            return body.replace("{phone}", phoneNormalized);
        }
    }
}
