package vn.hao.phonecontrol;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tầng 1 — AI trên máy (bản thử kiến trúc hai tầng, Hào chốt 28/12/2026).
 *
 * Một công tắc bật/tắt duy nhất:
 *  - BẬT: nghe sự kiện Trợ năng, nhận biết thay đổi cấu trúc màn hình ngay
 *    tại máy, phản xạ việc đơn giản (chờ nút/chữ xuất hiện rồi chạm, đóng
 *    hộp thoại quen khi được giao), nhận lệnh theo ý nghĩa từ Lead (tầng 2)
 *    và thực thi thích ứng theo màn hình thật, kiểm chứng sau thao tác,
 *    không chắc thì báo rõ thay vì chạm mù.
 *  - TẮT: ngủ hẳn — onAccessibilityEvent trả về ngay, không đọc cây giao
 *    diện, không phản xạ, không giữ watcher.
 *
 * Không chụp/gửi ảnh thường xuyên: cấu trúc màn hình là chính. Luồng hình
 * ảnh tại máy (MediaProjection) chưa làm trong bản thử này vì cần Hào cấp
 * quyền ghi màn hình từng phiên — xem SETUP.md.
 */
public final class LocalAgent {
    private static final String PREFS = "phone_control";
    private static final String KEY_ENABLED = "local_ai_enabled";
    private static final String KEY_IDLE_AUTO_WAIT = "idle_auto_wait_ms";
    /** Idle tự động: mặc định 3 phút Hào không chạm màn hình. */
    public static final long IDLE_AUTO_DEFAULT_MS = 180000L;
    public static volatile long idleAutoWaitMs = IDLE_AUTO_DEFAULT_MS;
    public static volatile long lastUserTouchAt = 0L; // uptimeMillis
    private static final android.os.Handler idleHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private static Runnable idleChecker;

    // ---- Trạng thái + thống kê đo thật ----
    public static volatile boolean enabled = false;
    public static volatile long enabledAt = 0L;
    public static volatile long eventsSeen = 0L;
    public static volatile long eventsProcessed = 0L;
    public static volatile long structureChanges = 0L;
    public static volatile long lastEventAt = 0L;          // SystemClock.uptimeMillis
    public static volatile long lastEventLatencyMs = -1L;  // sự kiện -> xử lý xong tại máy
    public static volatile long maxEventLatencyMs = 0L;
    private static volatile long latencySumMs = 0L;
    private static volatile long latencySamples = 0L;
    public static volatile String lastPackage = "";
    public static volatile int lastNodeCount = 0;
    private static volatile long lastSignature = 0L;
    private static volatile long lastProcessAt = 0L;

    /** Watcher phản xạ đang chờ một chữ xuất hiện để chạm ngay. */
    static final class Watch {
        String id;
        String text;
        long armedAt;       // uptimeMillis
        long deadlineAt;    // uptimeMillis
        volatile boolean fired = false;
        volatile boolean expired = false;
        volatile long reactionMs = -1L;   // từ sự kiện làm chữ xuất hiện -> chạm xong
        volatile long waitMs = -1L;       // từ lúc giao -> chạm xong
        volatile String detail = "";
    }

    private static final List<Watch> watches = new CopyOnWriteArrayList<>();
    private static final List<Watch> finishedWatches = new CopyOnWriteArrayList<>();

    /** Hộp thoại quen được phép tự đóng khi Lead giao (rỗng = không tự đóng gì). */
    private static volatile List<String> dismissTexts = new ArrayList<>();
    private static volatile long dismissUntilAt = 0L;
    public static volatile long dismissCount = 0L;
    public static volatile String lastDismiss = "";

    private LocalAgent() {}

    // ---------- Công tắc duy nhất ----------

    public static void init(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        enabled = p.getBoolean(KEY_ENABLED, false);
        idleAutoWaitMs = p.getLong(KEY_IDLE_AUTO_WAIT, IDLE_AUTO_DEFAULT_MS);
        if (lastUserTouchAt == 0L) lastUserTouchAt = SystemClock.uptimeMillis();
        if (enabled) {
            // Tiến trình mới mà AI đang bật: ghi verdict chưa kiểm chứng
            // lần chạy trước + heartbeat tiếp, không tự kết luận sạch.
            ShutdownReceipt.onEnabledProcessStart(ctx);
            BootstrapManager.reconcileOnProcessStart(ctx);
            enabledAt = SystemClock.uptimeMillis();
            try { startIdleChecker(ctx); } catch (Throwable e4) { AppState.audit(ctx,"START_STEP_FAIL","0:"+e4.getClass().getSimpleName()); }
            try { if (!BankMode.isActive(ctx)) FloatingButton.start(ctx); } catch (Throwable e8) { AppState.audit(ctx,"START_STEP_FAIL","4:"+e8.getClass().getSimpleName()); }
            try { ScreenWake.acquire(ctx); } catch (Throwable e5) { AppState.audit(ctx,"START_STEP_FAIL","1:"+e5.getClass().getSimpleName()); }
            try { LocalModel.warmupAsync(ctx); } catch (Throwable e6) { AppState.audit(ctx,"START_STEP_FAIL","2:"+e6.getClass().getSimpleName()); }
        } else if (CleanOffState.isDirty(ctx)) {
            // Đối soát tắt=sạch: mở app/boot/cài đè mà AI đang tắt nhưng
            // còn dev/ADB/Trợ năng/helper bẩn thì tự dọn, không chờ bật/tắt.
            CleanOffState.enforce(ctx, "init_ai_off_reconcile");
        }
    }

    /** Chỉnh khoảng chờ idle tự động (30 giây – 60 phút), lưu bền. */
    public static void setIdleAutoWait(Context ctx, long waitMs) {
        idleAutoWaitMs = Math.max(30000, Math.min(waitMs, 3600000));
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putLong(KEY_IDLE_AUTO_WAIT, idleAutoWaitMs).apply();
        AppState.audit(ctx, "IDLE_AUTO_WAIT", idleAutoWaitMs + "ms");
    }

    /**
     * Idle tự động (Hào chốt): không nút riêng. AI bật + Hào không chạm màn
     * hình đủ khoảng chờ -> idle tự bật. Thao tác của AI không reset bộ đếm
     * (chỉ chạm thật của Hào mới cập nhật lastUserTouchAt).
     */
    private static void startIdleChecker(Context ctx) {
        stopIdleChecker();
        Context app = ctx.getApplicationContext();
        idleChecker = new Runnable() {
            @Override public void run() {
                if (!enabled) return;
                if (BankMode.isActive(app)) { idleHandler.postDelayed(this, 5000); return; }
                long inactive = SystemClock.uptimeMillis() - lastUserTouchAt;
                if (!AppState.idleActive && inactive >= idleAutoWaitMs) {
                    IdleOverlay.show(app);
                    AppState.audit(app, "IDLE_AUTO_ON", "inactiveMs=" + inactive);
                }
                idleHandler.postDelayed(this, 5000);
            }
        };
        idleHandler.postDelayed(idleChecker, 5000);
    }

    private static void stopIdleChecker() {
        if (idleChecker != null) idleHandler.removeCallbacks(idleChecker);
        idleChecker = null;
    }

    public static void setEnabled(Context ctx, boolean on) {
        boolean enforceAfter;
        synchronized (LocalAgent.class) {
            enforceAfter = setEnabledLocked(ctx, on);
        }
        // Enforce NGOÀI khóa LocalAgent: enforce mark Bootstrap,
        // Bootstrap.start giữ Bootstrap -> setEnabled; giữ
        // LocalAgent trong lúc mark là đảo khóa deadlock.
        if (enforceAfter) { try { CleanOffState.enforce(ctx, "local_ai_off"); } catch (Throwable e) { AppState.audit(ctx,"STOP_STEP_FAIL","cleanOff:"+e.getClass().getSimpleName()); } }
    }
    private static synchronized boolean setEnabledLocked(Context ctx, boolean on) {
        boolean wasEnabled = enabled;
        // Bật lại từ tắt: đối chiếu biên nhận trước khi bật lõi/heartbeat
        // ghi đè biên nhận tắt. Tắt từ bật: chụp before trước mọi hành
        // động tắt (mọi đường tắt đều qua đây hoặc Bootstrap.stop).
        if (on && !wasEnabled) {
            // Đường bật trực tiếp (không qua Bootstrap.start) cũng hủy
            // heavy clean-off cũ trước khi bật lõi.
            CleanOffState.cancelHeavyOnStart();
            ShutdownReceipt.verifyPrevious(ctx, "local_ai_on");
        }
        if (!on && wasEnabled) ShutdownReceipt.beginShutdown(ctx, "local_ai_off");
        enabled = on;
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putBoolean(KEY_ENABLED, on).apply();
        if (on) {
            enabledAt = SystemClock.uptimeMillis();
            lastUserTouchAt = SystemClock.uptimeMillis(); // đếm idle từ lúc bật
            startIdleChecker(ctx);
            ScreenWake.acquire(ctx);
            LocalModel.warmupAsync(ctx);
            try { VoiceEngine.start(ctx); } catch (Throwable e7) { AppState.audit(ctx,"START_STEP_FAIL","3:"+e7.getClass().getSimpleName()); }
            if (!BankMode.isActive(ctx)) FloatingButton.start(ctx);
            try { ShutdownReceipt.startHeartbeat(ctx); } catch (Throwable e9) { AppState.audit(ctx,"START_STEP_FAIL","5:"+e9.getClass().getSimpleName()); }
        } else {
            // Ngủ hẳn: bỏ mọi watcher/phản xạ đang chờ, tắt idle tự động.
            watches.clear();
            dismissTexts = new ArrayList<>();
            dismissUntilAt = 0L;
            stopIdleChecker();
            try { VoiceEngine.stop(ctx); } catch (Throwable e1) { AppState.audit(ctx,"STOP_STEP_FAIL","voice:"+e1.getClass().getSimpleName()); }
            try { FloatingButton.stop(ctx); } catch (Throwable e2) { AppState.audit(ctx,"STOP_STEP_FAIL","floating:"+e2.getClass().getSimpleName()); }
            try { LocalModel.stopServer(ctx); } catch (Throwable e3) { AppState.audit(ctx,"STOP_STEP_FAIL","llm:"+e3.getClass().getSimpleName()); }
            try { ScreenWake.release(); } catch (Throwable ignored) {}
            try { if (AppState.idleActive) IdleOverlay.hideCompletely(ctx); } catch (Throwable ignored) {}
            // Tắt = máy sạch như chưa bật: dev/ADB/ADB Wi-Fi=0, gỡ Trợ năng
            // của mình, kết thúc helper, đóng băng helper, VPN Aegis bật
            // thì ngắt, khôi phục khóa xoay. Mọi đường tắt đều qua đây.
            // enforce chạy sau khi thả khóa (xem setEnabled).
        }
        AppState.audit(ctx, on ? "LOCAL_AI_ON" : "LOCAL_AI_OFF", "");
        return !on;
    }

    // ---------- Nhận biết thay đổi màn hình trực tiếp ----------

    /**
     * Gọi từ ControlAccessibilityService.onAccessibilityEvent.
     * Tắt -> trả về ngay, không đọc gì. Bật -> đo độ trễ sự kiện, so sánh
     * dấu vân cấu trúc (hash chữ/mô tả + số node), kích hoạt watcher/phản xạ.
     * Debounce 25ms cho việc đọc cây để không đốt pin khi sự kiện dồn dập;
     * watcher vẫn được kiểm tra ở lần xử lý kế tiếp (tối đa ~25ms sau).
     */
    public static void onEvent(Context ctx, AccessibilityEvent event) {
        if (!enabled) return;
        long now = SystemClock.uptimeMillis();
        eventsSeen++;
        lastEventAt = now;
        // Chạm thật của Hào: tắt idle + đếm lại từ đầu. Thao tác AI không tính
        // (sự kiện trong cửa sổ aiActionUntil bị bỏ qua cho bộ đếm idle).
        int type = event.getEventType();
        boolean userTouch = type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START
                || type == AccessibilityEvent.TYPE_VIEW_CLICKED
                || type == AccessibilityEvent.TYPE_VIEW_SCROLLED;
        if (userTouch && now > AppState.aiActionUntil) {
            // Khi idle đang khóa cảm ứng, chạm thường không thoát idle và
            // không reset bộ đếm; chỉ thao tác mở khóa có chủ đích trên
            // lớp phủ (giữ lâu) mới tắt idle (xem IdleOverlay).
            if (!AppState.idleActive) {
                lastUserTouchAt = now;
            }
            return;
        }
        CharSequence pkg = event.getPackageName();
        if (pkg != null) lastPackage = pkg.toString();

        long eventTime = event.getEventTime(); // uptimeMillis lúc sự kiện xảy ra
        if (now - lastProcessAt < 25 && event.getEventType()
                == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return; // gộp sự kiện nội dung dồn dập
        }
        lastProcessAt = now;
        ControlAccessibilityService a11y = AppState.accessibility;
        if (a11y == null) return;
        AccessibilityNodeInfo root = a11y.getRootInActiveWindow();
        if (root == null) return;

        long sig = signature(root);
        boolean changed = sig != lastSignature;
        if (changed) {
            structureChanges++;
            lastSignature = sig;
        }
        eventsProcessed++;
        long latency = Math.max(0, SystemClock.uptimeMillis() - eventTime);
        lastEventLatencyMs = latency;
        if (latency > maxEventLatencyMs) maxEventLatencyMs = latency;
        latencySumMs += latency;
        latencySamples++;

        if (!changed && watches.isEmpty() && dismissTexts.isEmpty()) return;
        checkWatches(ctx, a11y, root, eventTime);
        checkDismiss(ctx, a11y, root);
    }

    /** Dấu vân cấu trúc: hash chữ/mô tả/id của node tương tác được + số node. */
    private static long signature(AccessibilityNodeInfo root) {
        long h = 1125899906842597L;
        int count = 0;
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty() && count < 800) {
            AccessibilityNodeInfo n = stack.pop();
            count++;
            CharSequence t = n.getText();
            CharSequence d = n.getContentDescription();
            if (t != null && t.length() > 0) h = h * 31 + t.toString().hashCode();
            if (d != null && d.length() > 0) h = h * 31 + d.toString().hashCode();
            if (n.isClickable()) h = h * 31 + 7;
            if (n.isEditable()) h = h * 31 + 13;
            for (int i = n.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) stack.push(c);
            }
        }
        lastNodeCount = count;
        return h * 31 + count;
    }

    // ---------- Phản xạ: chờ chữ xuất hiện rồi chạm ngay ----------

    public static Watch armWatch(String id, String text, long timeoutMs) {
        Watch w = new Watch();
        w.id = id;
        w.text = text;
        w.armedAt = SystemClock.uptimeMillis();
        w.deadlineAt = w.armedAt + Math.max(1000, Math.min(timeoutMs, 120000));
        watches.add(w);
        return w;
    }

    private static void checkWatches(Context ctx, ControlAccessibilityService a11y,
                                     AccessibilityNodeInfo root, long eventTime) {
        if (watches.isEmpty()) return;
        long now = SystemClock.uptimeMillis();
        for (Watch w : watches) {
            if (now > w.deadlineAt) {
                w.expired = true;
                w.detail = "timeout_waiting_text";
                FloatingButton.event(ctx, "stuck", "Chờ chữ quá lâu", w.text,
                        "", 0, 0, 0, "timeout_waiting_text", 0);
                watches.remove(w);
                finishedWatches.add(w);
                continue;
            }
            if (a11y.findNodeByText(root, w.text.toLowerCase()) != null) {
                FloatingButton.event(ctx, "executing", "Đang chạm chữ vừa xuất hiện",
                        w.text, "Aegis", 0, 0, 0, "", 0);
                try {
                    JSONObject r = a11y.tapText(w.text);
                    w.fired = r.optBoolean("ok");
                    w.detail = r.optString("method", r.optString("error", ""));
                } catch (Exception e) {
                    w.detail = "tap_failed:" + e.getClass().getSimpleName();
                }
                long doneAt = SystemClock.uptimeMillis();
                FloatingButton.event(ctx, w.fired ? "done" : "stuck",
                        w.fired ? "Đã chạm chữ vừa xuất hiện" : "Không chạm được chữ vừa xuất hiện",
                        w.text, "", 0, 0, 0, w.fired ? "" : w.detail, 0);
                w.reactionMs = Math.max(0, doneAt - eventTime);
                w.waitMs = doneAt - w.armedAt;
                watches.remove(w);
                finishedWatches.add(w);
                AppState.audit(ctx, "LOCAL_REFLEX_TAP",
                        w.text + " reactionMs=" + w.reactionMs + " ok=" + w.fired);
            }
        }
        while (finishedWatches.size() > 20) finishedWatches.remove(0);
    }

    /** Giao quyền tự đóng hộp thoại quen (chỉ các chữ Lead liệt kê, có hạn). */
    public static void armDismiss(List<String> texts, long durationMs) {
        dismissTexts = new ArrayList<>(texts);
        dismissUntilAt = SystemClock.uptimeMillis()
                + Math.max(1000, Math.min(durationMs, 600000));
    }

    private static void checkDismiss(Context ctx, ControlAccessibilityService a11y,
                                     AccessibilityNodeInfo root) {
        if (dismissTexts.isEmpty()) return;
        if (SystemClock.uptimeMillis() > dismissUntilAt) {
            dismissTexts = new ArrayList<>();
            return;
        }
        for (String text : dismissTexts) {
            if (a11y.findNodeByText(root, text.toLowerCase()) != null) {
                FloatingButton.event(ctx, "executing", "Đang đóng hộp thoại quen",
                        text, "Aegis", 0, 0, 0, "", 0);
                try {
                    JSONObject r = a11y.tapText(text);
                    if (r.optBoolean("ok")) {
                        dismissCount++;
                        lastDismiss = text;
                        AppState.audit(ctx, "LOCAL_DISMISS_DIALOG", text);
                    }
                } catch (Exception ignored) {}
                return; // một lần một hộp thoại
            }
        }
    }

    // ---------- Lệnh theo ý nghĩa từ Lead (tầng 2) ----------

    /**
     * Thực thi một việc theo ý nghĩa, thích ứng theo màn hình thật:
     *  {action:"open_app", package, waitText?, timeoutMs?}
     *  {action:"tap_text", text, timeoutMs?, verifyText?, verifyGone?}
     *  {action:"wait_text", text, timeoutMs?}
     *  {action:"assert_text", text} / {action:"assert_absent", text}
     * Chờ bằng sự kiện Trợ năng (kiểm tra lại mỗi khi cấu trúc đổi),
     * dự phòng quét 200ms. Thất bại -> báo rõ + mẫu chữ đang thấy, không chạm mù.
     */
    public static JSONObject doSemantic(Context ctx, JSONObject req) throws Exception {
        JSONObject out = new JSONObject();
        if (!enabled) {
            return out.put("ok", false).put("error", "local_ai_off")
                    .put("hint", "Bật công tắc AI trên máy trước (POST /local/enable {on:true})");
        }
        ControlAccessibilityService a11y = AppState.accessibility;
        if (a11y == null) return out.put("ok", false).put("error", "accessibility_not_connected");
        String action = req.optString("action", "");
        long timeoutMs = Math.max(0, Math.min(req.optLong("timeoutMs", 8000), 60000));
        long start = SystemClock.uptimeMillis();
        AppState.audit(ctx, "LOCAL_DO", action);

        if ("plan".equals(action) || "batch".equals(action)) return PlanExecutor.run(ctx, req);
        switch (action) {
            case "open_app": {
                String pkg = req.getString("package");
                if ("moe.shizuku.privileged.api".equals(pkg)
                        || "com.aistra.hail".equals(pkg)) {
                    FloatingButton.event(ctx, "stuck", "Đã chặn mở helper đã bỏ",
                            pkg, "Aegis", 0, 0, 0,
                            "helper_removed_no_shizuku_hail", 0);
                    return out.put("ok", false)
                            .put("error", "helper_removed_no_shizuku_hail")
                            .put("package", pkg);
                }
                FloatingButton.eventPreserveStep(ctx, "waiting_app", "Đang mở app", pkg,
                        "Chờ app/màn hình đổi", "", timeoutMs + 15000);
                Intent intent = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (intent == null) {
                    return out.put("ok", false).put("error", "package_not_found_or_no_launcher")
                            .put("package", pkg);
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                out.put("ok", true).put("package", pkg);
                String verifyPackage = req.optString("verifyPackage", "");
                if (!verifyPackage.isEmpty()) {
                    FloatingButton.eventPreserveStep(ctx, "verifying", "Kiểm chứng app đã mở",
                            verifyPackage, "Chờ kiểm chứng kết quả", "", timeoutMs + 15000);
                    long deadline = SystemClock.uptimeMillis() + timeoutMs;
                    boolean seen = false;
                    while (SystemClock.uptimeMillis() < deadline) {
                        AccessibilityNodeInfo root = a11y.getRootInActiveWindow();
                        if (root != null && verifyPackage.equals(
                                String.valueOf(root.getPackageName()))) { seen = true; break; }
                        try { Thread.sleep(100); } catch (InterruptedException e) {
                            Thread.currentThread().interrupt(); break;
                        }
                    }
                    out.put("verifyPackage", verifyPackage).put("verified", seen)
                       .put("ok", seen);
                    if (!seen) out.put("error", "verify_package_not_seen")
                        .put("observed", observedTexts(a11y));
                }
                String waitText = req.optString("waitText", "");
                if (!waitText.isEmpty()) {
                    FloatingButton.eventPreserveStep(ctx, "waiting_app", "Chờ chữ trong app",
                            waitText, "Chờ app/màn hình đổi", "", timeoutMs + 15000);
                    long appeared = waitForText(a11y, waitText, timeoutMs);
                    out.put("waitText", waitText)
                            .put("waitedMs", appeared >= 0 ? appeared - start : -1)
                            .put("ok", appeared >= 0);
                    if (appeared < 0) out.put("error", "wait_text_timeout")
                            .put("observed", observedTexts(a11y));
                }
                break;
            }
            case "wait_text": {
                String text = req.getString("text");
                FloatingButton.eventPreserveStep(ctx, "waiting_app", "Chờ chữ xuất hiện",
                        text, "Chờ app/màn hình đổi", "", timeoutMs + 15000);
                long appeared = waitForText(a11y, text, timeoutMs);
                out.put("ok", appeared >= 0).put("text", text)
                        .put("waitedMs", appeared >= 0 ? appeared - start : -1);
                if (appeared < 0) out.put("error", "wait_text_timeout")
                        .put("observed", observedTexts(a11y));
                break;
            }
            case "tap_text": {
                String text = req.getString("text");
                FloatingButton.eventPreserveStep(ctx, "waiting_app", "Chờ nút/chữ để chạm",
                        text, "Chờ app/màn hình đổi", "", timeoutMs + 15000);
                long appeared = waitForText(a11y, text, timeoutMs);
                if (appeared < 0) {
                    return out.put("ok", false).put("error", "text_not_found_no_blind_tap")
                            .put("text", text).put("observed", observedTexts(a11y));
                }
                FloatingButton.eventPreserveStep(ctx, "executing", "Đang chạm", text, "", "", 0);
                long tapStart = SystemClock.uptimeMillis();
                JSONObject r = a11y.tapText(text);
                out.put("ok", r.optBoolean("ok")).put("text", text)
                        .put("method", r.optString("method", ""))
                        .put("waitedMs", appeared - start)
                        .put("tapMs", SystemClock.uptimeMillis() - tapStart);
                if (!r.optBoolean("ok")) out.put("error", r.optString("error", "tap_failed"));
                // Kiểm chứng sau thao tác nếu Lead yêu cầu.
                String verifyText = req.optString("verifyText", "");
                String verifyGone = req.optString("verifyGone", "");
                if (r.optBoolean("ok") && !verifyText.isEmpty()) {
                    FloatingButton.eventPreserveStep(ctx, "verifying", "Kiểm chứng sau chạm",
                            verifyText, "Chờ kiểm chứng kết quả", "", timeoutMs + 15000);
                    long v = waitForText(a11y, verifyText, timeoutMs);
                    out.put("verifyText", verifyText).put("verified", v >= 0);
                    if (v < 0) out.put("ok", false).put("error", "verify_text_not_seen")
                            .put("observed", observedTexts(a11y));
                }
                if (r.optBoolean("ok") && !verifyGone.isEmpty()) {
                    FloatingButton.eventPreserveStep(ctx, "verifying", "Kiểm chứng chữ đã biến mất",
                            verifyGone, "Chờ kiểm chứng kết quả", "", timeoutMs + 15000);
                    long v = waitForAbsent(a11y, verifyGone, timeoutMs);
                    out.put("verifyGone", verifyGone).put("verified", v >= 0);
                    if (v < 0) out.put("ok", false).put("error", "verify_gone_still_present");
                }
                break;
            }
            case "assert_text": {
                String text = req.getString("text");
                FloatingButton.eventPreserveStep(ctx, "verifying", "Kiểm chứng chữ có mặt",
                        text, "Chờ kiểm chứng kết quả", "", 0);
                AccessibilityNodeInfo root = a11y.getRootInActiveWindow();
                boolean found = root != null
                        && a11y.findNodeByText(root, text.toLowerCase()) != null;
                out.put("ok", found).put("text", text);
                if (!found) out.put("error", "assert_text_failed")
                        .put("observed", observedTexts(a11y));
                break;
            }
            case "assert_absent": {
                String text = req.getString("text");
                FloatingButton.eventPreserveStep(ctx, "verifying", "Kiểm chứng chữ đã biến mất",
                        text, "Chờ kiểm chứng kết quả", "", 0);
                AccessibilityNodeInfo root = a11y.getRootInActiveWindow();
                boolean found = root != null
                        && a11y.findNodeByText(root, text.toLowerCase()) != null;
                out.put("ok", !found).put("text", text);
                if (found) out.put("error", "assert_absent_failed");
                break;
            }
            default:
                return out.put("ok", false).put("error", "unknown_action:" + action);
        }
        out.put("totalMs", SystemClock.uptimeMillis() - start);
        out.put("package", lastPackage);
        return out;
    }

    /**
     * Chờ chữ xuất hiện: kiểm tra ngay, rồi mỗi khi có sự kiện màn hình mới
     * (lastEventAt đổi) kiểm tra lại; dự phòng quét mỗi 200ms.
     * Trả uptimeMillis lúc thấy, -1 nếu hết hạn.
     */
    private static long waitForText(ControlAccessibilityService a11y, String text,
                                    long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        long seenEventAt = -1;
        while (true) {
            AccessibilityNodeInfo root = a11y.getRootInActiveWindow();
            if (root != null && a11y.findNodeByText(root, text.toLowerCase()) != null) {
                return SystemClock.uptimeMillis();
            }
            long now = SystemClock.uptimeMillis();
            if (now >= deadline) return -1;
            // Ngủ ngắn, thức sớm khi có sự kiện mới.
            long sleepUntil = Math.min(deadline, now + 200);
            while (SystemClock.uptimeMillis() < sleepUntil) {
                if (lastEventAt != seenEventAt) {
                    seenEventAt = lastEventAt;
                    break;
                }
                try { Thread.sleep(10); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return -1;
                }
            }
        }
    }

    private static long waitForAbsent(ControlAccessibilityService a11y, String text,
                                      long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (true) {
            AccessibilityNodeInfo root = a11y.getRootInActiveWindow();
            if (root == null || a11y.findNodeByText(root, text.toLowerCase()) == null) {
                return SystemClock.uptimeMillis();
            }
            if (SystemClock.uptimeMillis() >= deadline) return -1;
            try { Thread.sleep(50); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return -1;
            }
        }
    }

    /** Mẫu chữ đang thấy trên màn hình (tối đa 25) để Lead quyết định khi kẹt. */
    private static JSONArray observedTexts(ControlAccessibilityService a11y) {
        JSONArray arr = new JSONArray();
        AccessibilityNodeInfo root = a11y.getRootInActiveWindow();
        if (root == null) return arr;
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty() && arr.length() < 25) {
            AccessibilityNodeInfo n = stack.pop();
            CharSequence t = n.getText();
            if (t != null && t.length() > 0 && t.length() < 80) arr.put(t.toString());
            for (int i = n.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) stack.push(c);
            }
        }
        return arr;
    }

    // ---------- Trạng thái + pin/nhiệt độ thật ----------

    public static JSONObject status(Context ctx) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("localAiEnabled", enabled);
        o.put("enabledForMs", enabled ? SystemClock.uptimeMillis() - enabledAt : 0);
        o.put("eventsSeen", eventsSeen);
        o.put("eventsProcessed", eventsProcessed);
        o.put("structureChanges", structureChanges);
        o.put("lastEventLatencyMs", lastEventLatencyMs);
        o.put("avgEventLatencyMs", latencySamples > 0 ? latencySumMs / latencySamples : -1);
        o.put("maxEventLatencyMs", maxEventLatencyMs);
        o.put("lastPackage", lastPackage);
        o.put("lastNodeCount", lastNodeCount);
        o.put("activeWatches", watches.size());
        o.put("idleAutoWaitMs", idleAutoWaitMs);
        o.put("userInactiveMs", SystemClock.uptimeMillis() - lastUserTouchAt);
        o.put("idleActive", AppState.idleActive);
        o.put("idleVisible", AppState.idleVisible);
        o.put("idleTouchLocked", AppState.idleTouchLocked);
        o.put("idleBlockedTouches", AppState.idleBlockedTouches);
        o.put("idleUnlocks", AppState.idleUnlocks)
                        .put("idleLastExitReason", AppState.idleLastExitReason)
                        .put("idlePowerUnlocks", AppState.idlePowerUnlocks)
                        .put("idleSafetyUnlockAt", AppState.idleSafetyUnlockAt);
        o.put("dismissArmed", !dismissTexts.isEmpty()
                && SystemClock.uptimeMillis() < dismissUntilAt);
        o.put("dismissCount", dismissCount);
        o.put("lastDismiss", lastDismiss);
        JSONArray fw = new JSONArray();
        for (Watch w : finishedWatches) {
            fw.put(new JSONObject().put("id", w.id).put("text", w.text)
                    .put("fired", w.fired).put("expired", w.expired)
                    .put("reactionMs", w.reactionMs).put("waitMs", w.waitMs)
                    .put("detail", w.detail));
        }
        o.put("finishedWatches", fw);
        // Pin/nhiệt độ đọc thật từ hệ thống; không suy ra mAh khi chưa đo đủ lâu.
        Intent batt = ctx.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (batt != null) {
            int level = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int temp = batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            int status = batt.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            o.put("batteryPercent", scale > 0 ? level * 100 / scale : -1);
            o.put("batteryTempC", temp >= 0 ? temp / 10.0 : -1);
            o.put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL);
        }
        return o;
    }
}
