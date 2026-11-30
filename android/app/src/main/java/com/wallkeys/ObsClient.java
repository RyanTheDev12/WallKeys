package com.wallkeys;

import android.util.Base64;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * OBS WebSocket v5 client (built into OBS 28+; Tools > WebSocket Server Settings).
 * Connects lazily on first request and reconnects automatically after a drop.
 */
final class ObsClient {
    private final String url;
    private final String password;
    private final OkHttpClient http;
    private final Map<String, CompletableFuture<JSONObject>> pending = new ConcurrentHashMap<>();
    private final AtomicInteger seq = new AtomicInteger();

    private WebSocket ws;
    private CompletableFuture<Void> identified;

    ObsClient(String host, int port, String password) {
        this.url = "ws://" + host.trim() + ":" + port;
        this.password = password == null ? "" : password;
        this.http = new OkHttpClient.Builder()
                .pingInterval(20, TimeUnit.SECONDS)
                .connectTimeout(4, TimeUnit.SECONDS)
                .build();
    }

    /** Sends an OBS request (e.g. "SetCurrentProgramScene") and waits for the response. */
    JSONObject request(String requestType, JSONObject data) throws Exception {
        try {
            connect().get(5, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IOException(e.getCause() != null ? e.getCause().getMessage() : "OBS connect failed");
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IOException("OBS connect timed out");
        }

        String id = "pd-" + seq.incrementAndGet();
        JSONObject d = new JSONObject().put("requestType", requestType).put("requestId", id);
        if (data != null) d.put("requestData", data);
        String msg = new JSONObject().put("op", 6).put("d", d).toString();

        CompletableFuture<JSONObject> resp = new CompletableFuture<>();
        pending.put(id, resp);
        try {
            WebSocket s;
            synchronized (this) { s = ws; }
            if (s == null || !s.send(msg)) throw new IOException("OBS not connected");
            JSONObject r;
            try {
                r = resp.get(5, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                throw new IOException("OBS did not respond");
            } catch (java.util.concurrent.ExecutionException e) {
                throw new IOException("OBS connection lost");
            }
            JSONObject st = r.optJSONObject("requestStatus");
            if (st == null || !st.optBoolean("result")) {
                String comment = st == null ? "" : st.optString("comment", "");
                int code = st == null ? -1 : st.optInt("code", -1);
                throw new IOException("OBS: " + (comment.isEmpty() ? "error " + code : comment));
            }
            return r;
        } finally {
            pending.remove(id);
        }
    }

    synchronized void close() {
        if (ws != null) ws.close(1000, "bye");
        ws = null;
        identified = null;
        http.dispatcher().executorService().shutdown();
    }

    private synchronized CompletableFuture<Void> connect() {
        if (identified != null && !identified.isCompletedExceptionally()) return identified;
        CompletableFuture<Void> f = new CompletableFuture<>();
        identified = f;
        ws = http.newWebSocket(new Request.Builder().url(url).build(), new Listener(f));
        return f;
    }

    private void dropped(WebSocket socket, CompletableFuture<Void> f, String why) {
        synchronized (this) {
            if (ws == socket) {
                ws = null;
                identified = null;
            }
        }
        f.completeExceptionally(new IOException(why));
        for (CompletableFuture<JSONObject> p : pending.values()) {
            p.completeExceptionally(new IOException(why));
        }
    }

    private static String sha256b64(String s) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(h, Base64.NO_WRAP);
    }

    private final class Listener extends WebSocketListener {
        private final CompletableFuture<Void> f;

        Listener(CompletableFuture<Void> f) { this.f = f; }

        @Override
        public void onMessage(WebSocket socket, String text) {
            try {
                JSONObject m = new JSONObject(text);
                int op = m.getInt("op");
                JSONObject d = m.optJSONObject("d");
                if (d == null) d = new JSONObject();
                if (op == 0) { // Hello
                    JSONObject ident = new JSONObject().put("rpcVersion", 1).put("eventSubscriptions", 0);
                    JSONObject auth = d.optJSONObject("authentication");
                    if (auth != null) {
                        if (password.isEmpty()) {
                            f.completeExceptionally(new IOException("OBS needs a password (set obs.password)"));
                            socket.close(1000, null);
                            return;
                        }
                        String secret = sha256b64(password + auth.getString("salt"));
                        ident.put("authentication", sha256b64(secret + auth.getString("challenge")));
                    }
                    socket.send(new JSONObject().put("op", 1).put("d", ident).toString());
                } else if (op == 2) { // Identified
                    f.complete(null);
                } else if (op == 7) { // RequestResponse
                    CompletableFuture<JSONObject> p = pending.get(d.optString("requestId"));
                    if (p != null) p.complete(d);
                }
            } catch (Exception e) {
                f.completeExceptionally(e);
            }
        }

        @Override
        public void onClosing(WebSocket socket, int code, String reason) {
            socket.close(1000, null);
            dropped(socket, f, code == 4009 ? "OBS password is wrong"
                    : "OBS closed connection" + (reason == null || reason.isEmpty() ? "" : ": " + reason));
        }

        @Override
        public void onClosed(WebSocket socket, int code, String reason) {
            dropped(socket, f, "OBS connection closed");
        }

        @Override
        public void onFailure(WebSocket socket, Throwable t, Response response) {
            dropped(socket, f, "Can't reach OBS (" + t.getClass().getSimpleName() + ")");
        }
    }
}
