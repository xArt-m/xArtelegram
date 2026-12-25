/*
 * xArt Sh — quick-reply template manager (general + phone-specific).
 *
 * Templates live in the local database with stable ids and explicit sort
 * order; there is no fixed template-count cap. Phone templates may contain
 * a {phone} variable replaced with the normalized (English-digit) number.
 * Sending always goes through the API client of the account that owns the
 * open conversation, and the server response is awaited before success is
 * reported to the UI.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import org.json.JSONObject;

import java.util.Collections;
import java.util.List;

/** CRUD, ordering and sending for quick-reply templates. */
public final class QuickReplyManager {

    public static final int KIND_GENERAL = 0;
    public static final int KIND_PHONE = 1;

    private QuickReplyManager() {
    }

    private static ShadDatabase database() {
        return ShadAccountRegistry.getInstance().getDatabase();
    }

    public static List<ShadModels.QuickTemplate> listGeneral(boolean enabledOnly) {
        ShadDatabase db = database();
        return db == null ? java.util.Collections.emptyList() : db.listTemplates(KIND_GENERAL, enabledOnly);
    }

    public static List<ShadModels.QuickTemplate> listPhone(boolean enabledOnly) {
        ShadDatabase db = database();
        return db == null ? java.util.Collections.emptyList() : db.listTemplates(KIND_PHONE, enabledOnly);
    }

    public static long add(int kind, String title, String body) {
        ShadDatabase db = database();
        if (db == null) {
            return -1;
        }
        ShadModels.QuickTemplate template = new ShadModels.QuickTemplate();
        template.kind = kind;
        template.title = title;
        template.body = body;
        template.enabled = true;
        template.sortOrder = db.listTemplates(kind, false).size();
        return db.addTemplate(template);
    }

    public static void update(ShadModels.QuickTemplate template) {
        ShadDatabase db = database();
        if (db != null) {
            db.updateTemplate(template);
        }
    }

    public static void delete(long id) {
        ShadDatabase db = database();
        if (db != null) {
            db.deleteTemplate(id);
        }
    }

    public static long duplicate(long id) {
        ShadDatabase db = database();
        if (db == null) {
            return -1;
        }
        for (int kind : new int[]{KIND_GENERAL, KIND_PHONE}) {
            for (ShadModels.QuickTemplate template : db.listTemplates(kind, false)) {
                if (template.id == id) {
                    ShadModels.QuickTemplate copy = new ShadModels.QuickTemplate();
                    copy.kind = template.kind;
                    copy.title = template.title;
                    copy.body = template.body;
                    copy.enabled = template.enabled;
                    copy.sortOrder = db.listTemplates(kind, false).size();
                    return db.addTemplate(copy);
                }
            }
        }
        return -1;
    }

    /** Moves a template one step up (direction -1) or down (+1) within its kind. */
    public static void move(long id, int direction) {
        ShadDatabase db = database();
        if (db == null || direction == 0) {
            return;
        }
        for (int kind : new int[]{KIND_GENERAL, KIND_PHONE}) {
            List<ShadModels.QuickTemplate> list = db.listTemplates(kind, false);
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id == id) {
                    int target = i + direction;
                    if (target < 0 || target >= list.size()) {
                        return;
                    }
                    Collections.swap(list, i, target);
                    for (int j = 0; j < list.size(); j++) {
                        db.setTemplateSortOrder(list.get(j).id, j);
                    }
                    return;
                }
            }
        }
    }

    /**
     * Sends a template into the given conversation through its owning
     * account. Returns the Shad server response; throws on any failure so
     * the UI never shows a fake success.
     */
    public static JSONObject sendTemplate(ShadModels.ConversationKey conversation,
                                          ShadModels.QuickTemplate template,
                                          String phoneNormalized) throws Exception {
        return sendText(conversation, template.applyTo(phoneNormalized));
    }

    public static JSONObject sendText(ShadModels.ConversationKey conversation, String text) throws Exception {
        ShadApiClient client = ShadAccountRegistry.getInstance()
                .clientForConversation(conversation);
        if (client == null) {
            throw new IllegalStateException("Owning Shad account is not connected: "
                    + conversation.localAccountId);
        }
        return client.sendTextMessage(conversation.shadChatId, text, null);
    }
}
