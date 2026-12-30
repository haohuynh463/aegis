package vn.hao.phonecontrol;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.regex.Pattern;

import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;

/**
 * Trần quyền cận root không root: Trợ năng + WRITE_SECURE_SETTINGS +
 * ADB không dây nhúng trực tiếp (ghép một lần, tự nối lại, shell
 * UID 2000) thay Shizuku/Hail (Hào chốt 30/12/2026). App phụ trợ
 * chỉ giữ khi tăng quyền thật; cái trùng Aegis thì bỏ/đóng băng.
 */
public final class NearRootManager {
    private static final Pattern PACKAGE_RE =
            Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final String[] BANK_PACKAGES = {"com.VCB", "com.vnpay.bidv"};
    private static final String[] PROTECTED_PACKAGES = {
            "android", "com.android.systemui", "com.android.settings",
            "com.android.phone", "com.android.server.telecom",
            "vn.hao.phonecontrol", "moe.shizuku.privileged.api",
            "com.aistra.hail", "com.VCB", "com.vnpay.bidv"
    };

    private static AdbStream vdBridgeStream;
    private static BufferedReader vdBridgeOut;
    private static BufferedWriter vdBridgeIn;
    private static volatile String lastError = "";
    private static volatile Context appCtx;

    private NearRootManager() {}

    public static synchronized void init(Context ctx) {
        appCtx = ctx.getApplicationContext();
        AdbShellManager.init(appCtx);
    }

    /** ADB shell đang nối thật tới adbd của chính máy. */
    public static boolean adbConnected() {
        return AdbShellManager.isConnected();
    }

    /** Shell dùng được thật: đã nối ADB (uid 2000 probe lúc bind).
     *  Nhẹ để probe lặp dùng. */
    public static boolean shellReady() {
        return AdbShellManager.isConnected();
    }

    /** Đã ghép một lần (hoặc đang nối) — không cần ghép lại. */
    public static boolean adbPaired() {
        Context ctx = appCtx;
        return AdbShellManager.isConnected()
                || (ctx != null && AdbShellManager.paired(ctx));
    }

    /** Thuần đọc: không nối, không ghép, không xin quyền. */
    public static JSONObject status(Context ctx) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ceiling",
                "accessibility+write_secure_settings+adb_wireless_embedded_uid2000");
        o.put("root", false);
        o.put("adbShell", AdbShellManager.status(ctx));
        o.put("adbConnected", adbConnected());
        o.put("adbPaired", AdbShellManager.paired(ctx));
        o.put("shellReady", shellReady());
        o.put("lastError", lastError);
        boolean wifi = PrivilegeManager.wifiConnected(ctx);
        boolean writeSecure =
                PrivilegeManager.hasWriteSecureSettings(ctx);
        o.put("autoStartPrerequisites", new JSONObject()
                .put("wifiConnected", wifi)
                .put("accessibilityConnected",
                        AppState.accessibility != null)
                .put("writeSecureSettings", writeSecure)
                .put("adbPaired", AdbShellManager.paired(ctx))
                .put("bankActive", BankMode.isActive(ctx))
                .put("canAutoStart", wifi && writeSecure
                        && AdbShellManager.paired(ctx)
                        && !BankMode.isActive(ctx)));
        o.put("batteryLaw", new JSONObject()
                .put("rule", "real_privilege_but_high_battery_on_demand_then_off_freeze_restore")
                .put("permanentHelperAllowedOnlyAfterMeasurement", true)
                .put("measure", new JSONArray().put("battery_percent_per_hour")
                        .put("temperature_c").put("cpu").put("ram_rss")
                        .put("wake_locks").put("background_network"))
                .put("defaultHelperState", "off_or_frozen"));
        o.put("virusGate", new JSONObject()
                .put("requiredBeforeInstall", true)
                .put("checks", new JSONArray()
                        .put("official_source_or_reproducible_fdroid")
                        .put("sha256_file")
                        .put("signing_certificate_sha256")
                        .put("package_version")
                        .put("permissions_exported_components")
                        .put("source_license_recent_updates")
                        .put("virustotal_hash_lookup_or_scan_when_available")
                        .put("play_protect_enabled"))
                .put("suspiciousDecision", "skip_do_not_install")
                .put("apkInspectAction", "apk-inspect"));
        o.put("helpers", helperCatalog(ctx));
        o.put("limits", new JSONArray()
                .put("no_root_uid0")
                .put("no_other_app_private_data")
                .put("no_lock_screen_or_pin_bypass")
                .put("no_bank_security_bypass")
                .put("adb_wireless_off_after_reboot_until_reenabled")
                .put("one_ime_system_wide_virtual_display_ime_hide")
                .put("no_per_display_audio_mute_appops_per_package_only"));
        return o;
    }

    /** Bảng quyết định app phụ trợ: giữ/cài/bỏ kèm nguồn và giấy phép. */
    public static JSONArray helperCatalog(Context ctx) throws Exception {
        JSONArray a = new JSONArray();
        a.put(helper(ctx, "Shizuku", "moe.shizuku.privileged.api",
                "remove_after_adb_verified",
                "đã thay bằng ADB không dây nhúng trong Aegis (shell UID 2000)",
                "Google Play + GitHub RikkaApps/Shizuku", "Apache-2.0; API MIT",
                "chỉ gỡ sau khi ADB nhúng đóng/mở băng Termux kiểm chứng máy thật"));
        a.put(helper(ctx, "Tailscale", PrivilegeManager.PKG_TAILSCALE, "keep_frozen_when_idle",
                "ADB/cài đặt/chẩn đoán dự phòng, không vận hành thường trực",
                "Google Play chính thức", "proprietary client/service",
                "VPN hao pin; cần thì bật, xong ngắt"));
        a.put(helper(ctx, "Hail", "com.aistra.hail",
                "remove_after_adb_verified",
                "đóng băng đã tích hợp pm suspend qua ADB nhúng, Hail thừa",
                "GitHub aistra0528/Hail + F-Droid com.aistra.hail", "GPL-3.0-or-later",
                "chỉ gỡ sau khi ADB nhúng đóng/mở băng Termux kiểm chứng máy thật"));
        a.put(helper(ctx, "Termux", "com.termux", "install_when_wifi",
                "Linux userland/script/python/git tại máy, RUN_COMMAND cho Aegis",
                "GitHub termux/termux-app hoặc F-Droid com.termux, một nguồn duy nhất",
                "GPLv3-only, phần Apache-2.0",
                "không bản CH Play cũ; plugin cùng chữ ký/nguồn; đóng băng khi không dùng"));
        a.put(helper(ctx, "App Ops", "rikka.appops", "skip_integrated",
                "appops đã tích hợp qua Shizuku shell, app riêng chỉ thêm GUI",
                "Google Play rikka.appops", "proprietary, ads/IAP",
                "trùng quyền, thêm nền/ngân hàng rủi ro"));
        a.put(helper(ctx, "Permission Manager X", "com.mirfatif.permissionmanagerx",
                "skip_integrated", "quản lý quyền/appops trùng shell tích hợp",
                "GitHub/F-Droid", "GPL-3.0",
                "không tăng trần quyền"));
        a.put(helper(ctx, "LADB", "com.draco.ladb", "skip",
                "ADB shell tại máy trùng Shizuku, tự ghi không tương thích Shizuku",
                "GitHub tytydraco/LADB + Google Play", "license sửa đổi từ GPLv3/BSD-style",
                "Play trả phí, xung đột ADB server"));
        a.put(helper(ctx, "Bugjaeger", "eu.sisik.hackendebug", "skip",
                "ADB sang thiết bị khác, không tăng quyền máy này",
                "Google Play Roman Sisik", "proprietary, ads/premium",
                "trùng, quảng cáo, không cần"));
        a.put(helper(ctx, "IceBox", "com.catchingnow.icebox", "skip_use_hail",
                "đóng băng app trùng Hail/shell",
                "Google Play + website catchingnow", "proprietary/freemium",
                "Device Owner rủi ro; Hail mở hơn"));
        a.put(helper(ctx, "Automate", "com.llamalab.automate", "skip_duplicate",
                "flow tự động hóa trùng playbook/executor Aegis",
                "Google Play LlamaLab", "proprietary/freemium",
                "thêm Trợ năng thứ hai, ngân hàng/pin"));
        a.put(helper(ctx, "MacroDroid", "com.arlosoft.macrodroid", "skip_duplicate",
                "macro trùng playbook, Shizuku chỉ là kênh quyền đã có",
                "Google Play", "proprietary/ads/IAP",
                "thêm Trợ năng/nền, không tăng trần"));
        a.put(helper(ctx, "Agent-VScreen", "com.kilon.agentvscreen", "learn_integrate_skip_install",
                "màn hình ảo Shizuku + OCR/Set-of-Mark + timeline; học cơ chế, tích hợp vào Aegis",
                "GitHub kilolonion/agent-vscreen", "MIT; OCR Apache-2.0; detector AGPL-3.0 tùy chọn",
                "trùng virtual display/accessibility/token; signer SHA-256 phải khớp 56b14824549e698017eba907cbc3347ee3a4ba30907efbd6068ea51ff4495756 nếu xét cài"));
        a.put(helper(ctx, "Dhizuku", "com.rosan.dhizuku", "skip_activation_risk",
                "Device Owner bền qua reboot, hide/suspend/silent install qua DPM",
                "GitHub iamr0s/Dhizuku + F-Droid + Google Play", "GPL-3.0; API MIT",
                "kích hoạt thường phải xóa tài khoản/không user phụ; app có thể phát hiện Dhizuku; rủi ro ngân hàng/dữ liệu, không kích hoạt"));
        a.put(helper(ctx, "OwnDroid", "com.bintianqi.owndroid", "skip_device_owner",
                "quản lý Device Owner",
                "GitHub/F-Droid", "GPL-3.0",
                "trùng Dhizuku, rủi ro Device Owner, không tăng trần an toàn"));
        a.put(helper(ctx, "App Manager", "io.github.muntashirakon.AppManager", "install_when_wifi_optional_analyzer",
                "phân tích package/quyền/appops/component/signer/debloat qua ADB/Shizuku",
                "GitHub MuntashirAkon/AppManager + F-Droid", "GPL-3.0-or-later",
                "chỉ mở khi phân tích, đóng băng khi rảnh; virus gate trước cài"));
        a.put(helper(ctx, "Obtainium", "dev.imranr.obtainium", "install_when_wifi_optional_updates",
                "theo dõi/cập nhật app trực tiếp từ GitHub/F-Droid/nguồn phát hành",
                "GitHub ImranR98/Obtainium + F-Droid", "GPL-3.0",
                "kiểm tra nền có thể hao pin; tắt kiểm tra tự động hoặc đóng băng, virus gate từng APK"));
        a.put(helper(ctx, "SAI", "com.aefyr.sai", "skip_integrated_split_install",
                "cài split APK/APKS/XAPK",
                "GitHub Aefyr/SAI + F-Droid com.aefyr.sai.fdroid", "GPL-3.0",
                "Aegis shell pm install session đã đủ; chỉ cài dự phòng nếu split thật lỗi"));
        a.put(helper(ctx, "InstallWithOptions", "dev.zacharee1.installwithoptions", "skip_integrated_install_flags",
                "cài APK tùy chọn nâng cao qua Shizuku",
                "GitHub zacharee/InstallWithOptions", "MIT",
                "cờ cài tích hợp qua shell; downgrade/allow-test chỉ khi Hào chốt từng ca"));
        a.put(helper(ctx, "Canta", "io.github.samolego.canta", "skip_integrated_debloat",
                "gỡ bloatware không root qua Shizuku, danh sách UAD",
                "GitHub samolego/Canta + F-Droid", "LGPL-3.0",
                "gỡ app rủi ro; Aegis chỉ disable/suspend có khôi phục, không uninstall hệ thống mặc định"));
        a.put(helper(ctx, "Blocker", "com.merxury.blocker", "skip_integrated_components",
                "bật/tắt activity/service/receiver/provider",
                "GitHub/F-Droid", "Apache-2.0",
                "component op tích hợp vào Aegis; tắt component sai gây lỗi app"));
        a.put(helper(ctx, "FreezeYou/AppControlX", "com.catchingnow.icebox", "skip_use_hail",
                "đóng băng/tối ưu nền",
                "GitHub/F-Droid", "Apache-2.0/GPL-3.0 tùy app",
                "trùng Hail/shell suspend-disable; thêm nền"));
        a.put(helper(ctx, "EnforceDoze/BatStats", "com.akylas.enforcedoze", "skip_integrated_battery_ops",
                "ép Doze/thống kê pin qua Shizuku",
                "GitHub/F-Droid", "GPL-3.0",
                "battery/doze op tích hợp; ép Doze sai làm chậm thông báo/relay"));
        a.put(helper(ctx, "aShell You", "in.sunilpaulmathew.ashell", "skip_integrated_shell",
                "ADB shell tại máy qua Shizuku",
                "GitHub/F-Droid", "GPL-3.0",
                "trùng ShellService/rish/Termux"));
        a.put(helper(ctx, "AutoJs6/Operit", "org.autojs.autojs6", "learn_skip_install",
                "automation JavaScript/AI agent Shizuku",
                "GitHub", "MPL-2.0/LGPL-3.0 tùy app",
                "trùng playbook/accessibility, thêm nền/token/API key"));
        a.put(helper(ctx, "Tasker", "net.dinglisch.android.taskerm", "skip_paid_duplicate",
                "automation sâu, Shizuku/WRITE_SECURE_SETTINGS",
                "Google Play", "proprietary/paid",
                "chi tiền, trùng playbook, thêm nền/Trợ năng"));
        a.put(helper(ctx, "MT Manager", "bin.mt.plus", "skip_no_source_virus_gate",
                "APK editor/smali/sign tại máy, Shizuku Android/data",
                "website nhà phát triển, không CH Play/F-Droid", "proprietary/free+VIP",
                "không mã nguồn, nhiều bản giả/VIP unlocked; nghi ngờ thì bỏ theo cổng virus"));
        a.put(helper(ctx, "APK Explorer & Editor", "com.apk.editor", "skip_integrated_analyzer",
                "xem/sửa manifest/resources APK",
                "F-Droid/GitHub", "GPL-3.0",
                "phân tích cơ bản tích hợp apk-inspect; sửa sâu làm ở Lead/Termux có kiểm chứng"));
        return a;
    }

    private static JSONObject helper(Context ctx, String name, String pkg, String decision,
                                     String value, String source, String license,
                                     String risk) throws Exception {
        JSONObject o = new JSONObject()
                .put("name", name).put("package", pkg).put("decision", decision)
                .put("value", value).put("officialSource", source)
                .put("license", license).put("risk", risk)
                .put("installed", PrivilegeManager.isInstalled(ctx, pkg))
                .put("batteryPolicy", decision.startsWith("skip")
                        ? "do_not_install"
                        : "on_demand_off_freeze_restore_measure_before_permanent");
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(pkg,
                    android.content.pm.PackageManager
                            .MATCH_DISABLED_COMPONENTS);
            o.put("versionName", info.versionName);
            o.put("versionCode", info.getLongVersionCode());
            o.put("enabled", ctx.getPackageManager()
                    .getApplicationInfo(pkg, android.content.pm
                            .PackageManager.MATCH_DISABLED_COMPONENTS)
                    .enabled);
        } catch (Exception ignored) {}
        return o;
    }

    /** Ghép ADB một lần: thẻ xác nhận + hướng dẫn nhập mã trong
     *  Aegis. Mã ghép nối là OTP của Hào: chỉ nhập tại máy, không
     *  qua relay/log. Đã ghép thì nối lại luôn. */
    public static JSONObject requestPermission(Context ctx) throws Exception {
        init(ctx);
        if (AdbShellManager.paired(ctx) || adbConnected()) {
            JSONObject bound = bind(ctx);
            return bound.put("alreadyPaired", true);
        }
        FloatingButton.event(ctx, "needs_confirmation",
                "Cần ghép ADB một lần",
                "Cài đặt > Gỡ lỗi không dây > Ghép nối bằng mã, "
                        + "nhập mã 6 số vào Aegis",
                "Chờ bạn nhập mã ghép nối", 0, 0, 0, "", 0);
        return new JSONObject().put("ok", false)
                .put("error", "adb_pairing_required_needs_user_code")
                .put("nextActionVi", "Mở Cài đặt > Tùy chọn nhà phát "
                        + "triển > Gỡ lỗi không dây > Ghép nối thiết "
                        + "bị bằng mã ghép nối, rồi nhập IP:cổng + mã "
                        + "6 số trong thẻ bảo mật của Aegis một lần; "
                        + "sau đó Aegis tự nối lại")
                .put("nearRoot", status(ctx));
    }

    /** Ghép bằng mã Hào nhập tại máy (endpoint pair/adb-pair). */
    public static JSONObject pair(Context ctx, JSONObject req)
            throws Exception {
        init(ctx);
        if (BankMode.isActive(ctx))
            return new JSONObject().put("ok", false)
                    .put("error", "bank_mode_active_pair_blocked");
        JSONObject r = AdbShellManager.pair(ctx,
                req.optString("host", "127.0.0.1"),
                req.optInt("port", 0), req.optString("code", ""));
        if (r.optBoolean("ok", false)) {
            // Ghép xong nối luôn để kiểm chứng shell UID 2000 thật.
            JSONObject bound = bind(ctx);
            r.put("bind", bound).put("shellReady", shellReady());
            if (!bound.optBoolean("ok", false)) {
                r.put("ok", false)
                 .put("error", "adb_paired_but_connect_failed:"
                         + bound.optString("error"));
            }
        }
        return r.put("nearRoot", status(ctx));
    }

    public static synchronized JSONObject bind(Context ctx) throws Exception {
        return bind(ctx, false);
    }
    public static synchronized JSONObject bind(Context ctx,
            boolean preferUserService) throws Exception {
        long token = FloatingButton.phoneOpBegin(
                "Đang nối ADB shell", 180000);
        try { return bindInternal(ctx); }
        finally { FloatingButton.phoneOpFinished(token); }
    }
    private static synchronized JSONObject bindInternal(Context ctx)
            throws Exception {
        FloatingButton.eventIfIdle(ctx, "helper_on",
                "Đang nối ADB shell", "Shell UID 2000", "");
        init(ctx);
        if (shellReady()) {
            return new JSONObject().put("ok", true)
                    .put("alreadyBound", true).put("uid", 2000)
                    .put("nearRoot", status(ctx));
        }
        JSONObject connected;
        try {
            connected = AdbShellManager.connect(ctx, 20000);
        } catch (AdbPairingRequiredException e) {
            lastError = "adb_pairing_required_needs_user_code";
            return new JSONObject().put("ok", false)
                    .put("error", lastError)
                    .put("nearRoot", status(ctx));
        }
        if (!connected.optBoolean("ok", false)) {
            lastError = connected.optString("error", "adb_connect_failed");
            return new JSONObject().put("ok", false)
                    .put("error", lastError)
                    .put("nearRoot", status(ctx));
        }
        // Probe uid thật: nối TLS xong chưa chắc shell 2000.
        JSONObject probe = AdbShellManager.exec("id", 10000);
        boolean ok = probe.optBoolean("ok", false)
                && probe.optString("output", "").contains("uid=2000");
        if (!ok) {
            lastError = "adb_shell_uid_probe_failed:"
                    + probe.optString("output", "").trim()
                    + probe.optString("error", "");
            AdbShellManager.disconnect();
            return new JSONObject().put("ok", false)
                    .put("error", lastError)
                    .put("nearRoot", status(ctx));
        }
        lastError = "";
        return new JSONObject().put("ok", true).put("uid", 2000)
                .put("via", "adb_wireless_embedded")
                .put("probe", probe.optString("output", "").trim())
                .put("nearRoot", status(ctx));
    }

    private static synchronized JSONObject shellExec(Context ctx,
            String command, int timeoutMs) throws Exception {
        long token = FloatingButton.phoneOpBegin(
                "Đang chạy shell phụ trợ",
                Math.min(180000L, Math.max(30000L, timeoutMs + 10000L)));
        try {
            if (BankMode.isActive(ctx))
                throw new IllegalStateException(
                        "bank_mode_active_shell_blocked");
            if (!shellReady()) {
                JSONObject bound = bind(ctx);
                if (!bound.optBoolean("ok", false))
                    throw new IllegalStateException(
                            "adb_shell_unavailable:"
                                    + bound.optString("error", lastError));
            }
            try {
                return AdbShellManager.exec(command, timeoutMs);
            } catch (Exception e) {
                // Stream chết giữa lệnh: ngắt để lệnh kế nối lại;
                // KHÔNG tự chạy lại lệnh này (không biết đã chạy
                // tới đâu, tránh lặp thao tác).
                lastError = "adb_shell_exec_failed:"
                        + e.getClass().getSimpleName() + ":"
                        + e.getMessage();
                AdbShellManager.disconnect();
                throw new IllegalStateException(lastError, e);
            }
        } finally { FloatingButton.phoneOpFinished(token); }
    }

    /** Màn hình ảo qua app_process chạy bằng shell ADB (UID 2000),
     *  stream tương tác giữ stdin/stdout như Shizuku newProcess cũ. */
    private static synchronized JSONObject vdBridge(Context ctx,
            JSONObject req) throws Exception {
        boolean bridgeAlive = vdBridgeStream != null
                && !vdBridgeStream.isClosed() && shellReady();
        if (!bridgeAlive) {
            if (!shellReady()) {
                JSONObject bound = bind(ctx);
                if (!bound.optBoolean("ok", false))
                    throw new IllegalStateException(
                            "adb_shell_unavailable_for_vd:"
                                    + bound.optString("error"));
            }
            String apk = ctx.getApplicationInfo().sourceDir;
            String cmd = "unzip -p " + apk
                    + " classes.dex > /data/local/tmp/localai.dex; "
                    + "CLASSPATH=/data/local/tmp/localai.dex "
                    + "/system/bin/app_process /system/bin "
                    + "vn.hao.phonecontrol.VdBridge "
                    + "2>/data/local/tmp/vdbridge.log";
            vdBridgeStream = AdbShellManager.openShellStream(cmd);
            vdBridgeOut = new BufferedReader(new InputStreamReader(
                    vdBridgeStream.openInputStream(), "UTF-8"));
            vdBridgeIn = new BufferedWriter(new OutputStreamWriter(
                    vdBridgeStream.openOutputStream(), "UTF-8"));
        }
        vdBridgeIn.write(req.toString());
        vdBridgeIn.newLine();
        vdBridgeIn.flush();
        String line = vdBridgeOut.readLine();
        if (line == null) {
            vdBridgeStream = null;
            throw new IllegalStateException("vd_bridge_closed");
        }
        return new JSONObject(line);
    }

    public static synchronized void unbind(Context ctx) {
        try {
            if (vdBridgeStream != null) vdBridgeStream.close();
        } catch (Exception ignored) {}
        vdBridgeStream = null; vdBridgeIn = null; vdBridgeOut = null;
        AdbShellManager.disconnect();
    }
    // ---------- Đường canonical tự bật/bind shell khi việc cần ----------
    // Freeze/unfreeze cần shell UID 2000; binder chết (sau reboot/tắt
    // dev) mà chỉ báo shizuku_binder_not_alive thì Hail/Termux không
    // bao giờ đóng băng được, cleanVerified=false vĩnh viễn (0.9.113).
    // ensureShell là đường duy nhất: shell sẵn -> dùng; binder sống ->
    // bind (chưa cấp quyền thì báo cần Hào xác nhận, không tự bật
    // dialog giữa việc nền/trừ khi caller cho phép tường minh);
    // binder chết -> chỉ tự bật khi đủ Wi-Fi + Trợ năng đang nối +
    // WRITE_SECURE_SETTINGS + không ngân hàng: mở dev/ADB/Gỡ lỗi
    // Wi-Fi, mở Shizuku tiền cảnh, chạm đúng nút Start qua gỡ lỗi
    // không dây (kiểm chứng package tiền cảnh trước khi chạm), chờ
    // binder sống thật rồi bind. Thiếu điều kiện nào báo đúng điều
    // kiện đó, không giả shellReady/clean. Ai bật server thì teardown
    // của chính lượt đó ngắt bind + dừng server + khôi phục dev/ADB
    // về snapshot trước khi bật; server có từ trước thì không đụng.

    private static int getGlobalNr(Context ctx, String key) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), key, 0);
        } catch (Exception e) { return -1; }
    }

    private static boolean putGlobalNr(Context ctx, String key, int v) {
        try {
            return Settings.Global.putInt(ctx.getContentResolver(), key, v);
        } catch (Exception e) { return false; }
    }

    private static JSONObject devSnapshot(Context ctx) throws Exception {
        return new JSONObject()
                .put("dev", getGlobalNr(ctx,
                        Settings.Global.DEVELOPMENT_SETTINGS_ENABLED))
                .put("adb", getGlobalNr(ctx, Settings.Global.ADB_ENABLED))
                .put("adbWifi", getGlobalNr(ctx, "adb_wifi_enabled"));
    }

    /** Khôi phục dev/ADB/Gỡ lỗi Wi-Fi về snapshot, đọc lại thật. */
    private static boolean restoreDevSnapshot(Context ctx, JSONObject snap) {
        if (snap == null) return false;
        putGlobalNr(ctx, "adb_wifi_enabled",
                Math.max(0, snap.optInt("adbWifi", 0)));
        putGlobalNr(ctx, Settings.Global.ADB_ENABLED,
                Math.max(0, snap.optInt("adb", 0)));
        putGlobalNr(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                Math.max(0, snap.optInt("dev", 0)));
        return getGlobalNr(ctx, "adb_wifi_enabled")
                        == Math.max(0, snap.optInt("adbWifi", 0))
                && getGlobalNr(ctx, Settings.Global.ADB_ENABLED)
                        == Math.max(0, snap.optInt("adb", 0))
                && getGlobalNr(ctx,
                        Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
                        == Math.max(0, snap.optInt("dev", 0));
    }

    private static boolean aborted(
            java.util.function.BooleanSupplier abort) {
        try { return abort != null && abort.getAsBoolean(); }
        catch (Exception e) { return false; }
    }

    /** Package tiền cảnh thật qua Trợ năng; "" nếu không đọc được. */
    private static String foregroundPackage() {
        try {
            ControlAccessibilityService a11y = AppState.accessibility;
            if (a11y == null) return "";
            android.view.accessibility.AccessibilityNodeInfo root =
                    a11y.getRootInActiveWindow();
            if (root == null || root.getPackageName() == null) return "";
            return root.getPackageName().toString();
        } catch (Exception e) { return ""; }
    }

    private static boolean openForeground(Context ctx, String pkg) {
        // Check bank + startActivity nguyên tử dưới GATE chung.
        synchronized (BankMode.GATE) {
            if (BankMode.isActive(ctx)) return false;
            try {
                Intent i = ctx.getPackageManager()
                        .getLaunchIntentForPackage(pkg);
                if (i == null) return false;
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            } catch (Exception e) { return false; }
        }
    }

    private static void goHome(Context ctx) {
        if (BankMode.isActive(ctx)) return;
        try {
            Intent i = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {}
    }

    /** Chờ app lên tiền cảnh thật (package khớp) tối đa timeoutMs. */
    private static boolean waitForeground(String pkg, long timeoutMs,
            java.util.function.BooleanSupplier abort) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (aborted(abort)) return false;
            if (pkg.equals(foregroundPackage())) return true;
            try { Thread.sleep(200); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt(); return false;
            }
        }
        return pkg.equals(foregroundPackage());
    }

    /** Chạm nút trong đúng app tiền cảnh; sai package thì không chạm
     *  (tránh chạm nút cùng chữ ở app khác/Hào đang dùng). */
    private static boolean tapInApp(String pkg, String[] labels,
            java.util.function.BooleanSupplier abort) {
        ControlAccessibilityService a11y = AppState.accessibility;
        if (a11y == null) return false;
        for (String label : labels) {
            if (aborted(abort) || BankMode.isActive(a11y)) return false;
            if (!pkg.equals(foregroundPackage())) return false;
            try {
                JSONObject r = a11y.tapTextWait(label, 4000);
                if (r != null && r.optBoolean("ok")) return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private static JSONObject ensureOut(boolean ok, String error,
            boolean startedServer, String via, JSONObject snap,
            long t0) throws Exception {
        return new JSONObject().put("ok", ok).put("error", error)
                .put("startedServer", startedServer).put("via", via)
                .put("adbConnected", adbConnected())
                .put("adbPaired", adbPaired())
                .put("shellReady", shellReady())
                .put("devSnapshot", snap == null ? new JSONObject() : snap)
                .put("elapsedMs", System.currentTimeMillis() - t0);
    }

    public static JSONObject ensureShell(Context ctx, String purpose,
            boolean allowPermissionRequest,
            java.util.function.BooleanSupplier abort) throws Exception {
        synchronized (NearRootManager.class) {
            return ensureShellInternal(ctx, purpose,
                    allowPermissionRequest, abort);
        }
    }

    private static void removeTempAccessibility(Context ctx) {
        try { BankMode.setAccessibilityEnabled(ctx, false); }
        catch (Exception ignored) {}
        try {
            ControlAccessibilityService svc = AppState.accessibility;
            if (svc != null) svc.disableSelf();
        } catch (Exception ignored) {}
    }

    private static JSONObject ensureShellInternal(Context ctx,
            String purpose, boolean allowPermissionRequest,
            java.util.function.BooleanSupplier abort) throws Exception {
        boolean[] tempA11y = {false};
        JSONObject out = ensureShellAttempt(ctx, purpose,
                allowPermissionRequest, abort, tempA11y);
        out.put("tempAccessibility", tempA11y[0]);
        // Ensure fail mà đã đăng ký Trợ năng tạm: gỡ lại ngay, không
        // để Trợ năng bật ngầm sau lượt tắt/đóng băng fail. Success
        // thì teardown của caller (freeze) gỡ; phiên helper AI bật
        // giữ lại như khôi phục Trợ năng của chính Aegis.
        if (tempA11y[0] && !out.optBoolean("ok", false)
                && !aborted(abort) && !BankMode.isActive(ctx)) {
            removeTempAccessibility(ctx);
            out.put("tempAccessibilityRemoved",
                    !BankMode.isAccessibilityListed(ctx));
        }
        return out;
    }

    private static JSONObject ensureShellAttempt(Context ctx,
            String purpose, boolean allowPermissionRequest,
            java.util.function.BooleanSupplier abort,
            boolean[] tempA11y) throws Exception {
        long t0 = System.currentTimeMillis();
        long token = FloatingButton.phoneOpBegin(
                "Đang bật shell phụ trợ", 180000);
        try {
            init(ctx);
            if (BankMode.isActive(ctx))
                return ensureOut(false, "bank_mode_active_shell_blocked",
                        false, "", null, t0);
            if (aborted(abort))
                return ensureOut(false, "ensure_shell_aborted_stale",
                        false, "", null, t0);
            if (shellReady())
                return ensureOut(true, "", false, "already_bound",
                        null, t0).put("alreadyBound", true);
            if (!AdbShellManager.paired(ctx)) {
                // Chưa ghép một lần: không tự ghép mù, báo đúng
                // bước Hào nhập mã (thẻ xác nhận), không giả shell.
                JSONObject out = ensureOut(false,
                        "adb_pairing_required_needs_user_code",
                        false, "", null, t0);
                out.put("nextActionVi", "Ghép ADB một lần: Cài đặt > "
                        + "Gỡ lỗi không dây > Ghép nối bằng mã, nhập "
                        + "mã 6 số vào Aegis; sau đó tự nối lại");
                if (allowPermissionRequest) requestPermission(ctx);
                return out;
            }
            JSONArray missing = new JSONArray();
            if (!PrivilegeManager.wifiConnected(ctx))
                missing.put("wifi");
            if (!PrivilegeManager.hasWriteSecureSettings(ctx))
                missing.put("write_secure_settings");
            if (missing.length() > 0) {
                return ensureOut(false,
                        "adb_shell_cannot_auto_start:missing=" + missing,
                        false, "", null, t0)
                        .put("missing", missing)
                        .put("nextActionVi", "Cần Wi-Fi + quyền ghi "
                                + "cài đặt để tự bật Gỡ lỗi không dây "
                                + "nối ADB shell; chưa đủ nên chưa "
                                + "đóng băng được");
            }
            JSONObject snap = devSnapshot(ctx);
            boolean startedServer = snap.optInt("adbWifi", 0) == 0
                    || snap.optInt("adb", 0) == 0
                    || snap.optInt("dev", 0) == 0;
            FloatingButton.eventIfIdle(ctx, "helper_on",
                    "Đang tự nối ADB shell để " + purpose,
                    "Qua Gỡ lỗi không dây, xong khôi phục snapshot", "");
            boolean devOn = putGlobalNr(ctx,
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)
                    && putGlobalNr(ctx, Settings.Global.ADB_ENABLED, 1)
                    && putGlobalNr(ctx, "adb_wifi_enabled", 1)
                    && getGlobalNr(ctx,
                            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) == 1
                    && getGlobalNr(ctx, Settings.Global.ADB_ENABLED) == 1
                    && getGlobalNr(ctx, "adb_wifi_enabled") == 1;
            if (!devOn) {
                if (!aborted(abort)) restoreDevSnapshot(ctx, snap);
                return ensureOut(false,
                        "adb_start_dev_adb_wifi_on_failed",
                        false, "", snap, t0);
            }
            // adbd + mDNS cần vài giây sau khi bật Gỡ lỗi không
            // dây: thử nối lại tới deadline, abort/bank dừng ngay.
            JSONObject bound = null;
            long deadline = System.currentTimeMillis() + 45000;
            while (System.currentTimeMillis() < deadline) {
                if (aborted(abort) || BankMode.isActive(ctx)) break;
                bound = bind(ctx);
                if (bound.optBoolean("ok", false)) break;
                if ("adb_pairing_required_needs_user_code".equals(
                        bound.optString("error"))) break;
                try { Thread.sleep(2000); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt(); break;
                }
            }
            if (bound == null || !bound.optBoolean("ok", false)
                    || !shellReady()) {
                String err = bound == null
                        ? "ensure_shell_aborted_stale"
                        : "adb_connect_failed:"
                                + bound.optString("error", "unknown");
                JSONObject out = ensureOut(false, err,
                        startedServer, "", snap, t0);
                if (startedServer && !aborted(abort)) {
                    out.put("teardown", teardownEnsured(ctx, out,
                            abort));
                } else if (!aborted(abort)) {
                    restoreDevSnapshot(ctx, snap);
                }
                out.put("nextActionVi",
                        "ADB shell chưa nối được: kiểm tra Wi-Fi + "
                                + "Gỡ lỗi không dây còn bật, hoặc ghép "
                                + "lại một lần nếu đã thu hồi ghép nối");
                return out;
            }
            lastError = "";
            return ensureOut(true, "", startedServer,
                    startedServer ? "adb_wireless_auto_start"
                            : "adb_already_on_connect",
                    snap, t0);
        } finally { FloatingButton.phoneOpFinished(token); }
    }

    /** Ngắt ADB shell của Aegis thật (disconnect + đọc lại).
     *  adbd của hệ thống tắt theo khôi phục snapshot dev/ADB ở
     *  teardown/CleanOff, không chạm app tiền cảnh. */
    public static JSONObject stopAdbShell(Context ctx,
            java.util.function.BooleanSupplier abort) throws Exception {
        synchronized (NearRootManager.class) {
            long t0 = System.currentTimeMillis();
            if (!adbConnected())
                return new JSONObject().put("ok", true)
                        .put("alreadyStopped", true)
                        .put("adbConnected", false);
            unbind(ctx);
            long deadline = System.currentTimeMillis() + 5000;
            while (adbConnected()
                    && System.currentTimeMillis() < deadline) {
                if (aborted(abort)) break;
                try { Thread.sleep(200); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt(); break;
                }
            }
            boolean stopped = !adbConnected();
            return new JSONObject().put("ok", stopped)
                    .put("error", stopped ? ""
                            : "adb_disconnect_timeout_still_connected")
                    .put("adbConnected", adbConnected())
                    .put("elapsedMs",
                            System.currentTimeMillis() - t0);
        }
    }

    /** Teardown đúng phần ensure đã bật: ngắt ADB + khôi phục
     *  dev snapshot. ADB có từ trước (snapshot đã bật): chỉ ngắt
     *  kết nối của Aegis, không tắt dev của Hào. Abort/stale:
     *  không teardown đè lượt mới. */
    public static JSONObject teardownEnsured(Context ctx,
            JSONObject ensure,
            java.util.function.BooleanSupplier abort) throws Exception {
        synchronized (NearRootManager.class) {
            if (ensure == null
                    || !ensure.optBoolean("startedServer", false)) {
                // Không tự bật dev: vẫn ngắt kết nối shell của
                // lượt freeze để không còn shellReady ngầm.
                if (ensure != null) unbind(ctx);
                return new JSONObject().put("ok", !shellReady())
                        .put("skipped", "dev_not_started_by_ensure")
                        .put("adbConnected", adbConnected());
            }
            if (aborted(abort)) {
                return new JSONObject().put("ok", false)
                        .put("error", "teardown_skipped_stale")
                        .put("devLeftOn", true)
                        .put("adbConnected", adbConnected());
            }
            unbind(ctx);
            JSONObject stop = stopAdbShell(ctx, abort);
            JSONObject snap = ensure.optJSONObject("devSnapshot");
            boolean devRestored = snap != null
                    && restoreDevSnapshot(ctx, snap);
            boolean tempA11yRemoved = true;
            if (ensure.optBoolean("tempAccessibility", false)) {
                removeTempAccessibility(ctx);
                tempA11yRemoved =
                        !BankMode.isAccessibilityListed(ctx);
            }
            boolean connectedNow = adbConnected();
            boolean shellReadyNow = shellReady();
            JSONArray dirtyReasons = new JSONArray();
            if (connectedNow)
                dirtyReasons.put("adb_shell_still_connected");
            if (shellReadyNow)
                dirtyReasons.put("adb_shell_still_bound");
            if (!devRestored)
                dirtyReasons.put("dev_snapshot_not_restored");
            if (!tempA11yRemoved)
                dirtyReasons.put("temp_accessibility_still_listed");
            if (!stop.optBoolean("ok", false))
                dirtyReasons.put("adb_stop_failed:"
                        + stop.optString("error", "unknown"));
            boolean ok = devRestored && !shellReadyNow
                    && !connectedNow && tempA11yRemoved;
            JSONObject probe = new JSONObject()
                    .put("adbConnected", connectedNow)
                    .put("shellReady", shellReadyNow)
                    .put("devRestored", devRestored)
                    .put("tempAccessibilityRemoved", tempA11yRemoved)
                    .put("stopOk", stop.optBoolean("ok", false))
                    .put("source", "adbConnected+shellReady+devSnapshot"
                            + " readback after teardown");
            return new JSONObject().put("ok", ok)
                    .put("tempAccessibilityRemoved", tempA11yRemoved)
                    .put("dirtyReasons", dirtyReasons)
                    .put("probe", probe)
                    .put("adbConnected", connectedNow)
                    .put("error", ok ? ""
                            : "teardown_unverified:devRestored="
                                    + devRestored + " shellReady="
                                    + shellReadyNow
                                    + " adbConnected=" + connectedNow
                                    + " stopError="
                                    + stop.optString("error"))
                    .put("serverStopped", !connectedNow)
                    .put("stop", stop)
                    .put("devRestored", devRestored)
                    .put("devNow", devSnapshot(ctx));
        }
    }

    // su chỉ khi là token lệnh thật (đầu lệnh/sau ;|&()/đường dẫn /su),
    // KHÔNG khớp "pm suspend"/"unsuspend"/package chứa "su": bản cũ
    // chặn substring " su" nên mọi lệnh đóng băng "pm suspend" đều
    // fail command_denied:su dù Shizuku shell bind tốt (0.9.112).
    private static final Pattern SU_TOKEN = Pattern.compile(
            "(^|[\\s;|&()]|/)su(?=$|[\\s;|&()-])");
    // Từ đơn nguy hiểm chỉ khi đứng riêng, không khớp tên package
    // (com.format.app) hay từ dài hơn chứa nó.
    private static final Pattern DENIED_WORD = Pattern.compile(
            "(?<![A-Za-z0-9_.])(magisk|locksettings|reboot|factory|wipe|format)"
                    + "(?![A-Za-z0-9_.])");

    private static void guardCommand(String command) {
        String c = command == null ? "" : command.trim();
        String lower = c.toLowerCase();
        if (c.isEmpty() || c.length() > 4000) throw new IllegalArgumentException("bad_command");
        if (SU_TOKEN.matcher(lower).find())
            throw new IllegalArgumentException("command_denied:su");
        java.util.regex.Matcher word = DENIED_WORD.matcher(lower);
        if (word.find())
            throw new IllegalArgumentException("command_denied:" + word.group(1));
        String[] denied = {
                "rm -rf /", "rm -rf /data", "pm clear",
                "enabled_accessibility_services", "accessibility_enabled",
                "com.vcb", "com.vnpay.bidv", "moe.shizuku.privileged.api",
                "com.aistra.hail", "/data/user/0/com.vcb",
                "/data/user/0/com.vnpay.bidv", "set-device-owner",
                "set-profile-owner", "dpm remove-active-admin"
        };
        for (String d : denied) {
            if (lower.contains(d)) throw new IllegalArgumentException("command_denied:" + d.trim());
        }
    }

    public static JSONObject exec(Context ctx, JSONObject req) throws Exception {
        String command = req.optString("command", "");
        if (!req.optBoolean("allowRaw", false)) {
            return new JSONObject().put("ok", false)
                    .put("error", "raw_shell_requires_allowRaw_true_use_op_instead");
        }
        guardCommand(command);
        JSONObject resultObj = shellExec(ctx, command, req.optInt("timeoutMs", 30000));
        AppState.audit(ctx, "NEAR_ROOT_EXEC", "len=" + command.length());
        return resultObj.put("commandLength", command.length());
    }

    private static String requirePackage(String pkg) {
        if (pkg == null || !PACKAGE_RE.matcher(pkg).matches()) {
            throw new IllegalArgumentException("bad_package");
        }
        return pkg;
    }

    private static void requireUnprotected(String pkg) {
        for (String p : PROTECTED_PACKAGES) {
            if (p.equals(pkg)) throw new IllegalArgumentException("protected_package:" + pkg);
        }
    }

    /** Thao tác có cấu trúc, không cần raw shell. */
    public static JSONObject op(Context ctx, JSONObject req) throws Exception {
        String op = req.optString("op", "");
        String pkg = req.optString("package", "");
        String command;
        switch (op) {
            case "package-state":
                command = "dumpsys package " + requirePackage(pkg)
                        + " | grep -E 'versionName=|versionCode=|enabled=|suspended=|stopped=' | head -20";
                break;
            case "force-stop":
                requireUnprotected(requirePackage(pkg));
                command = "am force-stop " + pkg;
                break;
            case "disable":
                requireUnprotected(requirePackage(pkg));
                command = "pm disable-user --user 0 " + pkg;
                break;
            case "enable":
                requireUnprotected(requirePackage(pkg));
                command = "pm enable --user 0 " + pkg;
                break;
            case "suspend":
                requireUnprotected(requirePackage(pkg));
                command = "pm suspend --user 0 " + pkg;
                break;
            case "unsuspend":
                requireUnprotected(requirePackage(pkg));
                command = "pm unsuspend --user 0 " + pkg;
                break;
            case "appops-get":
                command = "cmd appops get " + requirePackage(pkg);
                break;
            case "appops-set": {
                String appOp = req.optString("appOp", "");
                String mode = req.optString("mode", "");
                if (!appOp.matches("[A-Z_]{3,64}")
                        || !mode.matches("allow|ignore|deny|default|foreground")) {
                    throw new IllegalArgumentException("bad_appops");
                }
                command = "cmd appops set " + requirePackage(pkg) + " " + appOp + " " + mode;
                break;
            }
            case "settings-get": {
                String ns = req.optString("namespace", "global");
                String key = req.optString("key", "");
                if (!ns.matches("global|secure|system") || !key.matches("[a-z0-9_]{2,80}")) {
                    throw new IllegalArgumentException("bad_settings");
                }
                command = "settings get " + ns + " " + key;
                break;
            }
            case "settings-put": {
                String ns = req.optString("namespace", "global");
                String key = req.optString("key", "");
                String value = req.optString("value", "");
                if (!ns.matches("global|secure|system") || !key.matches("[a-z0-9_]{2,80}")
                        || !value.matches("[A-Za-z0-9_.,:+-]{0,120}")) {
                    throw new IllegalArgumentException("bad_settings");
                }
                command = "settings put " + ns + " " + key + " " + value;
                break;
            }
            case "input-tap": {
                int display = req.optInt("displayId", 0);
                command = "input -d " + display + " tap "
                        + req.optInt("x", 0) + " " + req.optInt("y", 0);
                break;
            }
            case "input-swipe": {
                int display = req.optInt("displayId", 0);
                command = "input -d " + display + " swipe "
                        + req.optInt("x1", 0) + " " + req.optInt("y1", 0) + " "
                        + req.optInt("x2", 0) + " " + req.optInt("y2", 0) + " "
                        + Math.max(50, Math.min(req.optInt("durationMs", 300), 5000));
                break;
            }
            case "input-key": {
                int display = req.optInt("displayId", 0);
                String key = req.optString("key", "");
                if (!key.matches("[A-Z0-9_]{1,40}")) throw new IllegalArgumentException("bad_key");
                command = "input -d " + display + " keyevent " + key;
                break;
            }
            case "launch-display": {
                int display = req.optInt("displayId", -1);
                if (display < 0) throw new IllegalArgumentException("bad_display");
                requireUnprotected(requirePackage(pkg));
                command = "am start --display " + display
                        + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "
                        + requirePackage(pkg);
                break;
            }
            case "display-dump":
                command = "dumpsys display | grep -E 'DisplayDeviceInfo|mDisplayId|uniqueId|state=' | head -80";
                break;
            case "package-permissions":
                command = "dumpsys package " + requirePackage(pkg)
                        + " | grep -E 'requested permissions:|install permissions:|runtime permissions:|granted=true|granted=false' -A 80 | head -120";
                break;
            case "component-disable":
            case "component-enable": {
                String component = req.optString("component", "");
                if (!component.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+/[A-Za-z0-9_.$]+")) {
                    throw new IllegalArgumentException("bad_component");
                }
                String compPkg = component.substring(0, component.indexOf('/'));
                requireUnprotected(compPkg);
                command = "pm " + ("component-disable".equals(op) ? "disable" : "enable")
                        + " --user 0 " + component;
                break;
            }
            case "battery-stats":
                command = "dumpsys batterystats --charged | head -160";
                break;
            case "doze-state":
                command = "dumpsys deviceidle | grep -E 'mState=|mLightState=|Whitelist|whitelist' | head -80";
                break;
            case "doze-whitelist-add":
            case "doze-whitelist-remove":
                command = "cmd deviceidle whitelist "
                        + ("doze-whitelist-add".equals(op) ? "+" : "-")
                        + requirePackage(pkg);
                break;
            case "installer-state":
                command = "dumpsys package " + requirePackage(pkg)
                        + " | grep -E 'installerPackageName=|initiatingPackageName=|originatingPackageName=|versionName=|versionCode=' | head -20";
                break;
            case "grant-local-ai": {
                String perm = req.optString("permission", "");
                if (!perm.matches("android\\.permission\\.[A-Z_]+")) {
                    throw new IllegalArgumentException("bad_permission");
                }
                command = "pm grant vn.hao.phonecontrol " + perm;
                break;
            }
            default:
                return new JSONObject().put("ok", false).put("error", "unknown_op");
        }
        guardCommand(command);
        JSONObject resultObj = shellExec(ctx, command, req.optInt("timeoutMs", 30000));
        AppState.audit(ctx, "NEAR_ROOT_OP", op + " " + pkg);
        return resultObj.put("op", op).put("package", pkg);
    }

    public static JSONObject helperFreeze(Context ctx, JSONObject req, boolean freeze)
            throws Exception {
        long token = FloatingButton.phoneOpBegin(
                freeze ? "Đang đóng băng app phụ trợ" : "Đang mở băng app phụ trợ", 180000);
        try {
            // Một lượt đóng/mở băng tự chứa: ensure tự bật shell khi
            // binder chết, xong teardown đúng phần đã bật (không để
            // server/dev bật ngầm sau freeze). Batch nhiều package
            // dùng freezePackages để chỉ bật/tắt một lần.
            synchronized (NearRootManager.class) {
                JSONObject r = helperFreezeInternal(ctx, req, freeze,
                        false, null);
                JSONObject ensure = r.optJSONObject("ensure");
                if (ensure != null
                        && ensure.optBoolean("startedServer", false)) {
                    JSONObject td = teardownEnsured(ctx, ensure, null);
                    r.put("teardown", td);
                    if (!td.optBoolean("ok", false)
                            && r.optBoolean("ok", false)) {
                        r.put("ok", false)
                         .put("error", (freeze ? "freeze_" : "unfreeze_")
                                 + r.optString("package")
                                 + "_teardown_failed:"
                                 + td.optString("error"));
                    }
                }
                return r;
            }
        } finally { FloatingButton.phoneOpFinished(token); }
    }

    /** Đóng băng nhiều package một lượt canonical: probe trước (đã
     *  đóng băng hết thì không bật shell), ensure một lần, freeze
     *  từng package, teardown phần ensure đã bật kể cả khi freeze
     *  fail. ok chỉ khi probe đọc lại mọi package suspended/chưa cài
     *  và teardown verified. */
    public static JSONObject freezePackages(Context ctx, String[] pkgs,
            java.util.function.BooleanSupplier abort) throws Exception {
        long token = FloatingButton.phoneOpBegin(
                "Đang đóng băng app phụ trợ", 180000);
        try {
            synchronized (NearRootManager.class) {
                JSONObject results = new JSONObject();
                boolean allFrozen = true;
                for (String pkg : pkgs) {
                    JSONObject probe = packageFreezeProbe(ctx, pkg);
                    boolean frozen = AegisLogic.freezeTargetReached(
                            probe.optBoolean("verified"),
                            probe.optBoolean("installed", true),
                            probe.optBoolean("suspended"),
                            probe.optBoolean("disabled"), true)
                            && !(probe.optBoolean("installed", true)
                                    && !probe.optBoolean("stopped"));
                    if (!frozen) allFrozen = false;
                }
                if (allFrozen) {
                    for (String pkg : pkgs) {
                        results.put(pkg, new JSONObject()
                                .put("ok", true).put("frozen", true)
                                .put("alreadyInState", true)
                                .put("probe", packageFreezeProbe(ctx, pkg))
                                .put("package", pkg));
                    }
                    return new JSONObject().put("ok", true)
                            .put("error", "").put("alreadyFrozen", true)
                            .put("results", results)
                            .put("freezeClean", true);
                }
                if (aborted(abort)) {
                    return new JSONObject().put("ok", false)
                            .put("error", "freeze_aborted_stale")
                            .put("results", results)
                            .put("freezeClean", false);
                }
                JSONObject ensure = ensureShell(ctx,
                        "đóng băng Termux", false, abort);
                if (!ensure.optBoolean("ok", false)) {
                    String err = "freeze_failed:" + ensure.optString("error");
                    for (String pkg : pkgs) {
                        JSONObject probe = packageFreezeProbe(ctx, pkg);
                        results.put(pkg, new JSONObject()
                                .put("ok", AegisLogic.freezeTargetReached(
                                        probe.optBoolean("verified"),
                                        probe.optBoolean("installed", true),
                                        probe.optBoolean("suspended"),
                                        probe.optBoolean("disabled"), true))
                                .put("error", err)
                                .put("frozen", probe.optBoolean("frozen"))
                                .put("probe", probe).put("package", pkg));
                    }
                    return new JSONObject().put("ok", false)
                            .put("error", err).put("ensure", ensure)
                            .put("results", results)
                            .put("freezeClean", false);
                }
                StringBuilder err = new StringBuilder();
                try {
                    for (String pkg : pkgs) {
                        if (aborted(abort)) {
                            err.append("freeze_aborted_stale;");
                            break;
                        }
                        JSONObject r = helperFreezeInternal(ctx,
                                new JSONObject().put("package", pkg),
                                true, true, abort);
                        results.put(pkg, r);
                        if (!r.optBoolean("ok", false))
                            err.append(r.optString("error",
                                    "freeze_" + pkg + "_failed"))
                                    .append(";");
                    }
                } finally {
                    // Teardown kể cả freeze fail/abort (abort thì
                    // teardownEnsured tự bỏ qua + báo devLeftOn).
                    JSONObject td = teardownEnsured(ctx, ensure, abort);
                    if (!td.optBoolean("ok", false)
                            && !"server_not_started_by_ensure".equals(
                                    td.optString("skipped")))
                        err.append(td.optString("error",
                                "teardown_failed")).append(";");
                    results.put("_teardown", td);
                }
                boolean freezeClean = true;
                for (String pkg : pkgs) {
                    JSONObject probe = packageFreezeProbe(ctx, pkg);
                    if (!AegisLogic.freezeTargetReached(
                            probe.optBoolean("verified"),
                            probe.optBoolean("installed", true),
                            probe.optBoolean("suspended"),
                            probe.optBoolean("disabled"), true))
                        freezeClean = false;
                }
                return new JSONObject()
                        .put("ok", err.length() == 0 && freezeClean)
                        .put("error", err.toString())
                        .put("ensure", ensure).put("results", results)
                        .put("freezeClean", freezeClean);
            }
        } finally { FloatingButton.phoneOpFinished(token); }
    }
    /** Probe đóng băng bằng PackageManager (không cần shell):
     *  suspended=true hoặc disabled-user = đã đóng băng kiểm chứng. */
    public static JSONObject packageFreezeProbe(Context ctx, String pkg) {
        try {
            // MATCH_DISABLED_COMPONENTS: disabled-user vẫn đọc
            // được installed/disabled thật; flags=0 ném
            // NameNotFound làm probe báo chưa cài/frozen giả.
            android.content.pm.ApplicationInfo ai = ctx.getPackageManager()
                    .getApplicationInfo(pkg, android.content.pm
                            .PackageManager.MATCH_DISABLED_COMPONENTS);
            boolean suspended = (ai.flags
                    & android.content.pm.ApplicationInfo.FLAG_SUSPENDED) != 0;
            boolean stopped = (ai.flags
                    & android.content.pm.ApplicationInfo.FLAG_STOPPED) != 0;
            int enabledSetting = ctx.getPackageManager()
                    .getApplicationEnabledSetting(pkg);
            boolean disabled = !ai.enabled
                    || enabledSetting == android.content.pm.PackageManager
                            .COMPONENT_ENABLED_STATE_DISABLED_USER
                    || enabledSetting == android.content.pm.PackageManager
                            .COMPONENT_ENABLED_STATE_DISABLED;
            return new JSONObject().put("package", pkg)
                    .put("installed", true)
                    .put("suspended", suspended)
                    .put("stopped", stopped)
                    .put("disabled", disabled)
                    // frozen strict = suspended: disabled chưa
                    // suspended chưa đóng băng (khớp biên nhận).
                    .put("frozen", suspended)
                    .put("verified", true);
        } catch (android.content.pm.PackageManager
                .NameNotFoundException e) {
            // Chỉ NameNotFound mới là chưa cài (frozen kiểm chứng).
            try {
                return new JSONObject().put("package", pkg)
                        .put("installed", false).put("frozen", true)
                        .put("suspended", false).put("disabled", false)
                        .put("stopped", true)
                        .put("verified", true)
                        .put("detail", "not_installed");
            } catch (Exception ignored) { return new JSONObject(); }
        } catch (Exception e) {
            // Exception khác (PM chết/quyền): KHÔNG verified giả,
            // không kết luận frozen/installed từ lỗi probe.
            try {
                return new JSONObject().put("package", pkg)
                        .put("installed", false).put("frozen", false)
                        .put("suspended", false).put("disabled", false)
                        .put("stopped", false)
                        .put("verified", false)
                        .put("detail", "probe_exception:"
                                + e.getClass().getSimpleName());
            } catch (Exception ignored) { return new JSONObject(); }
        }
    }
    private static JSONObject helperFreezeInternal(Context ctx, JSONObject req,
            boolean freeze, boolean shellEnsured,
            java.util.function.BooleanSupplier abort)
            throws Exception {
        String pkg = requirePackage(req.optString("package", ""));
        requireUnprotected(pkg);
        String name = "com.aistra.hail".equals(pkg) ? "Hail"
                : "com.termux".equals(pkg) ? "Termux" : pkg;
        // Mở băng trong ngân hàng bị chặn ngay; đóng băng đã đúng
        // đích vẫn verified bằng probe bên dưới, chưa đúng đích
        // thì shell bị chặn và báo lỗi bank rõ.
        if (!freeze && BankMode.isActive(ctx)) {
            return new JSONObject().put("ok", false)
                    .put("error", "bank_mode_active_unfreeze_blocked")
                    .put("frozen", true).put("package", pkg);
        }
        FloatingButton.eventIfIdle(ctx, freeze ? "helper_off" : "helper_on",
                freeze ? "Đang đóng băng " + name : "Đang mở băng " + name,
                pkg, "");
        // Đã đúng đích thì verified bằng probe, không cần shell/Shizuku
        // (bản cũ freeze fail khi Shizuku đã tắt dù app đã đóng băng,
        // và ghi frozen=true vô điều kiện khi lệnh shell lỗi).
        JSONObject before = packageFreezeProbe(ctx, pkg);
        // Đích freeze thật là suspended (hoặc chưa cài): app chỉ
        // disabled-user chưa suspended thì vẫn phải suspend, nếu
        // không probe biên nhận báo "disabled chưa đóng băng".
        boolean already = AegisLogic.freezeTargetReached(
                before.optBoolean("verified"),
                before.optBoolean("installed", true),
                before.optBoolean("suspended"),
                before.optBoolean("disabled"), freeze)
                // Suspended mà process chưa stopped: vẫn phải
                // force-stop, chưa coi là xong.
                && !(freeze && before.optBoolean("installed", true)
                        && !before.optBoolean("stopped"));
        if (already) {
            FloatingButton.smallOp(ctx,
                    freeze ? "Đã đóng băng " + name : "Đã mở băng " + name,
                    pkg + " probe suspended=" + before.optBoolean("suspended")
                            + " disabled=" + before.optBoolean("disabled"),
                    false, 0, "Helper", "");
            return new JSONObject().put("ok", true)
                    .put("frozen", freeze).put("alreadyInState", true)
                    .put("probe", before).put("package", pkg);
        }
        // Chưa đúng đích mới cần shell: ensure canonical tự bật/bind
        // khi binder chết (đủ Wi-Fi/Trợ năng/write-secure), thiếu thì
        // lỗi đúng nguyên nhân + bước tiếp, không chạy lệnh shell
        // chắc chắn fail rồi báo generic. Batch đã ensure thì bỏ qua.
        JSONObject ensure = null;
        if (!shellEnsured) {
            ensure = ensureShell(ctx,
                    (freeze ? "đóng băng " : "mở băng ") + name,
                    false, abort);
            if (!ensure.optBoolean("ok", false)) {
                String err = (freeze ? "freeze_" : "unfreeze_") + pkg
                        + "_failed:" + ensure.optString("error");
                FloatingButton.smallOp(ctx,
                        (freeze ? "Đóng băng " : "Mở băng ") + name
                                + " bị kẹt",
                        pkg, false, 0, "Helper", err);
                return new JSONObject().put("ok", false)
                        .put("error", err)
                        .put("frozen", before.optBoolean("frozen"))
                        .put("probe", before).put("package", pkg)
                        .put("ensure", ensure);
            }
        }
        JSONObject result;
        JSONObject forceStopResult = null;
        String forceStopError = "";
        try {
            if (freeze && before.optBoolean("installed", true)) {
                // Force-stop TRƯỚC suspend: suspend trước rồi
                // force-stop có thể fail vì package đã suspended,
                // process còn sống mà vẫn báo đóng băng xong.
                try {
                    forceStopResult = op(ctx, new JSONObject()
                            .put("op", "force-stop")
                            .put("package", pkg));
                    if (!forceStopResult.optBoolean("ok", false))
                        forceStopError = "force_stop_failed:"
                                + forceStopResult.optString("error")
                                + forceStopResult.optString("output")
                                        .trim();
                } catch (Exception e) {
                    forceStopError = "force_stop_failed:"
                            + e.getClass().getSimpleName() + ":"
                            + e.getMessage();
                }
            }
            // Bank vào giữa freeze/unfreeze: dừng trước bước shell
            // tiếp theo, không enable/unsuspend trong ngân hàng.
            if (BankMode.isActive(ctx)) {
                throw new IllegalStateException(freeze
                        ? "bank_mode_active_freeze_blocked"
                        : "bank_mode_active_unfreeze_blocked");
            }
            if (!freeze && before.optBoolean("disabled")) {
                // App bị disable-user: unsuspend một mình vẫn frozen.
                // Enable trước rồi unsuspend, probe đọc lại quyết ok.
                JSONObject enableResult = op(ctx, new JSONObject()
                        .put("op", "enable").put("package", pkg));
                if (BankMode.isActive(ctx))
                    throw new IllegalStateException(
                            "bank_mode_active_unfreeze_blocked");
                result = op(ctx, new JSONObject()
                        .put("op", "unsuspend").put("package", pkg));
                result.put("enableResult", enableResult);
            } else if (freeze && before.optBoolean("suspended")) {
                // Đã suspended, chỉ thiếu force-stop ở trên.
                result = new JSONObject().put("ok", true)
                        .put("op", "suspend").put("package", pkg)
                        .put("alreadySuspended", true);
            } else {
                result = op(ctx, new JSONObject()
                        .put("op", freeze ? "suspend" : "unsuspend")
                        .put("package", pkg));
            }
            if (forceStopResult != null)
                result.put("forceStop", forceStopResult);
            if (!forceStopError.isEmpty())
                result.put("forceStopError", forceStopError);
        } catch (Exception e) {
            // Lỗi nêu đúng package + nguyên nhân thật (binder chết/
            // bank/shell), phân biệt freeze với unfreeze.
            String err = (freeze ? "freeze_" : "unfreeze_") + pkg + "_failed:"
                    + e.getClass().getSimpleName() + ":" + e.getMessage();
            FloatingButton.smallOp(ctx,
                    (freeze ? "Đóng băng " : "Mở băng ") + name + " bị kẹt",
                    pkg, false, 0, "Helper", err);
            JSONObject out = new JSONObject().put("ok", false)
                    .put("error", err)
                    .put("frozen", before.optBoolean("frozen"))
                    .put("probe", before).put("package", pkg);
            if (ensure != null) out.put("ensure", ensure);
            return out;
        }
        // Probe đọc lại tối đa ~2s: khớp đích mới ok/frozen thật.
        JSONObject after = packageFreezeProbe(ctx, pkg);
        for (int i = 0; i < 8 && !AegisLogic.freezeTargetReached(
                after.optBoolean("verified"),
                after.optBoolean("installed", true),
                after.optBoolean("suspended"),
                after.optBoolean("disabled"), freeze); i++) {
            if (!freeze && BankMode.isActive(ctx)) break;
            Thread.sleep(250);
            after = packageFreezeProbe(ctx, pkg);
        }
        boolean ok = AegisLogic.freezeTargetReached(
                after.optBoolean("verified"),
                after.optBoolean("installed", true),
                after.optBoolean("suspended"),
                after.optBoolean("disabled"), freeze)
                // Freeze app đã cài: process phải stopped thật
                // hoặc force-stop ok; force-stop fail + còn chạy
                // là chưa đóng băng xong.
                && !(freeze && after.optBoolean("installed", true)
                        && !after.optBoolean("stopped")
                        && !forceStopError.isEmpty());
        String err = ok ? "" : (freeze ? "freeze_" : "unfreeze_") + pkg + "_unverified:"
                + "suspended=" + after.optBoolean("suspended")
                + " disabled=" + after.optBoolean("disabled")
                + " stopped=" + after.optBoolean("stopped")
                + " forceStopError=" + forceStopError
                + " probeVerified=" + after.optBoolean("verified")
                + " probeDetail=" + after.optString("detail")
                + " shellOk=" + result.optBoolean("ok")
                + " shellError=" + result.optString("error")
                + " output=" + result.optString("output").trim();
        FloatingButton.smallOp(ctx,
                ok ? (freeze ? "Đã đóng băng " : "Đã mở băng ") + name
                        : (freeze ? "Đóng băng " : "Mở băng ") + name + " bị kẹt",
                pkg + " probe suspended=" + after.optBoolean("suspended"),
                false, 0, "Helper", err);
        result.put("ok", ok).put("error", err)
                .put("frozen", after.optBoolean("frozen"))
                .put("probe", after).put("package", pkg);
        if (ensure != null) result.put("ensure", ensure);
        return result;
    }

    private static String shellQuote(String value) {
        return "'" + String.valueOf(value).replace("'", "'\\''") + "'";
    }

    /** Termux RUN_COMMAND: chỉ khi đã cài cùng nguồn và được cấp quyền. */
    public static volatile String termuxBridgeResult = "";

    public static JSONObject termux(Context ctx, JSONObject req) throws Exception {
        // Return sớm (chưa cài/lỗi) chỉ gỡ token termux, không xóa lane khác.
        long token = FloatingButton.phoneOpBegin("Đang dùng Termux", 180000);
        try { return termuxInternal(ctx, req); }
        finally { FloatingButton.phoneOpFinished(token); }
    }
    private static JSONObject termuxInternal(Context ctx, JSONObject req) throws Exception {
        if (!PrivilegeManager.isInstalled(ctx, "com.termux")) {
            return new JSONObject().put("ok", false).put("error", "termux_not_installed");
        }
        String command = req.optString("command", "");
        guardCommand(command);
        FloatingButton.eventIfIdle(ctx, "helper_on", "Đang dùng Termux",
                "Chạy lệnh Linux tại máy qua RUN_COMMAND", "");
        Intent intent = new Intent("com.termux.RUN_COMMAND");
        intent.setClassName("com.termux", "com.termux.app.RunCommandService");
        intent.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash");
        intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-lc", command});
        intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home");
        intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        intent.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
        try {
            // Aegis đã được cấp com.termux.permission.RUN_COMMAND; shell UID 2000
            // không giữ được quyền dangerous này (đo thật 29/12/2026: am
            // startservice bị "Requires permission"). Thử app startService
            // trước (Trợ năng giữ proc-state persistent), shell chỉ dự phòng.
            try {
                ctx.startService(intent);
                return new JSONObject().put("ok", true).put("termuxCommandStarted", true)
                        .put("via", "app_start_service_permission_granted");
            } catch (Exception appErr) {
              try {
                ctx.startForegroundService(intent);
                return new JSONObject().put("ok", true).put("termuxCommandStarted", true)
                        .put("via", "app_start_foreground_service")
                        .put("appError", String.valueOf(appErr.getMessage()));
              } catch (Exception fgsErr) {
                // Cầu activity trong suốt của chính Aegis (có quyền RUN_COMMAND).
                termuxBridgeResult = "";
                Intent bridge = new Intent(ctx, TermuxBridgeActivity.class);
                bridge.putExtra("command", command);
                bridge.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION
                        | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
                ctx.startActivity(bridge);
                for (int i = 0; i < 30 && termuxBridgeResult.isEmpty(); i++)
                    Thread.sleep(100);
                if ("ok".equals(termuxBridgeResult)) {
                    return new JSONObject().put("ok", true)
                            .put("termuxCommandStarted", true)
                            .put("via", "aegis_transparent_bridge_activity")
                            .put("appError", String.valueOf(appErr.getMessage()));
                }
                return new JSONObject().put("ok", false)
                        .put("termuxCommandStarted", false)
                        .put("error", "termux_bridge_failed")
                        .put("appError", String.valueOf(appErr.getMessage()))
                        .put("bridgeResult", termuxBridgeResult)
                        .put("fgsError", String.valueOf(fgsErr.getMessage()));
              }
            }
        } catch (Exception e) {
            return new JSONObject().put("ok", false).put("termuxCommandStarted", false)
                    .put("error", "termux_start_failed: " + e.getMessage());
        }
    }

    /** Hail đã bỏ: đóng băng qua pm suspend ADB nhúng. */
    public static JSONObject hail(Context ctx, JSONObject req) throws Exception {
        return new JSONObject().put("ok", false)
                .put("error", "hail_removed_use_helper_freeze_adb_embedded");
    }

    /** Đọc trạng thái VD cho panel mà không tự spawn bridge/shell. */
    public static JSONObject virtualDisplayPanelStatus(Context ctx) throws Exception {
        if (BankMode.isActive(ctx)) {
            return new JSONObject().put("state", "off").put("stateVi", "Đã tắt")
                    .put("detailVi", "Ngân hàng đang mở, màn hình ảo không chạy")
                    .put("verified", true);
        }
        boolean bridgeAlive = vdBridgeStream != null
                && !vdBridgeStream.isClosed() && shellReady();
        if (bridgeAlive) {
            JSONObject st = vdBridge(ctx,
                    new JSONObject().put("action", "status"));
            int displayId = st.optInt("displayId", -1);
            if (displayId >= 0) {
                return new JSONObject().put("state", "on").put("stateVi", "Đang bật")
                        .put("detailVi", "Display " + displayId + " · "
                                + st.optInt("width", 720) + "×" + st.optInt("height", 1560))
                        .put("verified", true).put("displayId", displayId);
            }
            return new JSONObject().put("state", "off").put("stateVi", "Đã tắt")
                    .put("detailVi", "Shell/bridge đã nối, chưa có display ảo")
                    .put("verified", true);
        }
        return new JSONObject().put("state", "unknown")
                .put("stateVi", "Chưa kiểm chứng")
                .put("detailVi", "Shell/bridge chưa nối, panel không tự bật helper để kiểm tra")
                .put("verified", false);
    }

    public static JSONObject virtualDisplay(Context ctx, JSONObject req) throws Exception {
        // Token ngoài cùng của VD: bind/shellExec/op lồng bên trong xong
        // chỉ gỡ token của chúng, cờ VD giữ tới khi VD thật sự kết thúc.
        long token = FloatingButton.phoneOpBegin("Đang dùng màn hình ảo", 180000);
        try { return virtualDisplayInternal(ctx, req); }
        finally { FloatingButton.phoneOpFinished(token); }
    }
    private static JSONObject virtualDisplayInternal(Context ctx, JSONObject req) throws Exception {
        String action = req.optString("vdAction", req.optString("action", "status"));
        if ("virtual-display".equals(action)) action = "status";
        FloatingButton.eventIfIdle(ctx, "release".equals(action) ? "helper_off" : "helper_on", "release".equals(action) ? "Đang đóng màn hình ảo" : "Đang dùng màn hình ảo", action, "");
        if (!action.matches("status|create|release|launch|tap|swipe|text|key")) {
            return new JSONObject().put("ok", false)
                    .put("error", "vd_action_not_allowed:" + action);
        }
        if (!"launch".equals(action)
                && !"tap".equals(action) && !"swipe".equals(action)
                && !"text".equals(action) && !"key".equals(action)) {
            JSONObject bridgeReq = new JSONObject(req.toString());
            bridgeReq.put("action", action);
            if ("release".equals(action) && req.has("package")) {
                String pkg0 = requirePackage(req.optString("package", ""));
                try {
                    op(ctx, new JSONObject().put("op", "appops-set").put("package", pkg0)
                            .put("appOp", "PLAY_AUDIO").put("mode", "default"));
                } catch (Exception ignored) {}
            }
            return vdBridge(ctx, bridgeReq);
        }
        if ("tap".equals(action) || "swipe".equals(action) || "text".equals(action) || "key".equals(action)) {
            JSONObject st = vdBridge(ctx, new JSONObject().put("action","status"));
            int displayId = st.optInt("displayId", -1);
            if (displayId < 0) return new JSONObject().put("ok",false).put("error","vd_not_created");
            int w = Math.max(1, st.optInt("width",720)), h = Math.max(1, st.optInt("height",1560));
            String cmd;
            if ("tap".equals(action)) {
                int x = req.has("x") ? req.optInt("x") : (int)Math.round(req.optDouble("xNorm",500)*w/1000.0);
                int y = req.has("y") ? req.optInt("y") : (int)Math.round(req.optDouble("yNorm",500)*h/1000.0);
                cmd = "input -d " + displayId + " tap " + x + " " + y;
            } else if ("swipe".equals(action)) {
                int x1=(int)Math.round(req.optDouble("x1Norm",500)*w/1000.0), y1=(int)Math.round(req.optDouble("y1Norm",700)*h/1000.0);
                int x2=(int)Math.round(req.optDouble("x2Norm",500)*w/1000.0), y2=(int)Math.round(req.optDouble("y2Norm",300)*h/1000.0);
                cmd = "input -d " + displayId + " swipe " + x1+" "+y1+" "+x2+" "+y2+" "+Math.max(50,Math.min(req.optInt("durationMs",300),5000));
            } else if ("key".equals(action)) {
                String key = req.optString("key","KEYCODE_BACK").replaceAll("[^A-Z0-9_ ]","");
                cmd = "input -d " + displayId + " keyevent " + key;
            } else {
                // IME ẩn trên VD: commit text trực tiếp, không cướp bàn phím thật.
                String text = req.optString("text","").replace("'","'\\''").replace(" ","%s");
                cmd = "input -d " + displayId + " text '" + text + "'";
            }
            return shellExec(ctx, cmd, req.optInt("timeoutMs",10000)).put("displayId",displayId).put("vdInput",action);
        }
        if ("launch".equals(action)) {
            JSONObject status = vdBridge(ctx,
                    new JSONObject().put("action", "status"));
            int displayId = status.optInt("displayId", -1);
            if (displayId < 0) {
                JSONObject created = vdBridge(ctx,
                        new JSONObject(req.toString())
                                .put("action", "create"));
                displayId = created.optInt("displayId", -1);
                if (displayId < 0) return created.put("ok",false).put("error","vd_create_failed");
            }
            String pkg = requirePackage(req.optString("package", ""));
            for (String bank : BANK_PACKAGES) {
                if (bank.equals(pkg)) throw new IllegalArgumentException("bank_on_vd_blocked");
            }
            if (req.optBoolean("muteAudio", true)) {
                JSONObject mute = new JSONObject().put("op", "appops-set")
                        .put("package", pkg).put("appOp", "PLAY_AUDIO").put("mode", "deny");
                op(ctx, mute);
            }
            JSONObject launch = new JSONObject().put("op", "launch-display")
                    .put("package", pkg).put("displayId", displayId);
            return op(ctx, launch).put("displayId", displayId)
                    .put("audioMutedByAppOps", req.optBoolean("muteAudio", true));
        }
        if ("release".equals(action) && req.has("package")) {
            String pkg = requirePackage(req.optString("package", ""));
            JSONObject reset = new JSONObject().put("op", "appops-set")
                    .put("package", pkg).put("appOp", "PLAY_AUDIO").put("mode", "default");
            try { op(ctx, reset); } catch (Exception ignored) {}
        }
        return vdBridge(ctx,
                new JSONObject(req.toString()).put("action", action));
    }

    /**
     * Cổng virus tĩnh tại máy: hash file, package/version, quyền nguy hiểm,
     * signer SHA-256. Không thay VirusTotal/Play Protect; nghi ngờ thì bỏ.
     */
    public static JSONObject apkInspect(Context ctx, JSONObject req) throws Exception {
        String path = req.optString("path", "");
        File file = new File(path);
        if (!file.isFile() || file.length() <= 0 || file.length() > 512L * 1024 * 1024) {
            return new JSONObject().put("ok", false).put("error", "bad_apk_path_or_size");
        }
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) digest.update(buf, 0, n);
        }
        StringBuilder hash = new StringBuilder();
        for (byte b : digest.digest()) hash.append(String.format("%02x", b));
        int flags = PackageManager.GET_PERMISSIONS | PackageManager.GET_SIGNING_CERTIFICATES;
        PackageInfo info = ctx.getPackageManager().getPackageArchiveInfo(path, flags);
        if (info == null) {
            return new JSONObject().put("ok", false).put("error", "apk_parse_failed")
                    .put("sha256", hash.toString()).put("decision", "skip_suspicious");
        }
        JSONArray permissions = new JSONArray();
        JSONArray dangerous = new JSONArray();
        String[] danger = {"SEND_SMS", "READ_SMS", "RECEIVE_SMS", "BIND_ACCESSIBILITY_SERVICE",
                "BIND_DEVICE_ADMIN", "REQUEST_INSTALL_PACKAGES", "SYSTEM_ALERT_WINDOW",
                "QUERY_ALL_PACKAGES", "WRITE_SECURE_SETTINGS", "MANAGE_EXTERNAL_STORAGE",
                "RECORD_AUDIO", "CAMERA", "ACCESS_FINE_LOCATION", "READ_CONTACTS"};
        if (info.requestedPermissions != null) {
            for (String p : info.requestedPermissions) {
                permissions.put(p);
                for (String d : danger) if (p.endsWith(d)) dangerous.put(p);
            }
        }
        JSONArray signers = new JSONArray();
        try {
            Signature[] sigs = Build.VERSION.SDK_INT >= 28 && info.signingInfo != null
                    ? info.signingInfo.getApkContentsSigners() : info.signatures;
            if (sigs != null) {
                for (Signature sig : sigs) {
                    MessageDigest sd = MessageDigest.getInstance("SHA-256");
                    StringBuilder sh = new StringBuilder();
                    for (byte b : sd.digest(sig.toByteArray())) sh.append(String.format("%02x", b));
                    signers.put(sh.toString());
                }
            }
        } catch (Exception e) {
            signers.put("error:" + e.getClass().getSimpleName());
        }
        String expectedPackage = req.optString("expectedPackage", "");
        String expectedSha = req.optString("expectedSha256", "").toLowerCase();
        String expectedSigner = req.optString("expectedSignerSha256", "").toLowerCase();
        boolean packageOk = expectedPackage.isEmpty() || expectedPackage.equals(info.packageName);
        boolean hashOk = expectedSha.isEmpty() || expectedSha.equals(hash.toString());
        boolean signerOk = expectedSigner.isEmpty() || signers.toString().contains(expectedSigner);
        return new JSONObject().put("ok", packageOk && hashOk && signerOk)
                .put("decision", packageOk && hashOk && signerOk
                        ? "continue_virustotal_play_protect_source_check" : "skip_suspicious_mismatch")
                .put("path", path).put("sizeBytes", file.length())
                .put("sha256", hash.toString())
                .put("package", info.packageName)
                .put("versionName", info.versionName)
                .put("versionCode", info.getLongVersionCode())
                .put("permissions", permissions)
                .put("dangerousPermissions", dangerous)
                .put("signerSha256", signers)
                .put("packageOk", packageOk).put("hashOk", hashOk).put("signerOk", signerOk)
                .put("nextChecks", new JSONArray()
                        .put("virustotal_hash_lookup_or_scan_when_available")
                        .put("official_source_license_recent_updates")
                        .put("play_protect_enabled"));
    }

    public static JSONObject handle(Context ctx, JSONObject req) throws Exception {
        String action = req.optString("action", "status");
        switch (action) {
            case "status":
                return new JSONObject().put("ok", true).put("nearRoot", status(ctx));
            case "request-permission":
                return requestPermission(ctx);
            case "pair":
            case "adb-pair":
                return pair(ctx, req);
            case "bind":
                return bind(ctx, req.optBoolean("preferUserService", false));
            case "ensure-shell":
                return ensureShell(ctx,
                        req.optString("purpose", "việc cần shell"),
                        req.optBoolean("allowPermissionRequest", false),
                        null);
            case "freeze-helpers":
                return freezePackages(ctx,
                        new String[]{"com.termux"}, null);
            case "stop-adb":
            case "stop-shizuku": {
                unbind(ctx);
                JSONObject stop = stopAdbShell(ctx, null);
                return stop.put("shellReady", shellReady());
            }
            case "exec":
                return exec(ctx, req);
            case "op":
                return op(ctx, req);
            case "helper-freeze":
                return helperFreeze(ctx, req, true);
            case "helper-unfreeze":
                return helperFreeze(ctx, req, false);
            case "termux":
                return termux(ctx, req);
            case "hail":
                return hail(ctx, req);
            case "virtual-display":
                return virtualDisplay(ctx, req);
            case "apk-inspect":
                return apkInspect(ctx, req);
            default:
                return new JSONObject().put("ok", false).put("error", "unknown_action");
        }
    }
}
