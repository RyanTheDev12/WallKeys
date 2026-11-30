package com.wallkeys;

import org.json.JSONObject;

import java.util.Locale;

/** Turns /stats and weather JSON into the big value / small detail shown on live tiles. */
final class LiveTiles {
    private LiveTiles() {}

    static final class Value {
        String big = "—", small = "";
        int percent = -1; // >= 0 shows a bar
    }

    static boolean isPcTile(String tile) {
        switch (tile) {
            case "cpu": case "ram": case "gpu": case "gpu_temp": case "disk": case "uptime":
                return true;
        }
        return false;
    }

    static Value fromStats(String tile, JSONObject s) {
        Value v = new Value();
        if (s == null) return v;
        switch (tile) {
            case "cpu":
                pct(v, s.optDouble("cpu", -1));
                break;
            case "ram": {
                JSONObject r = s.optJSONObject("ram");
                if (r != null) {
                    pct(v, r.optDouble("pct", -1));
                    v.small = gb(r.optLong("used")) + " / " + gb(r.optLong("total"));
                }
                break;
            }
            case "disk": {
                JSONObject d = s.optJSONObject("disk");
                if (d != null) {
                    pct(v, d.optDouble("pct", -1));
                    v.small = gb(d.optLong("free")) + " free";
                }
                break;
            }
            case "gpu": {
                JSONObject g = s.optJSONObject("gpu");
                if (g == null) { v.big = "n/a"; v.small = "NVIDIA only"; break; }
                pct(v, g.optDouble("pct", -1));
                v.small = Math.round(g.optDouble("temp")) + "°C";
                break;
            }
            case "gpu_temp": {
                JSONObject g = s.optJSONObject("gpu");
                if (g == null) { v.big = "n/a"; v.small = "NVIDIA only"; break; }
                long t = Math.round(g.optDouble("temp"));
                v.big = t + "°";
                v.percent = (int) Math.max(0, Math.min(100, t));
                break;
            }
            case "uptime": {
                long sec = s.optLong("uptime");
                long d = sec / 86400, h = (sec % 86400) / 3600, m = (sec % 3600) / 60;
                v.big = d > 0 ? d + "d " + h + "h" : h > 0 ? h + "h " + m + "m" : m + "m";
                break;
            }
        }
        return v;
    }

    private static void pct(Value v, double p) {
        if (p < 0) return;
        v.big = Math.round(p) + "%";
        v.percent = (int) Math.round(p);
    }

    private static String gb(long bytes) {
        double g = bytes / 1073741824.0;
        return g >= 100 ? String.format(Locale.US, "%.0f GB", g) : String.format(Locale.US, "%.1f GB", g);
    }

    // ---------------------------------------------------------------- weather (Open-Meteo)

    static JSONObject fetchWeather(double lat, double lon, String units) throws Exception {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,is_day"
                        + "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto&temperature_unit=%s",
                lat, lon, "celsius".equals(units) ? "celsius" : "fahrenheit");
        return new JSONObject(Http.requestString("GET", url, null, null, 8000));
    }

    static Value fromWeather(JSONObject w) {
        Value v = new Value();
        if (w == null) return v;
        JSONObject cur = w.optJSONObject("current");
        if (cur == null) return v;
        v.big = Math.round(cur.optDouble("temperature_2m")) + "°";
        JSONObject daily = w.optJSONObject("daily");
        String hiLo = "";
        if (daily != null && daily.optJSONArray("temperature_2m_max") != null) {
            hiLo = " · " + Math.round(daily.optJSONArray("temperature_2m_max").optDouble(0)) + "°/"
                    + Math.round(daily.optJSONArray("temperature_2m_min").optDouble(0)) + "°";
        }
        v.small = describe(cur.optInt("weather_code")) + hiLo;
        return v;
    }

    static String weatherIcon(JSONObject w) {
        JSONObject cur = w == null ? null : w.optJSONObject("current");
        if (cur == null) return "⛅";
        int c = cur.optInt("weather_code");
        boolean day = cur.optInt("is_day", 1) == 1;
        if (c == 0) return day ? "☀️" : "🌙";
        if (c <= 2) return day ? "🌤️" : "☁️";
        if (c == 3) return "☁️";
        if (c == 45 || c == 48) return "🌫️";
        if (c >= 51 && c <= 67) return "🌧️";
        if (c >= 71 && c <= 77) return "❄️";
        if (c >= 80 && c <= 82) return "🌦️";
        if (c >= 85 && c <= 86) return "🌨️";
        if (c >= 95) return "⛈️";
        return "⛅";
    }

    private static String describe(int c) {
        if (c == 0) return "Clear";
        if (c <= 2) return "Partly cloudy";
        if (c == 3) return "Cloudy";
        if (c == 45 || c == 48) return "Fog";
        if (c >= 51 && c <= 57) return "Drizzle";
        if (c >= 61 && c <= 67) return "Rain";
        if (c >= 71 && c <= 77) return "Snow";
        if (c >= 80 && c <= 82) return "Showers";
        if (c >= 85 && c <= 86) return "Snow showers";
        if (c >= 95) return "Storms";
        return "";
    }
}
