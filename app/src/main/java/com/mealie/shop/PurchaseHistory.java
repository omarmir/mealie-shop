package com.mealie.shop;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

final class PurchaseHistory {
    // updatedAt changes on any edit. Only an observed transition establishes a check-off.
    static Set<String> reconcile(Set<String> today, JSONObject previous, JSONObject current) {
        Set<String> ids = new HashSet<>(today);
        Set<String> unchecked = new HashSet<>();
        if (previous != null && current.optString("id").equals(previous.optString("id"))) {
            JSONArray before = previous.optJSONArray("listItems");
            for (int i = 0; before != null && i < before.length(); i++) {
                JSONObject item = before.optJSONObject(i);
                if (!item.optBoolean("checked")) unchecked.add(item.optString("id"));
            }
        }
        JSONArray items = current.optJSONArray("listItems");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            String id = item.optString("id");
            if (!item.optBoolean("checked")) ids.remove(id);
            else if (unchecked.contains(id)) ids.add(id);
        }
        return ids;
    }
}
