/*
 * xA Sh — phone-based quick replies.
 *
 * When an incoming message contains a phone number, long-pressing the number opens a
 * menu of predefined responses. The operator configures these templates in Settings;
 * there is no limit on how many they add. Sending always uses the currently open
 * conversation's account. Templates are stored locally (plain text is fine — these are
 * the operator's own canned replies, not credentials).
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

public final class QuickRepliesManager {

    public static final class Item {
        public String id;
        public String title;
        public String content;
        public boolean enabled = true;
        public int order;

        public Item() {
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("title", title);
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
            i.title = o.optString("title");
            i.content = o.optString("content");
            i.enabled = o.optBoolean("enabled", true);
            i.order = o.optInt("order", 0);
            return i;
        }
    }

    private static final String PREFS = "xart_quick_replies";
    private final SharedPreferences prefs;

    public QuickRepliesManager(@NonNull Context context) {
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

    public void add(@NonNull String title, @NonNull String content) {
        List<Item> list = getAll();
        Item i = new Item();
        i.id = "qr_" + System.currentTimeMillis();
        i.title = title;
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
