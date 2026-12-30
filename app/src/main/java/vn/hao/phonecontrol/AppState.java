package vn.hao.phonecontrol;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Trạng thái dùng chung + token ghép nối + nhật ký kiểm toán. */
public final class AppState {
    public static final int PORT = 8765;
    /** 0 = không tự tắt theo thời gian rảnh (chế độ luôn sẵn sàng 24/7). */
    public static final long IDLE_TIMEOUT_MS = 0L;

    public static volatile ControlAccessibilityService accessibility;
    public static volatile boolean sessionActive = false;
    public static volatile long sessionStartedAt = 0L;
    public static volatile long lastCommandAt = 0L;
    public static volatile boolean relayConnected = false;
    public static volatile long relayLastConnectedAtMs = 0L;
    public static volatile long relayDisconnectedSinceMs = 0L;
    /** Tiến độ phát khi mất relay, chờ đồng bộ khi nối lại. */
    public static volatile int progressPendingSync = 0;
    public static void setRelayConnected(boolean connected) {
        long now = System.currentTimeMillis();
        if (connected && !relayConnected) {
            relayLastConnectedAtMs = now;
            relayDisconnectedSinceMs = 0L;
            // Nối lại: hàng đợi tiến độ coi như đồng bộ xong một
            // lượt (seq chống replay ở FloatingButton giữ nguyên).
            progressPendingSync = 0;
        } else if (!connected && relayConnected) {
            relayDisconnectedSinceMs = now;
        } else if (!connected && relayDisconnectedSinceMs == 0L
                && sessionActive) {
            relayDisconnectedSinceMs = now;
        }
        relayConnected = connected;
    }
    public static long relayStaleSec() {
        if (relayConnected) return 0L;
        long since = relayDisconnectedSinceMs > 0
                ? relayDisconnectedSinceMs : relayLastConnectedAtMs;
        return since > 0
                ? Math.max(0L, (System.currentTimeMillis() - since) / 1000)
                : 0L;
    }
    public static volatile String relayState = "chưa cấu hình";
    public static volatile RelayClient relayClient;
    /** Treo máy idle: đang bật / đang hiện trên màn hình / mốc bắt đầu. */
    public static volatile boolean idleActive = false;
    public static volatile boolean idleVisible = false;
    public static volatile long idleStartedAt = 0L;
    /** Sau lệnh điều khiển, idle hiện lại sau khoảng chờ này (ms). */
    public static volatile long idleReshowDelayMs = 20000L;
    /** Khóa cảm ứng idle: chạm túi/cấn vải bị chặn, chỉ giữ lâu có chủ đích mới thoát. */
    public static volatile boolean idleTouchLocked = false;
    public static volatile long idleBlockedTouches = 0L;
    public static volatile long idleUnlocks = 0L;
    /** Đường thoát idle gần nhất: power_button / long_press / safety_timeout / lead_command / ai_off. */
    public static volatile String idleLastExitReason = "";
    public static volatile long idlePowerUnlocks = 0L;
    /** Tự mở khóa an toàn sau tối đa 10 phút khóa cảm ứng liên tục. */
    public static final long IDLE_SAFETY_UNLOCK_MS = 600000L;
    public static volatile long idleSafetyUnlockAt = 0L;
    /** Việc gần nhất + tổng lệnh đã chạy (hiện trên màn hình idle, số thật). */
    public static volatile String lastEvent = "";
    public static volatile long commandCount = 0L;
    /** Mốc (uptime) tới khi sự kiện chạm được coi là của AI, không phải Hào. */
    public static volatile long aiActionUntil = 0L;

    private static final String KEY_MODE = "mode";

    /** Chế độ hai lớp: "normal" (Bình thường, tại máy) / "performance" (Hiệu năng, mây). */
    public static String mode(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_MODE, "normal");
    }

    public static void setMode(Context ctx, String mode) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_MODE, mode).apply();
        audit(ctx, "MODE", mode);
    }

    private static final String PREFS = "phone_control";
    private static final String KEY_TOKEN = "bearer_token";
    private static final String KEY_EMERGENCY_STOP = "emergency_stop";

    /**
     * Cờ dừng khẩn cấp: khi bật, app không tự khởi động phiên (kể cả sau
     * reboot) cho tới khi người dùng bấm Bắt đầu phiên thủ công.
     */
    public static boolean isEmergencyStop(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_EMERGENCY_STOP, false);
    }

    public static void setEmergencyStop(Context ctx, boolean stopped) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_EMERGENCY_STOP, stopped).commit();
    }

    private AppState() {}

    public static synchronized String token(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String t = p.getString(KEY_TOKEN, null);
        if (t == null || t.isEmpty()) {
            t = generateToken();
            p.edit().putString(KEY_TOKEN, t).commit();
        }
        return t;
    }

    public static synchronized String regenerateToken(Context ctx) {
        String t = generateToken();
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_TOKEN, t).commit();
        audit(ctx, "TOKEN_REGENERATED", "");
        return t;
    }

    private static String generateToken() {
        byte[] buf = new byte[24];
        new SecureRandom().nextBytes(buf);
        StringBuilder sb = new StringBuilder();
        for (byte b : buf) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    private static File logFile(Context ctx) {
        return new File(ctx.getFilesDir(), "audit.log");
    }

    /** Ghi một dòng nhật ký. Không ghi token; nội dung gõ chỉ ghi độ dài (xem HttpServer). */
    public static synchronized void audit(Context ctx, String event, String detail) {
        lastEvent = event;
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String line = f.format(new Date()) + " " + event
                + (detail == null || detail.isEmpty() ? "" : " " + detail.replace('\n', ' ')) + "\n";
        try (FileWriter w = new FileWriter(logFile(ctx), true)) {
            w.write(line);
        } catch (IOException ignored) {
            // Nhật ký là best-effort; không chặn lệnh vì lỗi ghi log.
        }
    }

    public static synchronized String readLogTail(Context ctx, int maxLines) {
        try {
            List<String> lines = Files.readAllLines(logFile(ctx).toPath(), StandardCharsets.UTF_8);
            int from = Math.max(0, lines.size() - maxLines);
            return String.join("\n", lines.subList(from, lines.size()));
        } catch (IOException e) {
            return "";
        }
    }
}
