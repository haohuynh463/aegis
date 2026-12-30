package vn.hao.phonecontrol;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tắt Aegis = điện thoại sạch/bình thường như chưa bật (Hào phát hiện
 * 29/12/2026: bật Aegis vào được ngân hàng, tắt thì không, vì quyền/app
 * ngầm còn nguyên; suy rộng mọi app/pin/bảo mật).
 *
 * Chuẩn khi TẮT (mọi đường: nút Bật/Tắt, Dừng khẩn cấp, lệnh Lead,
 * đối soát lúc mở app/boot khi đang tắt):
 *  - development_settings_enabled / adb_enabled / adb_wifi_enabled khôi
 *    phục đúng snapshot lúc Bật (trước Bật tắt thì tắt 0/0/0 sạch ngân
 *    hàng; Hào/Lead đã bật sẵn trước Bật thì giữ nguyên trạng thái của
 *    Hào, BankMode tự tắt khi vào ngân hàng). Emulator: không ghi
 *    adb_enabled/dev (adbd là đường harness, ghi 0 làm device offline
 *    + logcat rỗng, root cause Actions PR5 run 52669246300),
 *  - gỡ Trợ năng của chính Aegis khỏi enabled_accessibility_services
 *    + disableSelf() thật (bật lại tự đăng ký khi có WRITE_SECURE_SETTINGS),
 *  - kết thúc phiên helper không mở app tiền cảnh/chạm nút,
 *  - đóng băng Hail/Termux, đóng màn hình ảo, tắt VLM, ngắt bind Shizuku
 *    (tuần tự một làn: đóng băng trước, ngắt bind sau),
 *  - ngắt Tailscale chỉ khi Aegis đã bật nó (VPN của Hào tự bật thì giữ),
 *  - khôi phục khóa xoay theo snapshot lúc Bật, ẩn overlay/idle,
 *    thả wake lock, dừng LLM/relay/phiên (LocalAgent/ControlService).
 * Bật mới mở theo nhu cầu: bootstrap lõi + helper ensure khi việc cần.
 */
public final class CleanOffState {
    private static final String PREFS = "phone_control";
    private static final String K_CLEAN_VERIFIED = "clean_off_verified";
    private static final String K_CLEAN_AT = "clean_off_at";
    private static final String K_CLEAN_ERROR = "clean_off_last_error";
    private static final String K_ROT_ACCEL = "clean_snapshot_rotation_accel";
    private static final String K_ROT_USER = "clean_snapshot_rotation_user";
    private static final String K_ROT_HAS = "clean_snapshot_rotation_has";
    private static final String K_BOOT_TAILSCALE_ON = "bootstrap_turned_tailscale_on";
    private static final String K_BOOT_PREV_VPN = "bootstrap_prev_vpn";
    // Ownership Tailscale canonical duy nhất (0.9.115): Bootstrap,
    // PrivilegeManager, CleanOff, biên nhận dùng chung một cờ bền.
    static final String K_TS_OWNED = "tailscale_owned_by_aegis";
    static final String K_TS_PREV = "tailscale_prev_vpn_snapshot";
    static final String K_TS_PREV_HAS = "tailscale_prev_vpn_has";
    // Snapshot dev/ADB/Gỡ lỗi Wi-Fi lúc Bật (canonical duy nhất):
    // CleanOff khôi phục đúng snapshot, không tắt mù trạng thái
    // Hào/Lead đã có trước khi Bật.
    static final String K_DEV_SNAP_HAS = "clean_snapshot_dev_has";
    static final String K_DEV_SNAP_DEV = "clean_snapshot_dev";
    static final String K_DEV_SNAP_ADB = "clean_snapshot_adb";
    static final String K_DEV_SNAP_WIFI = "clean_snapshot_adb_wifi";

    /** Emulator (Actions KVM): adbd là đường điều khiển harness. */
    static boolean isEmulator() {
        try {
            String fp = Build.FINGERPRINT == null ? "" : Build.FINGERPRINT;
            String model = Build.MODEL == null ? "" : Build.MODEL;
            String product = Build.PRODUCT == null ? "" : Build.PRODUCT;
            if (fp.contains("generic") || fp.contains("emulator")
                    || fp.contains("sdk_gphone") || model.contains("Emulator")
                    || model.contains("sdk_gphone")
                    || product.contains("sdk_gphone")
                    || product.contains("emulator")) return true;
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class)
                    .invoke(null, "ro.kernel.qemu", "0");
            return "1".equals(String.valueOf(v));
        } catch (Throwable ignored) { return false; }
    }

    static boolean devSnapshotHas(Context ctx) {
        return prefs(ctx).getBoolean(K_DEV_SNAP_HAS, false);
    }

    /** Đích dev/adb/wifi sau tắt: snapshot lúc Bật, chưa có snapshot
     *  (lượt cũ) thì 0 sạch. index 0=dev 1=adb 2=adbWifi. */
    static int devTarget(Context ctx, int index) {
        SharedPreferences p = prefs(ctx);
        if (!p.getBoolean(K_DEV_SNAP_HAS, false)) return 0;
        if (index == 0) return p.getInt(K_DEV_SNAP_DEV, 0);
        if (index == 1) return p.getInt(K_DEV_SNAP_ADB, 0);
        return p.getInt(K_DEV_SNAP_WIFI, 0);
    }

    /** Dev/ADB đã ở đích snapshot chưa. Emulator luôn đạt đích phần
     *  dev/ADB (harness giữ adbd, ghi rõ emulator trong status/detail,
     *  không tuyên bố đã tắt dev trên emulator). Unknown (-1) trên
     *  máy thật = chưa đạt, không sạch giả. */
    static boolean devAtTarget(Context ctx) {
        if (isEmulator()) return true;
        return getGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
                        == devTarget(ctx, 0)
                && getGlobal(ctx, Settings.Global.ADB_ENABLED)
                        == devTarget(ctx, 1)
                && getGlobal(ctx, "adb_wifi_enabled")
                        == devTarget(ctx, 2);
    }

    static String devTargetDetail(Context ctx) {
        int dev = getGlobal(ctx,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
        int adb = getGlobal(ctx, Settings.Global.ADB_ENABLED);
        int wifi = getGlobal(ctx, "adb_wifi_enabled");
        if (isEmulator())
            return "Emulator: giữ dev/ADB cho harness (đọc thật "
                    + dev + "/" + adb + "/" + wifi
                    + "), không ghi adb_enabled kẻo device offline";
        return "Nhà phát triển/ADB/Gỡ lỗi Wi-Fi = " + dev + "/" + adb
                + "/" + wifi + ", đích snapshot lúc Bật = "
                + devTarget(ctx, 0) + "/" + devTarget(ctx, 1) + "/"
                + devTarget(ctx, 2);
    }

    /** Khôi phục dev/ADB/wifi về snapshot, đọc lại thật. Emulator
     *  không ghi (giữ adbd harness). Trả true khi ở đích. */
    private static boolean restoreDevTarget(Context app,
            StringBuilder err) {
        if (isEmulator()) return true;
        if (!putGlobal(app, "adb_wifi_enabled", devTarget(app, 2)))
            err.append("adb_wifi_restore_failed;");
        if (!putGlobal(app, Settings.Global.ADB_ENABLED,
                devTarget(app, 1)))
            err.append("adb_restore_failed;");
        if (!putGlobal(app,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                devTarget(app, 0)))
            err.append("dev_restore_failed;");
        return devAtTarget(app);
    }

    static void clearDevSnapshot(Context ctx) {
        prefs(ctx).edit().putBoolean(K_DEV_SNAP_HAS, false).apply();
    }

    /** Aegis có sở hữu lượt bật Tailscale hiện tại không (kể cả cờ
     *  legacy bootstrap/helper của bản cũ chưa teardown). */
    static boolean tailscaleOwned(Context ctx) {
        SharedPreferences p = prefs(ctx);
        return p.getBoolean(K_TS_OWNED, false)
                || (p.getBoolean(K_BOOT_TAILSCALE_ON, false)
                        && !p.getBoolean(K_BOOT_PREV_VPN, false))
                || (p.getBoolean("helper_active", false)
                        && p.getBoolean("helper_need_tailscale", false)
                        && !p.getBoolean("helper_prev_vpn", false));
    }
    static boolean tailscalePrevHas(Context ctx) {
        return prefs(ctx).getBoolean(K_TS_PREV_HAS, false);
    }
    static boolean tailscalePrevVpn(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (p.getBoolean(K_TS_PREV_HAS, false))
            return p.getBoolean(K_TS_PREV, false);
        return p.getBoolean(K_BOOT_PREV_VPN, false)
                || p.getBoolean("helper_prev_vpn", false);
    }
    static void markTailscaleOwned(Context ctx) {
        prefs(ctx).edit().putBoolean(K_TS_OWNED, true).apply();
    }
    static void clearTailscaleOwned(Context ctx) {
        prefs(ctx).edit().putBoolean(K_TS_OWNED, false)
                .putBoolean(K_BOOT_TAILSCALE_ON, false).apply();
    }
    /** Đích VPN sau tắt: owned -> tắt; không owned -> khớp prev. */
    static boolean tailscaleTargetReached(Context ctx) {
        boolean vpn = PrivilegeManager.vpnActive(ctx);
        if (tailscaleOwned(ctx)) return !vpn;
        if (tailscalePrevHas(ctx)) return vpn == tailscalePrevVpn(ctx);
        return true;
    }

    private static final ExecutorService LANE = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "aegis-clean-off");
        t.setDaemon(true);
        return t;
    });
    private static volatile boolean heavyInFlight = false;
    // Generation nguyên tử: enforce mới hơn hoặc BẬT lại (start) làm
    // heavy cũ thành stale. Heavy stale dừng trước từng bước nặng/mark,
    // không đóng băng/ngắt VPN/ghi đè trạng thái của lượt bật mới.
    // Atomic để start bump không cần khóa CleanOffState (tránh đảo khóa
    // Bootstrap<->CleanOff với enforce đang giữ khóa gọi markExternal).
    private static final AtomicInteger cleanGeneration = new AtomicInteger(0);
    private static final AtomicInteger heavyPendingGeneration = new AtomicInteger(0);
    // Thứ tự khóa duy nhất phá đảo CleanOff<->Bootstrap:
    // BootstrapManager.class -> GEN_LOCK. CleanOff KHÔNG giữ khóa
    // class ở enforce/queueHeavy/cancel (bản cũ Bootstrap.start
    // giữ Bootstrap -> cancel giữ CleanOff -> GEN_LOCK, trong khi
    // heavy giữ GEN_LOCK -> markExternal giữ Bootstrap = deadlock).
    // Generation nguyên tử + stale-check từng bước thay khóa class.
    private static final Object GEN_LOCK = new Object();

    /** Bật Aegis: hủy heavy clean-off của lượt tắt trước ngay lập tức. */
    public static void cancelHeavyOnStart() {
        synchronized (GEN_LOCK) {
            cleanGeneration.incrementAndGet();
            heavyPendingGeneration.set(0);
        }
    }

    /** Mark chỉ khi generation còn hiện tại, nguyên tử với cancel. */
    private static boolean markIfCurrent(int gen, String row,
            String state, String detail) {
        // Bootstrap trước GEN_LOCK (thứ tự duy nhất): markExternal
        // recompute giữ Bootstrap, cancel từ Bootstrap.start giữ
        // Bootstrap rồi GEN_LOCK, không còn vòng chờ.
        synchronized (BootstrapManager.class) {
            synchronized (GEN_LOCK) {
                if (stale(gen)) return false;
                BootstrapManager.markExternal(row, state, detail);
                return true;
            }
        }
    }

    /** Heavy còn thuộc lượt tắt hiện tại không. AI đã bật lại mà không
     *  còn shutdown đang chạy = lượt tắt đã bị thay thế. (Lúc mới bấm
     *  Tắt, enabled còn true trong lúc shutdownInProgress: vẫn chạy.) */
    private static boolean stale(int gen) {
        return gen != cleanGeneration.get()
                || (LocalAgent.enabled && !ShutdownReceipt.shutdownInProgress());
    }

    private CleanOffState() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Chụp trạng thái của Hào lúc Bật để Tắt khôi phục đúng (xoay màn hình). */
    public static void snapshotOnStart(Context ctx) {
        // Chụp dev/ADB/wifi của Hào lúc Bật; snapshot lượt trước
        // chưa teardown xong thì giữ prev cũ, không chụp đè trạng
        // thái Aegis đã bật trong phiên.
        if (!devSnapshotHas(ctx)) {
            prefs(ctx).edit()
                    .putBoolean(K_DEV_SNAP_HAS, true)
                    .putInt(K_DEV_SNAP_DEV, Math.max(0, getGlobal(ctx,
                            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)))
                    .putInt(K_DEV_SNAP_ADB, Math.max(0, getGlobal(ctx,
                            Settings.Global.ADB_ENABLED)))
                    .putInt(K_DEV_SNAP_WIFI, Math.max(0,
                            getGlobal(ctx, "adb_wifi_enabled")))
                    .apply();
        }
        // Chụp VPN của Hào lúc Bật để tắt khôi phục đúng; còn
        // ownership lượt trước chưa teardown thì giữ prev cũ.
        if (!tailscaleOwned(ctx)) {
            prefs(ctx).edit()
                    .putBoolean(K_TS_PREV, PrivilegeManager.vpnActive(ctx))
                    .putBoolean(K_TS_PREV_HAS, true)
                    .putBoolean(K_TS_OWNED, false).apply();
        }
        RotationGuard.Snapshot s = RotationGuard.snapshot(ctx);
        if (s == null) {
            prefs(ctx).edit().putBoolean(K_CLEAN_VERIFIED, false).apply();
            return;
        }
        prefs(ctx).edit()
                .putBoolean(K_ROT_HAS, true)
                .putInt(K_ROT_ACCEL, s.accelerometer)
                .putInt(K_ROT_USER, s.userRotation)
                .putBoolean(K_CLEAN_VERIFIED, false)
                .apply();
    }

    /** -1 = unknown, không 0 giả sạch (isDirty/clean đều coi -1
     *  là chưa sạch). */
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

    /** Termux đóng băng kiểm chứng thật (suspended hoặc chưa cài,
     *  probe verified). Disabled chưa suspended = bẩn. Hail đã bỏ. */
    static boolean freezeClean(Context ctx) {
        for (String pkg : new String[]{"com.termux"}) {
            JSONObject probe = NearRootManager.packageFreezeProbe(ctx, pkg);
            boolean ok = AegisLogic.freezeTargetReached(
                    probe.optBoolean("verified"),
                    probe.optBoolean("installed", true),
                    probe.optBoolean("suspended"),
                    probe.optBoolean("disabled"), true);
            if (!ok) return false;
        }
        return true;
    }

    /** Còn dấu vết bẩn chặn ngân hàng/app khác khi AI tắt không.
     *  Gồm freeze: helper bị mở băng sau clean thì dirty lại,
     *  cleanVerified không còn đúng. */
    public static boolean isDirty(Context ctx) {
        SharedPreferences p = prefs(ctx);
        // Probe thật mọi mục nặng: shell còn bind / VD còn / VLM còn
        // chạy sau lần clean trước thì dirty lại, cleanVerified cũ
        // không còn đúng (không tin cờ prefs một mình).
        boolean vdProbeOff = "off".equals(ShutdownReceipt
                .probeItem(ctx, "virtual_display").optString("state"));
        boolean vlmProbeOff = "off".equals(ShutdownReceipt
                .probeItem(ctx, "vlm").optString("state"));
        return !devAtTarget(ctx)
                || BankMode.isAccessibilityListed(ctx)
                || p.getBoolean("helper_active", false)
                || tailscaleOwned(ctx)
                || (tailscalePrevHas(ctx) && tailscalePrevVpn(ctx)
                        && !PrivilegeManager.vpnActive(ctx)
                        && !LocalAgent.enabled)
                || !freezeClean(ctx)
                || NearRootManager.shellReady()
                || !vdProbeOff || !vlmProbeOff
                || !p.getBoolean(K_CLEAN_VERIFIED, false);
    }

    /** Lý do bẩn đọc thật từng mục, để trạng thái/biên nhận đối
     *  chiếu được vì sao cleanVerified=false thay vì dirty=true
     *  generic. Rỗng + cờ verified + không heavy mới là sạch. */
    static JSONArray dirtyReasons(Context ctx) {
        JSONArray reasons = new JSONArray();
        SharedPreferences p = prefs(ctx);
        if (!isEmulator()) {
            int devNow = getGlobal(ctx,
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
            int adbNow = getGlobal(ctx, Settings.Global.ADB_ENABLED);
            int wifiNow = getGlobal(ctx, "adb_wifi_enabled");
            if (devNow != devTarget(ctx, 0))
                reasons.put(devTarget(ctx, 0) == 0
                        ? "development_settings_on"
                        : "development_settings_not_restored");
            if (adbNow != devTarget(ctx, 1))
                reasons.put(devTarget(ctx, 1) == 0 ? "adb_on"
                        : "adb_not_restored");
            if (wifiNow != devTarget(ctx, 2))
                reasons.put(devTarget(ctx, 2) == 0 ? "adb_wifi_on"
                        : "adb_wifi_not_restored");
        }
        if (BankMode.isAccessibilityListed(ctx))
            reasons.put("accessibility_listed");
        if (p.getBoolean("helper_active", false))
            reasons.put("helper_session_active");
        if (tailscaleOwned(ctx)) {
            reasons.put("tailscale_owned_by_aegis");
            if (PrivilegeManager.vpnActive(ctx))
                reasons.put("tailscale_still_on_owned_by_aegis");
        } else if (tailscalePrevHas(ctx) && tailscalePrevVpn(ctx)
                && !PrivilegeManager.vpnActive(ctx) && !LocalAgent.enabled)
            reasons.put("tailscale_prev_on_not_restored");
        for (String pkg : new String[]{"com.termux"}) {
            JSONObject probe = NearRootManager
                    .packageFreezeProbe(ctx, pkg);
            boolean ok = AegisLogic.freezeTargetReached(
                    probe.optBoolean("verified"),
                    probe.optBoolean("installed", true),
                    probe.optBoolean("suspended"),
                    probe.optBoolean("disabled"), true);
            if (!ok) reasons.put("not_frozen:" + pkg
                    + ":suspended=" + probe.optBoolean("suspended")
                    + ",disabled=" + probe.optBoolean("disabled")
                    + ",verified=" + probe.optBoolean("verified"));
        }
        if (NearRootManager.shellReady())
            reasons.put("adb_shell_still_connected");
        if (!"off".equals(ShutdownReceipt.probeItem(ctx,
                "virtual_display").optString("state")))
            reasons.put("virtual_display_not_off");
        if (!"off".equals(ShutdownReceipt.probeItem(ctx, "vlm")
                .optString("state")))
            reasons.put("vlm_not_off");
        if (!p.getBoolean(K_CLEAN_VERIFIED, false))
            reasons.put("clean_not_verified_yet");
        return reasons;
    }

    private static JSONObject staleLightOut(JSONObject out, int gen) {
        try {
            return out.put("ok", false)
                    .put("error", "stale_generation_light_stopped")
                    .put("staleGeneration", true)
                    .put("cleanGeneration", gen)
                    .put("cleanVerified", false)
                    .put("heavyQueued", false);
        } catch (Exception ignored) { return out; }
    }

    /**
     * Dọn sạch đồng bộ phần nhẹ (settings/Trợ năng/helper flags/xoay/overlay)
     * + xếp hàng phần nặng tuần tự (đóng băng/VD/ngắt bind/VPN).
     * Idempotent: gọi nhiều lần từ nhiều đường tắt vẫn một lần nặng.
     */
    public static JSONObject enforce(Context ctx, String source) {
        Context app = ctx.getApplicationContext();
        int gen = cleanGeneration.incrementAndGet();
        JSONObject out = new JSONObject();
        StringBuilder err = new StringBuilder();
        boolean heavyQueuedNow = false;
        try {
            // Light stale: Bật lại (cancelHeavyOnStart bump gen)
            // giữa chừng thì phần nhẹ dừng ngay, không tắt settings/
            // Trợ năng/overlay của lượt bật mới.
            if (stale(gen)) return staleLightOut(out, gen);
            boolean writeSecure = BankMode.hasWriteSecureSettings(app);
            // Freeze TRƯỚC tắt dev/ADB + gỡ Trợ năng: binder chết thì
            // đường canonical tự bật Shizuku cần cả dev/ADB/Gỡ lỗi
            // Wi-Fi LẪN Trợ năng để chạm Start. Bản cũ shell chết là
            // tắt dev + gỡ Trợ năng ngay ở light, heavy freeze fail
            // shizuku_binder_not_alive và mất luôn đường tự dựng lại
            // (0.9.113 cleanVerified=false/dirty=true vĩnh viễn).
            // Chưa đóng băng xong: hoãn cả hai xuống cuối heavy;
            // freeze fail ở heavy vẫn tắt dev + gỡ Trợ năng ở đó
            // (sạch tối đa, degraded rõ, không để bẩn ngầm).
            boolean deferDevOff = !freezeClean(app);
            if (writeSecure) {
                if (!deferDevOff) {
                    restoreDevTarget(app, err);
                    if (!BankMode.setAccessibilityEnabled(app, false))
                        err.append("accessibility_remove_failed;");
                }
            } else if (!deferDevOff && !isEmulator()) {
                err.append("no_write_secure_settings_cannot_clean;");
            }
            if (stale(gen)) return staleLightOut(out, gen);
            // Tắt thật dịch vụ Trợ năng của mình, không chỉ gỡ danh
            // sách; hoãn cùng freeze khi còn cần chạm Start/Stop.
            if (!deferDevOff) {
                try {
                    ControlAccessibilityService svc = AppState.accessibility;
                    if (svc != null) svc.disableSelf();
                } catch (Exception ignored) {}
            }
            if (stale(gen)) return staleLightOut(out, gen);
            // Phiên helper kết thúc sạch, không mở app tiền cảnh/chạm nút.
            try {
                PrivilegeManager.cleanOffHelperState(app, source);
            } catch (Exception e) {
                err.append("helper_clean_failed;");
            }
            // Ngân hàng: không để restorePending khôi phục trạng thái bẩn sau.
            BankMode.onAiOffClearRestore(app);
            // Khóa xoay: lượt tắt giữ nguyên đúng trạng thái ngay trước
            // khi tắt (biên nhận); đường dọn khác khôi phục snapshot lúc
            // Bật. Không tự đổi khóa xoay của Hào.
            if (stale(gen)) return staleLightOut(out, gen);
            SharedPreferences p = prefs(app);
            int[] rotBefore = ShutdownReceipt.rotationBeforeIfShuttingDown();
            if (rotBefore != null) {
                RotationGuard.restore(app,
                        new RotationGuard.Snapshot(rotBefore[0], rotBefore[1]));
            } else if (p.getBoolean(K_ROT_HAS, false)) {
                RotationGuard.restore(app, new RotationGuard.Snapshot(
                        p.getInt(K_ROT_ACCEL, 0), p.getInt(K_ROT_USER, 0)));
            }
            if (stale(gen)) return staleLightOut(out, gen);
            // Báo từng dòng theo kiểm chứng thật, lỗi đúng dòng.
            int devNow = getGlobal(app, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
            int adbNow = getGlobal(app, Settings.Global.ADB_ENABLED);
            int wifiNow = getGlobal(app, "adb_wifi_enabled");
            boolean devTargetOk = devAtTarget(app);
            if (!markIfCurrent(gen, "adb",
                    deferDevOff ? "stopping"
                            : devTargetOk ? "off" : "error",
                    deferDevOff
                            ? "Đóng băng helper trước (tự bật shell nếu cần), rồi khôi phục dev/ADB/Gỡ lỗi Wi-Fi về snapshot + gỡ Trợ năng"
                            : devTargetOk
                            ? devTargetDetail(app)
                            : "Chưa về snapshot: " + devTargetDetail(app)))
                return staleLightOut(out, gen);
            if (!markIfCurrent(gen, "helper",
                    prefs(app).getBoolean("helper_active", false) ? "error" : "off",
                    prefs(app).getBoolean("helper_active", false)
                            ? "Phiên helper vẫn còn cờ hoạt động" : "Phiên helper đã kết thúc (kiểm chứng thật)"))
                return staleLightOut(out, gen);
            RotationGuard.Snapshot rotNow = RotationGuard.snapshot(app);
            boolean rotOk = rotNow != null && (rotBefore != null
                    ? (rotNow.accelerometer == rotBefore[0]
                            && rotNow.userRotation == rotBefore[1])
                    : (!p.getBoolean(K_ROT_HAS, false)
                            || (rotNow.accelerometer == p.getInt(K_ROT_ACCEL, 0)
                                    && rotNow.userRotation == p.getInt(K_ROT_USER, 0))));
            if (!markIfCurrent(gen, "rotation", rotOk ? "off" : "error",
                    rotOk ? "Đã khôi phục/giữ khóa xoay của bạn: "
                                    + rotNow.accelerometer + "/" + rotNow.userRotation
                            : "Khóa xoay chưa về snapshot lúc Bật"))
                return staleLightOut(out, gen);
            boolean bankClean = devTargetOk
                    && !BankMode.isAccessibilityListed(app);
            if (!markIfCurrent(gen, "bank_clean",
                    deferDevOff ? "stopping" : bankClean ? "off" : "error",
                    deferDevOff ? "Chờ đóng băng helper xong rồi tắt dev/ADB cho sạch ngân hàng"
                            : bankClean ? "Máy sạch: dev/ADB về snapshot lúc Bật, Trợ năng đã gỡ (kiểm chứng thật)"
                            : "Chưa sạch cho ngân hàng, xem dòng ADB/Trợ năng"))
                return staleLightOut(out, gen);
            if (stale(gen)) return staleLightOut(out, gen);
            FloatingButton.stop(app);
            if (AppState.idleActive) IdleOverlay.hideCompletely(app);
            ScreenWake.release();
            boolean dirtyBeforeHeavy = isDirty(app);
            p.edit().putString(K_CLEAN_ERROR, err.toString()).apply();
            AppState.audit(app, "CLEAN_OFF", "source=" + source + " err=" + err
                    + " dev=" + getGlobal(app, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
                    + " adb=" + getGlobal(app, Settings.Global.ADB_ENABLED)
                    + " adbWifi=" + getGlobal(app, "adb_wifi_enabled")
                    + " a11yListed=" + BankMode.isAccessibilityListed(app));
            if (stale(gen)) return staleLightOut(out, gen);
            if (dirtyBeforeHeavy || err.length() > 0) {
                queueHeavy(app, source, gen);
                heavyQueuedNow = true;
            }
            else {
                // Đã sạch từ lần trước: vẫn đọc thật từng dòng, không ghi
                // cho có. Dòng nào không khớp thì degraded + heavy thật.
                boolean rowsClean = true;
                // adb_pair giữ nguyên trạng thái ghép, không tính rowsClean.
                markProbedRow(app, gen, "adb_pair", "adb_pair", "on",
                        "Ghép ADB giữ nguyên (một lần)");
                rowsClean &= markProbedRow(app, gen, "termux", "termux", "frozen",
                        "Termux đã đóng băng (suspended=true)");
                rowsClean &= markProbedRow(app, gen, "virtual_display",
                        "virtual_display", "off",
                        "Màn hình ảo đã tắt (đọc lại DisplayManager)");
                rowsClean &= markProbedRow(app, gen, "vlm", "vlm", "off",
                        "VLM đã tắt (process không chạy)");
                rowsClean &= markProbedRow(app, gen, "adb_shell", "adb_shell", "off",
                        "Đã ngắt ADB nhúng (shellReady=false)");
                if (!markIfCurrent(gen, "tailscale", "off",
                        PrivilegeManager.vpnActive(app) ? "VPN của bạn giữ nguyên" : "VPN đã tắt (kiểm chứng thật)"))
                    return staleLightOut(out, gen);
                if (rowsClean) {
                    clearDevSnapshot(app);
                    p.edit().putBoolean(K_CLEAN_VERIFIED, true)
                        .putLong(K_CLEAN_AT, System.currentTimeMillis()).apply();
                } else {
                    p.edit().putBoolean(K_CLEAN_VERIFIED, false).apply();
                    queueHeavy(app, source + "_rows_unverified", gen);
                    heavyQueuedNow = true;
                }
            }
            // ok CHỈ khi heavy đã verified thật (hoặc rowsClean
            // đọc lại khớp ngay): heavy còn xếp hàng/chạy thì
            // ok=false + heavyPending, không báo sạch giả.
            boolean heavyPendingNow = heavyQueuedNow || heavyInFlight
                    || heavyPendingGeneration.get() > 0;
            // ok/cleanVerified chỉ khi KHÔNG còn heavy pending/
            // in-flight của bất kỳ generation nào: rowsClean ngay
            // mà heavy cũ còn chạy vẫn là chưa xong thật.
            boolean verifiedNow = !heavyPendingNow
                    && p.getBoolean(K_CLEAN_VERIFIED, false)
                    && !isDirty(app);
            out.put("ok", err.length() == 0 && verifiedNow
                            && !heavyPendingNow)
                    .put("cleanVerified", verifiedNow)
                    .put("heavyPending", heavyPendingNow)
                    .put("error", err.toString())
                    .put("writeSecureSettings", writeSecure)
                    .put("developmentSettingsEnabled",
                            getGlobal(app, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED))
                    .put("adbEnabled", getGlobal(app, Settings.Global.ADB_ENABLED))
                    .put("adbWifiEnabled", getGlobal(app, "adb_wifi_enabled"))
                    .put("accessibilityListed", BankMode.isAccessibilityListed(app))
                    .put("freezeClean", freezeClean(app))
                    .put("dirtyReasons", dirtyReasons(app))
                    .put("adbConnected",
                            NearRootManager.adbConnected())
                    .put("adbPaired",
                            NearRootManager.adbPaired())
                    .put("shellReady", NearRootManager.shellReady())
                    .put("heavyQueued", heavyPendingNow);
        } catch (Exception e) {
            AppState.audit(app, "CLEAN_OFF_FAILED", e.getClass().getSimpleName());
            try { out.put("ok", false).put("error", e.getClass().getSimpleName()); }
            catch (Exception ignored) {}
        }
        return out;
    }

    /** Ghi dòng theo probe thật; true nếu khớp đích. */
    private static boolean markProbedRow(Context app, int gen,
            String rowId, String probeId,
            String wantState, String okDetail) {
        JSONObject probe = ShutdownReceipt.probeItem(app, probeId);
        String state = probe.optString("state", "unknown");
        boolean ok = wantState.equals(state)
                || ("frozen".equals(wantState) && "not_installed".equals(state))
                || ("adb_pair".equals(probeId)
                        && ("on".equals(state) || "off".equals(state)));
        if (!markIfCurrent(gen, rowId, ok ? "off" : "degraded",
                ok ? okDetail
                        : "Chưa kiểm chứng được: " + state + " · "
                                + probe.optString("detail")))
            return false;
        return ok;
    }

    /**
     * Đọc lại probe tối đa 5 giây như verifyRelease: khớp đích mới
     * mark off, chưa khớp degraded (không off giả), stale giữa chừng
     * trả -1 để heavy dừng hẳn không mark đè lượt bật mới.
     * Trả 1=off kiểm chứng, 0=degraded, -1=stale.
     */
    private static int probeRowWait(Context app, int gen, String rowId,
                                    String probeId, String wantState,
                                    String okDetail) {
        return probeRowWait(app, gen, rowId, probeId, wantState, okDetail, "");
    }
    private static int probeRowWait(Context app, int gen, String rowId,
                                    String probeId, String wantState,
                                    String okDetail, String cause) {
        JSONObject probe = null;
        for (int i = 0; i < 20; i++) {
            if (stale(gen)) return -1;
            probe = ShutdownReceipt.probeItem(app, probeId);
            String state = probe.optString("state", "unknown");
            if (wantState.equals(state)
                    || ("frozen".equals(wantState)
                            && "not_installed".equals(state))) {
                if (!markIfCurrent(gen, rowId, "off", okDetail))
                    return -1;
                return 1;
            }
            try { Thread.sleep(250); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (!markIfCurrent(gen, rowId, "degraded",
                "Chưa kiểm chứng được đã tắt: " + (probe == null ? "unknown"
                        : probe.optString("state") + " · "
                                + probe.optString("detail"))
                        + (cause == null || cause.isEmpty() ? ""
                                : " · nguyên nhân: " + cause)))
            return -1;
        return 0;
    }

    /** Phần nặng tuần tự một làn: đóng băng -> VD -> ngắt bind -> VPN.
     *  Trước TỪNG bước nặng và từng mark đều kiểm stale(gen): Tắt->Bật
     *  nhanh thì heavy cũ dừng, không đóng băng/ngắt VPN/mark đè. */
    private static void queueHeavy(Context app, String source, int gen) {
        synchronized (GEN_LOCK) {
            // Generation đã bị Bật/enforce mới thay thế trước khi
            // xếp hàng: bỏ, không hồi sinh heavy stale. Claim
            // heavyInFlight nguyên tử trong cùng khối (enforce
            // không còn khóa class nên hai lượt không cùng chạy).
            if (gen != cleanGeneration.get()) return;
            if (heavyInFlight) {
                heavyPendingGeneration.accumulateAndGet(gen, Math::max);
                return;
            }
            heavyInFlight = true;
        }
        LANE.execute(() -> {
            StringBuilder err = new StringBuilder();
            try {
                if (stale(gen)) return;
                // Đóng băng Termux canonical: freezePackages tự
                // nối ADB nhúng khi chưa nối (light hoãn khôi phục
                // dev để còn đường nối), teardown phần đã bật.
                // Dòng adb_pair chỉ báo trạng thái ghép thật.
                boolean paired0 = AdbShellManager.paired(app);
                if (!markIfCurrent(gen, "adb_pair",
                        paired0 ? "off" : "not_needed",
                        paired0 ? "Đã ghép ADB một lần · tắt Aegis không thu hồi ghép nối"
                                : "Chưa ghép ADB · không có shell để ngắt"))
                    return;
                String[] freezePkgs = {"com.termux"};
                for (String pkg : freezePkgs) {
                    String row = "termux";
                    JSONObject pkgProbe = NearRootManager
                            .packageFreezeProbe(app, pkg);
                    if (pkgProbe.optBoolean("verified")
                            && !pkgProbe.optBoolean("installed", true)) {
                        if (!markIfCurrent(gen, row, "off",
                                "Chưa cài, không có gì để đóng băng (probe NameNotFound)"))
                            return;
                    } else if (!markIfCurrent(gen, row, "stopping",
                            "Đang đóng băng qua ADB nhúng, chờ kiểm chứng suspended…")) {
                        return;
                    }
                }
                String freezeBatchErr = "";
                JSONObject freezeResults = new JSONObject();
                try {
                    if (stale(gen)) return;
                    JSONObject batch = NearRootManager.freezePackages(
                            app, freezePkgs, () -> stale(gen));
                    freezeResults = batch.optJSONObject("results");
                    if (freezeResults == null)
                        freezeResults = new JSONObject();
                    if (!batch.optBoolean("ok", false))
                        freezeBatchErr = batch.optString("error",
                                "freeze_failed");
                } catch (Exception e) {
                    freezeBatchErr = e.getClass().getSimpleName()
                            + ":" + e.getMessage();
                }
                if (stale(gen)) return;
                for (String pkg : freezePkgs) {
                    String row = "termux";
                    JSONObject pkgProbe = NearRootManager
                            .packageFreezeProbe(app, pkg);
                    if (pkgProbe.optBoolean("verified")
                            && !pkgProbe.optBoolean("installed", true))
                        continue;
                    JSONObject r = freezeResults.optJSONObject(pkg);
                    String freezeErr = r != null
                            && !r.optString("error").isEmpty()
                            ? r.optString("error") : freezeBatchErr;
                    // Off chỉ khi probe đọc lại suspended=true/
                    // not_installed, không tin ok lệnh freeze.
                    int probed = probeRowWait(app, gen, row, row,
                            "frozen",
                            "Đã đóng băng (probe suspended=true)",
                            freezeErr);
                    if (probed < 0) return;
                    if (probed == 0) err.append("freeze_unverified_")
                            .append(pkg).append(";")
                            .append(freezeErr.isEmpty() ? ""
                                    : freezeErr + ";");
                }
                if (stale(gen)) return;
                if (!markIfCurrent(gen, "virtual_display", "stopping",
                        "Đang đóng màn hình ảo, chờ kiểm chứng…")) return;
                String vdCause = "";
                try {
                    if (stale(gen)) return;
                    // Probe trước: VD đã tắt thì không bind shell/
                    // spawn bridge chỉ để release cái không tồn tại
                    // (binder chết từng làm bước này lỗi generic).
                    boolean vdOn = !"off".equals(ShutdownReceipt
                            .probeItem(app, "virtual_display")
                            .optString("state"));
                    if (vdOn) {
                        NearRootManager.virtualDisplay(app,
                                new JSONObject().put("action", "release"));
                    }
                } catch (Exception e) {
                    // Lệnh release lỗi/thiếu displayId không kết luận:
                    // probe DisplayManager bên dưới mới là bằng chứng,
                    // nguyên nhân vẫn ghi vào dòng degraded nếu probe fail.
                    vdCause = e.getClass().getSimpleName() + ":" + e.getMessage();
                }
                int vd = probeRowWait(app, gen, "virtual_display",
                        "virtual_display", "off",
                        "Màn hình ảo đã đóng (đọc lại DisplayManager)", vdCause);
                if (vd < 0) return;
                if (vd == 0) err.append("vd_release_unverified;");
                if (stale(gen)) return;
                if (!markIfCurrent(gen, "vlm", "stopping",
                        "Đang tắt VLM…")) return;
                String vlmCause = "";
                try {
                    if (stale(gen)) return;
                    LocalModel.cancelVlm(app);
                } catch (Exception e) {
                    vlmCause = e.getClass().getSimpleName() + ":" + e.getMessage();
                }
                int vlm = probeRowWait(app, gen, "vlm", "vlm", "off",
                        "VLM đã tắt (process không chạy), xóa ảnh tạm", vlmCause);
                if (vlm < 0) return;
                if (vlm == 0) err.append("vlm_off_unverified;");
                if (stale(gen)) return;
                if (!markIfCurrent(gen, "adb_shell", "stopping",
                        "Đang ngắt ADB shell…")) return;
                String unbindCause = "";
                try {
                    if (stale(gen)) return;
                    NearRootManager.unbind(app);
                } catch (Exception e) {
                    unbindCause = e.getClass().getSimpleName() + ":" + e.getMessage();
                }
                // Off chỉ khi probe shellReady=false (đã disconnect).
                int adbRow = probeRowWait(app, gen, "adb_shell",
                        "adb_shell", "off",
                        "Đã ngắt ADB shell của Aegis (shellReady=false)",
                        unbindCause);
                if (adbRow < 0) return;
                if (adbRow == 0) err.append("adb_shell_disconnect_unverified;");
                // Freeze + ngắt ADB xong mới khôi phục dev/ADB snapshot
                // + gỡ Trợ năng (light hoãn khi chưa đóng băng xong
                // để còn đường nối ADB). Freeze fail
                // cũng dọn ở đây: sạch tối đa, lỗi freeze giữ nguyên
                // trong err/cleanVerified=false, không để dev/Trợ
                // năng bật ngầm. Ghi 0 rồi đọc lại thật.
                if (stale(gen)) return;
                if (BankMode.hasWriteSecureSettings(app)) {
                    restoreDevTarget(app, err);
                    if (!BankMode.setAccessibilityEnabled(app, false))
                        err.append("accessibility_remove_failed;");
                } else if (!isEmulator()) {
                    err.append("no_write_secure_settings_cannot_clean;");
                }
                if (stale(gen)) return;
                try {
                    ControlAccessibilityService svc =
                            AppState.accessibility;
                    if (svc != null) svc.disableSelf();
                } catch (Exception ignored) {}
                if (BankMode.isAccessibilityListed(app))
                    err.append("accessibility_still_listed_readback;");
                int devNow = getGlobal(app,
                        Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
                int adbNow = getGlobal(app, Settings.Global.ADB_ENABLED);
                int wifiNow = getGlobal(app, "adb_wifi_enabled");
                boolean devOff = devAtTarget(app);
                if (!markIfCurrent(gen, "adb", devOff ? "off" : "error",
                        devOff ? devTargetDetail(app)
                                : "Chưa về snapshot sau đóng băng: "
                                        + devTargetDetail(app)))
                    return;
                boolean bankCleanNow = devOff
                        && !BankMode.isAccessibilityListed(app);
                if (!markIfCurrent(gen, "bank_clean",
                        bankCleanNow ? "off" : "error",
                        bankCleanNow ? "Máy sạch: dev/ADB về snapshot lúc Bật, Trợ năng đã gỡ (kiểm chứng thật)"
                                : "Chưa sạch cho ngân hàng, xem dòng ADB/Trợ năng"))
                    return;
                if (!devOff) err.append("dev_adb_not_at_snapshot_readback;");
                // VPN canonical: Aegis sở hữu -> ngắt + đọc lại tắt
                // thật mới xóa ownership; Hào bật sẵn -> giữ, bị tắt
                // giữa phiên thì nối lại khôi phục prev.
                if (stale(gen)) return;
                SharedPreferences p = prefs(app);
                boolean aegisTurnedVpnOn = tailscaleOwned(app);
                boolean prevVpn = tailscalePrevVpn(app);
                boolean prevHas = tailscalePrevHas(app);
                if (aegisTurnedVpnOn && PrivilegeManager.vpnActive(app)) {
                    if (stale(gen)) return;
                    try {
                        Intent i = new Intent("com.tailscale.ipn.DISCONNECT_VPN");
                        i.setPackage(PrivilegeManager.PKG_TAILSCALE);
                        app.sendBroadcast(i);
                    } catch (Throwable ignored) {}
                    for (int i = 0; i < 20 && PrivilegeManager.vpnActive(app); i++) {
                        if (stale(gen)) return;
                        try { Thread.sleep(250); }
                        catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                } else if (!aegisTurnedVpnOn && prevHas && prevVpn
                        && !PrivilegeManager.vpnActive(app)
                        && PrivilegeManager.isInstalled(app,
                                PrivilegeManager.PKG_TAILSCALE)) {
                    try {
                        Intent i = new Intent("com.tailscale.ipn.CONNECT_VPN");
                        i.setPackage(PrivilegeManager.PKG_TAILSCALE);
                        app.sendBroadcast(i);
                    } catch (Throwable ignored) {}
                    for (int i = 0; i < 20 && !PrivilegeManager.vpnActive(app); i++) {
                        if (stale(gen)) return;
                        try { Thread.sleep(250); }
                        catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
                if (stale(gen)) return;
                boolean vpnNow = PrivilegeManager.vpnActive(app);
                boolean vpnDegraded = aegisTurnedVpnOn ? vpnNow
                        : (prevHas && prevVpn && !vpnNow);
                synchronized (GEN_LOCK) {
                    if (stale(gen)) return;
                    if (aegisTurnedVpnOn && !vpnNow) clearTailscaleOwned(app);
                }
                if (!markIfCurrent(gen, "tailscale",
                        vpnDegraded ? "degraded" : "off",
                        aegisTurnedVpnOn
                                ? (vpnNow ? "Đã gửi ngắt VPN nhưng VPN vẫn còn nối (chưa kiểm chứng tắt)"
                                        : "VPN Aegis bật đã ngắt (kiểm chứng thật)")
                                : prevHas && prevVpn
                                        ? (vpnNow ? "VPN của bạn giữ nguyên/khôi phục (kiểm chứng thật)"
                                                : "VPN của bạn chưa khôi phục được")
                                        : (vpnNow ? "VPN của bạn giữ nguyên, Aegis không đụng"
                                                : "VPN đã tắt (kiểm chứng thật)")))
                    return;
                if (vpnDegraded) err.append(aegisTurnedVpnOn
                        ? "tailscale_still_on;" : "tailscale_prev_not_restored;");
                if (stale(gen)) return;
                // cleanVerified chỉ khi đọc lại thật đủ mọi mục nặng,
                // không suy từ err rỗng một mình.
                boolean clean = err.length() == 0
                        && devAtTarget(app)
                        && !BankMode.isAccessibilityListed(app)
                        && freezeClean(app)
                        && !NearRootManager.shellReady()
                        && "off".equals(ShutdownReceipt.probeItem(app,
                                "virtual_display").optString("state"))
                        && "off".equals(ShutdownReceipt.probeItem(app,
                                "vlm").optString("state"))
                        && !p.getBoolean("helper_active", false)
                        && tailscaleTargetReached(app)
                        && !tailscaleOwned(app);
                synchronized (GEN_LOCK) {
                    if (stale(gen)) return;
                    if (clean) clearDevSnapshot(app);
                    p.edit().putBoolean(K_CLEAN_VERIFIED, clean)
                            .putLong(K_CLEAN_AT,
                                    System.currentTimeMillis())
                            .putString(K_CLEAN_ERROR, err.toString())
                            .apply();
                }
                AppState.audit(app, "CLEAN_OFF_HEAVY",
                        "source=" + source + " clean=" + clean + " err=" + err);
            } finally {
                int pending;
                synchronized (GEN_LOCK) {
                    heavyInFlight = false;
                    pending = heavyPendingGeneration.getAndSet(0);
                    // Chỉ chạy pending còn là generation hiện tại;
                    // pending của lượt tắt đã bị Bật thay thế thì
                    // bỏ, không hồi sinh (quyết định nguyên tử với
                    // cancel; queueHeavy tự kiểm lại gen).
                    if (!(pending > gen
                            && pending == cleanGeneration.get()))
                        pending = 0;
                }
                if (pending > 0)
                    queueHeavy(app, source + "_pending", pending);
            }
        });
    }

    public static JSONObject status(Context ctx) throws Exception {
        SharedPreferences p = prefs(ctx);
        boolean heavyPending = heavyInFlight
                || heavyPendingGeneration.get() > 0;
        JSONArray reasons = dirtyReasons(ctx);
        boolean cleanVerified = p.getBoolean(K_CLEAN_VERIFIED, false)
                && !heavyPending && reasons.length() == 0;
        return new JSONObject()
                .put("cleanVerified", cleanVerified)
                .put("heavyPending", heavyPending)
                .put("cleanAt", p.getLong(K_CLEAN_AT, 0))
                .put("lastError", p.getString(K_CLEAN_ERROR, ""))
                .put("dirty", reasons.length() > 0 || heavyPending)
                .put("dirtyReasons", reasons)
                .put("nextActionVi", cleanVerified
                        ? "Máy sạch đã kiểm chứng"
                        : heavyPending
                        ? "Đang dọn phần nặng, chờ kiểm chứng từng mục"
                        : "Chạy CleanOff/freeze-helpers khi có Wi-Fi "
                                + "+ Trợ năng để tự bật ADB nhúng đóng "
                                + "băng, hoặc xem dirtyReasons/lastError")
                .put("heavyInFlight", heavyInFlight)
                .put("cleanGeneration", cleanGeneration.get())
                .put("developmentSettingsEnabled",
                        getGlobal(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED))
                .put("adbEnabled", getGlobal(ctx, Settings.Global.ADB_ENABLED))
                .put("adbWifiEnabled", getGlobal(ctx, "adb_wifi_enabled"))
                .put("accessibilityListed", BankMode.isAccessibilityListed(ctx))
                .put("helperActive", p.getBoolean("helper_active", false))
                .put("emulator", isEmulator())
                .put("devSnapshotHas", devSnapshotHas(ctx))
                .put("devSnapshot", new JSONObject()
                        .put("dev", devTarget(ctx, 0))
                        .put("adb", devTarget(ctx, 1))
                        .put("adbWifi", devTarget(ctx, 2)))
                .put("devAtTarget", devAtTarget(ctx))
                .put("freezeClean", freezeClean(ctx))
                .put("vpnActive", PrivilegeManager.vpnActive(ctx));
    }
}
