package com.mealie.shop;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class MealieIntegrationTest {
    private MockWebServer server;
    private String endpoint;

    @Before
    public void startServer() throws IOException {
        server = new MockWebServer();
        server.start();
        endpoint = server.url("/").toString();
    }

    @After
    public void stopServer() throws IOException {
        server.shutdown();
    }

    @Test
    public void signInEncodesCredentialsAndListsFollowPagination() throws Exception {
        reply(200, "{\"access_token\":\"test-session\"}");
        reply(200, "{\"total_pages\":2,\"items\":[{\"id\":\"weekly\"}]}");
        reply(200, "{\"total_pages\":2,\"items\":[{\"id\":\"pantry\"}]}");

        Mealie client = Mealie.signIn(endpoint, "a+b@example.test", "a b&=");
        JSONArray lists = client.lists();
        assertEquals("weekly", lists.getJSONObject(0).getString("id"));
        assertEquals("pantry", lists.getJSONObject(1).getString("id"));

        RecordedRequest auth = server.takeRequest();
        assertEquals("POST", auth.getMethod());
        assertEquals("/api/auth/token", auth.getPath());
        assertNull(auth.getHeader("Authorization"));
        assertEquals("application/x-www-form-urlencoded", auth.getHeader("Content-Type"));
        assertEquals("username=a%2Bb%40example.test&password=a+b%26%3D&remember_me=true", auth.getBody().readUtf8());
        for (int page = 1; page <= 2; page++) {
            RecordedRequest request = server.takeRequest();
            assertEquals("Bearer test-session", request.getHeader("Authorization"));
            assertEquals("/api/households/shopping/lists?page=" + page + "&perPage=50", request.getPath());
        }
    }

    @Test
    public void writesItemOptionsAndPreservesDataWhenCheckingOff() throws Exception {
        reply(201, "{}");
        reply(200, "{\"id\":\"item\",\"note\":\"Plain\",\"labelId\":\"dairy\",\"checked\":false}");
        reply(200, "{}");
        reply(204, "");
        Mealie client = new Mealie(endpoint, "test-session");

        client.add("weekly", "Plain", 2.5, "skyr", "tub", "dairy");
        client.check("item", true);
        client.delete("item");

        RecordedRequest add = server.takeRequest();
        assertEquals("POST", add.getMethod());
        assertEquals("/api/households/shopping/items", add.getPath());
        assertEquals("application/json", add.getHeader("Content-Type"));
        JSONObject item = new JSONObject(add.getBody().readUtf8());
        assertEquals("weekly", item.getString("shoppingListId"));
        assertEquals(2.5, item.getDouble("quantity"), 0);
        assertEquals("skyr", item.getString("foodId"));
        assertEquals("tub", item.getString("unitId"));
        assertEquals("dairy", item.getString("labelId"));
        assertEquals("Plain", item.getString("note"));

        assertEquals("GET", server.takeRequest().getMethod());
        RecordedRequest check = server.takeRequest();
        assertEquals("PUT", check.getMethod());
        assertEquals("/api/households/shopping/items/item", check.getPath());
        JSONObject checked = new JSONObject(check.getBody().readUtf8());
        assertTrue(checked.getBoolean("checked"));
        assertEquals("Plain", checked.getString("note"));
        assertEquals("dairy", checked.getString("labelId"));
        assertEquals("DELETE", server.takeRequest().getMethod());
    }

    @Test
    public void authenticationErrorsIdentifyWhichCredentialsFailed() throws Exception {
        reply(401, "{}");
        reply(403, "{}");

        IOException invalidCredentials = assertThrows(IOException.class,
                () -> Mealie.signIn(endpoint, "invalid@example.test", "incorrect"));
        IOException expiredSession = assertThrows(Mealie.SessionExpired.class,
                () -> new Mealie(endpoint, "expired-session").lists());

        assertTrue(invalidCredentials.getMessage().contains("email and password"));
        assertTrue(expiredSession.getMessage().contains("Sign in again"));
    }

    private void reply(int status, String body) {
        server.enqueue(new MockResponse().setResponseCode(status).setBody(body));
    }
}
