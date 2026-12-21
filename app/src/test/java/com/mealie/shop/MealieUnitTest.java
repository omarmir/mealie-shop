package com.mealie.shop;

import org.junit.Test;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Set;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class MealieUnitTest {
    @Test
    public void purchasesUseLocalMidnightAndHandleMissingDates() throws Exception {
        LocalDate today = LocalDate.of(2026, 12, 20);
        ZoneId zone = ZoneId.of("America/Toronto");
        Set<String> local = Collections.singleton("local");
        JSONObject item = new JSONObject().put("id", "remote");
        assertEquals(false, Mealie.purchasedToday(item, today, zone, local));
        item.put("updatedAt", "2026-12-20T04:59:59Z");
        assertEquals(false, Mealie.purchasedToday(item, today, zone, local));
        item.put("updatedAt", "2026-12-20T05:00:00.000000");
        assertEquals(true, Mealie.purchasedToday(item, today, zone, local));
        item.put("updatedAt", "2026-12-21T01:00:00+02:00");
        assertEquals(true, Mealie.purchasedToday(item, today, zone, local));
        item.put("updatedAt", "bad-date").put("id", "local");
        assertEquals(true, Mealie.purchasedToday(item, today, zone, local));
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
