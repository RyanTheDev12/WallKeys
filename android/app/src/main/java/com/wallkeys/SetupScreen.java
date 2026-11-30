package com.wallkeys;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Full-screen, dark setup flow (replaces the system dialog, which Portal OS renders in a light theme):
 *   1. scan the LAN for PCs running WallKeys.exe
 *   2. tap one -> PC shows an Allow prompt with a matching code -> token arrives automatically
 *   3. or enter IP / port / token by hand
 */
final class SetupScreen extends FrameLayout {
    interface Host {
        void onConnected(String host, int port, String token);
        void onCancel();
    }

    static final int BG = Color.parseColor("#0d0e12");
    static final int CARD = Color.parseColor("#1a1c24");
    static final int LINE = Color.parseColor("#2c303c");
    static final int TEXT = Color.parseColor("#eceef4");
    static final int MUTED = Color.parseColor("#8b90a0");
    static final int ACCENT = Color.parseColor("#4cc9f0");
    static final int PRIMARY = Color.parseColor("#4361ee");
    static final int DANGER = Color.parseColor("#ef476f");
    static final int DEFAULT_PORT = 8765;

    private final Host host;
    private final boolean cancellable;
    private final String savedHost;
    private final int savedPort;
    private final String savedToken;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newCachedThreadPool();
    private ExecutorService scanPool;
    private final LinearLayout content;
    private int generation; // bumps whenever the screen changes, so stale callbacks are ignored

    SetupScreen(Context ctx, Host host, boolean cancellable, String savedHost, int savedPort, String savedToken) {
        super(ctx);
        this.host = host;
        this.cancellable = cancellable;
        this.savedHost = savedHost == null ? "" : savedHost;
        this.savedPort = savedPort > 0 ? savedPort : DEFAULT_PORT;
        this.savedToken = savedToken == null ? "" : savedToken;
        setBackgroundColor(BG);
        setClickable(true); // swallow touches meant for the deck underneath

        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(true);
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        LinearLayout outer = new LinearLayout(ctx);
        outer.setGravity(Gravity.CENTER);
        scroll.addView(outer, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(32), dp(28), dp(32), dp(28));
        outer.addView(col, new LinearLayout.LayoutParams(Math.min(dp(680), getResources().getDisplayMetrics().widthPixels), LayoutParams.WRAP_CONTENT));

        // Header: logo + title
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(new LogoView(ctx), new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout titles = new LinearLayout(ctx);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(16), 0, 0, 0);
        titles.addView(text("WallKeys", 30, TEXT, true));
        titles.addView(text("Connect this tablet to your PC", 16, MUTED, false));
        head.addView(titles, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        if (cancellable) {
            TextView close = text("✕", 26, MUTED, false);
            close.setGravity(Gravity.CENTER);
            close.setBackground(ripple(Color.TRANSPARENT, 24, 0));
            close.setOnClickListener(v -> { stop(); host.onCancel(); });
            head.addView(close, new LinearLayout.LayoutParams(dp(52), dp(52)));
        }
        col.addView(head);

        content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(28);
        col.addView(content, cp);

        showSearch();
    }

    /** Stop background work (call when the screen is removed). */
    void stop() {
        generation++;
        if (scanPool != null) scanPool.shutdownNow();
        io.shutdownNow();
        hideKeyboard();
    }

    // ------------------------------------------------------------------ 1. search

    private void showSearch() {
        final int gen = ++generation;
        content.removeAllViews();

        LinearLayout statusRow = new LinearLayout(getContext());
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        ProgressBar spin = new ProgressBar(getContext());
        spin.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        statusRow.addView(spin, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView status = text("Looking for PCs running WallKeys…", 17, MUTED, false);
        status.setPadding(dp(12), 0, 0, 0);
        statusRow.addView(status);
        content.addView(statusRow);

        LinearLayout list = new LinearLayout(getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        content.addView(list, lp);

        TextView hint = text("", 14, MUTED, false);
        hint.setLineSpacing(0, 1.25f);
        hint.setVisibility(GONE);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(4);
        content.addView(hint, hp);

        LinearLayout actions = new LinearLayout(getContext());
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ap.topMargin = dp(22);
        content.addView(actions, ap);
        TextView again = button("Search again", false, v -> showSearch());
        again.setVisibility(GONE);
        actions.addView(again, weight());
        actions.addView(spacer(12));
        actions.addView(button("Enter address manually", false, v -> showManual(null, null)), weight());

        // Candidate addresses: last-used host first, then every /24 we're attached to.
        Set<String> targets = new LinkedHashSet<>();
        if (!savedHost.isEmpty()) targets.add(savedHost);
        Set<String> own = new HashSet<>();
        for (String[] net : localSubnets()) {
            own.add(net[1]);
            for (int i = 1; i < 255; i++) targets.add(net[0] + i);
        }
        targets.removeAll(own);

        if (scanPool != null) scanPool.shutdownNow();
        scanPool = Executors.newFixedThreadPool(48);
        AtomicInteger left = new AtomicInteger(targets.size());
        AtomicInteger found = new AtomicInteger();
        Set<String> seen = Collections.synchronizedSet(new HashSet<>());
        final int port = savedPort;

        Runnable finished = () -> {
            if (gen != generation) return;
            spin.setVisibility(GONE);
            again.setVisibility(VISIBLE);
            if (found.get() == 0) {
                status.setText("No PCs found");
                status.setTextColor(TEXT);
                hint.setVisibility(VISIBLE);
                hint.setText("Make sure WallKeys.exe is running on the PC (look for its tray icon), that Windows Firewall "
                        + "allowed it, and that this tablet is on the same network. If they're on different VLANs, "
                        + "enter the PC's address manually.");
            } else {
                status.setText(found.get() == 1 ? "Found 1 PC – tap it to connect" : "Found " + found.get() + " PCs – tap one to connect");
                status.setTextColor(TEXT);
            }
        };
        if (targets.isEmpty()) { finished.run(); return; }

        for (String ip : targets) {
            scanPool.execute(() -> {
                try {
                    String json = Http.requestString("GET", "http://" + ip + ":" + port + "/ping", null, null, 700);
                    JSONObject o = new JSONObject(json);
                    if (o.optBoolean("ok") && seen.add(ip)) {
                        String name = o.optString("name", "");
                        boolean pairing = o.optBoolean("pairing", false);
                        ui.post(() -> {
                            if (gen != generation) return;
                            found.incrementAndGet();
                            status.setText("Found " + found.get() + (found.get() == 1 ? " PC" : " PCs") + " – still looking…");
                            list.addView(pcCard(name.isEmpty() ? ip : name, ip, port, pairing));
                        });
                    }
                } catch (Exception ignored) {
                    // nothing there
                } finally {
                    if (left.decrementAndGet() == 0) ui.post(finished);
                }
            });
        }
    }

    private View pcCard(String name, String ip, int port, boolean pairing) {
        LinearLayout card = new LinearLayout(getContext());
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(ripple(CARD, 16, LINE));
        TextView ic = text("💻", 30, TEXT, false);
        card.addView(ic);
        LinearLayout t = new LinearLayout(getContext());
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(16), 0, dp(8), 0);
        t.addView(text(name, 20, TEXT, true));
        t.addView(text(ip + ":" + port + (pairing ? "" : "  ·  older agent – needs token"), 14, MUTED, false));
        card.addView(t, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        card.addView(text("›", 34, MUTED, false));
        card.setOnClickListener(v -> {
            if (pairing) startPairing(name, ip, port);
            else showManual(ip, null);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    // ------------------------------------------------------------------ 2. pairing

    private void startPairing(String name, String ip, int port) {
        final int gen = ++generation;
        if (scanPool != null) scanPool.shutdownNow();
        content.removeAllViews();

        TextView title = text("Approve on " + name, 24, TEXT, true);
        content.addView(title);
        TextView sub = text("Requesting…", 16, MUTED, false);
        sub.setLineSpacing(0, 1.25f);
        sub.setPadding(0, dp(6), 0, dp(18));
        content.addView(sub);

        TextView code = text("· · · ·", 64, ACCENT, true);
        code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        code.setLetterSpacing(0.3f);
        code.setGravity(Gravity.CENTER);
        code.setPadding(0, dp(18), 0, dp(18));
        code.setBackground(rounded(CARD, 16, LINE));
        content.addView(code, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LinearLayout waitRow = new LinearLayout(getContext());
        waitRow.setGravity(Gravity.CENTER_VERTICAL);
        waitRow.setPadding(0, dp(18), 0, 0);
        ProgressBar spin = new ProgressBar(getContext());
        spin.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        waitRow.addView(spin, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView waiting = text("Waiting for you to click Allow on the PC…", 15, MUTED, false);
        waiting.setPadding(dp(10), 0, 0, 0);
        waitRow.addView(waiting);
        content.addView(waitRow);

        LinearLayout actions = new LinearLayout(getContext());
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ap.topMargin = dp(24);
        content.addView(actions, ap);
        actions.addView(button("Back", false, v -> showSearch()), weight());
        actions.addView(spacer(12));
        actions.addView(button("Use a token instead", false, v -> showManual(ip, null)), weight());

        String base = "http://" + ip + ":" + port;
        io.execute(() -> {
            try {
                String body = new JSONObject().put("device", deviceName()).toString();
                JSONObject r = new JSONObject(Http.requestString("POST", base + "/pair/request", null, body, 4000));
                String id = r.getString("id");
                String c = r.getString("code");
                ui.post(() -> {
                    if (gen != generation) return;
                    code.setText(c);
                    sub.setText("A prompt just opened on the PC. Check it shows the same code, then click Allow.");
                });
                long deadline = System.currentTimeMillis() + r.optInt("expires_in", 180) * 1000L;
                while (gen == generation && System.currentTimeMillis() < deadline) {
                    Thread.sleep(1200);
                    JSONObject s = new JSONObject(Http.requestString("GET", base + "/pair/status/" + id, null, null, 4000));
                    String st = s.optString("status");
                    if ("approved".equals(st)) {
                        String token = s.getString("token");
                        int p = s.optInt("port", port);
                        ui.post(() -> {
                            if (gen != generation) return;
                            stop();
                            host.onConnected(ip, p, token);
                        });
                        return;
                    }
                    if ("denied".equals(st) || "expired".equals(st)) {
                        String msg = "denied".equals(st) ? "The request was denied on the PC." : "The request expired.";
                        ui.post(() -> pairFailed(gen, spin, waiting, msg));
                        return;
                    }
                }
                ui.post(() -> pairFailed(gen, spin, waiting, "Timed out waiting for approval."));
            } catch (InterruptedException ignored) {
                // screen closed
            } catch (Exception e) {
                ui.post(() -> pairFailed(gen, spin, waiting, "Couldn't reach the PC: " + e.getMessage()));
            }
        });
    }

    private void pairFailed(int gen, View spin, TextView waiting, String msg) {
        if (gen != generation) return;
        spin.setVisibility(GONE);
        waiting.setPadding(0, 0, 0, 0);
        waiting.setText(msg + "  Tap Back to try again.");
        waiting.setTextColor(DANGER);
    }

    // ------------------------------------------------------------------ 3. manual

    private void showManual(String ip, String error) {
        final int gen = ++generation;
        if (scanPool != null) scanPool.shutdownNow();
        content.removeAllViews();

        content.addView(text("Enter connection details", 24, TEXT, true));
        TextView sub = text("They're shown in WallKeys on the PC under Settings → Connect a tablet.", 15, MUTED, false);
        sub.setPadding(0, dp(6), 0, dp(8));
        content.addView(sub);

        EditText hostF = field("PC IP address or hostname", ip != null ? ip : savedHost,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, EditorInfo.IME_ACTION_NEXT);
        EditText portF = field("Port", String.valueOf(savedPort), InputType.TYPE_CLASS_NUMBER, EditorInfo.IME_ACTION_NEXT);
        EditText tokF = field("Token", savedToken,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                EditorInfo.IME_ACTION_DONE);

        LinearLayout row = new LinearLayout(getContext());
        row.addView(labeled("PC address", hostF), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 3));
        row.addView(spacer(12));
        row.addView(labeled("Port", portF), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        content.addView(row);
        content.addView(labeled("Token", tokF));

        TextView err = text(error == null ? "" : error, 15, DANGER, false);
        err.setPadding(0, dp(10), 0, 0);
        content.addView(err);

        LinearLayout actions = new LinearLayout(getContext());
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ap.topMargin = dp(18);
        content.addView(actions, ap);
        actions.addView(button("Back", false, v -> { hideKeyboard(); showSearch(); }), weight());
        actions.addView(spacer(12));
        TextView connect = button("Connect", true, null);
        actions.addView(connect, weight());

        Runnable go = () -> {
            String h = hostF.getText().toString().trim();
            String t = tokF.getText().toString().trim();
            int p;
            try { p = Integer.parseInt(portF.getText().toString().trim()); } catch (NumberFormatException e) { p = DEFAULT_PORT; }
            if (h.isEmpty()) { err.setText("Enter the PC's IP address."); return; }
            if (t.isEmpty()) { err.setText("Enter the token."); return; }
            hideKeyboard();
            err.setTextColor(MUTED);
            err.setText("Connecting…");
            connect.setEnabled(false);
            final int port = p;
            io.execute(() -> {
                try {
                    new AgentClient(h, port, t).fetchConfig();
                    ui.post(() -> {
                        if (gen != generation) return;
                        stop();
                        host.onConnected(h, port, t);
                    });
                } catch (Exception e) {
                    String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    String friendly = m.startsWith("HTTP 401") ? "The token doesn't match. Copy it again from the PC."
                            : (m.contains("ECONNREFUSED") || m.contains("failed to connect") || m.contains("timed out")
                            ? "Can't reach " + h + ":" + port + ". Is WallKeys.exe running, and is the firewall allowing it?" : m);
                    ui.post(() -> {
                        if (gen != generation) return;
                        connect.setEnabled(true);
                        err.setTextColor(DANGER);
                        err.setText(friendly);
                    });
                }
            });
        };
        connect.setOnClickListener(v -> go.run());
        tokF.setOnEditorActionListener((v, action, ev) -> { go.run(); return true; });
        if (ip == null || ip.isEmpty()) hostF.requestFocus(); else tokF.requestFocus();
    }

    // ------------------------------------------------------------------ helpers

    private static String[][] localSubnets() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (!(a instanceof Inet4Address) || a.isLinkLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    out.add(new String[]{ip.substring(0, ip.lastIndexOf('.') + 1), ip});
                }
            }
        } catch (Exception ignored) {
        }
        return out.toArray(new String[0][]);
    }

    private String deviceName() {
        try {
            String n = Settings.Global.getString(getContext().getContentResolver(), "device_name");
            if (n != null && !n.trim().isEmpty()) return n.trim();
        } catch (Exception ignored) {
        }
        return Build.MODEL;
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(getWindowToken(), 0);
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private TextView button(String label, boolean primary, View.OnClickListener l) {
        TextView b = text(label, 17, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(15), dp(16), dp(15));
        b.setBackground(ripple(primary ? PRIMARY : CARD, 14, primary ? 0 : LINE));
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    private EditText field(String hint, String value, int type, int imeAction) {
        EditText e = new EditText(getContext());
        e.setText(value);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setImeOptions(imeAction | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        e.setTextColor(TEXT);
        e.setHintTextColor(Color.parseColor("#5d6272"));
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        e.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = rounded(CARD, 12, LINE);
        e.setBackground(bg);
        e.setOnFocusChangeListener((v, has) -> bg.setStroke(dp(has ? 2 : 1), has ? PRIMARY : LINE));
        return e;
    }

    private View labeled(String label, View field) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(14), 0, 0);
        TextView l = text(label, 14, MUTED, false);
        l.setPadding(dp(2), 0, 0, dp(6));
        box.addView(l);
        box.addView(field, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return box;
    }

    private View spacer(int w) {
        View v = new View(getContext());
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(w), 1));
        return v;
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
    }

    private GradientDrawable rounded(int color, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private Drawable ripple(int color, int radiusDp, int stroke) {
        GradientDrawable mask = rounded(Color.WHITE, radiusDp, 0);
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), rounded(color, radiusDp, stroke), mask);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    /** The 3x2 key-grid logo, drawn in code. */
    private static final class LogoView extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int[] colors = {
                Color.parseColor("#4cc9f0"), Color.parseColor("#f72585"), Color.parseColor("#7209b7"),
                Color.parseColor("#4361ee"), Color.parseColor("#3a0ca3"), Color.parseColor("#4cc9f0")};

        LogoView(Context c) { super(c); }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight();
            p.setColor(Color.parseColor("#16181f"));
            c.drawRoundRect(0, 0, w, h, w * 0.22f, w * 0.22f, p);
            float pad = w * 0.16f, gap = w * 0.07f;
            float kw = (w - 2 * pad - 2 * gap) / 3f, kh = (h - 2 * pad - gap) / 2f;
            for (int i = 0; i < 6; i++) {
                float x = pad + (i % 3) * (kw + gap), y = pad + (i / 3) * (kh + gap);
                p.setColor(colors[i]);
                c.drawRoundRect(x, y, x + kw, y + kh, kw * 0.25f, kw * 0.25f, p);
            }
        }
    }
}
