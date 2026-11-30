package com.wallkeys;

import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

/** Talks to WallKeys.exe on a Windows PC. */
final class AgentClient {
    private final String base;
    private final Map<String, String> auth;

    AgentClient(String host, int port, String token) {
        this.base = "http://" + host.trim() + ":" + port;
        this.auth = Collections.singletonMap("X-Deck-Token", token);
    }

    String fetchConfig() throws IOException {
        return Http.requestString("GET", base + "/config", auth, null, 4000);
    }

    /** Layout version hash from WallKeys.exe (changes on every save). Throws on older agents. */
    String fetchVersion() throws Exception {
        String json = Http.requestString("GET", base + "/version", auth, null, 3000);
        return new JSONObject(json).getString("version");
    }

    JSONObject fetchStats() throws Exception {
        return new JSONObject(Http.requestString("GET", base + "/stats", auth, null, 3000));
    }

    /** Unauthenticated reachability check; returns the agent's /ping JSON. */
    JSONObject ping() throws Exception {
        return new JSONObject(Http.requestString("GET", base + "/ping", null, null, 2500));
    }

    void runAction(JSONObject action) throws IOException {
        Http.requestString("POST", base + "/action", auth, action.toString(), 5000);
    }

    byte[] fetchIcon(String name) throws IOException {
        String enc = URLEncoder.encode(name, StandardCharsets.UTF_8.name()).replace("+", "%20");
        return Http.request("GET", base + "/icons/" + enc, auth, null, 5000);
    }
}
