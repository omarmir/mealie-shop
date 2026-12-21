package com.mealie.shop;

import org.junit.Test;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Collections;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class MealieUnitTest {
    private JSONObject listWithChecks(int count) throws Exception {
        JSONArray items = new JSONArray();
        for (int i = 0; i < 51; i++) {
            items.put(new JSONObject().put("id", "item-" + i).put("checked", i < count)
                    .put("updatedAt", java.time.Instant.now().toString()));
        }
        return new JSONObject().put("id", "weekly").put("listItems", items);
    }

    @Test
    public void editingAllItemsDoesNotTurnOldPurchasesIntoTodaysPurchases() throws Exception {
        Set<String> none = Collections.emptySet();
        JSONObject original = listWithChecks(50);
        assertEquals(none, PurchaseHistory.reconcile(none, null, original));
        assertEquals(none, PurchaseHistory.reconcile(none, original, listWithChecks(50)));
        Set<String> local = Collections.singleton("item-5");
        assertEquals(local, PurchaseHistory.reconcile(local, null, original));
    }

    @Test
    public void syncedCheckAndUndoOnlyAffectTheChangedItem() throws Exception {
        JSONObject before = listWithChecks(50);
        JSONObject after = listWithChecks(51);
        Set<String> today = PurchaseHistory.reconcile(Collections.emptySet(), before, after);
        assertEquals(Collections.singleton("item-50"), today);
        assertEquals(Collections.emptySet(), PurchaseHistory.reconcile(today, after, before));
        before.put("id", "other-list");
        assertEquals(Collections.emptySet(), PurchaseHistory.reconcile(Collections.emptySet(), before, after));
    }

    @Test
    public void keepsServerSubpathAndRemovesTrailingSlashes() throws IOException {
        assertEquals("https://example.test/mealie",
                Mealie.normalizeServer("https://example.test/mealie///", false));
    }

    @Test
    public void httpIsOnlyAvailableWhenExplicitlyAllowed() throws IOException {
        String server = "http://127.0.0.1:9925";
        assertThrows(IOException.class, () -> Mealie.normalizeServer(server, false));
        assertEquals(server, Mealie.normalizeServer(server, true));
    }

    @Test
    public void rejectsMissingHostCredentialsQueryFragmentAndOtherProtocols() {
        for (String value : new String[]{
                "", "https:///mealie", "https://a:b@example.test", "https://example.test/?token=x",
                "https://example.test/#fragment", "file:///mealie"
        }) {
            assertThrows(value, IOException.class, () -> Mealie.normalizeServer(value, true));
        }
    }
}
