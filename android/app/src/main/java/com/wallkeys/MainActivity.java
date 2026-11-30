package com.wallkeys;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
        TextView label, stateText;
        boolean on, polling;
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        buildShell();
        if (!hasSettings()) showSettings();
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
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        ui.removeCallbacks(pollTask);
        ui.removeCallbacks(retryTask);
        ui.removeCallbacks(versionTask);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (runner != null) runner.shutdown();
        if (obs != null) obs.close();
        if (setup != null) setup.stop();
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
            t.setTextColor(sel ? Color.WHITE : Color.GRAY);
            t.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            bg.setColor(sel ? Color.argb(60, 255, 255, 255) : Color.TRANSPARENT);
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
        k.view.setBackground(k.bg);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        inner.setPadding(dp(6), dp(6), dp(6), dp(6));
        int textColor = b.textColor != null ? b.textColor : Color.WHITE;

        if (b.image != null && !b.image.isEmpty()) {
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
        if (b.showState) {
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
