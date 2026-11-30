package com.wallkeys;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.ProgressBar;
import org.json.JSONArray;
import org.json.JSONObject;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements ActionRunner.Navigator {
    private static final String PREFS = "deck";
    private static final String CACHE_FILE = "config-cache.json";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final Map<String, Bitmap> iconCache = new HashMap<>();
    private final List<Key> visibleKeys = new ArrayList<>();
    private final Deque<String> history = new ArrayDeque<>();

    private SharedPreferences prefs;
    private DeckConfig config;
    private AgentClient agent;
    private HaClient ha;
    private ObsClient obs;
    private String obsKey;
    private ActionRunner runner;
    private String currentPage;
    private boolean resumed;
    private volatile String configVersion; // null = agent doesn't support live reload

    private FrameLayout frame;
    private SetupScreen setup;
    private LinearLayout root, tabBar, grid;
    private TextView status;

    /** One on-screen button. */
    private static final class Key {
        DeckConfig.Button b;
        FrameLayout view;
        GradientDrawable bg;
        TextView label, stateText, value, small;
        ProgressBar bar;
        boolean on, polling;
        long armedUntil;
    }

    private final List<Key> tileKeys = new ArrayList<>();
    private JSONObject weather;
    private long weatherAt;

    // Sleep-with-PC
    private boolean asleep;
    private int pingFailures;
    private boolean expectOff;
    private FrameLayout sleepOverlay;
    private static final int SLEEP_TIMEOUT_MS = 15000;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        restoreScreenTimeout(); // in case the app was killed while "asleep"
        buildShell();
        if (!hasSettings()) showSettings();
        ui.postDelayed(monitorTask, 5000);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        hideSystemUi();
        if (hasSettings()) reloadConfig();
        ui.removeCallbacks(pollTask);
        ui.postDelayed(pollTask, 500);
        ui.removeCallbacks(versionTask);
        ui.postDelayed(versionTask, 4000);
        ui.removeCallbacks(tileTask);
        ui.postDelayed(tileTask, 300);
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        ui.removeCallbacks(pollTask);
        ui.removeCallbacks(retryTask);
        ui.removeCallbacks(versionTask);
        ui.removeCallbacks(tileTask);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (runner != null) runner.shutdown();
        if (obs != null) obs.close();
        if (setup != null) setup.stop();
        ui.removeCallbacks(monitorTask);
        restoreScreenTimeout();
        io.shutdownNow();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override
    public void onBackPressed() {
        if (setup != null) {
            if (hasSettings()) closeSetup();
            return;
        }
        if (!history.isEmpty()) navigate("back");
        // Otherwise swallow Back so the deck stays up in kiosk use.
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    // ---------------------------------------------------------------- layout shell

    private void buildShell() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#101014"));
        root.setPadding(dp(14), dp(10), dp(14), dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(tabBar);
        top.addView(scroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        status = new TextView(this);
        status.setTextColor(Color.GRAY);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        status.setPadding(dp(8), 0, dp(8), 0);
        status.setMaxLines(1);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setMaxWidth(dp(360));
        top.addView(status);

        top.addView(iconButton("⟳", v -> reloadConfig()));
        top.addView(iconButton("⚙", v -> showSettings()));

        root.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));

        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        gp.topMargin = dp(6);
        root.addView(grid, gp);

        frame = new FrameLayout(this);
        frame.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(frame);
        setStatus("Not configured", Color.GRAY);
    }

    private TextView iconButton(String glyph, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        t.setTextColor(Color.LTGRAY);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(l);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        return t;
    }

    private void setStatus(String text, int color) {
        status.setText("● " + text);
        status.setTextColor(color);
    }

    // ---------------------------------------------------------------- settings

    private boolean hasSettings() {
        return !prefs.getString("host", "").isEmpty() && !prefs.getString("token", "").isEmpty();
    }

    private void showSettings() {
        if (setup != null) return;
        boolean cancellable = hasSettings();
        setup = new SetupScreen(this, new SetupScreen.Host() {
            @Override
            public void onConnected(String host, int port, String token) {
                prefs.edit().putString("host", host).putInt("port", port).putString("token", token).apply();
                closeSetup();
                configVersion = null;
                reloadConfig();
                toast("Connected to " + host);
            }

            @Override
            public void onCancel() {
                closeSetup();
            }
        }, cancellable, prefs.getString("host", ""), prefs.getInt("port", 8765), prefs.getString("token", ""));
        frame.addView(setup, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        hideSystemUi();
    }

    private void closeSetup() {
        if (setup == null) return;
        setup.stop();
        frame.removeView(setup);
        setup = null;
        hideSystemUi();
    }

    // ---------------------------------------------------------------- config loading

    private void reloadConfig() {
        ui.removeCallbacks(retryTask);
        String host = prefs.getString("host", "");
        int port = prefs.getInt("port", 8765);
        String token = prefs.getString("token", "");
        AgentClient a = new AgentClient(host, port, token);
        setStatus("Connecting to " + host + "…", Color.GRAY);
        io.execute(() -> {
            try {
                String json = a.fetchConfig();
                DeckConfig c = DeckConfig.parse(json);
                writeCache(json);
                String ver;
                try {
                    ver = a.fetchVersion();
                } catch (Exception noVersion) {
                    ver = null; // older Python agent: reload only on resume / ⟳
                }
                String v = ver;
                ui.post(() -> {
                    configVersion = v;
                    iconCache.clear();
                    applyConfig(a, c, false);
                });
            } catch (Exception e) {
                String err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                DeckConfig cached = null;
                try {
                    String json = readCache();
                    if (json != null) cached = DeckConfig.parse(json);
                } catch (Exception ignored) {
                }
                DeckConfig fc = cached;
                ui.post(() -> {
                    if (fc != null) {
                        applyConfig(a, fc, true);
                        setStatus("PC offline – cached layout (" + err + ")", Color.parseColor("#f9a826"));
                    } else {
                        setStatus("Can't reach agent: " + err, Color.parseColor("#ef476f"));
                    }
                    if (resumed) ui.postDelayed(retryTask, 30000);
                });
            }
        });
    }

    private final Runnable retryTask = this::reloadConfig;

    /** Live reload: when the layout is saved in WallKeys.exe the version changes and we refetch. */
    private final Runnable versionTask = new Runnable() {
        @Override
        public void run() {
            AgentClient a = agent;
            String known = configVersion;
            if (a != null && known != null) {
                io.execute(() -> {
                    try {
                        String v = a.fetchVersion();
                        if (!v.equals(known)) ui.post(MainActivity.this::reloadConfig);
                    } catch (Exception ignored) {
                        // offline: the retry loop in reloadConfig handles reconnecting
                    }
                });
            }
            if (resumed) ui.postDelayed(this, 4000);
        }
    };

    private void applyConfig(AgentClient a, DeckConfig c, boolean offline) {
        config = c;
        agent = a;
        root.setBackgroundColor(c.background);
        ha = c.haUrl != null ? new HaClient(c.haUrl, c.haToken) : null;

        String key = c.obsKey();
        if (key == null || !key.equals(obsKey)) {
            if (obs != null) obs.close();
            obs = key != null ? new ObsClient(c.obsHost, c.obsPort, c.obsPassword) : null;
            obsKey = key;
        }
        if (runner != null) runner.shutdown();
        runner = new ActionRunner(agent, c.pcs, ha, obs, this);

        if (c.findPage(currentPage) == null) {
            currentPage = c.pages.get(0).id;
            history.clear();
        }
        renderTabs();
        renderPage();
        if (!offline) setStatus("Connected", Color.parseColor("#06d6a0"));
    }

    private void writeCache(String json) {
        try (FileOutputStream out = openFileOutput(CACHE_FILE, MODE_PRIVATE)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private String readCache() throws Exception {
        File f = new File(getFilesDir(), CACHE_FILE);
        return f.exists() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null;
    }

    // ---------------------------------------------------------------- navigation

    @Override
    public void navigate(String pageId) {
        if (config == null) return;
        if ("back".equals(pageId)) {
            if (history.isEmpty()) return;
            currentPage = history.pop();
        } else if ("home".equals(pageId) && config.findPage("home") == null) {
            history.clear();
            currentPage = config.pages.get(0).id;
        } else {
            if (config.findPage(pageId) == null) {
                toast("No page '" + pageId + "'");
                return;
            }
            if (pageId.equals(currentPage)) return;
            history.push(currentPage);
            currentPage = pageId;
        }
        renderTabs();
        renderPage();
    }

    private void renderTabs() {
        tabBar.removeAllViews();
        for (DeckConfig.Page p : config.pages) {
            TextView t = new TextView(this);
            t.setText(p.name);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(16), dp(6), dp(16), dp(6));
            boolean sel = p.id.equals(currentPage);
            int tc = config.textColor;
            t.setTextColor(sel ? tc : Color.argb(140, Color.red(tc), Color.green(tc), Color.blue(tc)));
            t.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            bg.setColor(sel ? Color.argb(40, Color.red(tc), Color.green(tc), Color.blue(tc)) : Color.TRANSPARENT);
            t.setBackground(bg);
            t.setOnClickListener(v -> {
                if (!p.id.equals(currentPage)) {
                    history.clear();
                    currentPage = p.id;
                    renderTabs();
                    renderPage();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            tabBar.addView(t, lp);
        }
    }

    // ---------------------------------------------------------------- grid

    private void renderPage() {
        grid.removeAllViews();
        visibleKeys.clear();
        tileKeys.clear();
        DeckConfig.Page page = config.findPage(currentPage);
        if (page == null) return;
        int cols = page.columns > 0 ? page.columns : config.columns;
        int rows = page.rows > 0 ? page.rows : config.rows;

        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            grid.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            for (int col = 0; col < cols; col++) {
                int idx = r * cols + col;
                DeckConfig.Button b = idx < page.buttons.size() ? page.buttons.get(idx) : null;
                View cell = (b == null || b.empty) ? new View(this) : makeKey(b).view;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
                lp.setMargins(dp(6), dp(6), dp(6), dp(6));
                row.addView(cell, lp);
            }
        }
        if (page.buttons.size() > rows * cols) {
            toast(page.name + ": " + (page.buttons.size() - rows * cols) + " buttons don't fit the grid");
        }
    }

    private Key makeKey(DeckConfig.Button b) {
        Key k = new Key();
        k.b = b;
        k.view = new FrameLayout(this);
        k.bg = new GradientDrawable();
        k.bg.setCornerRadius(dp(18));
        k.bg.setColor(b.color);
        if (config.raised) {
            // 3D key: darker "edge" layer below the face
            GradientDrawable edge = new GradientDrawable();
            edge.setCornerRadius(dp(18));
            edge.setColor(blend(b.color, Color.BLACK, 0.38f));
            LayerDrawable ld = new LayerDrawable(new android.graphics.drawable.Drawable[]{edge, k.bg});
            ld.setLayerInset(1, 0, 0, 0, dp(6));
            k.view.setBackground(ld);
        } else {
            k.view.setBackground(k.bg);
        }

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        inner.setPadding(dp(6), dp(6), dp(6), dp(6));
        int textColor = b.textColor != null ? b.textColor : config.textColor;
        if (config.raised) inner.setPadding(dp(6), dp(4), dp(6), dp(10));

        if (b.tile != null) {
            TextView ic = new TextView(this);
            ic.setText(b.icon);
            ic.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            ic.setTextColor(textColor);
            ic.setGravity(Gravity.CENTER);
            inner.addView(ic);
            if ("weather".equals(b.tile)) k.stateText = ic; // reused for the weather icon
            k.value = new TextView(this);
            k.value.setText("—");
            k.value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
            k.value.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            k.value.setTextColor(textColor);
            k.value.setGravity(Gravity.CENTER);
            k.value.setMaxLines(1);
            inner.addView(k.value);
        } else if (b.image != null && !b.image.isEmpty()) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            inner.addView(img, new LinearLayout.LayoutParams(dp(64), dp(64)));
            loadImage(b.image, img);
        } else if (!b.icon.isEmpty()) {
            TextView icon = new TextView(this);
            icon.setText(b.icon);
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40);
            icon.setTextColor(textColor);
            icon.setGravity(Gravity.CENTER);
            inner.addView(icon);
        }
        if (!b.label.isEmpty()) {
            k.label = new TextView(this);
            k.label.setText(b.label);
            k.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            k.label.setTextColor(textColor);
            k.label.setGravity(Gravity.CENTER);
            k.label.setMaxLines(2);
            k.label.setEllipsize(TextUtils.TruncateAt.END);
            k.label.setPadding(0, dp(4), 0, 0);
            inner.addView(k.label);
        }
        if (b.tile != null) {
            k.small = new TextView(this);
            k.small.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            k.small.setTextColor(Color.argb(170, Color.red(textColor), Color.green(textColor), Color.blue(textColor)));
            k.small.setGravity(Gravity.CENTER);
            k.small.setMaxLines(1);
            inner.addView(k.small);
            if (LiveTiles.isPcTile(b.tile) && !"uptime".equals(b.tile)) {
                k.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                k.bar.setMax(100);
                k.bar.setProgressTintList(ColorStateList.valueOf(b.onColor));
                k.bar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.argb(60, Color.red(textColor), Color.green(textColor), Color.blue(textColor))));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(90), dp(6));
                bp.topMargin = dp(6);
                inner.addView(k.bar, bp);
            }
            tileKeys.add(k);
        } else if (b.showState) {
            k.stateText = new TextView(this);
            k.stateText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            k.stateText.setTextColor(Color.argb(180, Color.red(textColor), Color.green(textColor), Color.blue(textColor)));
            k.stateText.setGravity(Gravity.CENTER);
            inner.addView(k.stateText);
        }
        k.view.addView(inner, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        k.view.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(60).start();
            } else if (ev.getAction() == MotionEvent.ACTION_UP || ev.getAction() == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
            }
            return false;
        });
        k.view.setOnClickListener(v -> press(k));
        if (b.stateEntity != null) visibleKeys.add(k);
        return k;
    }

    private void press(Key k) {
        if (k.b.action == null || runner == null) return;
        if (k.b.confirm && System.currentTimeMillis() > k.armedUntil) {
            k.armedUntil = System.currentTimeMillis() + 3000;
            k.bg.setStroke(dp(4), Color.parseColor("#ffd166"));
            CharSequence original = k.label != null ? k.label.getText() : null;
            if (k.label != null) k.label.setText("Tap again");
            ui.postDelayed(() -> {
                if (System.currentTimeMillis() >= k.armedUntil) {
                    if (k.label != null) k.label.setText(original);
                    applyOnLook(k);
                }
            }, 3050);
            return;
        }
        k.armedUntil = 0;
        if (k.label != null) k.label.setText(k.b.label);
        noteIfPowerOff(k.b.action);
        k.view.setAlpha(0.7f);
        runner.run(k.b.action, (ok, msg) -> {
            k.view.setAlpha(1f);
            flash(k, ok ? Color.parseColor("#06d6a0") : Color.parseColor("#ef476f"));
            if (!ok) toast(k.b.label + ": " + msg);
            else if (k.b.stateEntity != null) ui.postDelayed(() -> pollKey(k), 400);
        });
    }

    private void flash(Key k, int color) {
        k.bg.setStroke(dp(4), color);
        ui.postDelayed(() -> applyOnLook(k), 350);
    }

    private void applyOnLook(Key k) {
        if (k.on) {
            k.bg.setStroke(dp(4), k.b.onColor);
            k.bg.setColor(blend(k.b.color, k.b.onColor, 0.35f));
        } else {
            k.bg.setStroke(0, Color.TRANSPARENT);
            k.bg.setColor(k.b.color);
        }
    }

    private void loadImage(String name, ImageView into) {
        Bitmap cached = iconCache.get(name);
        if (cached != null) {
            into.setImageBitmap(cached);
            return;
        }
        AgentClient a = agent;
        io.execute(() -> {
            try {
                byte[] data = name.startsWith("http://") || name.startsWith("https://")
                        ? Http.request("GET", name, null, null, 5000)
                        : a.fetchIcon(name);
                Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                if (bmp != null) {
                    ui.post(() -> {
                        iconCache.put(name, bmp);
                        into.setImageBitmap(bmp);
                    });
                }
            } catch (Exception ignored) {
            }
        });
    }

    // ---------------------------------------------------------------- HA state polling

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            for (Key k : new ArrayList<>(visibleKeys)) pollKey(k);
            int secs = config != null ? config.statePollSeconds : 3;
            if (resumed) ui.postDelayed(this, secs * 1000L);
        }
    };

    private void pollKey(Key k) {
        HaClient h = ha;
        if (h == null || k.polling || k.b.stateEntity == null) return;
        k.polling = true;
        io.execute(() -> {
            String state;
            try {
                state = h.getState(k.b.stateEntity);
            } catch (Exception e) {
                state = null;
            }
            String s = state;
            ui.post(() -> {
                k.polling = false;
                if (s == null) return;
                k.on = k.b.onStates.contains(s);
                if (k.stateText != null) k.stateText.setText(s);
                applyOnLook(k);
            });
        });
    }

    // ---------------------------------------------------------------- live tiles

    private final Runnable tileTask = new Runnable() {
        @Override
        public void run() {
            updateTiles();
            if (resumed) ui.postDelayed(this, 2000);
        }
    };

    private void updateTiles() {
        if (tileKeys.isEmpty() || config == null) return;
        java.util.Map<String, List<Key>> byPc = new HashMap<>();
        boolean needWeather = false;
        java.util.Date now = new java.util.Date();
        for (Key k : tileKeys) {
            String t = k.b.tile;
            if ("clock".equals(t)) {
                k.value.setText(android.text.format.DateFormat.getTimeFormat(this).format(now));
                k.small.setText(new java.text.SimpleDateFormat("EEEE", java.util.Locale.getDefault()).format(now));
            } else if ("date".equals(t)) {
                k.value.setText(new java.text.SimpleDateFormat("d", java.util.Locale.getDefault()).format(now));
                k.small.setText(new java.text.SimpleDateFormat("EEE, MMM", java.util.Locale.getDefault()).format(now));
            } else if ("weather".equals(t)) {
                needWeather = true;
                showValue(k, LiveTiles.fromWeather(weather));
                if (weather != null && k.stateText != null) k.stateText.setText(LiveTiles.weatherIcon(weather));
                if (Double.isNaN(config.weatherLat)) k.small.setText("Set location in editor");
            } else if (LiveTiles.isPcTile(t)) {
                String pc = k.b.tilePc == null ? "" : k.b.tilePc;
                List<Key> l = byPc.get(pc);
                if (l == null) byPc.put(pc, l = new ArrayList<>());
                l.add(k);
            }
        }
        for (java.util.Map.Entry<String, List<Key>> e : byPc.entrySet()) {
            AgentClient c = clientFor(e.getKey());
            if (c == null) continue;
            List<Key> keys = e.getValue();
            io.execute(() -> {
                JSONObject s;
                try { s = c.fetchStats(); } catch (Exception ex) { s = null; }
                JSONObject st = s;
                ui.post(() -> {
                    for (Key k : keys) {
                        if (st == null) { k.value.setText("—"); k.small.setText("offline"); continue; }
                        showValue(k, LiveTiles.fromStats(k.b.tile, st));
                    }
                });
            });
        }
        if (needWeather && !Double.isNaN(config.weatherLat)
                && System.currentTimeMillis() - weatherAt > (weather == null ? 60000 : 600000)) {
            weatherAt = System.currentTimeMillis();
            double lat = config.weatherLat, lon = config.weatherLon;
            String units = config.weatherUnits;
            io.execute(() -> {
                try {
                    JSONObject w = LiveTiles.fetchWeather(lat, lon, units);
                    ui.post(() -> { weather = w; updateTiles(); });
                } catch (Exception ignored) {
                }
            });
        }
    }

    private void showValue(Key k, LiveTiles.Value v) {
        k.value.setText(v.big);
        if (!v.small.isEmpty() || !"weather".equals(k.b.tile)) k.small.setText(v.small);
        if (k.bar != null) {
            k.bar.setVisibility(v.percent >= 0 ? View.VISIBLE : View.INVISIBLE);
            if (v.percent >= 0) k.bar.setProgress(Math.min(100, v.percent));
        }
    }

    private AgentClient clientFor(String pcId) {
        if (pcId == null || pcId.isEmpty()) return agent;
        DeckConfig.Pc pc = config.pcs.get(pcId);
        return pc == null ? null : new AgentClient(pc.host, pc.port, pc.token);
    }

    // ---------------------------------------------------------------- sleep with PC

    /** Power actions aimed at the main PC make the tablet go dark as soon as the PC stops answering. */
    private void noteIfPowerOff(JSONObject a) {
        if (a == null) return;
        if ("multi".equals(a.optString("type"))) {
            JSONArray steps = a.optJSONArray("steps");
            for (int i = 0; steps != null && i < steps.length(); i++) noteIfPowerOff(steps.optJSONObject(i));
            return;
        }
        String op = a.optString("op");
        if ("pc".equals(a.optString("type")) && "power".equals(a.optString("action")) && a.optString("pc", "").isEmpty()
                && ("shutdown".equals(op) || "sleep".equals(op) || "hibernate".equals(op) || "restart".equals(op))) {
            expectOff = true;
            pingFailures = 0;
            ui.removeCallbacks(monitorTask);
            ui.postDelayed(monitorTask, 3000);
        }
    }

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {
            DeckConfig c = config;
            AgentClient a = agent;
            if (c == null || a == null || !c.sleepWithPc) {
                if (asleep) wake();
                ui.postDelayed(this, 5000);
                return;
            }
            io.execute(() -> {
                boolean ok;
                JSONObject p = null;
                try { p = a.ping(); ok = true; } catch (Exception e) { ok = false; }
                boolean reachable = ok;
                JSONObject ping = p;
                ui.post(() -> onPresence(reachable, ping));
            });
            ui.postDelayed(this, expectOff || asleep ? 3000 : 5000);
        }
    };

    private void onPresence(boolean reachable, JSONObject ping) {
        if (reachable) {
            pingFailures = 0;
            JSONArray macs = ping == null ? null : ping.optJSONArray("macs");
            if (macs != null && macs.length() > 0) prefs.edit().putString("pc_mac", macs.optString(0)).apply();
            if (asleep) {
                expectOff = false;
                wake();
            } else if (expectOff && pingFailures == 0) {
                // PC still up a while after a power button (e.g. restart, cancelled shutdown): keep waiting a bit
            }
            return;
        }
        pingFailures++;
        int needed = expectOff ? 1 : Math.max(1, config.sleepAfterSeconds / 5);
        if (!asleep && pingFailures >= needed) sleep();
    }

    private void sleep() {
        asleep = true;
        if (setup != null) return;
        if (sleepOverlay == null || sleepOverlay.getParent() == null) sleepOverlay = buildSleepOverlay();
        if (sleepOverlay.getParent() == null) frame.addView(sleepOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setBrightness(0.01f);
        // Let the system turn the display off quickly (needs WRITE_SETTINGS, granted by install-apk.bat).
        try {
            if (Settings.System.canWrite(this)) {
                if (!prefs.contains("saved_timeout")) {
                    prefs.edit().putInt("saved_timeout",
                            Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 120000)).apply();
                }
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, SLEEP_TIMEOUT_MS);
            }
        } catch (Exception ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void wake() {
        asleep = false;
        restoreScreenTimeout();
        setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (sleepOverlay != null && sleepOverlay.getParent() != null) frame.removeView(sleepOverlay);
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE, "wallkeys:wake");
            wl.acquire(5000);
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (Exception ignored) {
        }
        hideSystemUi();
        if (hasSettings()) reloadConfig();
    }

    private void restoreScreenTimeout() {
        if (!prefs.contains("saved_timeout")) return;
        try {
            if (Settings.System.canWrite(this)) {
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, prefs.getInt("saved_timeout", 120000));
            }
        } catch (Exception ignored) {
        }
        prefs.edit().remove("saved_timeout").apply();
    }

    private void setBrightness(float b) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = b;
        getWindow().setAttributes(lp);
    }

    private FrameLayout buildSleepOverlay() {
        FrameLayout o = new FrameLayout(this);
        o.setBackgroundColor(Color.BLACK);
        o.setClickable(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        TextView moon = new TextView(this);
        moon.setText("🌙");
        moon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 48);
        moon.setGravity(Gravity.CENTER);
        col.addView(moon);
        TextView t = new TextView(this);
        t.setText("Your PC is off");
        t.setTextColor(Color.parseColor("#cfd3dc"));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        t.setGravity(Gravity.CENTER);
        col.addView(t);
        TextView sub = new TextView(this);
        sub.setText("This screen wakes up when WallKeys starts on the PC.");
        sub.setTextColor(Color.parseColor("#6b7080"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(22));
        col.addView(sub);
        TextView wol = new TextView(this);
        wol.setText("⏻  Turn on PC");
        wol.setTextColor(Color.WHITE);
        wol.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        wol.setGravity(Gravity.CENTER);
        wol.setPadding(dp(26), dp(14), dp(26), dp(14));
        GradientDrawable wb = new GradientDrawable();
        wb.setCornerRadius(dp(14));
        wb.setColor(Color.parseColor("#4361ee"));
        wol.setBackground(wb);
        wol.setOnClickListener(v -> {
            String mac = prefs.getString("pc_mac", "");
            String ip = prefs.getString("host", "");
            io.execute(() -> {
                try {
                    WakeOnLan.send(mac, ip);
                    ui.post(() -> toast("Wake-on-LAN sent – waiting for the PC…"));
                } catch (Exception e) {
                    ui.post(() -> toast("Couldn't send Wake-on-LAN: " + e.getMessage()));
                }
            });
        });
        col.addView(wol, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        o.addView(col, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        // Touching the dark screen brightens it for 30 s so the button can be used.
        o.setOnClickListener(v -> {
            setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
            ui.postDelayed(() -> { if (asleep) setBrightness(0.01f); }, 30000);
        });
        boolean showWol = config != null && config.wol && !prefs.getString("pc_mac", "").isEmpty();
        wol.setVisibility(showWol ? View.VISIBLE : View.GONE);
        return o;
    }

    // ---------------------------------------------------------------- utils

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static int blend(int a, int b, float t) {
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
