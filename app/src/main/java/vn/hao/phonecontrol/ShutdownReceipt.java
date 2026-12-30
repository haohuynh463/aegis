package vn.hao.phonecontrol;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.provider.Settings;
import android.view.Display;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Biên nhận tắt máy (Hào hỏi tối 29/12/2026: Aegis đã tắt thì kiểm chứng
 * helper/Wi-Fi tắt sạch bằng cách nào?).
 *
 * Đường canonical duy nhất:
 *  - Bắt đầu tắt (mọi đường: nút Tắt, Dừng khẩn cấp, lệnh Lead, thông báo):
 *    chụp {@code before} từng mục bằng đọc thật + nguồn + mốc giờ, ghi ngay
 *    biên nhận dở dang (complete=false) nguyên tử tmp->rename, rồi luồng tắt
 *    hiện có (Bootstrap/CleanOff) chạy như cũ.
 *  - Một sequencer duy nhất kiểm chứng {@code after} theo THỨ TỰ CỐ ĐỊNH
 *    dưới đây, mỗi mục có deadline: chỉ "ok" khi đọc lại khớp trạng thái
 *    đích, đọc không được = "unknown", đọc được mà không khớp = "error".
 *    Ghi lại biên nhận sau từng mục (cùng seq) để bị giết giữa chừng vẫn
 *    còn bằng chứng dở dang, không bao giờ thành "đã tắt sạch".
 *  - Khi bật: heartbeat nhẹ vào cùng file (chỉ ghi khi trạng thái đổi hoặc
 *    mỗi 5 phút, kiểm tra mỗi 60 giây). Heartbeat/biên nhận dở dang mà
 *    không có biên nhận tắt hoàn chỉnh = lần chạy trước kết thúc bất thường.
 *  - Bật lại: kiểm hash + seq, đối chiếu trạng thái thật lúc bật; thiếu
 *    biên nhận/hash sai/dở dang/seq lùi = "chưa kiểm chứng được lần tắt
 *    trước", không kết luận sạch. Mục biên nhận nói đã tắt mà nay đang bật
 *    (trước khi Aegis tự bật) = incident nêu đúng tên, chưa rõ do ai bật.
 *
 * Hash SHA-256 trên JSON canonical (khóa sắp xếp) phát hiện ghi dở/sửa tay
 * không tính lại hash; seq tăng dần + seq lưu ở prefs phát hiện lùi bản.
 * Đây là bằng chứng chống hỏng/sửa tay, không phải chữ ký chống giả mạo
 * có chủ đích (ai sửa cả file lẫn prefs và tính lại hash thì qua được).
 *
 * Wi-Fi/khóa xoay: đích là GIỮ NGUYÊN của Hào (before), không tự tắt Wi-Fi
 * hay đổi khóa xoay. Pin/nhiệt: chỉ ghi số đọc thật, không có đích.
 */
public final class ShutdownReceipt {
    private static final String PREFS = "phone_control";
    private static final String K_LAST_SEQ = "receipt_last_seq";
    private static final String K_VERDICT = "receipt_last_verdict";
    private static final String K_VERDICT_SEQ = "receipt_verdict_seq";
    private static final String FILE_NAME = "aegis-shutdown-receipt.json";
    private static final long ITEM_DEADLINE_MS = 15000;
    private static final long TOTAL_DEADLINE_MS = 120000;
    private static final long HEARTBEAT_CHECK_MS = 60000;
    private static final long HEARTBEAT_WRITE_MS = 300000;

    /** Thứ tự tắt/kiểm chứng cố định: đóng băng trước, ngắt bind sau. */
    private static final String[][] ITEMS = {
            {"termux", "Termux (đóng băng)"},
            {"adb_pair", "Ghép ADB (một lần)"},
            {"virtual_display", "Màn hình ảo"},
            {"vlm", "VLM trong RAM"},
            {"adb_shell", "ADB shell của Aegis"},
            {"tailscale_vpn", "Tailscale / VPN"},
            {"adb_wifi", "Nhà phát triển / ADB / Gỡ lỗi Wi-Fi"},
            {"accessibility", "Trợ năng của Aegis"},
            {"helper_session", "Phiên helper"},
            {"overlay", "Icon nổi / idle"},
            {"relay", "Relay / phiên mây"},
            {"llm", "LLM trong RAM"},
            {"wifi", "Wi-Fi (giữ nguyên của bạn)"},
            {"rotation", "Khóa xoay (giữ nguyên của bạn)"},
            {"battery_temp", "Pin / nhiệt"},
    };

    private static final Object LOCK = new Object();
    private static volatile boolean shutdownInProgress = false;
    private static volatile JSONObject current;      // biên nhận trong bộ nhớ
    private static volatile JSONObject lastVerdict;  // kết luận lần tắt trước
    private static volatile String lastWriteError = "";
    private static volatile boolean heartbeatRunning = false;
    private static volatile int heartbeatGeneration = 0;
    private static Thread heartbeatThread;
    private static volatile long lastHeartbeatWriteMs = 0;
    private static volatile String lastHeartbeatSignature = "";
    private static volatile boolean enabledProcessStartChecked = false;

    private ShutdownReceipt() {}

    // ---------- Đọc trạng thái thật từng mục ----------

    private static JSONObject probe(String id, String label, String state,
                                    String detail, String source, boolean readable)
            throws Exception {
        return new JSONObject().put("id", id).put("labelVi", label)
                .put("state", state).put("detail", detail).put("source", source)
                .put("readable", readable).put("atMs", System.currentTimeMillis());
    }

    private static JSONObject unknown(String id, String label, String source, Throwable e) {
        try {
            return probe(id, label, "unknown",
                    "Không đọc được: " + e.getClass().getSimpleName(), source, false);
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    private static JSONObject packageProbe(Context app, String id, String label, String pkg) {
        String source = "PackageManager.getApplicationInfo flags";
        try {
            ApplicationInfo ai = app.getPackageManager()
                    .getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS);
            boolean suspended = (ai.flags & ApplicationInfo.FLAG_SUSPENDED) != 0;
            boolean stopped = (ai.flags & ApplicationInfo.FLAG_STOPPED) != 0;
            if (suspended) return probe(id, label, "frozen",
                    "suspended=true" + (stopped ? ", stopped=true" : ""), source, true);
            if (!ai.enabled) return probe(id, label, "disabled",
                    "disabled nhưng suspended=false (chưa đóng băng)", source, true);
            return probe(id, label, "on",
                    "chưa đóng băng" + (stopped ? ", stopped=true" : ""), source, true);
        } catch (PackageManager.NameNotFoundException e) {
            try {
                return probe(id, label, "not_installed", "Chưa cài", source, true);
            } catch (Exception ignored) { return new JSONObject(); }
        } catch (Throwable e) {
            return unknown(id, label, source, e);
        }
    }

    /** Đọc thật một mục; không tự bật helper để kiểm tra, không suy đoán. */
    public static JSONObject probeItem(Context ctx, String id) {
        Context app = ctx.getApplicationContext();
        String label = labelOf(id);
        try {
            switch (id) {
                case "termux": return packageProbe(app, id, label, "com.termux");
                case "adb_pair": {
                    boolean paired = AdbShellManager.paired(app);
                    return probe(id, label, paired ? "on" : "off",
                            paired ? "Đã ghép ADB một lần (cờ ghép thật)"
                                    : "Chưa ghép ADB",
                            "AdbShellManager.paired prefs", true);
                }
                case "virtual_display": {
                    DisplayManager dm = (DisplayManager)
                            app.getSystemService(Context.DISPLAY_SERVICE);
                    if (dm == null) throw new IllegalStateException("no_display_manager");
                    int extra = 0; String found = "";
                    for (Display d : dm.getDisplays()) {
                        if (d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                            extra++;
                            if ("LocalAI-NearRoot".equals(d.getName()))
                                found = "displayId=" + d.getDisplayId();
                        }
                    }
                    return probe(id, label, found.isEmpty() ? "off" : "on",
                            found.isEmpty() ? "Không có display LocalAI-NearRoot"
                                    + " (display phụ khác: " + extra + ")"
                                    : "Còn display ảo của Aegis: " + found,
                            "DisplayManager.getDisplays name", true);
                }
                case "vlm": {
                    boolean running = LocalModel.vlmRunning();
                    return probe(id, label, running ? "on" : "off",
                            running ? "Process VLM đang chạy" : "Process VLM không chạy",
                            "LocalModel.vlmRunning process", true);
                }
                case "adb_shell": {
                    // Probe nhẹ shellReady/adbConnected (status đầy đủ
                    // dựng helperCatalog, sequencer gọi mỗi 250ms).
                    boolean bound = NearRootManager.shellReady();
                    return probe(id, label, bound ? "on" : "off",
                            "shellReady=" + bound
                                    + ", adbConnected=" + NearRootManager.adbConnected()
                                    + " (ngắt kết nối ADB của Aegis)",
                            "NearRootManager.shellReady", true);
                }
                case "tailscale_vpn": {
                    boolean vpn = PrivilegeManager.vpnActive(app);
                    SharedPreferences p = prefs(app);
                    boolean aegisOn = CleanOffState.tailscaleOwned(app);
                    return probe(id, label, vpn ? "on" : "off",
                            (vpn ? "VPN đang nối" : "VPN không nối")
                                    + ", aegisTurnedOn=" + aegisOn,
                            "ConnectivityManager TRANSPORT_VPN", true)
                            .put("aegisTurnedOn", aegisOn)
                            .put("prevVpn", CleanOffState.tailscalePrevVpn(app))
                            .put("prevHas", CleanOffState.tailscalePrevHas(app));
                }
                case "adb_wifi": {
                    // P2 0.9.115: đọc lỗi/thiếu khóa = unknown/-1,
                    // KHÔNG default 0 thành off giả. getInt không
                    // default ném SettingNotFoundException khi thiếu.
                    int dev = -1, adb = -1, wifi = -1;
                    String readError = "";
                    try {
                        dev = Settings.Global.getInt(
                                app.getContentResolver(),
                                Settings.Global
                                        .DEVELOPMENT_SETTINGS_ENABLED);
                    } catch (Throwable e) {
                        readError += "dev:" + e.getClass()
                                .getSimpleName() + ";";
                    }
                    try {
                        adb = Settings.Global.getInt(
                                app.getContentResolver(),
                                Settings.Global.ADB_ENABLED);
                    } catch (Throwable e) {
                        readError += "adb:" + e.getClass()
                                .getSimpleName() + ";";
                    }
                    try {
                        wifi = Settings.Global.getInt(
                                app.getContentResolver(),
                                "adb_wifi_enabled");
                    } catch (Throwable e) {
                        readError += "adb_wifi:" + e.getClass()
                                .getSimpleName() + ";";
                    }
                    if (!readError.isEmpty() || dev < 0 || adb < 0
                            || wifi < 0) {
                        return probe(id, label, "unknown",
                                "dev/adb/adb_wifi=" + dev + "/" + adb
                                        + "/" + wifi
                                        + " (-1=không đọc được) "
                                        + readError,
                                "Settings.Global no-default", false)
                                .put("dev", dev).put("adb", adb)
                                .put("adbWifi", wifi);
                    }
                    boolean off = dev == 0 && adb == 0 && wifi == 0;
                    return probe(id, label, off ? "off" : "on",
                            "dev/adb/adb_wifi=" + dev + "/" + adb + "/" + wifi,
                            "Settings.Global", true)
                            .put("dev", dev).put("adb", adb)
                            .put("adbWifi", wifi);
                }
                case "accessibility": {
                    boolean listed = BankMode.isAccessibilityListed(app);
                    return probe(id, label, listed ? "on" : "off",
                            "listed=" + listed + ", serviceConnected="
                                    + (AppState.accessibility != null),
                            "Settings.Secure ENABLED_ACCESSIBILITY_SERVICES", true);
                }
                case "helper_session": {
                    SharedPreferences p = prefs(app);
                    boolean active = p.getBoolean("helper_active", false);
                    return probe(id, label, active ? "on" : "off",
                            "helper_active=" + active
                                    + ", expires=" + p.getLong("helper_expires", 0),
                            "SharedPreferences helper_active", true);
                }
                case "overlay": {
                    boolean visible = FloatingButton.statusJson()
                            .optBoolean("visible", false);
                    boolean idle = AppState.idleActive || AppState.idleVisible;
                    return probe(id, label, (visible || idle) ? "on" : "off",
                            "floatingVisible=" + visible + ", idle=" + idle,
                            "FloatingButton.statusJson + AppState.idle", true);
                }
                case "relay": {
                    boolean on = AppState.sessionActive || AppState.relayConnected;
                    return probe(id, label, on ? "on" : "off",
                            "sessionActive=" + AppState.sessionActive
                                    + ", relayConnected=" + AppState.relayConnected
                                    + ", relayState=" + AppState.relayState,
                            "AppState session/relay", true);
                }
                case "llm": {
                    // Chỉ đọc process: probe chạy cả trên main thread lúc
                    // bấm Tắt/Bật, gọi HTTP health ở đó sẽ unknown oan.
                    boolean running = LocalModel.status(app)
                            .optBoolean("llmServerRunning", false);
                    return probe(id, label, running ? "on" : "off",
                            "serverProcess=" + running,
                            "LocalModel.status llmServerRunning", true);
                }
                case "wifi": {
                    WifiManager wm = (WifiManager) app.getApplicationContext()
                            .getSystemService(Context.WIFI_SERVICE);
                    if (wm == null) throw new IllegalStateException("no_wifi_manager");
                    boolean radio = wm.isWifiEnabled();
                    boolean connected = PrivilegeManager.wifiConnected(app);
                    return probe(id, label, radio ? "on" : "off",
                            "radio=" + (radio ? "on" : "off")
                                    + ", connected=" + connected,
                            "WifiManager.isWifiEnabled + ConnectivityManager", true)
                            .put("radioOn", radio).put("connected", connected);
                }
                case "rotation": {
                    RotationGuard.Snapshot s = RotationGuard.snapshot(app);
                    if (s == null) throw new IllegalStateException("rotation_unreadable");
                    return probe(id, label, s.accelerometer == 0 ? "locked" : "unlocked",
                            "accelerometer=" + s.accelerometer
                                    + ", userRotation=" + s.userRotation,
                            "Settings.System accelerometer/user_rotation", true)
                            .put("accelerometer", s.accelerometer)
                            .put("userRotation", s.userRotation);
                }
                case "battery_temp": {
                    Intent batt = app.registerReceiver(null,
                            new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (batt == null) throw new IllegalStateException("no_battery_intent");
                    int level = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    int tempTenths = batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
                    if (level < 0 || scale <= 0)
                        throw new IllegalStateException("battery_level_unreadable");
                    int percent = level * 100 / scale;
                    return probe(id, label, "recorded",
                            "pin=" + percent + "%, nhiệt="
                                    + (tempTenths >= 0 ? (tempTenths / 10) + "."
                                            + Math.abs(tempTenths % 10) + "°C" : "không đọc được"),
                            "ACTION_BATTERY_CHANGED sticky intent", true)
                            .put("batteryPercent", percent)
                            .put("temperatureTenthsC", tempTenths);
                }
                default:
                    return unknown(id, label, "unknown_item",
                            new IllegalArgumentException(id));
            }
        } catch (Throwable e) {
            return unknown(id, label, "probe:" + id, e);
        }
    }

    private static String labelOf(String id) {
        for (String[] it : ITEMS) if (it[0].equals(id)) return it[1];
        return id;
    }

    private static JSONArray probeAll(Context app) throws Exception {
        JSONArray arr = new JSONArray();
        for (String[] it : ITEMS) arr.put(probeItem(app, it[0]));
        return arr;
    }

    private static JSONObject itemById(JSONArray arr, String id) {
        if (arr == null) return null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    /**
     * So after với đích: "ok" khớp, "error" đọc được mà không khớp,
     * "unknown" không đọc được. Không bao giờ suy unknown thành ok.
     */
    static String targetResult(String id, JSONObject before, JSONObject after) {
        if (after == null || !after.optBoolean("readable", false)) return "unknown";
        String state = after.optString("state", "unknown");
        switch (id) {
            case "termux":
                return ("frozen".equals(state) || "not_installed".equals(state))
                        ? "ok" : "error";
            case "adb_pair":
                // Ghép ADB một lần giữ nguyên khi tắt, không thu hồi.
                return ("on".equals(state) || "off".equals(state))
                        ? "ok" : "error";
            case "virtual_display":
            case "vlm":
            case "adb_shell":
            case "adb_wifi":
            case "accessibility":
            case "helper_session":
            case "overlay":
            case "relay":
            case "llm":
                return "off".equals(state) ? "ok" : "error";
            case "tailscale_vpn":
                if (before != null && before.optBoolean("aegisTurnedOn", false))
                    return "off".equals(state) ? "ok" : "error";
                // VPN của Hào: giữ nguyên trạng thái before.
                return before != null && state.equals(before.optString("state"))
                        ? "ok" : "error";
            case "wifi":
                return before != null && after.optBoolean("radioOn")
                        == before.optBoolean("radioOn") ? "ok" : "error";
            case "rotation":
                return before != null
                        && after.optInt("accelerometer", -1)
                                == before.optInt("accelerometer", -2)
                        && after.optInt("userRotation", -1)
                                == before.optInt("userRotation", -2)
                        ? "ok" : "error";
            case "battery_temp":
                return "recorded".equals(state) ? "ok" : "unknown";
            default:
                return "unknown";
        }
    }

    // ---------- Ghi bền nguyên tử + hash + seq ----------

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static File receiptFile(Context ctx) {
        return new File(ctx.getFilesDir(), FILE_NAME);
    }

    /** JSON canonical: khóa sắp xếp đệ quy, số nguyên không phần thập phân. */
    static String canonical(Object v) throws Exception {
        if (v == null || v == JSONObject.NULL) return "null";
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            List<String> keys = new ArrayList<>();
            Iterator<String> it = o.keys();
            while (it.hasNext()) keys.add(it.next());
            Collections.sort(keys);
            StringBuilder sb = new StringBuilder("{");
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(JSONObject.quote(keys.get(i))).append(':')
                        .append(canonical(o.get(keys.get(i))));
            }
            return sb.append('}').toString();
        }
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < a.length(); i++) {
                if (i > 0) sb.append(',');
                sb.append(canonical(a.get(i)));
            }
            return sb.append(']').toString();
        }
        if (v instanceof Boolean) return v.toString();
        if (v instanceof Number) return Long.toString(((Number) v).longValue());
        return JSONObject.quote(String.valueOf(v));
    }

    static String sha256Hex(String s) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** Hash nội dung không gồm trường hash. */
    static String contentHash(JSONObject receipt) throws Exception {
        JSONObject copy = new JSONObject(receipt.toString());
        copy.remove("hash");
        return sha256Hex(canonical(copy));
    }

    static boolean hashMatches(JSONObject receipt) {
        try {
            String stored = receipt.optString("hash", "");
            return !stored.isEmpty() && stored.equals(contentHash(receipt));
        } catch (Throwable e) {
            return false;
        }
    }

    private static long nextSeq(Context app) {
        long fromPrefs = prefs(app).getLong(K_LAST_SEQ, 0);
        long fromFile = 0;
        try {
            JSONObject f = readFile(app);
            if (f != null) fromFile = f.optLong("seq", 0);
        } catch (Exception ignored) {}
        return Math.max(fromPrefs, fromFile) + 1;
    }

    private static JSONObject readFile(Context app) throws Exception {
        File f = receiptFile(app);
        if (!f.exists()) return null;
        byte[] bytes;
        try (FileInputStream in = new FileInputStream(f)) {
            bytes = new byte[(int) f.length()];
            int off = 0;
            while (off < bytes.length) {
                int n = in.read(bytes, off, bytes.length - off);
                if (n < 0) break;
                off += n;
            }
        }
        return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
    }

    /**
     * Ghi nguyên tử: tmp cùng thư mục -> fsync -> rename -> đọc lại kiểm
     * hash. Trả false + lastWriteError nếu bất kỳ bước nào hỏng; nơi gọi
     * phải coi là chưa kiểm chứng, không báo sạch.
     */
    private static boolean writeAtomic(Context app, JSONObject receipt) {
        synchronized (LOCK) {
            try {
                receipt.put("hash", contentHash(receipt));
                File target = receiptFile(app);
                // tmp duy nhất theo thread: ghi đồng thời không
                // truncate tmp của nhau (LOCK đã giữ, vẫn phòng
                // đường ghi ngoài LOCK sau này).
                File tmp = new File(app.getFilesDir(), FILE_NAME
                        + ".tmp" + Thread.currentThread().getId()
                        + "-" + System.nanoTime());
                byte[] bytes = receipt.toString().getBytes(StandardCharsets.UTF_8);
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(bytes);
                    out.flush();
                    out.getFD().sync();
                }
                if (!tmp.renameTo(target))
                    throw new IllegalStateException("rename_failed");
                // fsync thư mục: rename bền qua mất điện.
                FloatingButton.fsyncDir(target.getParentFile());
                JSONObject back = readFile(app);
                if (back == null || !hashMatches(back)
                        || back.optLong("seq", -1) != receipt.optLong("seq", -2))
                    throw new IllegalStateException("readback_hash_mismatch");
                prefs(app).edit().putLong(K_LAST_SEQ, receipt.optLong("seq", 0)).commit();
                current = receipt;
                lastWriteError = "";
                return true;
            } catch (Throwable e) {
                lastWriteError = e.getClass().getSimpleName() + ": " + e.getMessage();
                AppState.audit(app, "SHUTDOWN_RECEIPT_WRITE_FAILED", lastWriteError);
                return false;
            }
        }
    }

    // ---------- Luồng tắt ----------

    public static boolean shutdownInProgress() { return shutdownInProgress; }

    /** Khóa xoay before của lượt tắt đang chạy, để CleanOff giữ nguyên đúng
     *  trạng thái ngay trước khi tắt thay vì snapshot lúc Bật. */
    public static int[] rotationBeforeIfShuttingDown() {
        if (!shutdownInProgress || current == null) return null;
        JSONObject rot = itemById(current.optJSONArray("before"), "rotation");
        if (rot == null || !rot.optBoolean("readable", false)) return null;
        return new int[]{rot.optInt("accelerometer", 0), rot.optInt("userRotation", 0)};
    }

    /**
     * Bắt đầu lượt tắt: chụp before + ghi biên nhận dở dang + khởi động
     * sequencer kiểm chứng after. Idempotent trong cùng lượt. Không tạo
     * biên nhận mới khi AI đã tắt và biên nhận cũ đã hoàn chỉnh/dở dang:
     * ghi đè lúc đó sẽ che mất bằng chứng lần tắt trước chưa đối chiếu.
     */
    public static JSONObject beginShutdown(Context ctx, String source) {
        Context app = ctx.getApplicationContext();
        synchronized (LOCK) {
            if (shutdownInProgress) return statusJson(app);
            if (!LocalAgent.enabled) {
                try {
                    JSONObject f = readFile(app);
                    if (f != null) {
                        current = f;
                        return statusJson(app);
                    }
                } catch (Exception ignored) {}
            }
            shutdownInProgress = true;
            heartbeatRunning = false;
            heartbeatGeneration++; // thread heartbeat cũ thành stale
        }
        if (heartbeatThread != null) heartbeatThread.interrupt();
        try {
            JSONArray before = probeAll(app);
            long[] ver = appVersion(app);
            JSONObject receipt = new JSONObject()
                    .put("schema", 1)
                    .put("appVersionCode", ver[0])
                    .put("appLastUpdateTimeMs", ver[1])
                    .put("seq", nextSeq(app))
                    .put("phase", "shutting_down")
                    .put("complete", false)
                    .put("source", source)
                    .put("startedAtMs", System.currentTimeMillis())
                    .put("endedAtMs", 0)
                    .put("result", "in_progress")
                    .put("before", before)
                    .put("after", new JSONArray())
                    .put("errorItems", new JSONArray())
                    .put("unknownItems", new JSONArray());
            boolean written = writeAtomic(app, receipt);
            AppState.audit(app, "SHUTDOWN_RECEIPT_BEGIN",
                    "seq=" + receipt.optLong("seq") + " source=" + source
                            + " written=" + written);
            Thread t = new Thread(() -> verifyAfterInOrder(app, receipt),
                    "aegis-shutdown-receipt");
            t.setDaemon(true);
            t.start();
        } catch (Throwable e) {
            shutdownInProgress = false;
            lastWriteError = e.getClass().getSimpleName();
            AppState.audit(app, "SHUTDOWN_RECEIPT_BEGIN_FAILED", lastWriteError);
            // Tắt lỗi mà AI vẫn bật (hoặc đã bật lại nhanh): heartbeat
            // không được chết theo lượt tắt hỏng này.
            if (LocalAgent.enabled) startHeartbeat(app);
        }
        return statusJson(app);
    }

    /** Sequencer duy nhất: after theo thứ tự cố định, deadline từng mục. */
    private static void verifyAfterInOrder(Context app, JSONObject receipt) {
        long totalDeadline = System.currentTimeMillis() + TOTAL_DEADLINE_MS;
        JSONArray before = receipt.optJSONArray("before");
        JSONArray after = new JSONArray();
        JSONArray errors = new JSONArray();
        JSONArray unknowns = new JSONArray();
        try {
            receipt.put("after", after);
            for (String[] it : ITEMS) {
                String id = it[0];
                JSONObject beforeItem = itemById(before, id);
                long deadline = Math.min(
                        System.currentTimeMillis() + ITEM_DEADLINE_MS, totalDeadline);
                JSONObject probe = probeItem(app, id);
                String result = targetResult(id, beforeItem, probe);
                while (!"ok".equals(result)
                        && System.currentTimeMillis() < deadline) {
                    Thread.sleep(250);
                    probe = probeItem(app, id);
                    result = targetResult(id, beforeItem, probe);
                }
                probe.put("result", result)
                        .put("beforeState", beforeItem == null ? "unknown"
                                : beforeItem.optString("state", "unknown"));
                after.put(probe);
                if ("error".equals(result)) errors.put(id);
                if ("unknown".equals(result)) unknowns.put(id);
                // Ghi tiến độ từng mục: bị giết giữa chừng vẫn còn dở dang
                // đúng chỗ, lần bật sau kết luận chưa kiểm chứng.
                receipt.put("errorItems", errors).put("unknownItems", unknowns);
                writeAtomic(app, receipt);
            }
            boolean clean = errors.length() == 0 && unknowns.length() == 0;
            receipt.put("phase", "shutdown")
                    .put("complete", true)
                    .put("endedAtMs", System.currentTimeMillis())
                    .put("result", clean ? "clean" : "not_clean");
            boolean written = writeAtomic(app, receipt);
            if (!written) {
                // Không ghi bền được thì không được tuyên bố sạch.
                receipt.put("result", "not_clean");
                if (unknowns.length() == 0) unknowns.put("receipt_write");
                receipt.put("unknownItems", unknowns);
                current = receipt;
            }
            AppState.audit(app, "SHUTDOWN_RECEIPT_FINAL",
                    "seq=" + receipt.optLong("seq") + " result="
                            + receipt.optString("result")
                            + " errors=" + errors + " unknowns=" + unknowns
                            + " written=" + written);
        } catch (Throwable e) {
            lastWriteError = e.getClass().getSimpleName();
            AppState.audit(app, "SHUTDOWN_RECEIPT_VERIFY_FAILED", lastWriteError);
            try {
                receipt.put("phase", "shutdown").put("complete", true)
                        .put("endedAtMs", System.currentTimeMillis())
                        .put("result", "not_clean");
                writeAtomic(app, receipt);
            } catch (Exception ignored) {}
        } finally {
            shutdownInProgress = false;
            BootstrapManager.onReceiptFinalized();
            // Tắt -> Bật nhanh: startHeartbeat lúc bật bị
            // shutdownInProgress chặn return; finalize phải tự khởi
            // động lại nếu AI đang bật, không chờ process restart.
            if (LocalAgent.enabled) startHeartbeat(app);
        }
    }

    // ---------- Heartbeat khi bật ----------

    public static void startHeartbeat(Context ctx) {
        Context app = ctx.getApplicationContext();
        final int gen;
        synchronized (LOCK) {
            if (heartbeatRunning || shutdownInProgress) return;
            heartbeatRunning = true;
            gen = ++heartbeatGeneration;
            lastHeartbeatSignature = "";
            lastHeartbeatWriteMs = 0;
        }
        heartbeatThread = new Thread(() -> heartbeatLoop(app, gen),
                "aegis-receipt-heartbeat");
        heartbeatThread.setDaemon(true);
        heartbeatThread.start();
    }

    private static void heartbeatLoop(Context app, int gen) {
        while (heartbeatRunning && gen == heartbeatGeneration
                && LocalAgent.enabled && !shutdownInProgress) {
            try {
                JSONArray items = probeAll(app);
                StringBuilder sig = new StringBuilder();
                for (int i = 0; i < items.length(); i++) {
                    JSONObject o = items.optJSONObject(i);
                    if (o == null || "battery_temp".equals(o.optString("id"))) continue;
                    sig.append(o.optString("id")).append('=')
                            .append(o.optString("state")).append(';');
                }
                long now = System.currentTimeMillis();
                if (!sig.toString().equals(lastHeartbeatSignature)
                        || now - lastHeartbeatWriteMs >= HEARTBEAT_WRITE_MS) {
                    long[] ver = appVersion(app);
                    JSONObject receipt = new JSONObject()
                            .put("schema", 1)
                            .put("appVersionCode", ver[0])
                            .put("appLastUpdateTimeMs", ver[1])
                            .put("seq", nextSeq(app))
                            .put("phase", "on_heartbeat")
                            .put("complete", false)
                            .put("source", "heartbeat")
                            .put("startedAtMs", now)
                            .put("heartbeatAtMs", now)
                            .put("endedAtMs", 0)
                            .put("result", "in_progress")
                            .put("before", new JSONArray())
                            .put("after", items)
                            .put("errorItems", new JSONArray())
                            .put("unknownItems", new JSONArray());
                    if (lastVerdict != null)
                        receipt.put("previousVerdict", new JSONObject(lastVerdict.toString()));
                    if (writeAtomic(app, receipt)) {
                        lastHeartbeatSignature = sig.toString();
                        lastHeartbeatWriteMs = now;
                    }
                }
            } catch (Throwable e) {
                lastWriteError = e.getClass().getSimpleName();
            }
            try {
                long slept = 0;
                while (heartbeatRunning && gen == heartbeatGeneration
                        && slept < HEARTBEAT_CHECK_MS) {
                    Thread.sleep(1000);
                    slept += 1000;
                }
            } catch (InterruptedException e) {
                // Interrupt của lượt tắt cũ không gỡ cờ của heartbeat
                // mới đã restart sau finalize.
                synchronized (LOCK) {
                    if (gen == heartbeatGeneration) heartbeatRunning = false;
                }
                return;
            }
        }
        synchronized (LOCK) {
            if (gen == heartbeatGeneration) heartbeatRunning = false;
        }
    }

    // ---------- Bật lại: kiểm hash/seq + đối chiếu incident ----------

    private static JSONObject verdict(String code, String summaryVi, long seq,
                                      JSONArray incidents) throws Exception {
        return new JSONObject().put("code", code).put("summaryVi", summaryVi)
                .put("seq", seq).put("incidentItems",
                        incidents == null ? new JSONArray() : incidents)
                .put("atMs", System.currentTimeMillis())
                // Cài đè khi đang bật không phải lỗi tắt máy: process
                // restart theo Android, heartbeat tiếp, không báo
                // unverified_incomplete giả (0.9.112).
                .put("problem", !"verified_clean".equals(code)
                        && !"restarted_after_app_update".equals(code));
    }

    /** versionCode/lastUpdateTime của chính Aegis, -1/0 nếu không đọc được. */
    private static long[] appVersion(Context app) {
        try {
            android.content.pm.PackageInfo info = app.getPackageManager()
                    .getPackageInfo(app.getPackageName(), 0);
            return new long[]{info.getLongVersionCode(), info.lastUpdateTime};
        } catch (Throwable e) {
            return new long[]{-1, 0};
        }
    }

    /**
     * Bằng chứng cài đè khi đang bật: heartbeat cuối sát mốc cập nhật
     * (process còn sống tới lúc update, heartbeat ghi tối đa 5 phút/
     * lần) + versionCode đổi (biên nhận cũ chưa ghi version thì chỉ
     * dựa mốc thời gian). Crash từ lâu trước update thì khoảng cách
     * lớn, không được che thành update.
     */
    static boolean updateRestartEvidence(long heartbeatAtMs,
            long receiptVersionCode, long currentVersionCode,
            long lastUpdateTimeMs) {
        if (heartbeatAtMs <= 0 || lastUpdateTimeMs <= heartbeatAtMs)
            return false;
        if (lastUpdateTimeMs - heartbeatAtMs > 2 * HEARTBEAT_WRITE_MS)
            return false;
        return receiptVersionCode <= 0
                || currentVersionCode <= 0
                || receiptVersionCode != currentVersionCode;
    }

    private static JSONObject saveVerdict(Context app, JSONObject v) {
        lastVerdict = v;
        try {
            prefs(app).edit().putString(K_VERDICT, v.toString())
                    .putLong(K_VERDICT_SEQ, v.optLong("seq", 0)).commit();
            AppState.audit(app, "SHUTDOWN_RECEIPT_VERDICT",
                    v.optString("code") + " seq=" + v.optLong("seq")
                            + " incidents=" + v.optJSONArray("incidentItems"));
        } catch (Exception ignored) {}
        return v;
    }

    /**
     * Đối chiếu biên nhận gần nhất trước khi Aegis tự bật lại. Chỉ gọi khi
     * AI đang tắt (trước lanes bật lõi) để mục đang bật là bằng chứng thật,
     * không phải do chính lượt bật này. Cache theo seq để gọi hai đường
     * (Bootstrap.start + LocalAgent.setEnabled) không đối chiếu hai lần.
     */
    public static synchronized JSONObject verifyPrevious(Context ctx, String source) {
        Context app = ctx.getApplicationContext();
        try {
            JSONObject f = readFile(app);
            long prefsSeq = prefs(app).getLong(K_LAST_SEQ, 0);
            if (f == null) {
                if (prefsSeq == 0)
                    return saveVerdict(app, verdict("unverified_no_receipt",
                            "Chưa kiểm chứng được lần tắt trước: chưa có biên nhận nào"
                                    + " (lần chạy đầu hoặc dữ liệu đã bị xóa)", 0, null));
                return saveVerdict(app, verdict("unverified_missing",
                        "Chưa kiểm chứng được lần tắt trước: biên nhận bị thiếu"
                                + " (seq đã ghi tới " + prefsSeq + ")", prefsSeq, null));
            }
            long seq = f.optLong("seq", 0);
            if (lastVerdict == null) {
                String saved = prefs(app).getString(K_VERDICT, "");
                if (!saved.isEmpty()) {
                    try { lastVerdict = new JSONObject(saved); }
                    catch (Exception ignored) {}
                }
            }
            // Hash + seq kiểm TRƯỚC cache verdict: file bị sửa tay/lùi
            // bản cùng seq không được verdict cũ (verified_clean) che.
            if (!hashMatches(f))
                return saveVerdict(app, verdict("unverified_hash_mismatch",
                        "Chưa kiểm chứng được lần tắt trước: hash biên nhận sai"
                                + " (ghi dở/hỏng hoặc đã bị sửa tay), seq=" + seq, seq, null));
            if (seq < prefsSeq)
                return saveVerdict(app, verdict("unverified_seq_rollback",
                        "Chưa kiểm chứng được lần tắt trước: seq biên nhận lùi"
                                + " (" + seq + " < " + prefsSeq + ")", seq, null));
            // Complete kiểm TRƯỚC cache: tắt dở (verdict incomplete
            // đã cache cùng seq) rồi finalize clean cùng seq thì
            // cache cũ không được che bản hoàn chỉnh. Cache chỉ dùng
            // cho verdict của biên nhận complete.
            if (!f.optBoolean("complete", false)) {
                long hb = f.optLong("heartbeatAtMs", f.optLong("startedAtMs", 0));
                long ageMin = hb > 0
                        ? Math.max(0, (System.currentTimeMillis() - hb) / 60000) : -1;
                return saveVerdict(app, verdict("unverified_incomplete",
                        "Chưa kiểm chứng được lần tắt trước: lần chạy trước kết thúc"
                                + " bất thường/dở dang (phase=" + f.optString("phase")
                                + ", seq=" + seq
                                + (ageMin >= 0 ? ", heartbeat cuối cách đây ~"
                                        + ageMin + " phút" : "") + ")", seq, null));
            }
            if (lastVerdict != null && lastVerdict.optLong("seq", -1) == seq
                    && prefs(app).getLong(K_VERDICT_SEQ, -2) == seq
                    && ("verified_clean".equals(lastVerdict.optString("code"))
                            || "verified_not_clean".equals(
                                    lastVerdict.optString("code"))
                            || "incident_on_at_start".equals(
                                    lastVerdict.optString("code"))))
                return lastVerdict;
            if (!"clean".equals(f.optString("result"))) {
                JSONArray bad = new JSONArray();
                JSONArray errs = f.optJSONArray("errorItems");
                JSONArray unks = f.optJSONArray("unknownItems");
                if (errs != null) for (int i = 0; i < errs.length(); i++)
                    bad.put(labelOf(errs.optString(i)));
                if (unks != null) for (int i = 0; i < unks.length(); i++)
                    bad.put(labelOf(unks.optString(i)) + " (chưa kiểm chứng)");
                return saveVerdict(app, verdict("verified_not_clean",
                        "Lần tắt trước chưa sạch theo biên nhận seq=" + seq
                                + ": " + bad, seq, bad));
            }
            // Biên nhận sạch: đối chiếu trạng thái thật ngay lúc bật.
            JSONArray before = f.optJSONArray("before");
            JSONArray incidents = new JSONArray();
            for (String[] it : ITEMS) {
                String id = it[0];
                if ("wifi".equals(id) || "rotation".equals(id)
                        || "battery_temp".equals(id)) continue;
                // VPN của Hào (Aegis không bật): Hào tự bật/tắt giữa hai
                // lượt là bình thường, không incident. Chỉ đối chiếu khi
                // Aegis đã bật VPN và biên nhận nói đã ngắt.
                JSONObject beforeItem = itemById(before, id);
                if ("tailscale_vpn".equals(id) && beforeItem != null
                        && !beforeItem.optBoolean("aegisTurnedOn", false)) continue;
                JSONObject now = probeItem(app, id);
                String r = targetResult(id, beforeItem, now);
                if ("error".equals(r))
                    incidents.put(it[1] + " đang bật/chưa đóng băng ("
                            + now.optString("detail") + ")");
                else if ("unknown".equals(r))
                    incidents.put(it[1] + " không đọc được lúc bật");
            }
            if (incidents.length() > 0)
                return saveVerdict(app, verdict("incident_on_at_start",
                        "Biên nhận tắt sạch (seq=" + seq + ", hash khớp) nhưng lúc bật lại"
                                + " có mục đang bật/chưa kiểm chứng, chưa rõ do bạn hay app khác: "
                                + incidents, seq, incidents));
            return saveVerdict(app, verdict("verified_clean",
                    "Lần tắt trước đã tắt sạch: biên nhận seq=" + seq
                            + ", hash khớp, đối chiếu lúc bật không có mục nào còn bật",
                    seq, null));
        } catch (Throwable e) {
            try {
                return saveVerdict(app, verdict("unverified_read_failed",
                        "Chưa kiểm chứng được lần tắt trước: không đọc được biên nhận ("
                                + e.getClass().getSimpleName() + ")", 0, null));
            } catch (Exception ignored) {
                return new JSONObject();
            }
        }
    }

    /**
     * Tiến trình mới mà AI đang bật: lần chạy trước không có biên nhận tắt
     * hoàn chỉnh (bị giết/cập nhật/hết pin). Ghi verdict chưa kiểm chứng
     * rồi heartbeat tiếp; không tự kết luận sạch.
     */
    public static void onEnabledProcessStart(Context ctx) {
        if (enabledProcessStartChecked) return;
        enabledProcessStartChecked = true;
        Context app = ctx.getApplicationContext();
        try {
            JSONObject f = readFile(app);
            if (f != null && f.optBoolean("complete", false)
                    && "clean".equals(f.optString("result"))) {
                saveVerdict(app, verdict("unverified_inconsistent",
                        "Chưa kiểm chứng được: biên nhận tắt sạch nhưng cờ AI đang bật"
                                + " khi tiến trình khởi động lại (seq="
                                + f.optLong("seq") + ")", f.optLong("seq"), null));
            } else if (f != null) {
                long hb = f.optLong("heartbeatAtMs", f.optLong("startedAtMs", 0));
                long ageMin = hb > 0
                        ? Math.max(0, (System.currentTimeMillis() - hb) / 60000) : -1;
                long[] ver = appVersion(app);
                if ("on_heartbeat".equals(f.optString("phase"))
                        && updateRestartEvidence(hb,
                                f.optLong("appVersionCode", 0), ver[0], ver[1])) {
                    // Cài đè khi AI đang bật: Android giết process cũ,
                    // không có lượt tắt nào để biên nhận; heartbeat
                    // sát mốc update chứng minh process sống tới lúc
                    // cài. Không unverified giả, không kết luận sạch:
                    // trạng thái hiện tại do heartbeat/probe mới ghi.
                    saveVerdict(app, verdict("restarted_after_app_update",
                            "Aegis được cài đè khi đang bật (versionCode "
                                    + f.optLong("appVersionCode", 0) + " -> "
                                    + ver[0] + "), tiến trình khởi động lại"
                                    + " theo Android, không phải tắt dở dang;"
                                    + " heartbeat tiếp tục ghi trạng thái thật",
                            f.optLong("seq"), null));
                } else {
                    saveVerdict(app, verdict("unverified_incomplete",
                            "Chưa kiểm chứng được lần chạy trước: tiến trình khởi động lại"
                                    + " khi AI đang bật, không có biên nhận tắt hoàn chỉnh"
                                    + " (phase=" + f.optString("phase") + ", seq="
                                    + f.optLong("seq")
                                    + (ageMin >= 0 ? ", heartbeat cuối cách đây ~"
                                            + ageMin + " phút" : "") + ")",
                            f.optLong("seq"), null));
                }
            } else {
                saveVerdict(app, verdict("unverified_no_receipt",
                        "Chưa kiểm chứng được lần chạy trước: AI đang bật nhưng"
                                + " chưa có biên nhận nào", 0, null));
            }
        } catch (Exception ignored) {}
        startHeartbeat(app);
    }

    // ---------- Trạng thái cho UI/endpoint ----------

    public static JSONObject statusJson(Context ctx) {
        Context app = ctx.getApplicationContext();
        try {
            JSONObject r = current;
            if (r == null) {
                try { r = readFile(app); } catch (Exception ignored) {}
                if (r != null) current = r;
            }
            JSONObject v = lastVerdict;
            if (v == null) {
                String saved = prefs(app).getString(K_VERDICT, "");
                if (!saved.isEmpty()) {
                    try { v = new JSONObject(saved); lastVerdict = v; }
                    catch (Exception ignored) {}
                }
            }
            JSONObject out = new JSONObject()
                    .put("inProgress", shutdownInProgress)
                    .put("writeError", lastWriteError)
                    .put("verdict", v == null ? new JSONObject() : v);
            if (r != null) {
                out.put("seq", r.optLong("seq", 0))
                        .put("phase", r.optString("phase", ""))
                        .put("complete", r.optBoolean("complete", false))
                        .put("result", r.optString("result", ""))
                        .put("startedAtMs", r.optLong("startedAtMs", 0))
                        .put("endedAtMs", r.optLong("endedAtMs", 0))
                        .put("heartbeatAtMs", r.optLong("heartbeatAtMs", 0))
                        .put("errorItems", r.optJSONArray("errorItems") == null
                                ? new JSONArray() : r.optJSONArray("errorItems"))
                        .put("unknownItems", r.optJSONArray("unknownItems") == null
                                ? new JSONArray() : r.optJSONArray("unknownItems"))
                        .put("before", r.optJSONArray("before") == null
                                ? new JSONArray() : r.optJSONArray("before"))
                        .put("after", r.optJSONArray("after") == null
                                ? new JSONArray() : r.optJSONArray("after"));
            } else {
                out.put("seq", 0).put("phase", "none").put("complete", false)
                        .put("result", "none")
                        .put("errorItems", new JSONArray())
                        .put("unknownItems", new JSONArray())
                        .put("before", new JSONArray()).put("after", new JSONArray());
            }
            return out;
        } catch (Throwable e) {
            try {
                return new JSONObject().put("inProgress", shutdownInProgress)
                        .put("phase", "unknown").put("result", "unknown")
                        .put("writeError", e.getClass().getSimpleName());
            } catch (Exception ignored) { return new JSONObject(); }
        }
    }
}
