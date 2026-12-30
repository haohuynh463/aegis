package vn.hao.phonecontrol;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Lớp quyền sâu không root (Hào chốt 29/12/2026: miễn đừng root thì cách
 * gì cũng được; app phụ trợ phải tự bật/tắt, Hào không tự bật/tắt).
 *
 * Tầng quyền:
 *  1. Trợ năng (đã có): đọc/chạm/vuốt/gõ, mở app, nút nổi, idle.
 *  2. WRITE_SECURE_SETTINGS + Usage Access (cấp một lần qua ADB, Lead làm
 *     khi Wi-Fi ổn định): ghi settings nhà phát triển/ADB/ADB Wi-Fi, bật/
 *     tắt lại Trợ năng của chính mình, biết app tiền cảnh. Đây là đường
 *     chính cho ngân hàng tự động và tự bật/tắt Gỡ lỗi.
 *  3. Shizuku (tùy chọn, quyền shell UID 2000): cài/gỡ app, appops,
 *     settings, input, màn hình ảo tin cậy. Phải khởi động lại sau reboot
 *     (gỡ lỗi không dây, Wi-Fi tin cậy) và Hào xác nhận cấp quyền cho
 *     Aegis một lần trong Shizuku. Chưa cài thì app vẫn chạy tầng 1+2.
 *  4. ADB không dây: chỉ cài/cập nhật/cấp quyền/chẩn đoán, xong tắt.
 *  5. Device Owner: KHÔNG dùng. Bắt buộc không tài khoản/không user phụ
 *     lúc gán, rủi ro phá ngân hàng/dữ liệu, lợi ích không hơn tầng 2+3
 *     cho nhu cầu này. Profile Owner chỉ quản lý trong profile, không
 *     giúp thao tác máy chính.
 *
 * Phiên app phụ trợ (helper session): cần Tailscale/Gỡ lỗi/Shizuku thì
 * tự bật, xong tự tắt/khôi phục đúng trạng thái trước, có TTL tự khôi
 * phục nếu quên tắt, báo trạng thái cuối. Tailscale/Shizuku không có API
 * bật/tắt cho app khác: mở app rồi chạm nút bằng Trợ năng; VPN lần đầu
 * Android bắt Hào xác nhận một lần, các lần sau tự động.
 */
public final class PrivilegeManager {
    public static final String PKG_TAILSCALE = "com.tailscale.ipn";
    public static final String PKG_SHIZUKU = "moe.shizuku.privileged.api";

    private static final String PREFS = "phone_control";
    private static final String K_HELPER_ACTIVE = "helper_active";
    private static final String K_HELPER_PURPOSE = "helper_purpose";
    private static final String K_HELPER_SINCE = "helper_since";
    private static final String K_HELPER_EXPIRES = "helper_expires";
    private static final String K_PREV_DEV = "helper_prev_dev";
    private static final String K_PREV_ADB = "helper_prev_adb";
    private static final String K_PREV_ADB_WIFI = "helper_prev_adb_wifi";
    private static final String K_PREV_VPN = "helper_prev_vpn";
    private static final String K_NEED_TAILSCALE = "helper_need_tailscale";
    private static final String K_NEED_SHIZUKU = "helper_need_shizuku";
    private static final String K_NEED_ADB_WIFI = "helper_need_adb_wifi";
    private static final String K_LAST_RESULT = "helper_last_result";

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean monitorRunning = false;
    // Generation hủy helper-tap async: ngân hàng vào giữa chừng
    // bump generation, thread chạm cũ dừng trước khi chạm.
    private static final java.util.concurrent.atomic.AtomicInteger
            helperTapGeneration = new java.util.concurrent.atomic
                    .AtomicInteger(0);
    public static void cancelHelperTaps() {
        helperTapGeneration.incrementAndGet();
    }
    private static Context appCtx;

    private PrivilegeManager() {}

    // ---------- kiểm tra quyền ----------

    public static boolean hasWriteSecureSettings(Context ctx) {
        return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasUsageAccess(Context ctx) {
        try {
            AppOpsManager ops = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), ctx.getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isInstalled(Context ctx, String pkg) {
        try {
            // MATCH_DISABLED_COMPONENTS: package disabled-user vẫn
            // là đã cài (flags=0 ném NameNotFound, freeze bị bỏ qua
            // rồi báo chưa cài/sạch giả).
            ctx.getPackageManager().getPackageInfo(pkg,
                    PackageManager.MATCH_DISABLED_COMPONENTS);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean wifiConnected(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            // VPN (Tailscale) là active network nên chỉ xét active sẽ báo
            // wifiConnected=false dù Wi-Fi thật đang kết nối bên dưới VPN.
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities c = cm.getNetworkCapabilities(n);
                if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean vpnActive(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities c = cm.getNetworkCapabilities(n);
                if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** -1 = không đọc được (unknown), tuyệt đối không trả 0 giả
     *  sạch: readback -1 != đích nên báo lỗi thật. */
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

    /** Kế hoạch cấp quyền một lần (Lead chạy qua ADB khi Wi-Fi ổn định). */
    public static JSONArray grantPlan() {
        JSONArray a = new JSONArray();
        a.put("adb shell pm grant vn.hao.phonecontrol android.permission.WRITE_SECURE_SETTINGS");
        a.put("adb shell appops set vn.hao.phonecontrol GET_USAGE_STATS allow");
        a.put("adb shell appops set vn.hao.phonecontrol SYSTEM_ALERT_WINDOW allow");
        a.put("adb shell appops set vn.hao.phonecontrol REQUEST_INSTALL_PACKAGES allow");
        a.put("adb shell dumpsys deviceidle whitelist +vn.hao.phonecontrol");
        a.put("adb shell cmd appops set vn.hao.phonecontrol RUN_IN_BACKGROUND allow");
        a.put("adb shell cmd appops set vn.hao.phonecontrol RUN_ANY_IN_BACKGROUND allow");
        return a;
    }

    public static JSONObject status(Context ctx) throws Exception {
        SharedPreferences p = prefs(ctx);
        JSONObject o = new JSONObject();
        o.put("writeSecureSettings", hasWriteSecureSettings(ctx));
        o.put("usageAccess", hasUsageAccess(ctx));
        o.put("overlay", Settings.canDrawOverlays(ctx));
        o.put("installUnknownApps",
                ctx.getPackageManager().canRequestPackageInstalls());
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        o.put("batteryUnrestricted",
                pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName()));
        o.put("accessibilityListed", BankMode.isAccessibilityListed(ctx));
        o.put("accessibilityConnected", AppState.accessibility != null);
        o.put("developmentSettingsEnabled",
                getGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED));
        o.put("adbEnabled", getGlobal(ctx, Settings.Global.ADB_ENABLED));
        o.put("adbWifiEnabled", getGlobal(ctx, "adb_wifi_enabled"));
        o.put("wifiConnected", wifiConnected(ctx));
        o.put("vpnActive", vpnActive(ctx));
        o.put("tailscaleInstalled", isInstalled(ctx, PKG_TAILSCALE));
        o.put("shizukuInstalled", isInstalled(ctx, PKG_SHIZUKU));
        o.put("bankFullyAutomatic", hasWriteSecureSettings(ctx) && hasUsageAccess(ctx));
        o.put("deviceOwner", "not_used_by_design");
        JSONObject helper = new JSONObject();
        helper.put("active", p.getBoolean(K_HELPER_ACTIVE, false));
        helper.put("purpose", p.getString(K_HELPER_PURPOSE, ""));
        helper.put("since", p.getLong(K_HELPER_SINCE, 0));
        helper.put("expiresAt", p.getLong(K_HELPER_EXPIRES, 0));
        helper.put("needTailscale", p.getBoolean(K_NEED_TAILSCALE, false));
        helper.put("needShizuku", p.getBoolean(K_NEED_SHIZUKU, false));
        helper.put("lastResult", p.getString(K_LAST_RESULT, ""));
        o.put("helperSession", helper);
        o.put("grantPlanOnceViaAdb", grantPlan());
        o.put("nearRoot", NearRootManager.status(ctx));
        o.put("cleanOff", CleanOffState.status(ctx));
        return o;
    }

    // ---------- phiên app phụ trợ tự bật/tắt ----------

    /** Watchdog TTL: phiên phụ trợ quá hạn tự khôi phục, không để quên tắt. */
    public static synchronized void startMonitor(Context ctx) {
        appCtx = ctx.getApplicationContext();
        if (monitorRunning) return;
        monitorRunning = true;
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (!monitorRunning) return;
                try {
                    SharedPreferences p = prefs(appCtx);
                    long exp = p.getLong(K_HELPER_EXPIRES, 0);
                    if (p.getBoolean(K_HELPER_ACTIVE, false) && exp > 0
                            && System.currentTimeMillis() > exp) {
                        endHelper(appCtx, "ttl_expired");
                    }
                } catch (Exception ignored) {}
                main.postDelayed(this, 30000);
            }
        }, 30000);
    }

    /**
     * Bắt đầu phiên phụ trợ: lưu trạng thái trước, bật nhà phát triển/
     * ADB/Gỡ lỗi Wi-Fi (cần WRITE_SECURE_SETTINGS + Wi-Fi), mở Tailscale/
     * Shizuku và chạm nút bật bằng Trợ năng nếu được yêu cầu.
     */
    public static synchronized JSONObject beginHelper(Context ctx, JSONObject req)
            throws Exception {
        // Token riêng của phiên helper: helperFreeze lồng bên trong và
        // return sớm alreadyActive chỉ gỡ đúng chủ, không xóa lane khác.
        long token = FloatingButton.phoneOpBegin("Đang bật app phụ trợ", 180000);
        try { return beginHelperInternal(ctx, req); }
        finally { FloatingButton.phoneOpFinished(token); }
    }
    private static synchronized JSONObject beginHelperInternal(Context ctx, JSONObject req)
            throws Exception {
        // Bank guard trước mọi thứ: không gộp nhu cầu/mở app trong ngân hàng.
        if (BankMode.isActive(ctx)) {
            return new JSONObject().put("ok", false)
                    .put("error", "bank_mode_active_helpers_blocked")
                    .put("privileges", status(ctx));
        }
        FloatingButton.eventIfIdle(ctx, "helper_on", "Đang bật app phụ trợ", req.optString("purpose", ""), "");
        SharedPreferences p = prefs(ctx);
        boolean needTailscale = req.optBoolean("needTailscale", true);
        boolean needShizuku = req.optBoolean("needShizuku", false);
        boolean needAdbWifi = req.optBoolean("needAdbWifi", true);
        long ttlMs = Math.max(60000, Math.min(req.optLong("ttlMs", 1800000), 7200000));
        String purpose = req.optString("purpose", "install_or_diagnose");
        if (p.getBoolean(K_HELPER_ACTIVE, false)) {
            // Phiên chồng: nhu cầu MỚI phải mở thật + gia hạn TTL,
            // không chỉ OR cờ. Nhu cầu đã có từ trước không mở lại
            // (không đưa app phụ trợ lên tiền cảnh thừa).
            boolean oldTailscale = p.getBoolean(K_NEED_TAILSCALE, false);
            boolean oldShizuku = p.getBoolean(K_NEED_SHIZUKU, false);
            boolean oldAdbWifi = p.getBoolean(K_NEED_ADB_WIFI, false);
            long expires = Math.max(p.getLong(K_HELPER_EXPIRES, 0),
                    System.currentTimeMillis() + ttlMs);
            SharedPreferences.Editor e = p.edit()
                .putBoolean(K_NEED_TAILSCALE, oldTailscale || needTailscale)
                .putBoolean(K_NEED_SHIZUKU, oldShizuku || needShizuku)
                .putBoolean(K_NEED_ADB_WIFI, oldAdbWifi || needAdbWifi)
                .putLong(K_HELPER_EXPIRES, expires)
                .putString(K_HELPER_PURPOSE,
                        req.optString("purpose", p.getString(K_HELPER_PURPOSE, "")));
            // VPN đã nối sẵn khi thêm nhu cầu Tailscale: coi là của Hào,
            // cuối phiên không ngắt (prevVpn=true).
            if (needTailscale && !oldTailscale && vpnActive(ctx))
                e.putBoolean(K_PREV_VPN, true);
            e.apply();
            StringBuilder err = new StringBuilder();
            if (needAdbWifi && !oldAdbWifi) openAdbWifi(ctx, err);
            if (needTailscale && !oldTailscale && !vpnActive(ctx))
                openHelperApp(ctx, PKG_TAILSCALE,
                        new String[]{"Connect", "Kết nối", "Bật"},
                        "tailscale_open_failed;", err);
            // alreadyActive + needShizuku: ensure shell đồng bộ
            // (tự bật/bind, chờ binder sống thật) rồi mới mở băng
            // Hail/Termux như begin mới. Kể cả oldShizuku đã true:
            // binder có thể chết giữa phiên, ensure idempotent.
            // Bản cũ mở Shizuku + chạm Start async rồi mở băng ngay
            // nên unfreeze fail binder_not_alive vì race.
            if (needShizuku) ensureShizukuThenUnfreeze(ctx, err);
            AppState.audit(ctx, "HELPER_BEGIN_ALREADY_ACTIVE",
                    purpose + " expires=" + expires + " err=" + err);
            startMonitor(ctx);
            return new JSONObject().put("ok", err.length() == 0)
                    .put("error", err.toString())
                    .put("alreadyActive", true)
                    .put("expiresAt", expires)
                    .put("privileges", status(ctx));
        }
        int prevDev = getGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
        int prevAdb = getGlobal(ctx, Settings.Global.ADB_ENABLED);
        int prevAdbWifi = getGlobal(ctx, "adb_wifi_enabled");
        boolean prevVpn = vpnActive(ctx);
        p.edit().putBoolean(K_HELPER_ACTIVE, true)
                .putString(K_HELPER_PURPOSE, purpose)
                .putLong(K_HELPER_SINCE, System.currentTimeMillis())
                .putLong(K_HELPER_EXPIRES, System.currentTimeMillis() + ttlMs)
                // prev unknown (-1) lưu 0 sạch, không khôi phục -1.
                .putInt(K_PREV_DEV, Math.max(0, prevDev))
                .putInt(K_PREV_ADB, Math.max(0, prevAdb))
                .putInt(K_PREV_ADB_WIFI, Math.max(0, prevAdbWifi))
                .putBoolean(K_PREV_VPN, prevVpn)
                .putBoolean(K_NEED_TAILSCALE, needTailscale)
                .putBoolean(K_NEED_SHIZUKU, needShizuku)
                .putBoolean(K_NEED_ADB_WIFI, needAdbWifi)
                .apply();

        StringBuilder err = new StringBuilder();
        if (needAdbWifi) openAdbWifi(ctx, err);
        if (needTailscale && !prevVpn)
            openHelperApp(ctx, PKG_TAILSCALE,
                    new String[]{"Connect", "Kết nối", "Bật"},
                    "tailscale_open_failed;", err);
        // Chỉ ensure Shizuku + mở băng Hail/Termux khi phiên thật
        // cần; không cần thì giữ nguyên đóng băng, cuối phiên
        // freezePackages tự bật shell để đóng băng nếu còn mở.
        if (needShizuku) ensureShizukuThenUnfreeze(ctx, err);
        AppState.audit(ctx, "HELPER_BEGIN", purpose + " err=" + err);
        startMonitor(ctx);
        return new JSONObject().put("ok", err.length() == 0)
                .put("error", err.toString())
                .put("privileges", status(ctx));
    }

    /** Ensure shell canonical cho phiên helper (begin tường minh
     *  nên được xin cấp quyền Shizuku một lần nếu chưa có), shell
     *  sẵn sàng thật mới mở băng; ensure fail ghi đúng nguyên nhân
     *  và không mở băng mù. */
    private static void ensureShizukuThenUnfreeze(Context ctx,
            StringBuilder err) {
        try {
            JSONObject ensure = NearRootManager.ensureShell(ctx,
                    "phiên helper cần Shizuku", true, null);
            if (!ensure.optBoolean("ok", false)) {
                err.append("shizuku_ensure_failed:")
                   .append(ensure.optString("error", "unknown"))
                   .append(";");
                return;
            }
        } catch (Exception e) {
            err.append("shizuku_ensure_failed:")
               .append(e.getClass().getSimpleName()).append(":")
               .append(e.getMessage()).append(";");
            return;
        }
        unfreezeHelperApps(ctx, err);
    }

    /** Mở băng Hail/Termux (đường duy nhất cho begin mới và
     *  alreadyActive needShizuku). Lỗi mở băng ghi thật vào err,
     *  không nuốt; chưa cài thì bỏ qua. */
    private static void unfreezeHelperApps(Context ctx,
            StringBuilder err) {
        for (String pkg : new String[]{"com.aistra.hail", "com.termux"}) {
            if (isInstalled(ctx, pkg)) {
                try {
                    JSONObject r = NearRootManager.helperFreeze(ctx,
                            new JSONObject().put("package", pkg), false);
                    if (!r.optBoolean("ok", false))
                        err.append(r.optString("error",
                                "unfreeze_" + pkg + "_failed")).append(";");
                } catch (Exception e) {
                    err.append("unfreeze_").append(pkg).append("_failed:")
                       .append(e.getClass().getSimpleName()).append(":")
                       .append(e.getMessage()).append(";");
                }
            }
        }
    }

    /** Mở dev/ADB/Gỡ lỗi Wi-Fi thật (đường duy nhất cho begin mới
     *  và nhu cầu mới khi phiên đã active). */
    private static void openAdbWifi(Context ctx, StringBuilder err) {
      // Check bank + ghi dev/ADB nguyên tử dưới GATE chung.
      synchronized (BankMode.GATE) {
        if (BankMode.isActive(ctx)) {
            err.append("bank_mode_active_adb_wifi_blocked;");
            return;
        }
        if (!wifiConnected(ctx)) err.append("no_wifi_adb_wifi_cannot_start;");
        if (hasWriteSecureSettings(ctx)) {
            if (!putGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1))
                err.append("dev_on_failed;");
            if (!putGlobal(ctx, Settings.Global.ADB_ENABLED, 1))
                err.append("adb_on_failed;");
            if (wifiConnected(ctx) && !putGlobal(ctx, "adb_wifi_enabled", 1))
                err.append("adb_wifi_on_failed;");
        } else {
            err.append("no_write_secure_settings_cannot_toggle_debug;");
        }
      }
    }

    private static void openHelperApp(Context ctx, String pkg,
            String[] labels, String errTag, StringBuilder err) {
        if (!openApp(ctx, pkg)) err.append(errTag);
        else tapHelperButton(ctx, pkg, labels);
    }

    /**
     * Tắt Aegis: kết thúc phiên helper sạch, không mở app tiền cảnh/chạm
     * nút, không khôi phục dev/ADB=1. CleanOffState lo settings/đóng băng/VPN.
     */
    // Không giữ khóa PrivilegeManager: BankMode.exit giữ GATE ->
    // CleanOff.enforce -> đây, trong khi endHelper giữ Privilege
    // -> openApp giữ GATE; giữ cả hai là đảo khóa deadlock.
    public static JSONObject cleanOffHelperState(Context ctx, String source)
            throws Exception {
        SharedPreferences p = prefs(ctx);
        boolean wasActive = p.getBoolean(K_HELPER_ACTIVE, false);
        boolean aegisTurnedTailscaleOn = wasActive
                && p.getBoolean(K_NEED_TAILSCALE, false)
                && !p.getBoolean(K_PREV_VPN, false);
        // Ownership canonical giữ nguyên tới khi CleanOff đọc lại
        // VPN tắt thật mới xóa; broadcast async ở đây không đủ.
        if (aegisTurnedTailscaleOn) CleanOffState.markTailscaleOwned(ctx);
        if (aegisTurnedTailscaleOn && vpnActive(ctx)) {
            try {
                Intent i = new Intent("com.tailscale.ipn.DISCONNECT_VPN");
                i.setPackage(PKG_TAILSCALE);
                ctx.sendBroadcast(i);
            } catch (Exception ignored) {}
        }
        String result = "clean_off source=" + source + " wasActive=" + wasActive;
        p.edit().putBoolean(K_HELPER_ACTIVE, false)
                .putLong(K_HELPER_EXPIRES, 0)
                .putString(K_LAST_RESULT, result)
                .apply();
        AppState.audit(ctx, "HELPER_CLEAN_OFF", result);
        return new JSONObject().put("ok", true).put("wasActive", wasActive)
                .put("aegisTurnedTailscaleOn", aegisTurnedTailscaleOn);
    }

    /** Đóng băng Hail/Termux một lượt canonical (đường duy nhất
     *  cho endHelper active và alreadyInactive): freezePackages tự
     *  bật/bind Shizuku khi binder chết rồi teardown phần đã bật,
     *  nên phiên không cần Shizuku (0.9.113) vẫn đóng băng được
     *  thay vì fail shizuku_binder_not_alive. Lỗi nêu nguyên nhân. */
    private static void freezeHelperApps(Context ctx, StringBuilder err) {
        try {
            JSONObject batch = NearRootManager.freezePackages(ctx,
                    new String[]{"com.termux", "com.aistra.hail"}, null);
            if (!batch.optBoolean("ok", false)) {
                String e = batch.optString("error", "freeze_failed");
                err.append(e.isEmpty() ? "freeze_failed" : e);
                if (!err.toString().endsWith(";")) err.append(";");
            }
        } catch (Exception e) {
            err.append("freeze_failed:")
               .append(e.getClass().getSimpleName()).append(":")
               .append(e.getMessage()).append(";");
        }
    }

    /** Kết thúc phiên phụ trợ: khôi phục đúng trạng thái trước, báo cuối. */
    public static synchronized JSONObject endHelper(Context ctx, String source)
            throws Exception {
        // Token riêng: đường AI tắt/ngân hàng/alreadyInactive return sớm
        // và helperFreeze lồng nhau không xóa cờ lane khác đang chạy.
        long token = FloatingButton.phoneOpBegin("Đang tắt app phụ trợ", 180000);
        try { return endHelperInternal(ctx, source); }
        finally { FloatingButton.phoneOpFinished(token); }
    }
    private static synchronized JSONObject endHelperInternal(Context ctx, String source)
            throws Exception {
        if (!LocalAgent.enabled) {
            // AI tắt (kể cả TTL hết hạn sau khi tắt): dọn sạch, không
            // khôi phục dev/ADB bẩn, không mở app tiền cảnh.
            JSONObject clean = CleanOffState.enforce(ctx, "helper_end_ai_off_" + source);
            return new JSONObject().put("ok", clean.optBoolean("ok", false))
                    .put("cleanOff", clean).put("privileges", status(ctx));
        }
        if (BankMode.isActive(ctx)) {
            // TTL/lead end trong ngân hàng: tuyệt đối không mở app tiền
            // cảnh, không chạm nút, không khôi phục dev/ADB. Chỉ kết thúc
            // cờ phiên; settings giữ sạch 0/0/0 của chế độ ngân hàng.
            SharedPreferences bp = prefs(ctx);
            bp.edit().putBoolean(K_HELPER_ACTIVE, false)
                    .putLong(K_HELPER_EXPIRES, 0)
                    .putString(K_LAST_RESULT,
                            "bank_guard_end source=" + source + " no_restore_no_open")
                    .apply();
            AppState.audit(ctx, "HELPER_END_BANK_GUARD", source);
            // Trong ngân hàng không freeze được (shell bị chặn): chỉ
            // ok khi probe đóng băng thật đã sạch, không ok giả.
            boolean frozen = CleanOffState.freezeClean(ctx);
            return new JSONObject().put("ok", frozen).put("bankGuard", true)
                    .put("freezeClean", frozen)
                    .put("error", frozen ? ""
                            : "freeze_not_verified_in_bank_mode;")
                    .put("privileges", status(ctx));
        }
        FloatingButton.eventIfIdle(ctx, "helper_off", "Đang tắt app phụ trợ", source, "");
        SharedPreferences p = prefs(ctx);
        // Bank vào giữa chừng (freeze lâu): kiểm lại TRƯỚC mỗi
        // openApp/restore dev bên dưới, không chỉ lúc bắt đầu.
        if (!p.getBoolean(K_HELPER_ACTIVE, false)) {
            // Cờ phiên tắt chưa phải helper đã đóng băng (crash/begin
            // fail để lại Hail/Termux mở): freeze-kiểm chứng thật rồi
            // mới ok, không alreadyInactive ok giả.
            StringBuilder err = new StringBuilder();
            freezeHelperApps(ctx, err);
            // Batch đã teardown server nó tự bật; shell bind từ
            // trước cũng ngắt để không còn shellReady ngầm.
            try { NearRootManager.unbind(ctx); } catch (Exception ignored) {}
            return new JSONObject().put("ok", err.length() == 0
                            && CleanOffState.freezeClean(ctx)
                            && !NearRootManager.shellReady())
                    .put("alreadyInactive", true)
                    .put("error", err.toString())
                    .put("freezeClean", CleanOffState.freezeClean(ctx))
                    .put("privileges", status(ctx));
        }
        StringBuilder err = new StringBuilder();
        // Đóng băng Hail/Termux TRƯỚC khi tắt Shizuku/Tailscale/dev:
        // freeze cần shell còn sống (bản cũ tắt Shizuku trước nên
        // freeze fail, cleanVerified=false). Probe đã đóng băng thì
        // verified không cần shell. Lỗi ghi thật, không generic.
        freezeHelperApps(ctx, err);
        // Sau freeze mới tắt Tailscale/Shizuku nếu trước phiên đang tắt.
        if (BankMode.isActive(ctx))
            return bankGuardEnd(ctx, source, err);
        if (p.getBoolean(K_NEED_TAILSCALE, false) && !p.getBoolean(K_PREV_VPN, false)
                && vpnActive(ctx)) {
            if (openApp(ctx, PKG_TAILSCALE)) {
                tapHelperButton(ctx, PKG_TAILSCALE,
                        new String[]{"Disconnect", "Ngắt kết nối", "Tắt"});
            } else {
                err.append("tailscale_open_for_off_failed;");
            }
        }
        if (BankMode.isActive(ctx))
            return bankGuardEnd(ctx, source, err);
        // Ngắt bind của Aegis; phiên đã cần Shizuku thì dừng server
        // đồng bộ + chờ binder chết thật (bản cũ mở app + chạm Stop
        // async kể cả khi binder đã chết, rồi chờ shellReady).
        // Server có từ trước mà phiên không cần: không đụng.
        try { NearRootManager.unbind(ctx); } catch (Exception ignored) {}
        if (p.getBoolean(K_NEED_SHIZUKU, false)
                && NearRootManager.binderAlive()) {
            if (BankMode.isActive(ctx))
                return bankGuardEnd(ctx, source, err);
            try {
                JSONObject stop = NearRootManager
                        .stopShizukuServer(ctx, null);
                if (!stop.optBoolean("ok", false))
                    err.append("shizuku_stop_failed:")
                       .append(stop.optString("error", "unknown"))
                       .append(";");
            } catch (Exception e) {
                err.append("shizuku_stop_failed:")
                   .append(e.getClass().getSimpleName()).append(":")
                   .append(e.getMessage()).append(";");
            }
        }
        // Bank vào trong lúc mở app/chạm nút: tuyệt đối không
        // khôi phục dev/ADB=prev (có thể 1) trong ngân hàng.
        // Check bank + restore dev/ADB nguyên tử dưới GATE chung:
        // bank enter không chen giữa check và putGlobal.
        boolean bankAtRestore;
        synchronized (BankMode.GATE) {
            bankAtRestore = BankMode.isActive(ctx);
            if (!bankAtRestore) {
                if (hasWriteSecureSettings(ctx)) {
                    if (!putGlobal(ctx, "adb_wifi_enabled",
                            Math.max(0, p.getInt(K_PREV_ADB_WIFI, 0))))
                        err.append("adb_wifi_restore_failed;");
                    if (!putGlobal(ctx, Settings.Global.ADB_ENABLED,
                            Math.max(0, p.getInt(K_PREV_ADB, 0))))
                        err.append("adb_restore_failed;");
                    if (!putGlobal(ctx,
                            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                            Math.max(0, p.getInt(K_PREV_DEV, 0))))
                        err.append("dev_restore_failed;");
                } else {
                    err.append("no_write_secure_settings_cannot_restore_debug;");
                }
            }
        }
        if (bankAtRestore)
            return bankGuardEnd(ctx, source, err);
        // Readback thật sau restore + tap async: putGlobal/tap gửi
        // đi chưa phải đã khôi phục. VPN/Shizuku chờ đọc lại tối đa
        // ~8s; bank vào giữa chừng thì dừng chờ, báo lỗi rõ.
        if (hasWriteSecureSettings(ctx)) {
            if (getGlobal(ctx, "adb_wifi_enabled")
                    != p.getInt(K_PREV_ADB_WIFI, 0))
                err.append("adb_wifi_readback_mismatch;");
            if (getGlobal(ctx, Settings.Global.ADB_ENABLED)
                    != p.getInt(K_PREV_ADB, 0))
                err.append("adb_readback_mismatch;");
            if (getGlobal(ctx,
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
                    != p.getInt(K_PREV_DEV, 0))
                err.append("dev_readback_mismatch;");
        }
        if (p.getBoolean(K_NEED_TAILSCALE, false)
                && !p.getBoolean(K_PREV_VPN, false)) {
            for (int i = 0; i < 32 && vpnActive(ctx); i++) {
                if (BankMode.isActive(ctx)) {
                    err.append("bank_entered_during_end_helper;");
                    break;
                }
                try { Thread.sleep(250); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt(); break;
                }
            }
            if (vpnActive(ctx)) err.append("tailscale_still_on_readback;");
        }
        if (p.getBoolean(K_NEED_SHIZUKU, false)) {
            boolean shellReady = true;
            for (int i = 0; i < 32; i++) {
                shellReady = NearRootManager.shellReady()
                        || NearRootManager.binderAlive();
                if (!shellReady || BankMode.isActive(ctx)) break;
                try { Thread.sleep(250); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt(); break;
                }
            }
            if (shellReady) err.append("shizuku_still_alive_readback;");
        }
        String result = "source=" + source + " err=" + err
                + " dev=" + getGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
                + " adb=" + getGlobal(ctx, Settings.Global.ADB_ENABLED)
                + " adbWifi=" + getGlobal(ctx, "adb_wifi_enabled")
                + " vpn=" + vpnActive(ctx);
        p.edit().putBoolean(K_HELPER_ACTIVE, false)
                .putLong(K_HELPER_EXPIRES, 0)
                .putString(K_LAST_RESULT, result)
                .apply();
        AppState.audit(ctx, "HELPER_END", result);
        return new JSONObject().put("ok", err.length() == 0)
                .put("error", err.toString())
                .put("finalState", result)
                .put("privileges", status(ctx));
    }

    /** Bank vào giữa endHelper: dừng ngay, không openApp, không
     *  restore dev/ADB, chỉ kết thúc cờ phiên + báo lỗi freeze đã có. */
    private static JSONObject bankGuardEnd(Context ctx, String source,
            StringBuilder err) throws Exception {
        SharedPreferences p = prefs(ctx);
        String result = "bank_entered_during_end_helper source=" + source
                + " err=" + err + " no_open_no_restore";
        p.edit().putBoolean(K_HELPER_ACTIVE, false)
                .putLong(K_HELPER_EXPIRES, 0)
                .putString(K_LAST_RESULT, result)
                .apply();
        AppState.audit(ctx, "HELPER_END_BANK_ENTERED_MID", result);
        boolean frozen = CleanOffState.freezeClean(ctx);
        if (!frozen && err.indexOf("freeze_") < 0)
            err.append("freeze_not_verified_in_bank_mode;");
        return new JSONObject().put("ok", err.length() == 0 && frozen)
                .put("bankGuard", true)
                .put("freezeClean", frozen)
                .put("error", err.toString())
                .put("finalState", result)
                .put("privileges", status(ctx));
    }

    private static boolean openApp(Context ctx, String pkg) {
        // Check bank + startActivity nguyên tử dưới GATE chung với
        // BankMode.enter: không mở app phụ trợ chen vào ngân hàng.
        synchronized (BankMode.GATE) {
            if (BankMode.isActive(ctx)) return false;
            try {
                Intent i = ctx.getPackageManager()
                        .getLaunchIntentForPackage(pkg);
                if (i == null) return false;
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    /**
     * Chạm nút bật/tắt trong app phụ trợ bằng Trợ năng (chạy nền, chờ chữ
     * xuất hiện). Không chạm mù: chỉ chạm đúng chữ nút đã biết.
     */
    private static void tapHelperButton(Context ctx, String pkg,
            String[] labels) {
        // Việc async giữ token riêng tạo đồng bộ trước khi thread chạy:
        // token của begin/endHelper gỡ ngay khi hàm cha return, nhưng
        // thao tác chạm thật còn chạy nền tới finally của thread này.
        long token = FloatingButton.phoneOpBegin(
                "Đang chạm nút app phụ trợ", 30000);
        final int tapGen = helperTapGeneration.get();
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(1500);
                // Bank vào giữa chừng / tap bị hủy: dừng async,
                // tuyệt đối không chạm nút trong app ngân hàng.
                if (tapGen != helperTapGeneration.get()
                        || BankMode.isActive(ctx)) {
                    AppState.audit(ctx, "HELPER_TAP_STOPPED_BANK",
                            String.join("/", labels));
                    return;
                }
                ControlAccessibilityService a11y = AppState.accessibility;
                if (a11y == null) return;
                for (String label : labels) {
                    if (tapGen != helperTapGeneration.get()
                            || BankMode.isActive(ctx)) return;
                    // Chỉ chạm khi tiền cảnh đúng app helper: Hào
                    // chuyển app giữa chừng thì không chạm nút cùng
                    // chữ ở app khác.
                    String fg = "";
                    try {
                        android.view.accessibility
                                .AccessibilityNodeInfo root =
                                a11y.getRootInActiveWindow();
                        if (root != null
                                && root.getPackageName() != null)
                            fg = root.getPackageName().toString();
                    } catch (Exception ignored) {}
                    if (!pkg.equals(fg)) {
                        AppState.audit(ctx,
                                "HELPER_TAP_WRONG_FOREGROUND",
                                pkg + " fg=" + fg);
                        return;
                    }
                    JSONObject r = a11y.tapTextWait(label, 4000);
                    if (r != null && r.optBoolean("ok")) {
                        AppState.audit(ctx, "HELPER_TAP", label);
                        return;
                    }
                }
                AppState.audit(ctx, "HELPER_TAP_NOT_FOUND", String.join("/", labels));
            } catch (Exception ignored) {
            } finally { FloatingButton.phoneOpFinished(token); }
        }, "helper-tap");
        t.setDaemon(true);
        try { t.start(); }
        catch (RuntimeException e) {
            FloatingButton.phoneOpFinished(token);
            throw e;
        }
    }

    /** Endpoint Lead: check | helper-begin | helper-end. */
    public static JSONObject handle(Context ctx, JSONObject req) throws Exception {
        String action = req.optString("action", "check");
        switch (action) {
            case "helper-begin":
                return beginHelper(ctx, req);
            case "helper-end":
                return endHelper(ctx, "lead_command");
            case "check":
            default:
                return new JSONObject().put("ok", true).put("privileges", status(ctx));
        }
    }
}
