package vn.hao.phonecontrol;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * HTTP/1.1 tối thiểu bằng ServerSocket thuần (Android không có com.sun.net.httpserver).
 * Chỉ chạy khi phiên điều khiển đang bật; mọi endpoint đều cần Bearer token.
 */
public class HttpServer {
    // Idempotency: retry relay/phone.sh cùng khóa không lặp thao tác
    // máy. Khóa do client sinh một lần cho một lệnh logic, giữ nguyên
    // qua mọi retry; máy cache kết quả 10 phút, lệnh trùng đang chạy
    // thì chờ kết quả của chính lệnh đó, không chạy lại.
    private static final class IdemEntry {
        final java.util.concurrent.CountDownLatch done =
                new java.util.concurrent.CountDownLatch(1);
        volatile String resultJson;
        volatile long completedAtMs;
    }
    private static final java.util.LinkedHashMap<String, IdemEntry>
            idemCache = new java.util.LinkedHashMap<>();
    private static final long IDEM_TTL_MS = 600000L;
    private final Context ctx;
    private volatile ServerSocket serverSocket;
    private volatile boolean running = false;
    private Thread acceptThread;

    public HttpServer(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public synchronized void start() throws IOException {
        if (running) return;
        serverSocket = new ServerSocket(AppState.PORT);
        running = true;
        acceptThread = new Thread(this::acceptLoop, "phone-control-http");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public boolean isRunning() {
        return running && serverSocket != null && !serverSocket.isClosed();
    }

    public synchronized void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {}
        serverSocket = null;
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = serverSocket.accept();
                Thread t = new Thread(() -> handle(s), "phone-control-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) {
                    try { Thread.sleep(200); } catch (InterruptedException ie) { return; }
                }
            }
        }
    }

    private void handle(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(180000); // batch có thể chờ lâu
            InputStream in = new BufferedInputStream(s.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.US);
            String[] pathQuery = parts[1].split("\\?", 2);
            String path = pathQuery[0];
            Map<String, String> query = parseQuery(pathQuery.length > 1 ? pathQuery[1] : "");

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int i = line.indexOf(':');
                if (i > 0) headers.put(line.substring(0, i).trim().toLowerCase(Locale.US),
                        line.substring(i + 1).trim());
            }
            int len = 0;
            try { len = Integer.parseInt(headers.getOrDefault("content-length", "0")); }
            catch (NumberFormatException ignored) {}
            byte[] bodyBytes = len > 0 ? readN(in, Math.min(len, 1_000_000)) : new byte[0];
            String body = new String(bodyBytes, StandardCharsets.UTF_8);

            OutputStream out = s.getOutputStream();

            if (!AppState.sessionActive) {
                sendJson(out, 403, new JSONObject().put("ok", false).put("error", "session_off"));
                return;
            }
            String auth = headers.getOrDefault("authorization", "");
            if (!auth.equals("Bearer " + AppState.token(ctx))) {
                AppState.audit(ctx, "AUTH_REJECTED", method + " " + path);
                sendJson(out, 401, new JSONObject().put("ok", false).put("error", "bad_token"));
                return;
            }

            AppState.lastCommandAt = System.currentTimeMillis();
            JSONObject json = body.isEmpty() ? new JSONObject() : new JSONObject(body);
            JSONObject result = dispatch(method, path, query, json);
            if ("GET /screenshot".equals(method + " " + path)
                    && result.optBoolean("ok") && result.has("base64")) {
                String fmt = query.getOrDefault("format", "png").toLowerCase(Locale.US);
                sendBytes(out, 200, "image/" + fmt,
                        Base64.decode(result.optString("base64"), Base64.DEFAULT));
            } else {
                sendJson(out, result.optInt("_httpStatus", 200),
                        new JSONObject(result.toString()));
            }
        } catch (Exception e) {
            // Kết nối hỏng thì đóng; không làm sập server.
        }
    }

    /** Lệnh cần nhìn/thao tác màn hình: idle phải ẩn trước, hiện lại sau. */
    private static boolean needsScreen(String method, String path) {
        switch (method + " " + path) {
            case "GET /screenshot":
            case "GET /ui-tree":
            case "POST /tap":
            case "POST /swipe":
            case "POST /type":
            case "POST /global":
            case "POST /batch":
            case "POST /open-app":
            case "POST /local/do":
            case "POST /local/watch":
            case "POST /local/playbook":
            case "POST /local/command":
                return true;
            default:
                return false; // status/log/idle không ẩn idle
        }
    }

    /**
     * Thực thi một lệnh (dùng chung cho HTTP qua Tailscale và relay WebSocket).
     * Trả JSONObject kết quả; "_httpStatus" chỉ để lớp HTTP map mã trạng thái.
     * Idle tự ẩn trước lệnh cần màn hình (chờ khuất hẳn) và hiện lại sau
     * khoảng chờ, để chụp/đọc giao diện không bao giờ dính lớp idle.
     */
    private static String sha256Hex(String v) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(v.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            return Integer.toHexString(v.hashCode()) + ":" + v.length();
        }
    }

    public JSONObject dispatch(String method, String path, Map<String, String> query,
                               JSONObject json) throws Exception {
        String route0 = method + " " + path;
        String idem = "";
        if (json != null && json.has("_idem")) {
            Object rawIdem = json.opt("_idem");
            json.remove("_idem");
            if (!(rawIdem instanceof String)
                    || ((String) rawIdem).isEmpty()) {
                // _idem sai kiểu/rỗng tường minh: từ chối, không
                // chạy không khóa chống replay.
                return new JSONObject().put("ok", false)
                        .put("error", "validation:bad_idem_type")
                        .put("_httpStatus", 400);
            }
            idem = (String) rawIdem;
        }
        if (idem.isEmpty() && query != null && query.containsKey("_idem"))
            idem = query.remove("_idem");
        // Progress cũng mutating cho idem: retry cùng _idem trả kết
        // quả cũ, không hiện lại bubble/journal lần hai.
        boolean mutating = route0.startsWith("POST ")
                && !"POST /local/floating".equals(route0);
        if (!mutating || idem.isEmpty()) {
            return dispatchOnce(method, path, query, json);
        }
        // Idem LUÔN băm cùng route (Debug FAIL vòng 3): bản cũ idem
        // ngắn giữ raw, idem dài thành "sha256:<hash>" nên idem raw
        // đúng chuỗi "sha256:<hash của idem dài>" trùng khóa với
        // idem dài đó (trả kết quả lệnh khác/chặn lệnh thật), và
        // route|idem còn mơ hồ khi idem chứa "|". Hash toàn bộ
        // route + NUL + idem: raw/hashed không còn chung namespace,
        // idem dài vẫn dedupe, route khác nhau không trùng khóa.
        String key = "sha256:" + sha256Hex(route0 + "\0" + idem);
        IdemEntry entry;
        boolean owner;
        synchronized (idemCache) {
            long now = System.currentTimeMillis();
            idemCache.entrySet().removeIf(en ->
                    en.getValue().completedAtMs > 0
                            && now - en.getValue().completedAtMs > IDEM_TTL_MS);
            entry = idemCache.get(key);
            if (entry == null) {
                // Chỉ evict entry ĐÃ XONG; evict in-flight là mở cửa
                // chạy trùng. Cache đầy in-flight: fail-closed,
                // không chạy không khóa.
                while (idemCache.size() >= 128) {
                    String evict = null;
                    for (java.util.Map.Entry<String, IdemEntry> en
                            : idemCache.entrySet()) {
                        if (en.getValue().completedAtMs > 0) {
                            evict = en.getKey(); break;
                        }
                    }
                    if (evict == null) break;
                    idemCache.remove(evict);
                }
                if (idemCache.size() >= 128) {
                    return new JSONObject().put("ok", false)
                            .put("error", "idem_cache_full_in_flight")
                            .put("_httpStatus", 429);
                }
                entry = new IdemEntry();
                idemCache.put(key, entry);
                owner = true;
            } else owner = false;
        }
        if (!owner) {
            boolean finished = entry.done.await(120,
                    java.util.concurrent.TimeUnit.SECONDS);
            if (!finished || entry.resultJson == null) {
                return new JSONObject().put("ok", false)
                        .put("error", "duplicate_in_flight_timeout_no_reexecute")
                        .put("deduplicated", true);
            }
            return new JSONObject(entry.resultJson)
                    .put("deduplicated", true);
        }
        try {
            JSONObject result = dispatchOnce(method, path, query, json);
            entry.resultJson = result.toString();
            entry.completedAtMs = System.currentTimeMillis();
            return result;
        } catch (Exception e) {
            // Lỗi ném ra trước/khi chạy: ghi kết quả lỗi để retry cùng
            // khóa không chạy lại thao tác có thể đã xảy ra một phần.
            try {
                entry.resultJson = new JSONObject().put("ok", false)
                        .put("error", e.getClass().getSimpleName()
                                + ": " + e.getMessage()).toString();
            } catch (Exception ignored) {}
            entry.completedAtMs = System.currentTimeMillis();
            throw e;
        } finally {
            entry.done.countDown();
        }
    }

    /** Số nguyên JSON thật: Integer/Long; Boolean/Double/chuỗi bị
     *  từ chối (optInt cắt 1.9 thành 1, true thành 1 là bước giả). */
    private static Integer strictJsonInt(JSONObject json, String key,
            int def) {
        if (json == null || !json.has(key) || json.isNull(key))
            return def;
        Object v = json.opt(key);
        if (v instanceof Integer) return (Integer) v;
        if (v instanceof Long) {
            long l = (Long) v;
            return l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE
                    ? (int) l : null;
        }
        return null;
    }
    private static Long strictJsonLong(JSONObject json, String key,
            long def) {
        if (json == null || !json.has(key) || json.isNull(key))
            return def;
        Object v = json.opt(key);
        if (v instanceof Integer) return ((Integer) v).longValue();
        if (v instanceof Long) return (Long) v;
        return null;
    }
    /** Chuỗi JSON thật hoặc null nếu trường có mặt mà không phải chuỗi. */
    private static String strictJsonString(JSONObject json, String key,
            String def) {
        if (json == null || !json.has(key) || json.isNull(key))
            return def;
        Object v = json.opt(key);
        return v instanceof String ? (String) v : null;
    }

    private JSONObject dispatchOnce(String method, String path,
            Map<String, String> query, JSONObject json) throws Exception {
        AppState.commandCount++;
        AppState.lastCommandAt = System.currentTimeMillis();
        String route = method + " " + path;
        // Bank guard endpoint: trong ngân hàng chỉ đọc trạng thái/log,
        // xử lý bank-mode, tắt Aegis/bootstrap stop; mọi thao tác màn
        // hình/helper/near-root/vlm/idle bị chặn tại cổng, không chạy.
        if (BankMode.isActive(ctx) && bankBlockedRoute(route, json)) {
            AppState.audit(ctx, "BANK_GUARD_ENDPOINT", route);
            return new JSONObject().put("ok", false)
                    .put("error", "bank_mode_active_blocked")
                    .put("route", route).put("_httpStatus", 403);
        }
        boolean screen = needsScreen(method, path);
        // Chỉ screenshot mới ẩn icon để ảnh sạch. UI-tree không ẩn nữa:
        // Lead kiểm tra thường xuyên làm icon chớp nháy trước mặt Hào.
        boolean capture = "GET /screenshot".equals(route);
        boolean track = shouldTrackRemote(route, json);
        long remoteToken = track ? FloatingButton.remoteBegin(
                ctx, remoteLabel(route, json), remoteTimeout(route)) : 0;
        if (screen) {
            IdleOverlay.hideForCommand(ctx, 3000);
            // Chỉ ẩn icon khi chụp/đọc cây để không dính ảnh; thao tác thật
            // giữ icon hiện để Hào thấy animation đang thực thi.
            if (capture) FloatingButton.hideForCommand();
        }
        try {
            JSONObject result = dispatchInternal(method, path, query, json);
            if (track) {
                String action = result.optString("action", "");
                boolean cancelled = result.optBoolean("cancelled")
                        || "cancelled".equals(action);
                boolean waiting = "escalate_cloud".equals(action);
                if (!waiting) {
                    String resultError = result.optString("error", "");
                    FloatingButton.remoteEnd(ctx, result.optBoolean("ok", true), cancelled,
                            cancelled ? "Đã hủy yêu cầu"
                            : result.optBoolean("ok", true) ? "Lead đã thao tác xong"
                            : "Thao tác từ xa bị kẹt"
                                    + (resultError.isEmpty() ? ""
                                            : ": " + resultError), remoteToken);
                } else {
                    // PlaybookEngine đã chuyển waiting_lead; chỉ giảm bộ đếm
                    // qua remoteEnd sẽ giữ nguyên trạng thái chờ.
                    FloatingButton.remoteEnd(ctx, true, false, null, remoteToken);
                }
            }
            return result;
        } catch (Exception e) {
            if (track) FloatingButton.remoteEnd(ctx, false, false,
                    "Thao tác từ xa bị kẹt: " + e.getClass().getSimpleName()
                            + ": " + e.getMessage(), remoteToken);
            throw e;
        } finally {
            if (screen) {
                IdleOverlay.scheduleReshow(ctx);
                if (capture) FloatingButton.showAfterCommand();
            }
        }
    }

    private static boolean bankBlockedRoute(String route, JSONObject json) {
        String act = json == null ? "" : json.optString("action",
                json.optString("op", ""));
        switch (route) {
            case "GET /status": case "GET /local/status": case "GET /log":
            case "POST /local/bank-mode":
                return false;
            case "POST /local/bootstrap":
                return !("status".equals(act) || "stop".equals(act));
            case "POST /local/enable":
                // Handler + client dùng {"on":true}; guard phải đọc đúng
                // trường đó. "enabled" chỉ là alias cũ khi vắng "on":
                // on=false (tắt) không bị enabled=true chặn trong ngân hàng.
                if (json == null) return false;
                return json.has("on") ? json.optBoolean("on", false)
                        : json.optBoolean("enabled", false);
            case "POST /local/near-root":
            case "POST /local/privileges":
                return !("status".equals(act) || "check".equals(act)
                        || "catalog".equals(act) || "list".equals(act));
            default:
                return route.startsWith("POST ")
                        || "GET /screenshot".equals(route)
                        || "GET /ui-tree".equals(route);
        }
    }
    private static boolean shouldTrackRemote(String route, JSONObject json) {
        // Hào chốt 29/12/2026: icon/hộp thoại tự bắt mọi sự kiện thật,
        // không phụ thuộc Lead gửi progress tay. Mọi lệnh thao tác đều
        // được theo dõi; chỉ đọc trạng thái thuần mới không hiện.
        String act = json == null ? "" : json.optString("action",
                json.optString("op", ""));
        switch (route) {
            case "GET /status": case "GET /local/status": case "GET /log":
            case "POST /local/floating": case "POST /local/progress":
            case "POST /local/confirm-card":
            case "POST /local/confirm-card/choice":
                return false;
            case "POST /local/playbook":
                // trigger/run tự phát sự kiện chi tiết; upsert/delete là
                // thao tác thật của Lead, phải hiện icon/nhật ký.
                return "upsert".equals(act) || "delete".equals(act)
                        || "remove".equals(act);
            case "POST /batch": case "POST /local/plan":
            case "POST /local/do": case "POST /local/command":
            case "POST /local/llm": case "POST /local/vlm":
            case "POST /local/download-models":
                // Các đường này tự phát sự kiện thật chi tiết từng bước.
                return false;
            case "POST /local/near-root":
            case "POST /local/privileges":
            case "POST /local/bank-mode":
                // Đọc trạng thái thuần không hiện; thao tác thật thì hiện.
                return !("status".equals(act) || "check".equals(act)
                        || "catalog".equals(act) || "list".equals(act));
            default:
                return route.startsWith("POST ") || "GET /screenshot".equals(route)
                        || "GET /ui-tree".equals(route);
        }
    }
    private static long remoteTimeout(String route) {
        if (route.contains("/local/llm") || route.contains("/local/vlm")
                || route.contains("download-models")) return 600000;
        if (route.contains("/batch") || route.contains("/local/playbook")) return 300000;
        return 180000;
    }
    private static String remoteLabel(String route, JSONObject json) {
        if (route.contains("/batch")) return "Lead đang thực thi chuỗi thao tác";
        if (route.contains("/local/playbook")) return "Lead đang xử lý playbook";
        if (route.contains("/local/near-root")) return "Lead đang dùng quyền cận root";
        if (route.contains("/local/privileges")) return "Lead đang bật/tắt app phụ trợ";
        if (route.contains("/local/bank-mode")) return "Lead đang xử lý chế độ ngân hàng";
        if (route.contains("/screenshot")) return "Đang chụp màn hình hỏi Lead";
        if (route.contains("/ui-tree")) return "Đang đọc cấu trúc màn hình hỏi Lead";
        if (route.contains("/local/llm")) return "Aegis đang suy nghĩ";
        if (route.contains("/local/vlm")) return "Đang chụp màn hình cho VLM nhìn";
        if (route.contains("/local/command")) return "Aegis đang xử lý lệnh";
        if (route.contains("/local/bootstrap")) return "Đang bật/tắt thành phần Aegis";
        if (route.contains("/local/download-models")) return "Đang tải mô hình Aegis";
        if (route.contains("/tap")) return json.has("text")
                ? "Lead chạm \u201c" + json.optString("text") + "\u201d"
                : "Lead chạm (" + json.optInt("x") + "," + json.optInt("y") + ")";
        if (route.contains("/type")) return "Lead nhập " + json.optString("text").length() + " ký tự";
        if (route.contains("/swipe")) return "Lead vuốt màn hình";
        if (route.contains("/global")) return "Lead thao tác hệ thống: " + json.optString("action");
        if (route.contains("/open-app")) return "Lead mở app " + json.optString("package");
        if (route.contains("/idle")) return "Lead đang đổi màn hình idle";
        return "Lead đang thao tác từ xa";
    }

    private JSONObject dispatchInternal(String method, String path, Map<String, String> query,
                               JSONObject json) throws Exception {
        ControlAccessibilityService a11y = AppState.accessibility;
        if (json == null) json = new JSONObject();
        if (query == null) query = new HashMap<>();

        switch (method + " " + path) {
            case "GET /status": {
                JSONObject o = new JSONObject()
                        .put("ok", true)
                        .put("sessionActive", AppState.sessionActive)
                        .put("accessibilityConnected", a11y != null)
                        .put("device", Build.MANUFACTURER + " " + Build.MODEL)
                        .put("android", Build.VERSION.RELEASE)
                        .put("sdk", Build.VERSION.SDK_INT)
                        .put("port", AppState.PORT)
                        .put("sessionStartedAt", AppState.sessionStartedAt)
                        .put("alwaysOn", true)
                        .put("emergencyStop", AppState.isEmergencyStop(ctx))
                        .put("idleTimeoutMs", AppState.IDLE_TIMEOUT_MS)
                        // -1 = vô hạn, phiên không tự tắt khi rảnh.
                        .put("idleRemainingMs", -1);
                o.put("relayConnected", AppState.relayConnected);
                o.put("idleActive", AppState.idleActive);
                o.put("idleVisible", AppState.idleVisible);
                o.put("idleStartedAt", AppState.idleStartedAt);
                o.put("idleTouchLocked", AppState.idleTouchLocked);
                o.put("idleBlockedTouches", AppState.idleBlockedTouches);
                o.put("idleUnlocks", AppState.idleUnlocks)
                        .put("idleLastExitReason", AppState.idleLastExitReason)
                        .put("idlePowerUnlocks", AppState.idlePowerUnlocks)
                        .put("idleSafetyUnlockAt", AppState.idleSafetyUnlockAt);
                o.put("mode", AppState.mode(ctx));
                o.put("localAiEnabled", LocalAgent.enabled);
                o.put("powerButtonLabel", MainActivity.powerButtonLabel);
                o.put("powerButtonBounds", new org.json.JSONArray()
                        .put(MainActivity.powerButtonBounds[0])
                        .put(MainActivity.powerButtonBounds[1])
                        .put(MainActivity.powerButtonBounds[2])
                        .put(MainActivity.powerButtonBounds[3]));
                o.put("architecture", "lead-playbook-local-executor");
                AppState.audit(ctx, "STATUS", "");
                return o;
            }
            case "GET /ui-tree": {
                if (a11y == null) return needA11y();
                AppState.audit(ctx, "UI_TREE", "");
                if ("1".equals(query.get("compact"))) return a11y.uiTreeCompactCached(1500).put("ok", true);
                return a11y.uiTree().put("ok", true);
            }
            case "POST /tap": {
                if (a11y == null) return needA11y();
                if (json.has("text")) {
                    String text = json.getString("text");
                    AppState.audit(ctx, "TAP_TEXT", text);
                    return a11y.tapText(text);
                } else {
                    int x = json.getInt("x"), y = json.getInt("y");
                    AppState.audit(ctx, "TAP", x + "," + y);
                    return new JSONObject().put("ok", a11y.tap(x, y));
                }
            }
            case "POST /swipe": {
                if (a11y == null) return needA11y();
                int x1 = json.getInt("x1"), y1 = json.getInt("y1");
                int x2 = json.getInt("x2"), y2 = json.getInt("y2");
                long dur = json.optLong("durationMs", 300);
                AppState.audit(ctx, "SWIPE", x1 + "," + y1 + "->" + x2 + "," + y2);
                return new JSONObject().put("ok", a11y.swipe(x1, y1, x2, y2, dur));
            }
            case "POST /type": {
                if (a11y == null) return needA11y();
                String text = json.getString("text");
                // Chỉ ghi độ dài vào nhật ký, không ghi nội dung gõ.
                AppState.audit(ctx, "TYPE", "len=" + text.length());
                return a11y.typeText(text);
            }
            case "POST /global": {
                if (a11y == null) return needA11y();
                String action = json.getString("action");
                AppState.audit(ctx, "GLOBAL", action);
                return new JSONObject().put("ok", a11y.global(action));
            }
            case "GET /screenshot": {
                if (a11y == null) return needA11y();
                String fmt = query.getOrDefault("format", "png").toLowerCase(Locale.US);
                int maxWidth = parseInt(query.get("maxWidth"),
                        "jpeg".equals(fmt) ? 720 : 0);
                int quality = parseInt(query.get("quality"), 70);
                AppState.audit(ctx, "SCREENSHOT", fmt + " w=" + maxWidth + " q=" + quality);
                JSONObject shot = a11y.screenshotJson(fmt, maxWidth, quality);
                if (!shot.optBoolean("ok")) shot.put("_httpStatus", 500);
                return shot;
            }
            case "POST /batch": {
                return PlanExecutor.run(ctx, json);
            }
            case "POST /open-app": {
                String pkg = json.getString("package");
                // P0 30/12: icon bắt buộc TRƯỚC mọi phone-op;
                // Shizuku/Hail đã bỏ, cấm mở/ghép lại.
                if ("moe.shizuku.privileged.api".equals(pkg)
                        || "com.aistra.hail".equals(pkg)) {
                    AppState.audit(ctx, "OPEN_APP_BLOCKED_REMOVED", pkg);
                    return new JSONObject().put("ok", false)
                            .put("_httpStatus", 403)
                            .put("error", "helper_removed_no_shizuku_hail")
                            .put("package", pkg);
                }
                long opToken = FloatingButton.phoneOpBegin(
                        "Đang mở ứng dụng", 60000);
                try {
                    FloatingButton.eventIfIdle(ctx, "helper_on",
                            "Đang mở ứng dụng", pkg, "");
                    AppState.audit(ctx, "OPEN_APP", pkg);
                    PackageManager pm = ctx.getPackageManager();
                    Intent intent = pm.getLaunchIntentForPackage(pkg);
                    if (intent == null) {
                        return new JSONObject().put("ok", false)
                                .put("_httpStatus", 404)
                                .put("error", "package_not_found_or_no_launcher");
                    }
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(intent);
                    return new JSONObject().put("ok", true)
                            .put("package", pkg);
                } finally {
                    FloatingButton.phoneOpFinished(opToken);
                }
            }
            case "POST /idle": {
                boolean on = json.optBoolean("on", true);
                if (json.has("reshowDelayMs")) {
                    AppState.idleReshowDelayMs = Math.max(1000,
                            Math.min(json.optLong("reshowDelayMs", 20000), 600000));
                }
                if (on) {
                    IdleOverlay.show(ctx);
                } else {
                    IdleOverlay.exitIdle(ctx, "lead_command");
                }
                return new JSONObject().put("ok", true)
                        .put("idleActive", AppState.idleActive)
                        .put("reshowDelayMs", AppState.idleReshowDelayMs);
            }
            case "POST /mode": {
                String mode = json.optString("mode", "normal");
                if (!"normal".equals(mode) && !"performance".equals(mode)) {
                    return new JSONObject().put("ok", false)
                            .put("error", "mode_must_be_normal_or_performance");
                }
                AppState.setMode(ctx, mode);
                return new JSONObject().put("ok", true).put("mode", mode);
            }
            case "POST /local/enable": {
                boolean on = json.optBoolean("on", false);
                JSONObject boot = on ? BootstrapManager.start(ctx, "lead_enable")
                        : BootstrapManager.stop(ctx, "lead_enable");
                return new JSONObject().put("ok", true).put("localAiEnabled", on).put("bootstrap", boot);
            }
            case "POST /local/plan": {
                return PlanExecutor.run(ctx, json);
            }
            case "GET /local/status": {
                JSONObject st = LocalAgent.status(ctx);
                st.put("model", LocalModel.status(ctx));
                st.put("voice", VoiceEngine.status(ctx));
                st.put("download", ModelDownloader.status());
                st.put("floating", FloatingButton.statusJson());
                st.put("screenWakeHeld", ScreenWake.held());
                st.put("rotation", RotationGuard.statusJson(ctx));
                st.put("playbooks", PlaybookEngine.status(ctx));
                st.put("bankMode", BankMode.status(ctx));
                st.put("privileges", PrivilegeManager.status(ctx));
                st.put("bootstrap", BootstrapManager.status(ctx));
                st.put("confirmCards", ConfirmCardQueue.statusJson(ctx));
                st.put("executor", new JSONObject().put("planEndpoint","POST /local/plan")
                    .put("batchPreplan",true).put("uiTreeCacheHits",ControlAccessibilityService.cacheHits)
                    .put("uiTreeCacheMisses",ControlAccessibilityService.cacheMisses)
                    .put("structureVersion",ControlAccessibilityService.structureVersion)
                    .put("screenshotPolicy","only_explicit_or_on_error_opt_in"));
                return st;
            }
            case "POST /local/llm": {
                return LocalModel.infer(ctx, json);
            }
            case "POST /local/floating": {
                String act = json.optString("action", "expand");
                if (act.startsWith("style-")) {
                    try { FloatingButton.setAnimationStyle(Integer.parseInt(act.substring(6))); }
                    catch (Exception ignored) {}
                }
                else if ("reattach".equals(act)) FloatingButton.reattachForTest(ctx);
                else if ("cancel".equals(act)) FloatingButton.cancelForTest(ctx);
                else if ("collapse".equals(act)) FloatingButton.collapseForTest(ctx);
                else if ("panel-helper".equals(act)) FloatingButton.showPanelPageForTest(ctx, "helper");
                else if ("panel-journal".equals(act)) FloatingButton.showPanelPageForTest(ctx, "journal");
                else if ("panel-agents".equals(act)) FloatingButton.showPanelPageForTest(ctx, "agents");
                else if (act.startsWith("simulate-"))
                    FloatingButton.simulateForTest(ctx, act.substring("simulate-".length()),
                        json.optLong("timeoutMs", 3000));
                else FloatingButton.expandForTest(ctx);
                Thread.sleep(600);
                return new JSONObject().put("ok", true)
                    .put("floating", FloatingButton.statusJson());
            }
            case "POST /local/progress": {
                Integer stepCur = strictJsonInt(json, "stepCurrent", 0);
                Integer stepTot = strictJsonInt(json, "stepTotal", 0);
                Integer completed = strictJsonInt(json,
                        "completedSteps", 0);
                Integer subCur = strictJsonInt(json, "subCurrent", 0);
                Integer subTot = strictJsonInt(json, "subTotal", 0);
                Long timeout = strictJsonLong(json, "timeoutMs", 180000);
                Long progSeq = strictJsonLong(json, "progressSeq", 0);
                String progState = strictJsonString(json, "state",
                        "processing");
                String progTitle = strictJsonString(json, "titleVi",
                        strictJsonString(json, "title", ""));
                String progDetail = strictJsonString(json, "detailVi",
                        strictJsonString(json, "detail", ""));
                String progDone = strictJsonString(json,
                        "doneDetailVi", "");
                String progNext = strictJsonString(json,
                        "nextDetailVi", "");
                String progWait = strictJsonString(json, "waitForVi",
                        strictJsonString(json, "waitFor", ""));
                String progError = strictJsonString(json, "errorVi",
                        strictJsonString(json, "error", ""));
                String progAgent = strictJsonString(json, "agentVi",
                        strictJsonString(json, "phaseVi",
                                strictJsonString(json, "agent", "")));
                String progSession = strictJsonString(json,
                        "progressSession", "");
                String progPresence = strictJsonString(json,
                        "presence", "");
                if (stepCur == null || stepTot == null
                        || completed == null || subCur == null
                        || subTot == null || timeout == null
                        || progSeq == null || progState == null
                        || progTitle == null || progDetail == null
                        || progDone == null || progNext == null
                        || progWait == null || progError == null
                        || progAgent == null || progSession == null
                        || progPresence == null) {
                    return new JSONObject().put("ok", false)
                            .put("error", "validation:bad_progress_type")
                            .put("floating", FloatingButton.statusJson());
                }
                String rejected = FloatingButton.leadProgressChecked(ctx,
                    progState, progTitle, progDetail, progDone, progNext,
                    progWait, stepCur, stepTot, completed, subCur,
                    subTot, progError, timeout, progAgent, progSession,
                    progSeq, progPresence);
                Thread.sleep(350);
                JSONObject out = new JSONObject()
                    .put("floating", FloatingButton.statusJson());
                if (rejected != null) {
                    // Bị từ chối (validator/replay/priority): ok=false
                    // rõ, pha chính/stale không bị refresh.
                    out.put("ok", false).put("error", rejected)
                            .put("progressRejected", true);
                } else out.put("ok", true);
                return out;
            }
            case "POST /local/confirm-card": {
                return ConfirmCardQueue.enqueue(ctx, json);
            }
            case "POST /local/confirm-card/choice": {
                return ConfirmCardQueue.choose(ctx,
                        json.optString("id", ""), json.optString("choice", ""));
            }
            case "POST /local/download-models": {
                return ModelDownloader.start(ctx);
            }
            case "POST /local/command": {
                return LocalModel.command(ctx, json);
            }
            case "POST /local/playbook": {
                return PlaybookEngine.handle(ctx, json);
            }
            case "POST /local/bank-mode": {
                return BankMode.handle(ctx, json);
            }
            case "POST /local/bootstrap": {
                return BootstrapManager.handle(ctx, json);
            }
            case "POST /local/privileges": {
                return PrivilegeManager.handle(ctx, json);
            }
            case "POST /local/near-root": {
                return NearRootManager.handle(ctx, json);
            }
            case "POST /local/vlm": {
                return LocalModel.vlm(ctx, json);
            }
            case "POST /local/tts": {
                return VoiceEngine.tts(ctx, json);
            }
            case "POST /local/stt-test": {
                return VoiceEngine.sttTest(ctx, json);
            }
            case "POST /local/wake-test": {
                return VoiceEngine.wakeTest(ctx, json);
            }
            case "POST /local/do": {
                return LocalAgent.doSemantic(ctx, json);
            }
            case "POST /local/watch": {
                if (!LocalAgent.enabled) {
                    return new JSONObject().put("ok", false).put("error", "local_ai_off");
                }
                String id = json.optString("id", "watch-" + System.currentTimeMillis());
                LocalAgent.armWatch(id, json.getString("text"),
                        json.optLong("timeoutMs", 30000));
                FloatingButton.event(ctx, "waiting_app", "Chờ chữ xuất hiện để chạm",
                        json.getString("text"), "Chờ app/màn hình đổi", 0, 0, 0, "",
                        json.optLong("timeoutMs", 30000) + 15000);
                AppState.audit(ctx, "LOCAL_WATCH_ARMED", id + " " + json.getString("text"));
                return new JSONObject().put("ok", true).put("id", id)
                        .put("armed", true);
            }
            case "POST /local/dismiss": {
                if (!LocalAgent.enabled) {
                    return new JSONObject().put("ok", false).put("error", "local_ai_off");
                }
                JSONArray texts = json.optJSONArray("texts");
                java.util.List<String> list = new java.util.ArrayList<>();
                if (texts != null) {
                    for (int i = 0; i < texts.length(); i++) list.add(texts.getString(i));
                }
                LocalAgent.armDismiss(list, json.optLong("durationMs", 120000));
                FloatingButton.eventIfIdle(ctx, "waiting_app", "Chờ hộp thoại quen để đóng",
                        list.size() + " chữ được phép", "Chờ app/màn hình đổi");
                AppState.audit(ctx, "LOCAL_DISMISS_ARMED", "texts=" + list.size());
                return new JSONObject().put("ok", true).put("armed", list.size());
            }
            case "POST /local/idle-auto": {
                LocalAgent.setIdleAutoWait(ctx, json.optLong("waitMs", 180000));
                return new JSONObject().put("ok", true)
                        .put("idleAutoWaitMs", LocalAgent.idleAutoWaitMs);
            }
            case "GET /log": {
                return new JSONObject().put("ok", true)
                        .put("log", AppState.readLogTail(ctx, 200));
            }
            default:
                return new JSONObject().put("ok", false).put("_httpStatus", 404)
                        .put("error", "not_found").put("path", path);
        }
    }


    private static Map<String, String> parseQuery(String q) {
        Map<String, String> m = new HashMap<>();
        if (q == null || q.isEmpty()) return m;
        for (String pair : q.split("&")) {
            int i = pair.indexOf('=');
            if (i > 0) m.put(pair.substring(0, i), pair.substring(i + 1));
        }
        return m;
    }

    private static int parseInt(String v, int def) {
        try { return v == null ? def : Integer.parseInt(v); }
        catch (NumberFormatException e) { return def; }
    }

    /**
     * Chạy chuỗi bước tuần tự ngay trên máy (một request thay nhiều request).
     * Bước lỗi thì dừng, trừ khi bước có "optional":true.
     */
    private JSONObject runBatch(ControlAccessibilityService a11y, JSONObject json) throws Exception {
        JSONArray steps = json.optJSONArray("steps");
        JSONObject out = new JSONObject();
        if (steps == null || steps.length() == 0 || steps.length() > 50) {
            return out.put("ok", false).put("error", "steps_must_be_1_to_50");
        }
        StringBuilder types = new StringBuilder();
        for (int i = 0; i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            String type = st == null ? "?" : st.optString("type",
                    st.optString("action", st.optString("op", "?")));
            if (types.length() > 0) types.append(',');
            types.append(type);
            if ("type".equals(type) && st != null) {
                types.append("(len=").append(st.optString("text").length()).append(')');
            }
        }
        AppState.audit(ctx, "BATCH", "steps=" + steps.length() + " types=" + types);

        JSONArray results = new JSONArray();
        long totalStart = System.currentTimeMillis();
        boolean allOk = true;
        int failedStep = -1;
        for (int i = 0; i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            String type = st == null ? "" : st.optString("type",
                    st.optString("action", st.optString("op", "")));
            boolean optional = st != null && st.optBoolean("optional", false);
            long stepStart = System.currentTimeMillis();
            JSONObject r;
            try {
                r = runStep(a11y, type, st == null ? new JSONObject() : st);
            } catch (Exception e) {
                r = new JSONObject().put("ok", false)
                        .put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            boolean ok = r.optBoolean("ok", false);
            JSONObject entry = new JSONObject()
                    .put("index", i).put("type", type).put("ok", ok)
                    .put("ms", System.currentTimeMillis() - stepStart)
                    .put("result", r);
            if (optional) entry.put("optional", true);
            results.put(entry);
            if (!ok && !optional) { allOk = false; failedStep = i; break; }
        }
        out.put("ok", allOk)
                .put("totalMs", System.currentTimeMillis() - totalStart)
                .put("steps", results);
        if (failedStep >= 0) out.put("failedStep", failedStep);
        return out;
    }

    private JSONObject runStep(ControlAccessibilityService a11y, String type, JSONObject st)
            throws Exception {
        switch (type) {
            case "open_app": {
                String pkg = st.getString("package");
                if ("moe.shizuku.privileged.api".equals(pkg)
                        || "com.aistra.hail".equals(pkg)) {
                    return new JSONObject().put("ok", false)
                            .put("error", "helper_removed_no_shizuku_hail")
                            .put("package", pkg);
                }
                long opToken = FloatingButton.phoneOpBegin(
                        "Đang mở ứng dụng", 60000);
                try {
                    FloatingButton.eventIfIdle(ctx, "helper_on",
                            "Đang mở ứng dụng", pkg, "");
                    Intent intent = ctx.getPackageManager()
                            .getLaunchIntentForPackage(pkg);
                    if (intent == null) {
                        return new JSONObject().put("ok", false)
                                .put("error", "package_not_found_or_no_launcher")
                                .put("package", pkg);
                    }
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(intent);
                    return new JSONObject().put("ok", true)
                            .put("package", pkg);
                } finally {
                    FloatingButton.phoneOpFinished(opToken);
                }
            }
            case "wait": {
                long ms = Math.max(0, Math.min(st.optLong("ms", 0), 30000));
                Thread.sleep(ms);
                return new JSONObject().put("ok", true).put("ms", ms);
            }
            case "idle": {
                if (st.optBoolean("on", true)) IdleOverlay.show(ctx);
                else IdleOverlay.hideCompletely(ctx);
                return new JSONObject().put("ok", true)
                        .put("idleActive", AppState.idleActive);
            }
            default:
                break;
        }
        if (a11y == null) {
            return new JSONObject().put("ok", false).put("error", "accessibility_not_connected");
        }
        switch (type) {
            case "tap_text":
                return a11y.tapTextWait(st.getString("text"), st.optLong("timeoutMs", 5000));
            case "tap_xy":
                return new JSONObject().put("ok", a11y.tap(st.getInt("x"), st.getInt("y")));
            case "swipe":
                return new JSONObject().put("ok", a11y.swipe(
                        st.getInt("x1"), st.getInt("y1"), st.getInt("x2"), st.getInt("y2"),
                        st.optLong("durationMs", 300)));
            case "type":
                return a11y.typeText(st.getString("text"));
            case "global":
                return new JSONObject().put("ok", a11y.global(st.getString("action")));
            case "screenshot":
                return a11y.screenshotJson(
                        st.optString("format", "webp"),
                        st.optInt("maxWidth", 720),
                        st.optInt("quality", 70));
            case "ui_tree":
                return a11y.uiTreeCompact().put("ok", true);
            default:
                return new JSONObject().put("ok", false).put("error", "unknown_step_type:" + type);
        }
    }

    private JSONObject needA11y() throws Exception {
        return new JSONObject().put("ok", false).put("_httpStatus", 503)
                .put("error", "accessibility_not_connected");
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        boolean any = false;
        while ((c = in.read()) != -1) {
            any = true;
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
            if (buf.size() > 16384) break;
        }
        if (!any) return null;
        return buf.toString(StandardCharsets.UTF_8.name());
    }

    private static byte[] readN(InputStream in, int n) throws IOException {
        byte[] data = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(data, off, n - off);
            if (r < 0) break;
            off += r;
        }
        if (off == n) return data;
        byte[] trimmed = new byte[off];
        System.arraycopy(data, 0, trimmed, 0, off);
        return trimmed;
    }

    private static void sendJson(OutputStream out, int code, JSONObject json) throws IOException {
        sendBytes(out, code, "application/json; charset=utf-8",
                json.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(OutputStream out, int code, String type, byte[] body)
            throws IOException {
        String reason = code == 200 ? "OK" : code == 401 ? "Unauthorized"
                : code == 403 ? "Forbidden" : code == 404 ? "Not Found" : "Error";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }
}
