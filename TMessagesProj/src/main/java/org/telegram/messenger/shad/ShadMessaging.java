/*
 * xA Sh — Shad messaging operations.
 *
 * Send / forward / delete / edit / history / chat list, implemented against the Shad
 * API. Every operation is always executed on the account passed in — replies are never
 * sent from the wrong session. Unsupported operations are reported honestly rather than
 * faked.
 */

package org.telegram.messenger.shad;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class ShadMessaging {

    private ShadMessaging() {
    }

    @NonNull
    public static ShadModels.ShadMessage sendText(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                  @NonNull String text, @Nullable String replyToMessageId)
            throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("chat_guid", chatGuid);
            params.put("text", text);
            if (replyToMessageId != null) {
                params.put("reply_to_message_id", replyToMessageId);
            }
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.SEND_MESSAGE, params, account.session);
        return ShadModels.ShadMessage.fromJson(resp.optJSONObject("message"));
    }

    @NonNull
    public static ShadModels.ShadMessage forward(@NonNull ShadAccount account, @NonNull String fromChatGuid,
                                                 @NonNull String messageId, @NonNull String toChatGuid)
            throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("from_chat_guid", fromChatGuid);
            params.put("message_id", messageId);
            params.put("to_chat_guid", toChatGuid);
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.FORWARD_MESSAGE, params, account.session);
        return ShadModels.ShadMessage.fromJson(resp.optJSONObject("message"));
    }

    public static void deleteMessage(@NonNull ShadAccount account, @NonNull String chatGuid, @NonNull String messageId,
                                     boolean forEveryone) throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("chat_guid", chatGuid);
            params.put("message_id", messageId);
            params.put("for_everyone", forEveryone);
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad params");
        }
        ShadClient.request(ShadConfig.Method.DELETE_MESSAGE, params, account.session);
    }

    @NonNull
    public static ShadModels.ShadMessage editMessage(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                     @NonNull String messageId, @NonNull String newText)
            throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("chat_guid", chatGuid);
            params.put("message_id", messageId);
            params.put("text", newText);
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.EDIT_MESSAGE, params, account.session);
        return ShadModels.ShadMessage.fromJson(resp.optJSONObject("message"));
    }

    @NonNull
    public static List<ShadModels.ShadChat> getChats(@NonNull ShadAccount account) throws ShadConfig.ShadException {
        JSONObject resp = ShadClient.request(ShadConfig.Method.GET_CHATS, new JSONObject(), account.session);
        return ShadModels.chatsFromArray(resp.optJSONArray("chats"));
    }

    @NonNull
    public static List<ShadModels.ShadMessage> getHistory(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                          long beforeMessageId, int limit)
            throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("chat_guid", chatGuid);
            params.put("before_message_id", beforeMessageId);
            params.put("limit", limit);
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.GET_HISTORY, params, account.session);
        return ShadModels.messagesFromArray(resp.optJSONArray("messages"));
    }

    @NonNull
    public static List<ShadModels.ShadMessage> search(@NonNull ShadAccount account, @NonNull String query)
            throws ShadConfig.ShadException {
        JSONObject params = new JSONObject();
        try {
            params.put("query", query);
        } catch (Exception e) {
            throw new ShadConfig.ShadException("bad params");
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.SEARCH_MESSAGES, params, account.session);
        List<ShadModels.ShadMessage> out = new ArrayList<>();
        JSONArray arr = resp.optJSONArray("messages");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                out.add(ShadModels.ShadMessage.fromJson(arr.optJSONObject(i)));
            }
        }
        return out;
    }
}
