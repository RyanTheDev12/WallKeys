package com.wallkeys;

import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Parsed form of config.json (served by the PC agent at GET /config). */
final class DeckConfig {
    int columns = 5;
    int rows = 3;
    int background = Color.parseColor("#101014");
    int defaultColor = Color.parseColor("#2b2d42");
    int defaultOnColor = Color.parseColor("#f9c74f");
    int statePollSeconds = 3;
    int textColor = Color.WHITE;
    boolean raised = true;

    // Tablet display: follow the main PC's power state
    boolean sleepWithPc;
    int sleepAfterSeconds = 30;
    boolean wol = true;

    // Weather tiles
    double weatherLat = Double.NaN, weatherLon = Double.NaN;
    String weatherUnits = "fahrenheit";

    String haUrl, haToken;
    String obsHost, obsPassword;
    int obsPort = 4455;

    final List<Page> pages = new ArrayList<>();

    /** Other PCs running WallKeys.exe, keyed by id; PC actions with "pc": id go straight to them. */
    final java.util.Map<String, Pc> pcs = new java.util.HashMap<>();

    static final class Pc {
        String id, name, host, token;
        int port = 8765;
    }

    static final class Page {
        String id, name;
        int columns, rows; // 0 = use deck default
        final List<Button> buttons = new ArrayList<>();
    }

    static final class Button {
        boolean empty;
        String label = "", icon = "", image;
        int color, onColor;
        Integer textColor;
        String stateEntity;
        boolean showState;
        String tile, tilePc;   // live tile: cpu, ram, gpu, gpu_temp, disk, uptime, clock, date, weather
        boolean confirm;       // require a second tap
        List<String> onStates = Arrays.asList("on", "playing", "open");
        JSONObject action;
    }

    Page findPage(String id) {
        if (id == null) return null;
        for (Page p : pages) if (id.equals(p.id)) return p;
        return null;
    }

    String obsKey() {
        return obsHost == null ? null : obsHost + ":" + obsPort + ":" + obsPassword;
    }

    static DeckConfig parse(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        DeckConfig c = new DeckConfig();

        JSONObject grid = root.optJSONObject("grid");
        if (grid != null) {
            c.columns = Math.max(1, grid.optInt("columns", c.columns));
            c.rows = Math.max(1, grid.optInt("rows", c.rows));
        }
        JSONObject theme = root.optJSONObject("theme");
        if (theme != null) {
            c.background = color(theme.optString("background", null), c.background);
            c.defaultColor = color(theme.optString("button", null), c.defaultColor);
            c.defaultOnColor = color(theme.optString("on", null), c.defaultOnColor);
            c.textColor = color(theme.optString("text", null), c.textColor);
            c.raised = !"flat".equals(theme.optString("style", "raised"));
        }
        JSONObject display = root.optJSONObject("display");
        if (display != null) {
            c.sleepWithPc = display.optBoolean("sleep_with_pc", false);
            c.sleepAfterSeconds = Math.max(10, display.optInt("sleep_after_seconds", 30));
            c.wol = display.optBoolean("wol", true);
        }
        JSONObject weather = root.optJSONObject("weather");
        if (weather != null && weather.has("lat") && weather.has("lon")) {
            c.weatherLat = weather.optDouble("lat");
            c.weatherLon = weather.optDouble("lon");
            c.weatherUnits = weather.optString("units", "fahrenheit");
        }
        c.statePollSeconds = Math.max(1, root.optInt("state_poll_seconds", c.statePollSeconds));

        JSONObject ha = root.optJSONObject("homeassistant");
        if (ha != null && !ha.optString("url").isEmpty() && !ha.optString("token").isEmpty()) {
            c.haUrl = ha.getString("url");
            c.haToken = ha.getString("token");
        }
        JSONObject obs = root.optJSONObject("obs");
        if (obs != null && !obs.optString("host").isEmpty()) {
            c.obsHost = obs.getString("host");
            c.obsPort = obs.optInt("port", 4455);
            c.obsPassword = obs.optString("password", "");
        }

        JSONArray pcs = root.optJSONArray("pcs");
        if (pcs != null) {
            for (int i = 0; i < pcs.length(); i++) {
                JSONObject pj = pcs.optJSONObject(i);
                if (pj == null || pj.optString("id").isEmpty() || pj.optString("host").isEmpty()) continue;
                Pc pc = new Pc();
                pc.id = pj.getString("id");
                pc.name = pj.optString("name", pc.id);
                pc.host = pj.getString("host");
                pc.port = pj.optInt("port", 8765);
                pc.token = pj.optString("token", "");
                c.pcs.put(pc.id, pc);
            }
        }

        JSONArray pages = root.getJSONArray("pages");
        for (int i = 0; i < pages.length(); i++) {
            JSONObject pj = pages.getJSONObject(i);
            Page p = new Page();
            p.id = pj.optString("id", "page" + i);
            p.name = pj.optString("name", p.id);
            p.columns = pj.optInt("columns", 0);
            p.rows = pj.optInt("rows", 0);
            JSONArray bs = pj.optJSONArray("buttons");
            if (bs != null) {
                for (int j = 0; j < bs.length(); j++) {
                    p.buttons.add(parseButton(bs.optJSONObject(j), c));
                }
            }
            c.pages.add(p);
        }
        if (c.pages.isEmpty()) throw new JSONException("config has no pages");
        return c;
    }

    private static Button parseButton(JSONObject b, DeckConfig c) {
        Button btn = new Button();
        if (b == null || b.length() == 0) {
            btn.empty = true;
            return btn;
        }
        btn.label = b.optString("label", "");
        btn.icon = b.optString("icon", "");
        btn.image = b.has("image") ? b.optString("image") : null;
        btn.color = color(b.optString("color", null), c.defaultColor);
        btn.onColor = color(b.optString("on_color", null), c.defaultOnColor);
        if (b.has("text_color")) btn.textColor = color(b.optString("text_color"), Color.WHITE);
        btn.stateEntity = b.has("state_entity") ? b.optString("state_entity") : null;
        btn.showState = b.optBoolean("show_state", false);
        JSONArray on = b.optJSONArray("on_states");
        if (on != null) {
            List<String> list = new ArrayList<>();
            for (int i = 0; i < on.length(); i++) list.add(on.optString(i));
            btn.onStates = list;
        }
        btn.action = b.optJSONObject("action");
        btn.tile = b.optString("tile", "").isEmpty() ? null : b.optString("tile");
        btn.tilePc = b.optString("tile_pc", "");
        btn.confirm = b.optBoolean("confirm", false);
        return btn;
    }

    private static int color(String s, int fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try {
            return Color.parseColor(s);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
