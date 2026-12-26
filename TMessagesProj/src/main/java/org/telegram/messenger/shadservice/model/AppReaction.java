package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Application-level reaction model.
 *
 * <p>Evidenced: the reaction catalog RPC {@code getAvailableReactions}
 * (MAXRubika) and the action parameters (object_guid, message_id,
 * reaction_id, action Add|Remove). Payload sub-shape (counts, "mine") is NOT
 * yet evidenced from live responses, so {@code count}/{@code isMine} stay at
 * their unset defaults until the Phase 7 device gate confirms them —
 * condition 5: no assumed fields.</p>
 */
public final class AppReaction {

    public String reactionId;
    /** -1 = not evidenced by server payload (yet). */
    public int count = -1;
    public boolean isMine;

    @Nullable
    public static AppReaction fromJson(@Nullable JSONObject o) {
        if (o == null) {
            return null;
        }
        AppReaction r = new AppReaction();
        r.reactionId = AppUser.str(o, "reaction_id", "id");
        long c = AppAttachment.optLong(o, "count", -1L);
        if (c >= 0) {
            r.count = (int) c;
        }
        r.isMine = AppUser.optBool(o, "is_mine");
        return r.reactionId != null ? r : null;
    }

    @NonNull
    public static AppReaction byId(@NonNull String reactionId) {
        AppReaction r = new AppReaction();
        r.reactionId = reactionId;
        return r;
    }
}
