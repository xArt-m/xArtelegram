package org.telegram.messenger.shadservice.repo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.shadservice.config.ShadServiceConfig;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.model.AppContact;
import org.telegram.messenger.shadservice.model.AppConversation;
import org.telegram.messenger.shadservice.model.AppMessage;
import org.telegram.messenger.shadservice.model.AppMessagePage;
import org.telegram.messenger.shadservice.model.AppUser;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.messenger.shadservice.transport.ShadTransport;

import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Real Shad RPC repository. Every operation receives the account id and its
 * session explicitly; the id must equal {@code session.serverUserGuid}.
 * Returned models are checked for account/chat identity before they escape.
 *
 * <p>Request shapes are candidates from public Shad clients. A validated
 * transport response is required; malformed or cross-account payloads fail
 * instead of being replaced with placeholder data.</p>
 */
public final class ShadMessagingRepository {

    private final ShadTransport transport;
    private final SecureRandom random = new SecureRandom();

    public ShadMessagingRepository(@NonNull ShadTransport transport) {
        this.transport = transport;
    }

    @NonNull
    public AppUser getUserInfo(@NonNull String accountId, @NonNull ShadSession session,
                               @Nullable String userGuid) throws ShadException {
        requireSession(accountId, session);
        String requested = normalizeOptionalGuid(userGuid, "user_guid");
        JSONObject input = new JSONObject();
        try {
            if (requested != null) {
                input.put("user_guid", requested);
            }
        } catch (Exception e) {
            throw ShadException.protocol("bad getUserInfo input");
        }
        JSONObject response = transport.request("getUserInfo", input, session);
        AppUser user = AppUser.fromJson(data(response));
        if (user == null || user.userGuid == null || user.userGuid.isEmpty()) {
            throw ShadException.protocol("getUserInfo returned no real user identity");
        }
        String expected = requested != null ? requested : accountId;
        if (!expected.equals(user.userGuid)) {
            throw ShadException.protocol("getUserInfo identity does not match the requested account");
        }
        return user;
    }

    /** Retrieve every getChats page, with cursor-loop and page-cap protection. */
    @NonNull
    public List<AppConversation> getConversations(@NonNull String accountId,
                                                   @NonNull ShadSession session) throws ShadException {
        requireSession(accountId, session);
        List<AppConversation> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<String> cursors = new HashSet<>();
        String startId = "";
        for (int page = 0; page < ShadServiceConfig.MAX_PAGES; page++) {
            JSONObject input = new JSONObject();
            try {
                if (!startId.isEmpty()) {
                    input.put("start_id", startId);
                }
            } catch (Exception e) {
                throw ShadException.protocol("bad getChats input");
            }
            JSONObject response = transport.request("getChats", input, session);
            JSONObject data = data(response);
            JSONArray chats = requiredArrayOrEmpty(data, "getChats", "chats");
            for (int i = 0; i < chats.length(); i++) {
                JSONObject item = chats.optJSONObject(i);
                if (item == null) {
                    throw ShadException.protocol("getChats returned a non-object chat");
                }
                AppConversation conversation = AppConversation.fromJson(item, accountId);
                if (conversation == null || conversation.objectGuid == null
                        || conversation.objectGuid.isEmpty()) {
                    throw ShadException.protocol("getChats returned a chat without object_guid");
                }
                validateConversationOwner(conversation, accountId);
                String key = accountId + "|" + conversation.objectGuid;
                if (seen.add(key)) {
                    out.add(conversation);
                }
            }
            if (!continueField(data)) {
                return out;
            }
            startId = nextCursor(data, "next_start_id", startId, cursors, "getChats");
        }
        throw ShadException.protocol("getChats exceeded the safe page limit");
    }

    /** Retrieve every getContacts page independently for the owning account. */
    @NonNull
    public List<AppContact> getContacts(@NonNull String accountId,
                                        @NonNull ShadSession session) throws ShadException {
        requireSession(accountId, session);
        List<AppContact> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<String> cursors = new HashSet<>();
        String startId = "";
        for (int page = 0; page < ShadServiceConfig.MAX_PAGES; page++) {
            JSONObject input = new JSONObject();
            try {
                if (!startId.isEmpty()) {
                    input.put("start_id", startId);
                }
            } catch (Exception e) {
                throw ShadException.protocol("bad getContacts input");
            }
            JSONObject response = transport.request("getContacts", input, session);
            JSONObject data = data(response);
            JSONArray users = requiredArrayOrEmpty(data, "getContacts", "users", "contacts");
            for (int i = 0; i < users.length(); i++) {
                JSONObject item = users.optJSONObject(i);
                if (item == null) {
                    throw ShadException.protocol("getContacts returned a non-object contact");
                }
                AppContact contact = AppContact.fromJson(item, accountId);
                if (contact == null || contact.userGuid == null || contact.userGuid.isEmpty()) {
                    throw ShadException.protocol("getContacts returned a contact without user_guid");
                }
                if (!accountId.equals(contact.accountId)) {
                    throw ShadException.protocol("getContacts returned a cross-account contact");
                }
                if (seen.add(accountId + "|" + contact.userGuid)) {
                    out.add(contact);
                }
            }
            if (!continueField(data)) {
                return out;
            }
            startId = nextCursor(data, "next_start_id", startId, cursors, "getContacts");
        }
        throw ShadException.protocol("getContacts exceeded the safe page limit");
    }

    /** Load one real getMessages page using the FromMax cursor. */
    @NonNull
    public AppMessagePage getMessagesPage(@NonNull String accountId,
                                          @NonNull ShadSession session,
                                          @NonNull String objectGuid,
                                          @Nullable String maxId, int limit) throws ShadException {
        requireSession(accountId, session);
        requireGuid(objectGuid, "object_guid");
        if (limit <= 0 || limit > 500) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT,
                    "getMessages limit must be in 1..500");
        }
        String cursor = normalizeOptionalGuid(maxId, "max_id");
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("sort", "FromMax");
            input.put("limit", limit);
            if (cursor != null) {
                input.put("max_id", cursor);
            }
        } catch (Exception e) {
            throw ShadException.protocol("bad getMessages input");
        }
        JSONObject response = transport.request("getMessages", input, session);
        JSONObject data = data(response);
        JSONArray messages = requiredArrayOrEmpty(data, "getMessages", "messages", "updated_messages");
        List<AppMessage> out = new ArrayList<>();
        Set<String> messageIds = new HashSet<>();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject item = messages.optJSONObject(i);
            if (item == null) {
                throw ShadException.protocol("getMessages returned a non-object message");
            }
            String responseMessageId = validateMessageResponse(item, accountId, objectGuid, null);
            AppMessage message = AppMessage.fromJson(item, accountId);
            if (message == null || message.messageId == null || message.messageId.isEmpty()
                    || (responseMessageId != null && !responseMessageId.equals(message.messageId))) {
                throw ShadException.protocol("getMessages returned a message without message_id");
            }
            if (!messageIds.add(message.messageId)) {
                throw ShadException.protocol("getMessages returned a duplicate message_id");
            }
            validateMessageOwner(message, accountId, objectGuid);
            out.add(message);
        }
        Collections.sort(out, new Comparator<AppMessage>() {
            @Override
            public int compare(AppMessage a, AppMessage b) {
                return compareMessageIds(a.messageId, b.messageId, a.timeMillis, b.timeMillis);
            }
        });
        String nextMaxId = cursorField(data, "new_max_id");
        boolean hasContinue = continueField(data);
        if (hasContinue && (nextMaxId == null || nextMaxId.isEmpty()
                || nextMaxId.equals(cursor))) {
            throw ShadException.protocol("getMessages pagination cursor did not advance");
        }
        return new AppMessagePage(accountId, objectGuid, out, nextMaxId, hasContinue);
    }

    /** Convenience one-page history fetch; use getMessagesPage for a cursor. */
    @NonNull
    public List<AppMessage> getMessages(@NonNull String accountId, @NonNull ShadSession session,
                                        @NonNull String objectGuid, @Nullable String maxId,
                                        int limit) throws ShadException {
        return getMessagesPage(accountId, session, objectGuid, maxId, limit).messages;
    }

    /** Send text through the exact account that owns objectGuid. */
    @NonNull
    public JSONObject sendMessage(@NonNull String accountId, @NonNull ShadSession session,
                                  @NonNull String objectGuid, @NonNull String text,
                                  @Nullable String replyToMessageId) throws ShadException {
        requireSession(accountId, session);
        requireGuid(objectGuid, "object_guid");
        if (text == null || text.trim().isEmpty()) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "empty message text");
        }
        String replyTo = normalizeOptionalGuid(replyToMessageId, "reply_to_message_id");
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("rnd", 100000 + random.nextInt(900000));
            input.put("text", text);
            if (replyTo != null) {
                input.put("reply_to_message_id", replyTo);
            }
        } catch (Exception e) {
            throw ShadException.protocol("bad sendMessage input");
        }
        JSONObject response = transport.request("sendMessage", input, session);
        // A send is not confirmed merely because an HTTP 200/OK envelope was
        // received: require the server message identity in a known shape.
        if (validateMessageResponse(response, accountId, objectGuid, null) == null) {
            throw ShadException.protocol("sendMessage response has no message_id");
        }
        return response;
    }

    @NonNull
    public JSONObject editMessage(@NonNull String accountId, @NonNull ShadSession session,
                                  @NonNull String objectGuid, @NonNull String messageId,
                                  @NonNull String text) throws ShadException {
        requireSession(accountId, session);
        requireGuid(objectGuid, "object_guid");
        requireGuid(messageId, "message_id");
        if (text == null) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "null edit text");
        }
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("message_id", messageId);
            input.put("text", text);
        } catch (Exception e) {
            throw ShadException.protocol("bad editMessage input");
        }
        JSONObject response = transport.request("editMessage", input, session);
        String returnedId = validateMessageResponse(response, accountId, objectGuid, messageId);
        if (returnedId != null && !messageId.equals(returnedId)) {
            throw ShadException.protocol("editMessage returned a different message_id");
        }
        return response;
    }

    @NonNull
    public JSONObject deleteMessages(@NonNull String accountId, @NonNull ShadSession session,
                                     @NonNull String objectGuid, @NonNull List<String> messageIds,
                                     boolean deleteForAll) throws ShadException {
        requireSession(accountId, session);
        requireGuid(objectGuid, "object_guid");
        validateMessageIds(messageIds);
        if (messageIds.size() > 50) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT,
                    "deleteMessages accepts 1..50 ids per request");
        }
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("message_ids", new JSONArray(messageIds));
            input.put("type", deleteForAll ? "Global" : "Local");
        } catch (Exception e) {
            throw ShadException.protocol("bad deleteMessages input");
        }
        return transport.request("deleteMessages", input, session);
    }

    @NonNull
    public JSONObject forwardMessages(@NonNull String accountId, @NonNull ShadSession session,
                                      @NonNull String fromObjectGuid, @NonNull String toObjectGuid,
                                      @NonNull List<String> messageIds, boolean hideAuthor) throws ShadException {
        requireSession(accountId, session);
        requireGuid(fromObjectGuid, "from_object_guid");
        requireGuid(toObjectGuid, "to_object_guid");
        validateMessageIds(messageIds);
        if (messageIds.size() > 30) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT,
                    "forwardMessages accepts 1..30 ids per request");
        }
        JSONObject input = new JSONObject();
        try {
            input.put("from_object_guid", fromObjectGuid);
            input.put("to_object_guid", toObjectGuid);
            input.put("message_ids", new JSONArray(messageIds));
            input.put("drop_author", hideAuthor);
            input.put("is_mute", false);
            input.put("rnd", 100000 + random.nextInt(900000));
        } catch (Exception e) {
            throw ShadException.protocol("bad forwardMessages input");
        }
        return transport.request("forwardMessages", input, session);
    }

    @NonNull
    public JSONObject setReaction(@NonNull String accountId, @NonNull ShadSession session,
                                  @NonNull String objectGuid, @NonNull String messageId,
                                  @NonNull String reactionId, boolean add) throws ShadException {
        requireSession(accountId, session);
        requireGuid(objectGuid, "object_guid");
        requireGuid(messageId, "message_id");
        requireGuid(reactionId, "reaction_id");
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("message_id", messageId);
            input.put("reaction_id", reactionId);
            input.put("action", add ? "Add" : "Remove");
        } catch (Exception e) {
            throw ShadException.protocol("bad actionOnMessageReaction input");
        }
        // The UI must apply returned server state, never an optimistic emoji.
        return transport.request("actionOnMessageReaction", input, session);
    }

    @NonNull
    public JSONObject getAvailableReactions(@NonNull String accountId,
                                            @NonNull ShadSession session) throws ShadException {
        requireSession(accountId, session);
        return transport.request("getAvailableReactions", new JSONObject(), session);
    }

    @NonNull
    public JSONObject getChatReactions(@NonNull String accountId, @NonNull ShadSession session,
                                       @NonNull String objectGuid, @NonNull String minId,
                                       @NonNull String maxId) throws ShadException {
        requireSession(accountId, session);
        requireGuid(objectGuid, "object_guid");
        requireGuid(minId, "min_id");
        requireGuid(maxId, "max_id");
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("min_id", minId);
            input.put("max_id", maxId);
        } catch (Exception e) {
            throw ShadException.protocol("bad getChatReaction input");
        }
        return transport.request("getChatReaction", input, session);
    }

    /** Incremental message-update cursor for one conversation and one account. */
    @NonNull
    public JSONObject getMessagesUpdates(@NonNull String accountId, @NonNull ShadSession session,
                                         @NonNull String objectGuid, long stateSeconds)
            throws ShadException {
        requireSession(accountId, session);
        requireGuid(objectGuid, "object_guid");
        requireState(stateSeconds);
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", objectGuid);
            input.put("state", stateSeconds);
        } catch (Exception e) {
            throw ShadException.protocol("bad getMessagesUpdates input");
        }
        return transport.request("getMessagesUpdates", input, session);
    }

    /** Incremental contact-update cursor; each account has its own state. */
    @NonNull
    public JSONObject getContactsUpdates(@NonNull String accountId, @NonNull ShadSession session,
                                         long stateSeconds) throws ShadException {
        requireSession(accountId, session);
        requireState(stateSeconds);
        JSONObject input = new JSONObject();
        try {
            input.put("state", stateSeconds);
        } catch (Exception e) {
            throw ShadException.protocol("bad getContactsUpdates input");
        }
        return transport.request("getContactsUpdates", input, session);
    }

    /** Incremental chat-update cursor; state is seconds since epoch per reference. */
    @NonNull
    public JSONObject getChatsUpdates(@NonNull String accountId, @NonNull ShadSession session,
                                      long stateSeconds) throws ShadException {
        requireSession(accountId, session);
        requireState(stateSeconds);
        JSONObject input = new JSONObject();
        try {
            input.put("state", stateSeconds);
        } catch (Exception e) {
            throw ShadException.protocol("bad getChatsUpdates input");
        }
        return transport.request("getChatsUpdates", input, session);
    }

    // ------------------------------------------------------------- validation

    private static void requireSession(@NonNull String accountId,
                                       @NonNull ShadSession session) throws ShadException {
        if (session == null || accountId == null || accountId.isEmpty()
                || !accountId.equals(session.serverUserGuid)) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT,
                    "account id and Shad session belong to different accounts");
        }
        requireGuid(accountId, "account_id");
        if (!session.deviceRegistered) {
            throw new ShadException(ShadException.FailureKind.INVALID_AUTH,
                    "device registration is pending");
        }
    }

    private static void requireGuid(@NonNull String value, @NonNull String name) throws ShadException {
        if (value == null || value.isEmpty() || containsWhitespace(value) || value.length() > 256) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "invalid " + name);
        }
    }

    @Nullable
    private static String normalizeOptionalGuid(@Nullable String value, @NonNull String name)
            throws ShadException {
        if (value == null || value.isEmpty()) {
            return null;
        }
        requireGuid(value, name);
        return value;
    }

    private static void requireState(long stateSeconds) throws ShadException {
        if (stateSeconds < 0) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "negative update state");
        }
    }

    private static void validateMessageIds(@NonNull List<String> ids) throws ShadException {
        if (ids == null || ids.isEmpty()) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "no message ids");
        }
        for (String id : ids) {
            requireGuid(id, "message_id");
        }
    }

    private static void validateMessageOwner(@NonNull AppMessage message, @NonNull String accountId,
                                             @NonNull String objectGuid) throws ShadException {
        if (message.accountId != null && !accountId.equals(message.accountId)) {
            throw ShadException.protocol("message belongs to a different account");
        }
        if (message.chatGuid == null) {
            message.chatGuid = objectGuid;
        } else if (!objectGuid.equals(message.chatGuid)) {
            throw ShadException.protocol("message belongs to a different conversation");
        }
    }

    private static void validateConversationOwner(@NonNull AppConversation conversation,
                                                  @NonNull String accountId) throws ShadException {
        if (!accountId.equals(conversation.accountId)) {
            throw ShadException.protocol("conversation belongs to a different account");
        }
        AppMessage last = conversation.lastMessage;
        if (last != null) {
            validateMessageOwner(last, accountId, conversation.objectGuid);
        }
    }

    @NonNull
    private static JSONObject data(@NonNull JSONObject response) throws ShadException {
        if (!response.has("data")) {
            return response;
        }
        Object value = response.opt("data");
        if (!(value instanceof JSONObject)) {
            throw ShadException.protocol("response data is not an object");
        }
        return (JSONObject) value;
    }

    @NonNull
    private static JSONArray requiredArrayOrEmpty(@NonNull JSONObject data, @NonNull String method,
                                                   @NonNull String... keys) throws ShadException {
        for (String key : keys) {
            if (data.has(key)) {
                Object value = data.opt(key);
                if (!(value instanceof JSONArray)) {
                    throw ShadException.protocol(method + " field is not an array: " + key);
                }
                return (JSONArray) value;
            }
        }
        // A missing result array is not an empty page. Count-zero is accepted
        // only when the server explicitly supplies that count; an arbitrary or
        // empty object must never be turned into placeholder data.
        if (explicitZeroCount(data)) {
            return new JSONArray();
        }
        throw ShadException.protocol(method + " response has no result array");
    }

    private static boolean explicitZeroCount(@NonNull JSONObject data) {
        String[] keys = {"count", "total"};
        boolean sawZero = false;
        for (String key : keys) {
            if (!data.has(key)) {
                continue;
            }
            Object value = data.opt(key);
            final long number;
            try {
                if (value instanceof Number) {
                    number = ((Number) value).longValue();
                } else if (value instanceof String) {
                    number = Long.parseLong(((String) value).trim());
                } else {
                    return false;
                }
            } catch (Exception ignored) {
                return false;
            }
            if (number != 0) {
                return false;
            }
            sawZero = true;
        }
        return sawZero;
    }

    private static boolean continueField(@NonNull JSONObject object) throws ShadException {
        boolean hasContinue = booleanField(object, "has_continue", false);
        if (!object.has("new_has_continue")) {
            return hasContinue;
        }
        boolean newHasContinue = booleanField(object, "new_has_continue", false);
        if (object.has("has_continue") && hasContinue != newHasContinue) {
            throw ShadException.protocol("conflicting pagination continuation fields");
        }
        return newHasContinue;
    }

    private static boolean booleanField(@NonNull JSONObject object, @NonNull String key,
                                        boolean defaultValue) throws ShadException {
        if (!object.has(key)) {
            return defaultValue;
        }
        Object value = object.opt(key);
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            double number = ((Number) value).doubleValue();
            if (number == 0.0) {
                return false;
            }
            if (number == 1.0) {
                return true;
            }
        }
        if (value instanceof String) {
            String text = ((String) value).trim();
            if ("true".equalsIgnoreCase(text) || "1".equals(text)) {
                return true;
            }
            if ("false".equalsIgnoreCase(text) || "0".equals(text)) {
                return false;
            }
        }
        throw ShadException.protocol("invalid boolean response field: " + key);
    }

    @Nullable
    private static String cursorField(@NonNull JSONObject object, @NonNull String key)
            throws ShadException {
        if (!object.has(key) || object.opt(key) == null || object.opt(key) == JSONObject.NULL) {
            return null;
        }
        Object value = object.opt(key);
        final String text;
        if (value instanceof String) {
            text = (String) value;
        } else if (value instanceof Number) {
            text = String.valueOf(value);
        } else {
            throw ShadException.protocol("invalid pagination cursor: " + key);
        }
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > 256 || containsWhitespace(text)) {
            throw ShadException.protocol("invalid pagination cursor: " + key);
        }
        return text;
    }

    @NonNull
    private static String nextCursor(@NonNull JSONObject data, @NonNull String key,
                                     @NonNull String current, @NonNull Set<String> cursors,
                                     @NonNull String method) throws ShadException {
        if (!current.isEmpty()) {
            cursors.add(current);
        }
        String next = cursorField(data, key);
        if (next == null || next.isEmpty() || cursors.contains(next)) {
            throw ShadException.protocol(method + " pagination cursor did not advance");
        }
        cursors.add(next);
        return next;
    }

    private static int compareMessageIds(@NonNull String a, @NonNull String b,
                                         long aTime, long bTime) {
        try {
            BigInteger ai = new BigInteger(a);
            BigInteger bi = new BigInteger(b);
            int cmp = ai.compareTo(bi);
            if (cmp != 0) {
                return cmp;
            }
        } catch (Exception ignored) {
            // Non-numeric server IDs use timestamp/lexical order below.
        }
        if (aTime >= 0 && bTime >= 0 && aTime != bTime) {
            return Long.compare(aTime, bTime);
        }
        return a.compareTo(b);
    }

    /**
     * Validate identities in the known message response wrappers. A response
     * may contain both an update envelope and its nested message; conflicting
     * IDs/chat/account fields are rejected instead of choosing one silently.
     */
    @Nullable
    private static String validateMessageResponse(@NonNull JSONObject response,
                                                  @NonNull String accountId,
                                                  @NonNull String objectGuid,
                                                  @Nullable String expectedMessageId)
            throws ShadException {
        String[] found = new String[1];
        collectMessageIdentity(response, accountId, objectGuid, expectedMessageId, found, 0);
        return found[0];
    }

    private static void collectMessageIdentity(@Nullable JSONObject object,
                                               @NonNull String accountId,
                                               @NonNull String objectGuid,
                                               @Nullable String expectedMessageId,
                                               @NonNull String[] found,
                                               int depth) throws ShadException {
        if (object == null || depth > 8) {
            return;
        }
        String id = optString(object, "message_id");
        if (id != null) {
            if (expectedMessageId != null && !expectedMessageId.equals(id)) {
                throw ShadException.protocol("message response returned a different message_id");
            }
            if (found[0] != null && !found[0].equals(id)) {
                throw ShadException.protocol("message response contains conflicting message_ids");
            }
            found[0] = id;
        }
        String chat = optString(object, "object_guid");
        if (chat != null && !objectGuid.equals(chat)) {
            throw ShadException.protocol("message response belongs to a different conversation");
        }
        String responseAccount = optString(object, "account_id", "accountId");
        if (responseAccount != null && !accountId.equals(responseAccount)) {
            throw ShadException.protocol("message response belongs to a different account");
        }
        String[] wrappers = {"data", "message_update", "message", "updated_message", "last_message"};
        for (String key : wrappers) {
            Object value = object.opt(key);
            if (value instanceof JSONObject) {
                collectMessageIdentity((JSONObject) value, accountId, objectGuid,
                        expectedMessageId, found, depth + 1);
            }
        }
    }

    @Nullable
    private static String optString(@Nullable JSONObject object, @NonNull String... keys) {
        if (object == null) {
            return null;
        }
        for (String key : keys) {
            Object value = object.opt(key);
            if (value instanceof String && !((String) value).isEmpty()) {
                return (String) value;
            }
            if (value instanceof Number) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    private static boolean containsWhitespace(@NonNull String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
