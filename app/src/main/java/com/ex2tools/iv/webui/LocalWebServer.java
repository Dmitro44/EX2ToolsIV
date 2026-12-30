package com.ex2tools.iv.webui;

import android.content.Context;
import android.content.res.AssetManager;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;

/**
 * Минимальный локальный HTTP-сервер для PWA EX2ToolsIV.
 *
 * <p>Работает только в приватной локальной сети (loopback / site-local / link-local),
 * без туннелей и облака. Статика лежит в assets/webui, API — /api/*, доступ к API
 * только по токену из QR (заголовок X-Ex2-Token или Authorization: Bearer).</p>
 */
public final class LocalWebServer {

    private static final String ASSET_DIR = "webui";
    private static final int MAX_BODY = 96 * 1024;
    private static final int MAX_LINE = 16 * 1024;
    private static final int MAX_HEADERS = 64;
    private static final int MAX_CLIENTS = 24;
    private static final int SOCKET_TIMEOUT_MS = 10_000;
    private static final int PORT_ATTEMPTS = 20;

    private final Context app;
    private final ExecutorService clients = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ex2-webui-client");
        t.setDaemon(true);
        return t;
    });
    private final Semaphore slots = new Semaphore(MAX_CLIENTS);
    private final AtomicInteger requests = new AtomicInteger();

    private volatile boolean running;
    private volatile ServerSocket server;
    private volatile int port;
    private Thread acceptThread;

    public LocalWebServer(Context context) {
        this.app = context.getApplicationContext();
    }

    public synchronized int start(int preferredPort) throws IOException {
        if (running && server != null) return port;
        ServerSocket bound = null;
        IOException last = null;
        int base = Math.max(1024, Math.min(65000, preferredPort));
        for (int i = 0; i < PORT_ATTEMPTS; i++) {
            int candidate = base + i;
            if (candidate > 65535) break;
            ServerSocket ss = null;
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(candidate), 32);
                bound = ss;
                port = candidate;
                break;
            } catch (IOException e) {
                last = e;
                try {
                    if (ss != null) ss.close();
                } catch (Throwable ignored) {
                }
            }
        }
        if (bound == null) {
            throw last != null ? last : new IOException("no free port");
        }
        server = bound;
        running = true;
        acceptThread = new Thread(this::acceptLoop, "ex2-webui-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        LogStore.add(app, "web ui server started on port " + port);
        return port;
    }

    public synchronized void stop() {
        running = false;
        ServerSocket s = server;
        server = null;
        if (s != null) {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
        clients.shutdownNow();
    }

    public boolean isRunning() {
        return running;
    }

    public int port() {
        return port;
    }

    private void acceptLoop() {
        ServerSocket ss = server;
        while (running && ss != null) {
            try {
                Socket socket = ss.accept();
                if (!running) {
                    closeQuietly(socket);
                    break;
                }
                if (!slots.tryAcquire()) {
                    try {
                        OutputStream out = socket.getOutputStream();
                        writeText(out, 503, "Service Unavailable", "Busy");
                    } catch (Throwable ignored) {
                    }
                    closeQuietly(socket);
                    continue;
                }
                clients.execute(() -> {
                    try {
                        handle(socket);
                    } finally {
                        slots.release();
                    }
                });
            } catch (Throwable t) {
                if (running) {
                    try {
                        Thread.sleep(60L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
    }

    private void handle(Socket socket) {
        requests.incrementAndGet();
        try (Socket s = socket) {
            s.setSoTimeout(SOCKET_TIMEOUT_MS);
            OutputStream out = s.getOutputStream();
            try {
                InetAddress addr = s.getInetAddress();
                if (!isAllowedClient(addr)) {
                    writeJson(out, 403, error("local network only"));
                    return;
                }
            } catch (Throwable ignored) {
            }
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());

            String requestLine = readLine(in, MAX_LINE);
            if (requestLine == null || requestLine.trim().isEmpty()) {
                writeJson(out, 400, error("bad request"));
                return;
            }
            String[] parts = requestLine.trim().split("\\s+");
            if (parts.length < 2) {
                writeJson(out, 400, error("bad request"));
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String target = parts[1];
            String path = target;
            String query = "";
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                query = target.substring(q + 1);
            }
            if (path.startsWith("http://") || path.startsWith("https://")) {
                int slash = path.indexOf('/', path.indexOf("//") + 2);
                path = slash >= 0 ? path.substring(slash) : "/";
            }
            try {
                path = URLDecoder.decode(path, "UTF-8");
            } catch (Throwable t) {
                writeJson(out, 400, error("bad path"));
                return;
            }

            Map<String, String> headers = new HashMap<>();
            int headerCount = 0;
            int headerBytes = 0;
            while (true) {
                String line = readLine(in, MAX_LINE);
                if (line == null || line.isEmpty()) break;
                headerBytes += line.length();
                if (++headerCount > MAX_HEADERS || headerBytes > MAX_LINE * 2) {
                    writeJson(out, 431, error("headers too large"));
                    return;
                }
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String name = line.substring(0, colon).trim().toLowerCase(Locale.US);
                String value = line.substring(colon + 1).trim();
                headers.put(name, value);
            }

            if (path.startsWith("/api/")) {
                handleApi(s, in, out, method, path, query, headers);
            } else {
                handleStatic(out, method, path);
            }
        } catch (Throwable t) {
            // обрыв соединения клиентом — не считаем ошибкой
        }
    }

    private void handleApi(Socket s, BufferedInputStream in, OutputStream out,
                           String method, String path, String query,
                           Map<String, String> headers) throws IOException {
        String token = Prefs.webUiToken(app);
        String supplied = headers.get("x-ex2-token");
        if (supplied == null || supplied.isEmpty()) {
            String auth = headers.get("authorization");
            if (auth != null && auth.toLowerCase(Locale.US).startsWith("bearer ")) {
                supplied = auth.substring(7).trim();
            }
        }
        if (supplied == null || !MessageDigest.isEqual(
                supplied.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
            writeJson(out, 401, error("unauthorized"));
            return;
        }

        if ("/api/state".equals(path)) {
            if (!"GET".equals(method)) {
                writeJson(out, 405, error("method not allowed"));
                return;
            }
            JSONObject state = WebApi.state(app);
            writeJson(out, 200, state);
            return;
        }
        if ("/api/ping".equals(path)) {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", true);
                o.put("time", System.currentTimeMillis());
            } catch (Throwable ignored) {
            }
            writeJson(out, 200, o);
            return;
        }
        if ("/api/action".equals(path)) {
            if (!"POST".equals(method)) {
                writeJson(out, 405, error("method not allowed"));
                return;
            }
            String body = readBody(in, headers);
            if (body == null) {
                writeJson(out, 413, error("body too large"));
                return;
            }
            JSONObject req;
            try {
                req = body.trim().isEmpty() ? new JSONObject() : new JSONObject(body);
            } catch (Throwable t) {
                writeJson(out, 400, error("bad json"));
                return;
            }
            JSONObject result = WebApi.action(app, req);
            writeJson(out, 200, result);
            return;
        }
        writeJson(out, 404, error("not found"));
    }

    private void handleStatic(OutputStream out, String method, String path) throws IOException {
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            writeText(out, 405, "Method Not Allowed", "method not allowed");
            return;
        }
        String name;
        String type;
        switch (path) {
            case "/", "/index.html" -> {
                name = "index.html";
                type = "text/html; charset=utf-8";
            }
            case "/app.css" -> {
                name = "app.css";
                type = "text/css; charset=utf-8";
            }
            case "/app.js" -> {
                name = "app.js";
                type = "application/javascript; charset=utf-8";
            }
            case "/manifest.webmanifest" -> {
                name = "manifest.webmanifest";
                type = "application/manifest+json; charset=utf-8";
            }
            case "/icon.png" -> {
                name = "icon.png";
                type = "image/png";
            }
            case "/favicon.ico", "/favicon.png" -> {
                name = "icon.png";
                type = "image/png";
            }
            default -> {
                writeText(out, 404, "Not Found", "not found");
                return;
            }
        }
        byte[] data;
        try {
            data = readAsset(name);
        } catch (Throwable t) {
            writeText(out, 404, "Not Found", "not found");
            return;
        }
        writeResponse(out, 200, "OK", type, data, "HEAD".equals(method),
                path.endsWith(".html") || path.equals("/"));
    }

    private byte[] readAsset(String name) throws IOException {
        AssetManager assets = app.getAssets();
        try (InputStream is = assets.open(ASSET_DIR + "/" + name);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static String readBody(BufferedInputStream in, Map<String, String> headers) throws IOException {
        String cl = headers.get("content-length");
        if (cl == null) return "";
        int length;
        try {
            length = Integer.parseInt(cl.trim());
        } catch (Throwable t) {
            return null;
        }
        if (length < 0 || length > MAX_BODY) return null;
        byte[] buf = new byte[length];
        int read = 0;
        while (read < length) {
            int n = in.read(buf, read, length - read);
            if (n < 0) break;
            read += n;
        }
        return new String(buf, 0, read, StandardCharsets.UTF_8);
    }

    private static String readLine(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c == '\r') continue;
            if (bos.size() >= limit) throw new IOException("line too long");
            bos.write(c);
        }
        if (c < 0 && bos.size() == 0) return null;
        return bos.toString("UTF-8");
    }

    private static JSONObject error(String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", message);
        } catch (Throwable ignored) {
        }
        return o;
    }

    private static void writeJson(OutputStream out, int code, JSONObject body) throws IOException {
        byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
        writeResponse(out, code, reason(code), "application/json; charset=utf-8", data, false, false);
    }

    private static void writeText(OutputStream out, int code, String reason, String text) throws IOException {
        writeResponse(out, code, reason, "text/plain; charset=utf-8",
                text.getBytes(StandardCharsets.UTF_8), false, false);
    }

    private static String reason(int code) {
        return switch (code) {
            case 200 -> "OK";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 413 -> "Payload Too Large";
            case 431 -> "Request Header Fields Too Large";
            case 503 -> "Service Unavailable";
            default -> "Error";
        };
    }

    private static void writeResponse(OutputStream out, int code, String reason, String type,
                                      byte[] data, boolean headOnly, boolean html) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        sb.append("Content-Type: ").append(type).append("\r\n");
        sb.append("Content-Length: ").append(data.length).append("\r\n");
        sb.append("Connection: close\r\n");
        sb.append("Cache-Control: no-store\r\n");
        sb.append("X-Content-Type-Options: nosniff\r\n");
        sb.append("Referrer-Policy: no-referrer\r\n");
        sb.append("X-Frame-Options: DENY\r\n");
        if (html) {
            sb.append("Content-Security-Policy: default-src 'self'; img-src 'self' data:; ")
                    .append("style-src 'self' 'unsafe-inline'; script-src 'self'; ")
                    .append("connect-src 'self'; base-uri 'none'; frame-ancestors 'none'\r\n");
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (!headOnly) out.write(data);
        out.flush();
    }

    /** Только loopback, приватные (RFC1918/ULA) и link-local адреса. */
    public static boolean isAllowedClient(InetAddress addr) {
        if (addr == null) return false;
        if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress()) {
            return true;
        }
        byte[] b = addr.getAddress();
        if (addr instanceof Inet4Address && b != null && b.length == 4) {
            int b0 = b[0] & 0xff;
            int b1 = b[1] & 0xff;
            return b0 == 10
                    || (b0 == 172 && b1 >= 16 && b1 <= 31)
                    || (b0 == 192 && b1 == 168)
                    || (b0 == 169 && b1 == 254)
                    || b0 == 127;
        }
        if (addr instanceof Inet6Address && b != null && b.length == 16) {
            // IPv4-mapped ::ffff:a.b.c.d
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                if (b[i] != 0) {
                    mapped = false;
                    break;
                }
            }
            if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                int b0 = b[12] & 0xff;
                int b1 = b[13] & 0xff;
                return b0 == 10
                        || (b0 == 172 && b1 >= 16 && b1 <= 31)
                        || (b0 == 192 && b1 == 168)
                        || (b0 == 127);
            }
            // ULA fc00::/7 и fe80::/10
            return (b[0] & 0xfe) == 0xfc || (b[0] == 0xfe && (b[1] & 0xc0) == 0x80);
        }
        return false;
    }

    private static void closeQuietly(Socket socket) {
        try {
            if (socket != null) socket.close();
        } catch (Throwable ignored) {
        }
    }
}
