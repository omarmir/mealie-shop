package com.mealie.shop;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class MealieUnitTest {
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
