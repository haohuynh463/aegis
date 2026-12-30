package vn.hao.phonecontrol;

import android.content.Context;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocketFactory;

/**
 * Client WebSocket (RFC 6455 tối thiểu, không thư viện ngoài) nối outbound
 * tới relay Cloudflare: điện thoại tự nối ra nên không cần VPN/Tailscale
 * thường trực. Lệnh nhận qua relay dùng chung HttpServer.dispatch với
 * đường HTTP dự phòng.
 *
 * Cấu hình: file relay.json trong thư mục file riêng của app trên bộ nhớ
 * ngoài (Android/data/vn.hao.phonecontrol/files/relay.json), dạng
 * {"url":"https://example.workers.dev","secret":"..."} — Lead đẩy qua ADB,
 * secret không nằm trong APK.
 *
 * Pin: ping mỗi 60 giây để giữ NAT/mạng di động không cắt
 * kết nối; không có lưu lượng nào khác khi rảnh.
 */
public class RelayClient {
    static final long PING_INTERVAL_MS = 60_000L;
    // Không nhận frame/pong nào quá lâu -> coi như socket chết (NAT cắt
    // âm thầm), đóng để nối lại. Phiên điều khiển không bị tắt.
    private static final long LIVENESS_TIMEOUT_MS = 150_000L;
    // Ghi socket kẹt quá lâu -> watchdog đóng socket để nối lại.
    private static final long WRITE_TIMEOUT_MS = 15_000L;
    // Kết quả lớn hơn ngưỡng này upload HTTPS POST /result thay vì đẩy
    // qua WebSocket (chặng trả kết quả qua WS đo thật bị kẹt/chậm).
    private static final int UPLOAD_THRESHOLD_CHARS = 12_000;
    private static final long BACKOFF_MIN_MS = 2_000L;
    private static final long BACKOFF_MAX_MS = 60_000L;

    private final Context ctx;
    private final HttpServer dispatcher;
    private final Runnable onStateChange;
    private volatile boolean running = false;
    private volatile SSLSocket socket;
    private volatile OutputStream currentOut;
    private volatile long writeStartedAt = 0L;
    private volatile long lastFrameAt = 0L;
    // Kênh upload HTTPS bền: mở TLS một lần lúc nối relay, tái dùng cho
    // mọi kết quả lớn. Mở kết nối HTTPS mới từ điện thoại đo thật mất
    // 8-20 giây (DNS/TLS) nên không thể trả chi phí đó mỗi screenshot.
    private final Object uploadLock = new Object();
    private SSLSocket uploadSocket;
    private InputStream uploadIn;
    private OutputStream uploadOut;
    private Thread thread;
    private final Object writeLock = new Object();

    public RelayClient(Context ctx, HttpServer dispatcher, Runnable onStateChange) {
        this.ctx = ctx.getApplicationContext();
        this.dispatcher = dispatcher;
        this.onStateChange = onStateChange;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "phone-control-relay");
        thread.setDaemon(true);
        thread.start();
        Thread watchdog = new Thread(this::watchdogLoop,
                "phone-control-relay-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    /** Gửi sự kiện việc lạ lên relay để hook phía Lead đánh thức agent.
     *  Chỉ gửi metadata (id/mốc/trạng thái), không gửi nội dung yêu cầu. */
    public void sendLeadEvent(String type, JSONObject pending) {
        OutputStream out = currentOut;
        if (out == null || pending == null) return;
        Thread t = new Thread(() -> {
            try {
                JSONObject msg = new JSONObject().put("type", type)
                    .put("id", pending.optString("id"))
                    .put("at", pending.optLong("at"))
                    .put("status", pending.optString("status", "waiting_ack"))
                    .put("ackAt", pending.optLong("ackAt", 0L))
                    .put("reason", pending.optString("reason", "no_playbook"));
                sendFrame(out, 0x1, msg.toString().getBytes(StandardCharsets.UTF_8));
                AppState.audit(ctx, "LEAD_WAKE_SENT", type + " " + pending.optString("id"));
            } catch (Exception e) {
                AppState.audit(ctx, "LEAD_WAKE_FAILED", e.getClass().getSimpleName());
            }
        }, "phone-control-lead-wake");
        t.setDaemon(true); t.start();
    }

    public synchronized void stop() {
        running = false;
        closeSocket();
        setState(false, "đã tắt");
    }

    private void setState(boolean connected, String state) {
        AppState.setRelayConnected(connected);
        AppState.relayState = state;
        if (onStateChange != null) {
            try { onStateChange.run(); } catch (Exception ignored) {}
        }
    }

    /** Nối TLS ép IPv4: Java/Android thử IPv6 trước trên mạng không có
     *  IPv6 đo thật mất 8-20 giây mỗi kết nối mới tới Cloudflare. */
    private SSLSocket connectTls(String host, int port, int timeoutMs)
            throws Exception {
        InetAddress addr = null;
        for (InetAddress a : InetAddress.getAllByName(host)) {
            if (a instanceof Inet4Address) { addr = a; break; }
            if (addr == null) addr = a;
        }
        SSLSocketFactory factory =
                (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket s = (SSLSocket) factory.createSocket();
        s.connect(new InetSocketAddress(addr, port), timeoutMs);
        s.setTcpNoDelay(true);
        SSLParameters params = s.getSSLParameters();
        params.setServerNames(java.util.Collections.singletonList(
                new SNIHostName(host)));
        params.setEndpointIdentificationAlgorithm("HTTPS");
        s.setSSLParameters(params);
        s.startHandshake();
        return s;
    }

    private JSONObject loadConfig() {
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir == null) return null;
            File f = new File(dir, "relay.json");
            if (!f.exists()) return null;
            return new JSONObject(new String(
                    Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    /** Chỉ đóng socket relay khi ghi kẹt; vòng loop tự nối lại.
     *  Tuyệt đối không tắt phiên điều khiển để gỡ kẹt. */
    private void watchdogLoop() {
        while (running) {
            sleepQuiet(2_000L);
            long started = writeStartedAt;
            if (started > 0 && System.currentTimeMillis() - started
                    > WRITE_TIMEOUT_MS) {
                AppState.audit(ctx, "RELAY_WRITE_TIMEOUT", "closing socket");
                writeStartedAt = 0L;
                closeSocket();
            }
        }
    }

    private boolean allowMobileData() {
        try {
            return ctx.getSharedPreferences("phone_control",
                    Context.MODE_PRIVATE)
                    .getBoolean("allow_mobile_data", false);
        } catch (Throwable e) { return false; }
    }
    private boolean cellularOnly() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) ctx.getSystemService(
                            Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return false;
            android.net.NetworkCapabilities caps =
                    cm.getNetworkCapabilities(n);
            return caps != null
                    && caps.hasTransport(
                            android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                    && !caps.hasTransport(
                            android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    && !caps.hasTransport(
                            android.net.NetworkCapabilities.TRANSPORT_ETHERNET);
        } catch (Throwable e) { return false; }
    }
    private void loop() {
        long backoff = BACKOFF_MIN_MS;
        while (running && AppState.sessionActive) {
            JSONObject cfg = loadConfig();
            if (cfg == null || cfg.optString("url").isEmpty()
                    || cfg.optString("secret").isEmpty()) {
                setState(false, "chưa cấu hình relay");
                sleepQuiet(30_000L);
                continue;
            }
            // Dữ liệu di động: chỉ dùng khi Hào cho phép trong cài
            // đặt (allow_mobile_data, mặc định tắt); chưa cho phép
            // thì chờ Wi-Fi, không tự bật/không tự nối qua 4G.
            if (cellularOnly() && !allowMobileData()) {
                setState(false, "chờ Wi-Fi (chưa cho phép dữ liệu di động)");
                sleepQuiet(15_000L);
                continue;
            }
            try {
                connectAndServe(cfg);
                backoff = BACKOFF_MIN_MS;
            } catch (Exception e) {
                if (running && AppState.sessionActive) {
                    AppState.audit(ctx, "RELAY_DISCONNECTED",
                            e.getClass().getSimpleName());
                    setState(false, "đang nối lại…");
                    FloatingButton.eventIfIdle(ctx, "retrying", "Đang nối lại relay",
                            e.getClass().getSimpleName(), "Chờ relay nối lại");
                }
            } finally {
                closeSocket();
            }
            if (!running || !AppState.sessionActive) break;
            sleepQuiet(backoff);
            backoff = Math.min(backoff * 2, BACKOFF_MAX_MS);
        }
        setState(false, running ? "phiên đã tắt" : "đã tắt");
    }

    private void connectAndServe(JSONObject cfg) throws Exception {
        URI uri = new URI(cfg.getString("url"));
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        SSLSocket s = connectTls(host, port, 15_000);
        socket = s;
        // Đọc có timeout để vòng lặp ping chạy được; timeout không phải lỗi.
        s.setSoTimeout(5_000);
        InputStream in = new BufferedInputStream(s.getInputStream());
        OutputStream out = s.getOutputStream();

        byte[] keyBytes = new byte[16];
        new SecureRandom().nextBytes(keyBytes);
        String key = Base64.encodeToString(keyBytes, Base64.NO_WRAP);
        String handshake = "GET /ws HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Authorization: Bearer " + cfg.getString("secret") + "\r\n"
                + "\r\n";
        out.write(handshake.getBytes(StandardCharsets.UTF_8));
        out.flush();
        String statusLine = readHttpLine(in);
        // Đọc hết header.
        String line;
        while ((line = readHttpLine(in)) != null && !line.isEmpty()) { /* bỏ qua */ }
        if (statusLine == null || !statusLine.contains(" 101")) {
            throw new java.io.IOException("relay_handshake_failed: " + statusLine);
        }
        currentOut = out;
        setState(true, "đã nối relay");
        FloatingButton.noteRelayReconnected(ctx);
        try { JSONObject pend = PlaybookEngine.pendingJson(ctx); if (pend != null) sendLeadEvent("lead_request", pend); } catch (Exception ignored) {}
        AppState.audit(ctx, "RELAY_CONNECTED", host);
        // Mở sẵn kênh upload bền (trả chi phí DNS/TLS một lần ở đây,
        // không phải lúc Lead đang chờ screenshot).
        Thread warm = new Thread(() -> {
            try { ensureUploadChannel(cfg); } catch (Exception ignored) {}
        }, "phone-control-relay-warmup");
        warm.setDaemon(true);
        warm.start();

        long lastPing = System.currentTimeMillis();
        lastFrameAt = lastPing;
        ByteArrayOutputStream fragments = new ByteArrayOutputStream();
        while (running && AppState.sessionActive) {
            Frame frame;
            try {
                frame = readFrame(in);
            } catch (java.net.SocketTimeoutException e) {
                frame = null;
            }
            long now = System.currentTimeMillis();
            if (now - lastFrameAt > LIVENESS_TIMEOUT_MS) {
                throw new java.io.IOException("relay_liveness_timeout");
            }
            if (now - lastPing >= PING_INTERVAL_MS) {
                // Ping mức ứng dụng: Worker trả {"type":"pong"}; đồng thời
                // gửi WS ping để giữ NAT.
                sendFrame(out, 0x1,
                        "{\"type\":\"ping\"}".getBytes(StandardCharsets.UTF_8));
                sendFrame(out, 0x9, new byte[0]);
                lastPing = now;
                // Không keepalive kênh upload: luồng health giữ uploadLock
                // có thể chặn screenshot hàng chục giây. Kênh chết thì
                // uploadResult/uploadBinary tự mở lại và thử lại một lần.
            }
            if (frame == null) continue;
            lastFrameAt = now;
            switch (frame.opcode) {
                case 0x9: // ping từ server -> pong
                    sendFrame(out, 0xA, frame.payload);
                    break;
                case 0xA: // pong: bỏ qua
                    break;
                case 0x8: // close
                    throw new java.io.IOException("relay_closed_by_server");
                case 0x1:
                case 0x0: // text / continuation
                    fragments.write(frame.payload);
                    if (frame.fin) {
                        String text = fragments.toString(StandardCharsets.UTF_8.name());
                        fragments.reset();
                        handleMessage(out, cfg, text);
                    }
                    break;
                default:
                    break;
            }
        }
    }

    private void handleMessage(OutputStream out, JSONObject cfg, String text) {
        try {
            JSONObject msg = new JSONObject(text);
            if ("hello".equals(msg.optString("type"))
                    || "pong".equals(msg.optString("type"))) {
                return;
            }
            String id = msg.optString("id");
            if (id.isEmpty()) return;
            final long cmdReceivedAt = System.currentTimeMillis();
            final long cmdSentAt = msg.optLong("sentAt", 0L);
            // Chạy lệnh ở thread riêng để ping/đọc frame không bị chặn
            // (batch có thể chạy hàng chục giây).
            Thread t = new Thread(() -> {
                JSONObject reply = new JSONObject();
                try {
                    Map<String, String> query = new HashMap<>();
                    JSONObject q = msg.optJSONObject("query");
                    if (q != null) {
                        Iterator<String> keys = q.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            query.put(k, q.optString(k));
                        }
                    }
                    JSONObject body = msg.optJSONObject("body");
                    AppState.lastCommandAt = System.currentTimeMillis();
                    long dispatchStart = System.currentTimeMillis();
                    JSONObject result = dispatcher.dispatch(
                            msg.optString("method", "GET"),
                            msg.optString("path", "/status"),
                            query, body);
                    result.remove("_httpStatus");
                    reply.put("id", id).put("ok", result.optBoolean("ok", true))
                            .put("result", result)
                            .put("_diag", new JSONObject()
                                    .put("dispatchMs",
                                            System.currentTimeMillis()
                                                    - dispatchStart)
                                    .put("cmdReceivedAt", cmdReceivedAt)
                                    .put("cmdSentAt", cmdSentAt)
                                    .put("uploadStartAt",
                                            System.currentTimeMillis()));
                } catch (Exception e) {
                    try {
                        reply.put("id", id).put("ok", false)
                                .put("error", e.getClass().getSimpleName()
                                        + ": " + e.getMessage());
                    } catch (Exception ignored) {}
                }
                try {
                    JSONObject res = reply.optJSONObject("result");
                    if ("/screenshot".equals(msg.optString("path"))
                            && res != null && res.has("base64")) {
                        long dms = reply.optJSONObject("_diag") == null ? 0
                                : reply.optJSONObject("_diag").optLong("dispatchMs");
                        try {
                            uploadBinary(cfg, id, res, dms);
                        } catch (Exception e) {
                            AppState.audit(ctx, "RELAY_BINARY_FAILED",
                                    e.getClass().getSimpleName());
                            sendReply(out, cfg, id, reply.toString());
                        }
                    } else {
                        sendReply(out, cfg, id, reply.toString());
                    }
                } catch (Exception ignored) {
                    closeSocket();
                }
            }, "phone-control-relay-cmd");
            t.setDaemon(true);
            t.start();
        } catch (Exception ignored) {
            // Tin nhắn hỏng: bỏ qua, giữ kết nối.
        }
    }

    /**
     * Gửi kết quả: nhỏ thì qua WebSocket một frame; lớn (ảnh base64,
     * ui_tree, batch) upload HTTPS POST /result — chặng trả kết quả qua
     * WebSocket đo thật bị kẹt hàng chục giây. Upload lỗi mới dự phòng
     * chia chunk WebSocket, gom ghi và chỉ flush ở chunk cuối.
     */
    private void sendReply(OutputStream out, JSONObject cfg, String id,
                           String text) throws Exception {
        if (text.length() > cfg.optInt("uploadThreshold", UPLOAD_THRESHOLD_CHARS)) {
            try {
                uploadResult(cfg, text);
                return;
            } catch (Exception e) {
                AppState.audit(ctx, "RELAY_UPLOAD_FAILED",
                        e.getClass().getSimpleName());
                // rơi xuống đường chunk dự phòng bên dưới
            }
        }
        final int CHUNK = 8000;
        if (text.length() <= CHUNK) {
            sendFrame(out, 0x1, text.getBytes(StandardCharsets.UTF_8));
            return;
        }
        int total = (text.length() + CHUNK - 1) / CHUNK;
        for (int i = 0; i < total; i++) {
            JSONObject part = new JSONObject()
                    .put("id", id).put("type", "chunk")
                    .put("seq", i).put("total", total)
                    .put("data", text.substring(i * CHUNK,
                            Math.min(text.length(), (i + 1) * CHUNK)));
            sendFrame(out, 0x1, part.toString().getBytes(StandardCharsets.UTF_8),
                    i == total - 1);
        }
    }

    private void ensureUploadChannel(JSONObject cfg) throws Exception {
        synchronized (uploadLock) {
            if (uploadSocket != null && uploadSocket.isConnected()
                    && !uploadSocket.isClosed()) return;
            URI uri = new URI(cfg.getString("url"));
            String host = uri.getHost();
            int port = uri.getPort() > 0 ? uri.getPort() : 443;
            SSLSocket s = connectTls(host, port, 10_000);
            s.setSoTimeout(15_000);
            uploadSocket = s;
            uploadIn = new BufferedInputStream(s.getInputStream());
            uploadOut = s.getOutputStream();
        }
    }

    private void closeUploadChannel() {
        synchronized (uploadLock) {
            try { if (uploadSocket != null) uploadSocket.close(); }
            catch (Exception ignored) {}
            uploadSocket = null;
            uploadIn = null;
            uploadOut = null;
        }
    }

    /** Gửi một request HTTP trên kênh bền, đọc hết response. Trả status. */
    private int uploadRequest(JSONObject cfg, String method, String path,
                              byte[] body) throws Exception {
        return uploadRequest(cfg, method, path, body, null, "application/json");
    }

    private int uploadRequest(JSONObject cfg, String method, String path,
                              byte[] body, String extraHeaders,
                              String contentType) throws Exception {
        URI uri = new URI(cfg.getString("url"));
        String host = uri.getHost();
        synchronized (uploadLock) {
            ensureUploadChannel(cfg);
            String head = method + " " + path + " HTTP/1.1\r\n"
                    + "Host: " + host + "\r\n"
                    + "Authorization: Bearer " + cfg.getString("secret")
                    + "\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + (extraHeaders == null ? "" : extraHeaders)
                    + "User-Agent: hao-phone-control/0.5\r\n"
                    + "Content-Length: " + (body == null ? 0 : body.length)
                    + "\r\nConnection: keep-alive\r\n\r\n";
            uploadOut.write(head.getBytes(StandardCharsets.UTF_8));
            if (body != null) uploadOut.write(body);
            uploadOut.flush();
            String statusLine = readHttpLine(uploadIn);
            if (statusLine == null) throw new java.io.EOFException("upload_eof");
            int code = Integer.parseInt(statusLine.split(" ")[1]);
            long contentLength = -1;
            boolean chunked = false;
            String line;
            while ((line = readHttpLine(uploadIn)) != null && !line.isEmpty()) {
                String low = line.toLowerCase(java.util.Locale.US);
                if (low.startsWith("content-length:")) {
                    contentLength = Long.parseLong(low.substring(15).trim());
                } else if (low.contains("transfer-encoding:")
                        && low.contains("chunked")) {
                    chunked = true;
                }
            }
            if (chunked) {
                while (true) {
                    String sizeLine = readHttpLine(uploadIn);
                    if (sizeLine == null) break;
                    int size = Integer.parseInt(sizeLine.trim(), 16);
                    if (size == 0) {
                        // trailer tới dòng trống
                        String t;
                        while ((t = readHttpLine(uploadIn)) != null
                                && !t.isEmpty()) { /* bỏ qua */ }
                        break;
                    }
                    readFully(uploadIn, new byte[size]);
                    readHttpLine(uploadIn); // CRLF sau chunk
                }
            } else if (contentLength > 0) {
                readFully(uploadIn, new byte[(int) contentLength]);
            }
            return code;
        }
    }

    /** Upload ảnh nhị phân: nhỏ hơn base64 25% trên chặng điện thoại->relay. */
    private void uploadBinary(JSONObject cfg, String id, JSONObject result,
                              long dispatchMs) throws Exception {
        byte[] body = Base64.decode(result.optString("base64"), Base64.DEFAULT);
        String headers = "X-Result-Id: " + id + "\r\n"
                + "X-Format: " + result.optString("format", "jpeg") + "\r\n"
                + "X-Width: " + result.optInt("width") + "\r\n"
                + "X-Height: " + result.optInt("height") + "\r\n"
                + "X-Dispatch-Ms: " + dispatchMs + "\r\n"
                + "X-Upload-Start-At: " + System.currentTimeMillis() + "\r\n";
        try {
            int code = uploadRequest(cfg, "POST", "/result-binary", body,
                    headers, "application/octet-stream");
            if (code != 200) throw new java.io.IOException("binary_http_" + code);
        } catch (Exception e) {
            closeUploadChannel();
            int code = uploadRequest(cfg, "POST", "/result-binary", body,
                    headers, "application/octet-stream");
            if (code != 200) throw new java.io.IOException("binary_http_" + code);
        }
    }

    private void uploadHealth(JSONObject cfg) throws Exception {
        try {
            int code = uploadRequest(cfg, "GET", "/health", null);
            if (code != 200) closeUploadChannel();
        } catch (Exception e) {
            closeUploadChannel();
            ensureUploadChannel(cfg);
        }
    }

    private void uploadResult(JSONObject cfg, String text) throws Exception {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        try {
            int code = uploadRequest(cfg, "POST", "/result", body);
            if (code != 200) throw new java.io.IOException("upload_http_" + code);
        } catch (Exception e) {
            // Kênh cũ có thể đã bị server/NAT cắt: mở lại một lần rồi thử lại.
            closeUploadChannel();
            int code = uploadRequest(cfg, "POST", "/result", body);
            if (code != 200) throw new java.io.IOException("upload_http_" + code);
        }
    }

    // ---- WebSocket framing tối thiểu ----

    private static final class Frame {
        boolean fin;
        int opcode;
        byte[] payload;
    }

    private static Frame readFrame(InputStream in) throws Exception {
        int b0 = in.read();
        if (b0 < 0) throw new java.io.EOFException("relay_eof");
        int b1 = in.read();
        if (b1 < 0) throw new java.io.EOFException("relay_eof");
        Frame f = new Frame();
        f.fin = (b0 & 0x80) != 0;
        f.opcode = b0 & 0x0F;
        boolean masked = (b1 & 0x80) != 0;
        long len = b1 & 0x7F;
        if (len == 126) {
            len = ((long) readByte(in) << 8) | readByte(in);
        } else if (len == 127) {
            len = 0;
            for (int i = 0; i < 8; i++) len = (len << 8) | readByte(in);
        }
        if (len > 8_000_000L) throw new java.io.IOException("relay_frame_too_large");
        byte[] mask = new byte[4];
        if (masked) readFully(in, mask);
        f.payload = new byte[(int) len];
        readFully(in, f.payload);
        if (masked) {
            for (int i = 0; i < f.payload.length; i++) {
                f.payload[i] = (byte) (f.payload[i] ^ mask[i % 4]);
            }
        }
        return f;
    }

    private void sendFrame(OutputStream out, int opcode, byte[] payload)
            throws Exception {
        sendFrame(out, opcode, payload, true);
    }

    private void sendFrame(OutputStream out, int opcode, byte[] payload,
                           boolean flush) throws Exception {
        synchronized (writeLock) {
            writeStartedAt = System.currentTimeMillis();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            buf.write(0x80 | opcode);
            byte[] mask = new byte[4];
            new SecureRandom().nextBytes(mask);
            long len = payload.length;
            if (len < 126) {
                buf.write(0x80 | (int) len);
            } else if (len <= 0xFFFF) {
                buf.write(0x80 | 126);
                buf.write((int) (len >> 8) & 0xFF);
                buf.write((int) len & 0xFF);
            } else {
                buf.write(0x80 | 127);
                for (int i = 7; i >= 0; i--) buf.write((int) (len >> (8 * i)) & 0xFF);
            }
            buf.write(mask);
            for (int i = 0; i < payload.length; i++) {
                buf.write(payload[i] ^ mask[i % 4]);
            }
            out.write(buf.toByteArray());
            if (flush) out.flush();
            writeStartedAt = 0L;
        }
    }

    private static int readByte(InputStream in) throws Exception {
        int b = in.read();
        if (b < 0) throw new java.io.EOFException("relay_eof");
        return b;
    }

    private static void readFully(InputStream in, byte[] buf) throws Exception {
        int off = 0;
        while (off < buf.length) {
            int r = in.read(buf, off, buf.length - off);
            if (r < 0) throw new java.io.EOFException("relay_eof");
            off += r;
        }
    }

    private static String readHttpLine(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        boolean any = false;
        while ((c = in.read()) != -1) {
            any = true;
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
            if (buf.size() > 8192) break;
        }
        if (!any) return null;
        return buf.toString(StandardCharsets.UTF_8.name());
    }

    private void closeSocket() {
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {}
        socket = null;
        currentOut = null;
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
