package com.wallkeys;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/** Home Assistant REST API client (long-lived access token). */
final class HaClient {
    private final String base;
    private final Map<String, String> auth;

    HaClient(String url, String token) {
        String u = url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        this.base = u;
        this.auth = Collections.singletonMap("Authorization", "Bearer " + token);
    }

    /** service is "domain.service", e.g. "light.toggle". */
    void callService(String service, JSONObject data) throws IOException {
        int dot = service.indexOf('.');
        if (dot <= 0 || dot == service.length() - 1) {
            throw new IOException("Bad HA service '" + service + "' (use domain.service)");
        }
        String url = base + "/api/services/" + service.substring(0, dot) + "/" + service.substring(dot + 1);
        Http.requestString("POST", url, auth, data == null ? "{}" : data.toString(), 5000);
    }

    /** Returns the entity's state string, e.g. "on", "off", "playing". */
    String getState(String entityId) throws Exception {
        String json = Http.requestString("GET", base + "/api/states/" + entityId, auth, null, 4000);
        return new JSONObject(json).optString("state", "unknown");
    }
}
