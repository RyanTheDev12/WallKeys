package com.wallkeys;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Executes button actions off the UI thread.
 *
 * Action types:
 *   pc     - forwarded to the Windows agent (hotkey, text, launch, url, shell)
 *   ha     - Home Assistant service call  {"service":"light.toggle","data":{...}}
 *   obs    - OBS WebSocket request        {"request":"ToggleRecord","data":{...}}
 *   page   - switch page                  {"page":"obs"}  or {"page":"back"}
 *   delay  - wait                         {"ms":500}
 *   multi  - run steps in order           {"steps":[ ...actions... ]}
 */
final class ActionRunner {
    interface Callback { void done(boolean ok, String message); }
    interface Navigator { void navigate(String pageId); }

    private final ExecutorService exec = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AgentClient agent;
    private final java.util.Map<String, DeckConfig.Pc> pcs;
    private final java.util.Map<String, AgentClient> pcClients = new java.util.concurrent.ConcurrentHashMap<>();
    private final HaClient ha;
    private final ObsClient obs;
    private final Navigator nav;

    ActionRunner(AgentClient agent, java.util.Map<String, DeckConfig.Pc> pcs, HaClient ha, ObsClient obs, Navigator nav) {
        this.agent = agent;
        this.pcs = pcs;
        this.ha = ha;
        this.obs = obs;
        this.nav = nav;
    }

    void run(JSONObject action, Callback cb) {
        exec.execute(() -> {
            try {
                execute(action, 0);
                ui.post(() -> cb.done(true, null));
            } catch (Exception e) {
                String m = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                ui.post(() -> cb.done(false, m));
            }
        });
    }

    void shutdown() { exec.shutdownNow(); }

    /** "" = the main PC this tablet is paired with; otherwise one of the linked PCs from config.pcs. */
    private AgentClient pcFor(String id) throws IOException {
        if (id.isEmpty()) {
            if (agent == null) throw new IOException("PC agent not configured");
            return agent;
        }
        DeckConfig.Pc pc = pcs.get(id);
        if (pc == null) throw new IOException("Unknown PC '" + id + "' – re-link it in the editor");
        AgentClient c = pcClients.get(id);
        if (c == null) {
            c = new AgentClient(pc.host, pc.port, pc.token);
            pcClients.put(id, c);
        }
        return c;
    }

    private void execute(JSONObject a, int depth) throws Exception {
        if (depth > 8) throw new IOException("multi actions nested too deep");
        String type = a.optString("type", "");
        switch (type) {
            case "pc":
                pcFor(a.optString("pc", "")).runAction(a);
                break;
            case "ha":
                if (ha == null) throw new IOException("homeassistant not set in config");
                ha.callService(a.getString("service"), a.optJSONObject("data"));
                break;
            case "obs":
                if (obs == null) throw new IOException("obs not set in config");
                obs.request(a.getString("request"), a.optJSONObject("data"));
                break;
            case "page":
                String page = a.getString("page");
                ui.post(() -> nav.navigate(page));
                break;
            case "delay":
                Thread.sleep(Math.min(60000, Math.max(0, a.optLong("ms", 250))));
                break;
            case "multi":
                JSONArray steps = a.getJSONArray("steps");
                for (int i = 0; i < steps.length(); i++) execute(steps.getJSONObject(i), depth + 1);
                break;
            default:
                throw new IOException("Unknown action type '" + type + "'");
        }
    }
}
