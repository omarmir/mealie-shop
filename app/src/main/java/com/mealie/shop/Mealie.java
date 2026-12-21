package com.mealie.shop;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

final class Mealie {
    private static final String SHOPPING = "/api/households/shopping/";
    private final String server;
    private final String token;

    Mealie(String server, String token) throws Exception {
        this.server = normalizeServer(server, BuildConfig.DEBUG);
        this.token = token;
    }

    static String normalizeServer(String server, boolean allowHttp) throws IOException {
        URL url = new URL(server);
        boolean supported = "https".equals(url.getProtocol())
                || (allowHttp && "http".equals(url.getProtocol()));
        if (!supported || url.getHost().isEmpty() || url.getUserInfo() != null
                || url.getQuery() != null || url.getRef() != null) {
            throw new IOException("Enter a valid HTTPS URL for your Mealie server.");
        }
        return server.replaceAll("/+$", "");
    }

    static Mealie signIn(String server, String email, String password) throws Exception {
        Mealie unsigned = new Mealie(server, null);
        String form = "username=" + URLEncoder.encode(email, "UTF-8")
                + "&password=" + URLEncoder.encode(password, "UTF-8") + "&remember_me=true";
        JSONObject response = unsigned.exchange("POST", "/api/auth/token", form,
                "application/x-www-form-urlencoded");
        return new Mealie(server, response.getString("access_token"));
    }

    static final class SessionExpired extends IOException {
        SessionExpired() {
            super("Mealie denied access. Sign in again from Connection.");
        }
    }

    JSONArray lists() throws Exception {
        return catalog(SHOPPING + "lists", null);
    }

    JSONArray catalog(String path, String search) throws Exception {
        JSONArray entries = new JSONArray();
        String filter = search == null ? "" : "&search=" + URLEncoder.encode(search, "UTF-8");
        int page = 1;
        JSONObject response;
        do {
            response = exchange("GET", path + "?page=" + page + "&perPage=50" + filter, null, null);
            JSONArray items = response.getJSONArray("items");
            for (int i = 0; i < items.length(); i++) {
                entries.put(items.getJSONObject(i));
            }
            page++;
        } while (page <= response.getInt("total_pages"));
        return entries;
    }

    JSONObject list(String id) throws Exception {
        return request("GET", "lists/" + id, null);
    }

    JSONObject createList(String name) throws Exception {
        return request("POST", "lists", new JSONObject().put("name", name));
    }

    void add(String listId, String note, double quantity, String foodId, String unitId,
             String labelId) throws Exception {
        JSONObject item = new JSONObject().put("shoppingListId", listId)
                .put("note", note).put("quantity", quantity)
                .put("foodId", foodId).put("unitId", unitId).put("labelId", labelId);
        request("POST", "items", item);
    }

    static boolean purchasedToday(JSONObject item, LocalDate today, ZoneId zone, Set<String> local) {
        // Mealie exposes the last edit time, with no separate checked timestamp.
        if (local.contains(item.optString("id"))) return true;
        String stamp = item.optString("updatedAt", "");
        if (stamp.isEmpty()) return false;
        try {
            return OffsetDateTime.parse(stamp).atZoneSameInstant(zone).toLocalDate().equals(today);
        } catch (DateTimeParseException noOffset) {
            try {
                return LocalDateTime.parse(stamp).atOffset(ZoneOffset.UTC)
                        .atZoneSameInstant(zone).toLocalDate().equals(today);
            } catch (DateTimeParseException missing) {
                return false;
            }
        }
    }

    void check(String id, boolean checked) throws Exception {
        JSONObject item = request("GET", "items/" + id, null);
        request("PUT", "items/" + id, item.put("checked", checked));
    }

    void delete(String id) throws Exception {
        request("DELETE", "items/" + id, null);
    }

    private JSONObject request(String method, String path, JSONObject body) throws Exception {
        return exchange(method, SHOPPING + path, body == null ? null : body.toString(), "application/json");
    }

    private JSONObject exchange(String method, String path, String body, String contentType) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(server + path).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setRequestMethod(method);
            if (token != null) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", contentType);
                try (java.io.OutputStream output = connection.getOutputStream()) {
                    output.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = connection.getResponseCode();
            if (token == null && (status == 400 || status == 401 || status == 403)) {
                throw new IOException("Mealie rejected the sign-in. Check your email and password.");
            }
            if (status == 401 || status == 403) {
                throw new SessionExpired();
            }
            if (status < 200 || status >= 300) {
                throw new IOException("Mealie returned HTTP " + status + ".");
            }
            if ("DELETE".equals(method)) {
                return new JSONObject();
            }
            try (java.io.InputStream input = connection.getInputStream()) {
                java.io.ByteArrayOutputStream content = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    content.write(buffer, 0, count);
                }
                return new JSONObject(content.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }
}
