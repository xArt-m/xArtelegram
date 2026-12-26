/*
 * xA Sh — general quick messages.
 *
 * Independent of phone-number detection. A dedicated button near the composer opens a
 * Telegram-style bottom sheet of saved responses; tapping one sends it to the currently
 * open conversation (after explicit operator selection). Unlimited user templates,
 * each editable, removable, reorderable and selectable. Persian and English supported.
 */

package org.telegram.messenger.xart;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class QuickMessagesManager {

    public static final class Item {
        public String id;
        public String content;
        public boolean enabled = true;
        public int order;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("content", content);
                o.put("enabled", enabled);
                o.put("order", order);
            } catch (Exception ignore) {
            }
            return o;
        }

        public static Item fromJson(JSONObject o) {
            Item i = new Item();
            i.id = o.optString("id");
            i.content = o.optString("content");
            i.enabled = o.optBoolean("enabled", true);
            i.order = o.optInt("order", 0);
            return i;
        }
    }

    private static final String PREFS = "xart_quick_messages";
    private final SharedPreferences prefs;

    public QuickMessagesManager(@NonNull Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @NonNull
    public List<Item> getAll() {
        List<Item> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("items", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                list.add(Item.fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception ignore) {
        }
        list.sort(Comparator.comparingInt(a -> a.order));
        return list;
    }

    @NonNull
    public List<Item> getEnabled() {
        List<Item> out = new ArrayList<>();
        for (Item i : getAll()) {
            if (i.enabled) {
                out.add(i);
            }
        }
        return out;
    }

    public void add(@NonNull String content) {
        List<Item> list = getAll();
        Item i = new Item();
        i.id = "qm_" + System.currentTimeMillis();
        i.content = content;
        i.order = list.size();
        list.add(i);
        save(list);
    }

    public void update(@NonNull Item item) {
        List<Item> list = getAll();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(item.id)) {
                list.set(i, item);
                break;
            }
        }
        save(list);
    }

    public void delete(@NonNull String id) {
        List<Item> list = getAll();
        list.removeIf(i -> i.id.equals(id));
        save(list);
    }

    public void setEnabled(@NonNull String id, boolean enabled) {
        List<Item> list = getAll();
        for (Item i : list) {
            if (i.id.equals(id)) {
                i.enabled = enabled;
                break;
            }
        }
        save(list);
    }

    public void reorder(@NonNull List<String> orderedIds) {
        List<Item> list = getAll();
        for (int i = 0; i < orderedIds.size(); i++) {
            for (Item it : list) {
                if (it.id.equals(orderedIds.get(i))) {
                    it.order = i;
                    break;
                }
            }
        }
        save(list);
    }

    private void save(@NonNull List<Item> list) {
        JSONArray arr = new JSONArray();
        for (Item i : list) {
            arr.put(i.toJson());
        }
        prefs.edit().putString("items", arr.toString()).apply();
    }
}
