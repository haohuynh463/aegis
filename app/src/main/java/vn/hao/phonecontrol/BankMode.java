package vn.hao.phonecontrol;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Chế độ ngân hàng tự động (Hào chốt 29/12/2026, khỏi nút bấm).
 *
 * VCB Digibank (com.VCB) và BIDV SmartBanking (com.vnpay.bidv) chặn khi
 * thấy Trợ năng đang bật và/hoặc chế độ nhà phát triển/Gỡ lỗi đang bật.
 * Khi một trong hai app lên tiền cảnh, Aegis tự:
 *  - lưu trạng thái hiện tại (development/adb/adb_wifi),
 *  - tắt development_settings_enabled, adb_enabled, adb_wifi_enabled,
 *  - ẩn nút tròn nổi + idle,
 *  - gỡ chính AccessibilityService của mình khỏi danh sách đã bật
 *    (thật sự tắt, không che giấu).
 * Thoát app ngân hàng (phát hiện bằng UsageStats vì Trợ năng đã tắt)
 * thì khôi phục đúng trạng thái trước.
 *
 * Điều kiện tự động hoàn toàn, cấp một lần qua ADB khi Wi-Fi ổn định:
 *  adb shell pm grant vn.hao.phonecontrol android.permission.WRITE_SECURE_SETTINGS
 *  adb shell appops set vn.hao.phonecontrol GET_USAGE_STATS allow
 * Thiếu WRITE_SECURE_SETTINGS: vẫn disableSelf() được Trợ năng nhưng
 * không tự bật lại được và không ghi được settings nhà phát triển.
 * Thiếu Usage Access: không biết lúc nào thoát ngân hàng nên không tự
 * khôi phục được; trạng thái restorePending để Lead xử lý.
 */
public final class BankMode {
    private static final String PREFS = "phone_control";
    private static final Set<String> BANK_PACKAGES = new HashSet<>(Arrays.asList(
            "com.VCB", "com.vnpay.bidv"));
    /** Gói trung gian không tính là đã thoát ngân hàng. */
    private static final Set<String> IGNORED_PACKAGES = new HashSet<>(Arrays.asList(
            "vn.hao.phonecontrol", "com.android.systemui",
            "com.google.android.inputmethod.latin",
            "com.miui.securitycenter",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller"));
    private static final String KEY_ACTIVE = "bank_mode_active";
    private static final String KEY_PKG = "bank_mode_package";
    private static final String KEY_SINCE = "bank_mode_since";
    private static final String KEY_PREV_DEV = "bank_prev_dev";
    private static final String KEY_PREV_ADB = "bank_prev_adb";
    private static final String KEY_PREV_ADB_WIFI = "bank_prev_adb_wifi";
    private static final String KEY_RESTORE_PENDING = "bank_restore_pending";
    private static final String KEY_LAST_ERROR = "bank_last_error";
    private static final String KEY_LAST_FOREGROUND = "bank_last_foreground";

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean monitorRunning = false;
    private static volatile int nonBankPolls = 0;
    private static Context appCtx;

    /** Khóa chung chống TOCTOU bank: enter/exit/restore giữ GATE
     *  khi đổi cờ active; openApp/restore dev của PrivilegeManager
     *  giữ GATE khi check isActive + hành động, nên bank không
     *  chen được giữa check và openApp/restore. Thứ tự khóa duy
     *  nhất GATE -> BankMode.class, không đường ngược. */
    public static final Object GATE = new Object();

    private BankMode() {}

    public static String lastForeground(Context ctx) {
        return prefs(ctx).getString(KEY_LAST_FOREGROUND, "");
    }

    public static boolean isBankPackage(String pkg) {
        return pkg != null && BANK_PACKAGES.contains(pkg);
    }

    public static boolean isActive(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ACTIVE, false);
    }

    public static boolean hasWriteSecureSettings(Context ctx) {
        return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasUsageAccess(Context ctx) {
        try {
            AppOpsManager ops = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), ctx.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    /** Gọi từ AccessibilityService: ngân hàng lên tiền cảnh là vào chế độ ngay. */
    public static void onAccessibilityEvent(Context ctx, AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();
        if (isBankPackage(pkg)) {
            enter(ctx, pkg, "accessibility_event");
        }
    }

    /** Poll UsageStats: đường duy nhất biết đã thoát ngân hàng khi Trợ năng đã tắt. */
    public static synchronized void startMonitor(Context ctx) {
        appCtx = ctx.getApplicationContext();
        if (monitorRunning) return;
        monitorRunning = true;
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (!monitorRunning) return;
                try { pollOnce(appCtx); } catch (Exception ignored) {}
                // Poll 1 giây khi đang ở ngân hàng, 3 giây khi thường.
                main.postDelayed(this, isActive(appCtx) ? 500 : 3000);
            }
        }, 1000);
    }

    private static void pollOnce(Context ctx) {
        // Sau khi Lead cấp WRITE_SECURE_SETTINGS, tự thử khôi phục trạng thái
        // còn treo mà không cần Hào vào Cài đặt thêm lần nữa.
        if (!isActive(ctx) && prefs(ctx).getBoolean(KEY_RESTORE_PENDING, false)
                && hasWriteSecureSettings(ctx)) {
            restorePending(ctx, "monitor_retry_after_grant");
        }
        if (!isActive(ctx) && LocalAgent.enabled && !AppState.idleActive) {
            FloatingButton.ensureVisible(ctx);
        }
        if (!hasUsageAccess(ctx)) return;
        String fg = foregroundPackage(ctx);
        if (fg == null || fg.isEmpty()) return;
        prefs(ctx).edit().putString(KEY_LAST_FOREGROUND, fg).apply();
        if (isBankPackage(fg)) {
            nonBankPolls = 0;
            if (!isActive(ctx)) enter(ctx, fg, "usage_stats");
            return;
        }
        if (!isActive(ctx)) return;
        if (IGNORED_PACKAGES.contains(fg)) return; // bàn phím/systemui không tính thoát
        // Màn hình chính/launcher là thoát ngân hàng thật. Bản cũ đưa
        // com.miui.home vào IGNORED nên nút nổi chỉ khôi phục khi vào app
        // khác (vd Muse), không hiện ở màn hình chính. Home thoát ngay;
        // app thường chờ 2 poll để tránh hộp thoại chuyển tiếp.
        boolean launcher = fg.endsWith(".home") || fg.contains("launcher");
        nonBankPolls++;
        if (launcher || nonBankPolls >= 2) {
            nonBankPolls = 0;
            exit(ctx, "usage_stats_foreground_" + fg);
        }
    }

    /** App tiền cảnh gần nhất theo UsageEvents ACTIVITY_RESUMED. */
    public static String foregroundPackage(Context ctx) {
        try {
            UsageStatsManager usm = (UsageStatsManager)
                    ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            long end = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(end - 120000, end);
            UsageEvents.Event e = new UsageEvents.Event();
            String last = null;
            long lastTime = 0;
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED
                        && e.getTimeStamp() >= lastTime) {
                    lastTime = e.getTimeStamp();
                    last = e.getPackageName();
                }
            }
            return last;
        } catch (Exception ex) {
            return null;
        }
    }

    public static JSONObject enter(Context ctx, String pkg, String source) {
        synchronized (GATE) { return enterInternal(ctx, pkg, source); }
    }
    private static synchronized JSONObject enterInternal(Context ctx, String pkg, String source) {
        JSONObject out = new JSONObject();
        try {
            if (isActive(ctx)) {
                return out.put("ok", true).put("alreadyActive", true)
                        .put("package", prefs(ctx).getString(KEY_PKG, pkg));
            }
            boolean writeSecure = hasWriteSecureSettings(ctx);
            if (!writeSecure || !hasUsageAccess(ctx)) {
                // Guard chống mất nút nổi: thiếu quyền ghi settings thì không
                // tắt được Developer/ADB và cũng không tự bật lại Trợ năng.
                // Tuyệt đối không disableSelf() trong trạng thái này; ngân
                // hàng vẫn chặn nhưng Aegis còn nguyên để Lead cấp quyền.
                String err = (!writeSecure ? "no_write_secure_settings_enter_blocked;" : "")
                        + (!hasUsageAccess(ctx) ? "no_usage_access_enter_blocked;" : "");
                prefs(ctx).edit().putString(KEY_LAST_ERROR, err).apply();
                AppState.audit(ctx, "BANK_MODE_ENTER_BLOCKED_NO_PERMISSION",
                        pkg + " source=" + source + " err=" + err);
                return out.put("ok", false).put("active", false).put("package", pkg)
                        .put("writeSecureSettings", writeSecure)
                        .put("usageAccess", hasUsageAccess(ctx))
                        .put("error", err);
            }
            // Dừng async đang chạy (helper-tap chạm nút) trước khi
            // tắt Trợ năng: không chạm tiếp trong ngân hàng.
            PrivilegeManager.cancelHelperTaps();
            int prevDev = getGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
            int prevAdb = getGlobal(ctx, Settings.Global.ADB_ENABLED);
            int prevAdbWifi = getGlobal(ctx, "adb_wifi_enabled");
            prefs(ctx).edit()
                    .putBoolean(KEY_ACTIVE, true)
                    .putString(KEY_PKG, pkg)
                    .putLong(KEY_SINCE, System.currentTimeMillis())
                    .putInt(KEY_PREV_DEV, Math.max(0, prevDev))
                    .putInt(KEY_PREV_ADB, Math.max(0, prevAdb))
                    .putInt(KEY_PREV_ADB_WIFI, Math.max(0, prevAdbWifi))
                    .putBoolean(KEY_RESTORE_PENDING, false)
                    .apply();
            StringBuilder err = new StringBuilder();
            // Ngắt tường minh phiên ADB nhúng/shell TRƯỚC khi tắt
            // settings dev/ADB: không để shell UID 2000 còn sống
            // ngầm trong ngân hàng. Fail-safe: disconnect/unbind
            // lỗi chỉ ghi err, không phá enter (settings + Trợ năng
            // vẫn tắt tiếp ở dưới).
            try { AdbShellManager.disconnect(); }
            catch (Throwable t) {
                err.append("adb_disconnect_failed:")
                   .append(t.getClass().getSimpleName()).append(";");
            }
            try { NearRootManager.unbind(ctx); }
            catch (Throwable t) {
                err.append("near_root_unbind_failed:")
                   .append(t.getClass().getSimpleName()).append(";");
            }
            if (writeSecure) {
                if (!putGlobal(ctx, "adb_wifi_enabled", 0)) err.append("adb_wifi_off_failed;");
                if (!putGlobal(ctx, Settings.Global.ADB_ENABLED, 0)) err.append("adb_off_failed;");
                if (!putGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0))
                    err.append("dev_off_failed;");
            } else {
                err.append("no_write_secure_settings_dev_adb_not_toggled;");
            }
            if (!hasUsageAccess(ctx)) err.append("no_usage_access_exit_not_detectable;");
            // Ẩn lớp phủ để ngân hàng không thấy overlay của Aegis.
            FloatingButton.stop(ctx);
            if (AppState.idleActive) IdleOverlay.hideCompletely(ctx);
            // Tắt thật Trợ năng của chính mình.
            boolean a11yOff;
            if (writeSecure) {
                a11yOff = setAccessibilityEnabled(ctx, false);
                if (!a11yOff) err.append("accessibility_remove_failed;");
            } else {
                ControlAccessibilityService svc = AppState.accessibility;
                if (svc != null) {
                    svc.disableSelf();
                    a11yOff = true;
                } else {
                    a11yOff = false;
                    err.append("accessibility_service_not_connected;");
                }
            }
            prefs(ctx).edit().putString(KEY_LAST_ERROR, err.toString()).apply();
            AppState.audit(ctx, "BANK_MODE_ENTER",
                    pkg + " source=" + source + " writeSecure=" + writeSecure
                            + " usageAccess=" + hasUsageAccess(ctx)
                            + " prevDev=" + prevDev + " prevAdb=" + prevAdb
                            + " prevAdbWifi=" + prevAdbWifi + " err=" + err);
            startMonitor(ctx);
            return out.put("ok", a11yOff).put("active", true).put("package", pkg)
                    .put("writeSecureSettings", writeSecure)
                    .put("usageAccess", hasUsageAccess(ctx))
                    .put("error", err.toString());
        } catch (Exception e) {
            AppState.audit(ctx, "BANK_MODE_ENTER_FAILED", e.getClass().getSimpleName());
            try { out.put("ok", false).put("error", e.getClass().getSimpleName()); }
            catch (Exception ignored) {}
            return out;
        }
    }

    public static JSONObject exit(Context ctx, String source) {
        synchronized (GATE) { return exitInternal(ctx, source); }
    }
    private static synchronized JSONObject exitInternal(Context ctx, String source) {
        JSONObject out = new JSONObject();
        try {
            if (!isActive(ctx)) return out.put("ok", true).put("alreadyInactive", true);
            if (!LocalAgent.enabled) {
                // AI tắt = máy sạch: thoát ngân hàng không khôi phục
                // dev/ADB/Trợ năng bẩn (lỗi Hào phát hiện 29/12/2026).
                prefs(ctx).edit().putBoolean(KEY_ACTIVE, false)
                        .putBoolean(KEY_RESTORE_PENDING, false).apply();
                JSONObject clean = CleanOffState.enforce(ctx, "bank_exit_ai_off");
                AppState.audit(ctx, "BANK_MODE_EXIT_AI_OFF_CLEAN", "source=" + source);
                return out.put("ok", clean.optBoolean("ok", false)).put("active", false)
                        .put("restorePending", false).put("cleanOff", clean);
            }
            SharedPreferences p = prefs(ctx);
            boolean writeSecure = hasWriteSecureSettings(ctx);
            StringBuilder err = new StringBuilder();
            if (writeSecure) {
                // Khôi phục đúng trạng thái trước khi vào ngân hàng.
                if (!putGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                        Math.max(0, p.getInt(KEY_PREV_DEV, 0)))) err.append("dev_restore_failed;");
                if (!putGlobal(ctx, Settings.Global.ADB_ENABLED,
                        Math.max(0, p.getInt(KEY_PREV_ADB, 0)))) err.append("adb_restore_failed;");
                if (!putGlobal(ctx, "adb_wifi_enabled",
                        Math.max(0, p.getInt(KEY_PREV_ADB_WIFI, 0)))) err.append("adb_wifi_restore_failed;");
                if (!setAccessibilityEnabled(ctx, true))
                    err.append("accessibility_restore_failed;");
            } else {
                err.append("no_write_secure_settings_cannot_restore;");
            }
            boolean restorePending = err.length() > 0;
            p.edit().putBoolean(KEY_ACTIVE, false)
                    .putBoolean(KEY_RESTORE_PENDING, restorePending)
                    .putString(KEY_LAST_ERROR, err.toString())
                    .apply();
            if (LocalAgent.enabled && !restorePending) FloatingButton.start(ctx);
            AppState.audit(ctx, "BANK_MODE_EXIT",
                    "source=" + source + " writeSecure=" + writeSecure + " err=" + err);
            return out.put("ok", !restorePending).put("active", false)
                    .put("restorePending", restorePending)
                    .put("writeSecureSettings", writeSecure)
                    .put("error", err.toString());
        } catch (Exception e) {
            AppState.audit(ctx, "BANK_MODE_EXIT_FAILED", e.getClass().getSimpleName());
            try { out.put("ok", false).put("error", e.getClass().getSimpleName()); }
            catch (Exception ignored) {}
            return out;
        }
    }

    /** Khôi phục sau khi quyền được cấp muộn; dùng cho trạng thái treo cũ. */
    public static JSONObject restorePending(Context ctx, String source) {
        synchronized (GATE) { return restorePendingInternal(ctx, source); }
    }
    private static synchronized JSONObject restorePendingInternal(Context ctx, String source) {
        JSONObject out = new JSONObject();
        try {
            if (isActive(ctx)) {
                // Đang trong ngân hàng: không khôi phục dev/ADB/Trợ năng.
                return out.put("ok", false).put("active", true)
                        .put("restorePending", true)
                        .put("error", "bank_active_restore_blocked");
            }
            SharedPreferences p = prefs(ctx);
            if (!LocalAgent.enabled) {
                p.edit().putBoolean(KEY_ACTIVE, false)
                        .putBoolean(KEY_RESTORE_PENDING, false).apply();
                JSONObject clean = CleanOffState.enforce(ctx, "bank_restore_ai_off");
                return out.put("ok", clean.optBoolean("ok", false))
                        .put("restorePending", false).put("cleanOff", clean);
            }
            if (!p.getBoolean(KEY_RESTORE_PENDING, false)) {
                return out.put("ok", true).put("alreadyRestored", true);
            }
            if (!hasWriteSecureSettings(ctx)) {
                return out.put("ok", false).put("restorePending", true)
                        .put("error", "no_write_secure_settings_cannot_restore;");
            }
            StringBuilder err = new StringBuilder();
            if (!putGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                    Math.max(0, p.getInt(KEY_PREV_DEV, 1)))) err.append("dev_restore_failed;");
            if (!putGlobal(ctx, Settings.Global.ADB_ENABLED,
                    Math.max(0, p.getInt(KEY_PREV_ADB, 1)))) err.append("adb_restore_failed;");
            if (!putGlobal(ctx, "adb_wifi_enabled",
                    Math.max(0, p.getInt(KEY_PREV_ADB_WIFI, 1)))) err.append("adb_wifi_restore_failed;");
            if (!setAccessibilityEnabled(ctx, true))
                err.append("accessibility_restore_failed;");
            boolean pending = err.length() > 0;
            p.edit().putBoolean(KEY_ACTIVE, false)
                    .putBoolean(KEY_RESTORE_PENDING, pending)
                    .putString(KEY_LAST_ERROR, err.toString()).apply();
            if (LocalAgent.enabled && !pending) FloatingButton.start(ctx);
            AppState.audit(ctx, "BANK_MODE_RESTORE_PENDING",
                    "source=" + source + " err=" + err);
            return out.put("ok", !pending).put("restorePending", pending)
                    .put("error", err.toString());
        } catch (Exception e) {
            try { out.put("ok", false).put("error", e.getClass().getSimpleName()); }
            catch (Exception ignored) {}
            return out;
        }
    }

    /** AI tắt: xóa restore treo để không ai khôi phục trạng thái bẩn sau. */
    public static void onAiOffClearRestore(Context ctx) {
        prefs(ctx).edit().putBoolean(KEY_RESTORE_PENDING, false).apply();
    }

    /** Thêm/gỡ component Trợ năng của mình trong enabled_accessibility_services. */
    public static boolean setAccessibilityEnabled(Context ctx, boolean enable) {
        try {
            String comp = new ComponentName(ctx, ControlAccessibilityService.class)
                    .flattenToString();
            String current = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (current == null) current = "";
            java.util.List<String> parts = new java.util.ArrayList<>();
            for (String s : current.split(":")) {
                if (!s.trim().isEmpty() && !s.equalsIgnoreCase(comp)) parts.add(s);
            }
            if (enable) parts.add(comp);
            String merged = String.join(":", parts);
            boolean ok = Settings.Secure.putString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged);
            if (enable) {
                Settings.Secure.putInt(ctx.getContentResolver(),
                        Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            }
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isAccessibilityListed(Context ctx) {
        String comp = new ComponentName(ctx, ControlAccessibilityService.class)
                .flattenToString();
        String current = Settings.Secure.getString(ctx.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (current == null) return false;
        for (String s : current.split(":")) {
            if (s.equalsIgnoreCase(comp)) return true;
        }
        return false;
    }

    /** -1 = unknown, không 0 giả sạch. */
    private static int getGlobal(Context ctx, String key) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), key, 0);
        } catch (Exception e) {
            return -1;
        }
    }

    private static boolean putGlobal(Context ctx, String key, int value) {
        try {
            return Settings.Global.putInt(ctx.getContentResolver(), key, value);
        } catch (Exception e) {
            return false;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static JSONObject status(Context ctx) throws Exception {
        SharedPreferences p = prefs(ctx);
        JSONObject o = new JSONObject();
        o.put("active", p.getBoolean(KEY_ACTIVE, false));
        o.put("package", p.getString(KEY_PKG, ""));
        o.put("since", p.getLong(KEY_SINCE, 0));
        o.put("restorePending", p.getBoolean(KEY_RESTORE_PENDING, false));
        o.put("lastError", p.getString(KEY_LAST_ERROR, ""));
        o.put("lastForeground", p.getString(KEY_LAST_FOREGROUND, ""));
        o.put("writeSecureSettings", hasWriteSecureSettings(ctx));
        o.put("usageAccess", hasUsageAccess(ctx));
        o.put("monitorRunning", monitorRunning);
        o.put("accessibilityListed", isAccessibilityListed(ctx));
        o.put("accessibilityConnected", AppState.accessibility != null);
        o.put("developmentSettingsEnabled",
                getGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED));
        o.put("adbEnabled", getGlobal(ctx, Settings.Global.ADB_ENABLED));
        o.put("adbWifiEnabled", getGlobal(ctx, "adb_wifi_enabled"));
        JSONArray banks = new JSONArray();
        for (String b : BANK_PACKAGES) banks.put(b);
        o.put("bankPackages", banks);
        o.put("fullyAutomatic", hasWriteSecureSettings(ctx) && hasUsageAccess(ctx));
        return o;
    }

    /** Endpoint test/Lead: check | simulate-enter | simulate-exit. */
    public static JSONObject handle(Context ctx, JSONObject req) throws Exception {
        String action = req.optString("action", "check");
        switch (action) {
            case "simulate-enter": {
                String pkg = req.optString("package", "com.VCB");
                if (!isBankPackage(pkg)) {
                    return new JSONObject().put("ok", false)
                            .put("error", "not_bank_package").put("package", pkg);
                }
                return enter(ctx, pkg, "lead_simulate");
            }
            case "simulate-exit":
                return exit(ctx, "lead_simulate");
            case "restore-pending":
                return restorePending(ctx, "lead_restore_pending");
            case "check":
            default:
                return new JSONObject().put("ok", true).put("bankMode", status(ctx));
        }
    }
}
