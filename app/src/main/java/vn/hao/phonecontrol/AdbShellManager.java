package vn.hao.phonecontrol;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.conscrypt.Conscrypt;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;

/**
 * ADB không dây nhúng trực tiếp trong Aegis, thay Shizuku/Hail
 * (Hào chốt 30/12/2026): ghép một lần bằng mã 6 số trong
 * Cài đặt > Gỡ lỗi không dây (SPAKE2 + TLS 1.3 qua libadb-android
 * Apache-2.0), sau đó tự nối lại qua mDNS mỗi khi cần shell
 * UID 2000. Khóa RSA + chứng chỉ sinh tại máy, lưu files riêng
 * của app (không relay/GitHub/log), ghép lại chỉ khi Hào thu hồi
 * ghép nối trong Cài đặt hoặc xóa dữ liệu Aegis.
 *
 * Không root: shell vẫn UID 2000 như Shizuku. Đóng băng Termux
 * bằng pm suspend qua shell này, không cần Hail.
 */
public final class AdbShellManager {
    private static final String PREFS = "phone_control";
    private static final String K_PAIRED = "adb_paired";
    private static final String K_PAIRED_AT = "adb_paired_at";
    private static final String K_LAST_HOST = "adb_last_host";
    private static final String K_LAST_PORT = "adb_last_port";
    private static final String DEVICE_NAME = "Aegis";

    private static volatile Manager manager;
    private static volatile String lastError = "";
    private static volatile String certState = "not_loaded";
    private static volatile String certReason = "";
    private static volatile long connectedAtMs = 0;

    private AdbShellManager() {}

    private static final class Manager extends AbsAdbConnectionManager {
        private final PrivateKey privateKey;
        private final X509Certificate certificate;

        Manager(Context ctx) throws Exception {
            File dir = new File(ctx.getFilesDir(), "adb");
            // Sinh/nạp/tự-phục-hồi danh tính TLS: xem AdbCertificate
            // (root cause "Subject class type invalid" 0.9.117).
            AdbCertificate.Identity identity =
                    AdbCertificate.loadOrCreate(dir);
            privateKey = identity.privateKey;
            certificate = identity.certificate;
            certState = identity.state.name().toLowerCase();
            certReason = identity.reason;
            if (identity.state != AdbCertificate.State.LOADED) {
                // Danh tính mới => ghép nối cũ hết hiệu lực. Xóa cờ
                // paired để trạng thái thật, Hào ghép lại một lần;
                // không báo paired giả với cert chưa từng ghép.
                boolean wasPaired = paired(ctx);
                if (wasPaired)
                    prefs(ctx).edit().putBoolean(K_PAIRED, false)
                            .remove(K_PAIRED_AT).apply();
                AppState.audit(ctx, "ADB_CERT_" + certState.toUpperCase(),
                        identity.reason
                                + (wasPaired
                                        ? " pairing_invalidated" : ""));
            }
            setApi(Build.VERSION.SDK_INT);
            setTimeout(15, TimeUnit.SECONDS);
            setThrowOnUnauthorised(true);
        }

        @Override protected PrivateKey getPrivateKey() { return privateKey; }
        @Override protected Certificate getCertificate() { return certificate; }
        @Override protected String getDeviceName() { return DEVICE_NAME; }
    }

    /** Nạp Conscrypt (TLS 1.3 + exporter cho pairing) + khóa. */
    public static synchronized void init(Context ctx) {
        if (manager != null) return;
        try {
            if (Security.getProvider("Conscrypt") == null)
                Security.insertProviderAt(Conscrypt.newProvider(), 1);
            manager = new Manager(ctx.getApplicationContext());
            lastError = "";
        } catch (Throwable e) {
            lastError = "adb_init_failed:" + e.getClass().getSimpleName()
                    + ":" + e.getMessage();
            AppState.audit(ctx, "ADB_INIT_FAIL", lastError);
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean paired(Context ctx) {
        return prefs(ctx).getBoolean(K_PAIRED, false);
    }

    public static boolean isConnected() {
        Manager m = manager;
        try { return m != null && m.isConnected(); }
        catch (Throwable ignored) { return false; }
    }

    public static String lastError() { return lastError; }

    /**
     * Tự nối lại: mDNS tìm _adb-tls-connect._tcp của chính máy
     * (cổng đổi mỗi lần bật Gỡ lỗi không dây), dự phòng cổng lần
     * trước. Chưa ghép -> AdbPairingRequiredException để caller
     * báo đúng bước Hào nhập mã một lần, không nối mù.
     */
    public static synchronized JSONObject connect(Context ctx,
            long timeoutMs) throws Exception {
        init(ctx);
        if (manager == null)
            return new JSONObject().put("ok", false).put("error", lastError);
        if (isConnected())
            return new JSONObject().put("ok", true)
                    .put("alreadyConnected", true).put("uid", 2000);
        Context app = ctx.getApplicationContext();
        Exception failure = null;
        try {
            if (manager.autoConnect(app, timeoutMs)) return connected(ctx);
        } catch (AdbPairingRequiredException e) {
            lastError = "adb_pairing_required";
            throw e;
        } catch (Exception e) { failure = e; }
        try {
            if (manager.connectTls(app, Math.min(timeoutMs, 10000)))
                return connected(ctx);
        } catch (AdbPairingRequiredException e) {
            lastError = "adb_pairing_required";
            throw e;
        } catch (Exception e) { failure = e; }
        SharedPreferences p = prefs(ctx);
        String host = p.getString(K_LAST_HOST, "127.0.0.1");
        int port = p.getInt(K_LAST_PORT, 0);
        if (port > 0) {
            try {
                if (manager.connect(host, port)) return connected(ctx);
            } catch (AdbPairingRequiredException e) {
                lastError = "adb_pairing_required";
                throw e;
            } catch (Exception e) { failure = e; }
        }
        lastError = "adb_connect_failed:"
                + (failure == null ? "no_daemon_discovered"
                        : failure.getClass().getSimpleName() + ":"
                                + failure.getMessage());
        return new JSONObject().put("ok", false).put("error", lastError);
    }

    private static JSONObject connected(Context ctx) throws Exception {
        connectedAtMs = System.currentTimeMillis();
        lastError = "";
        prefs(ctx).edit().putBoolean(K_PAIRED, true).apply();
        AppState.audit(ctx, "ADB_CONNECTED", "shell uid2000 via wireless");
        return new JSONObject().put("ok", true).put("uid", 2000)
                .put("connectedAtMs", connectedAtMs);
    }

    /**
     * Ghép một lần: host/port/mã 6 số Hào đọc trong Cài đặt >
     * Tùy chọn nhà phát triển > Gỡ lỗi không dây > Ghép nối thiết
     * bị bằng mã ghép nối, nhập ngay trong Aegis. Mã không lưu,
     * không log, không qua relay.
     */
    public static synchronized JSONObject pair(Context ctx, String host,
            int port, String code) throws Exception {
        init(ctx);
        if (manager == null)
            return new JSONObject().put("ok", false).put("error", lastError);
        if (host == null || host.trim().isEmpty()) host = "127.0.0.1";
        if (port < 1 || port > 65535)
            return new JSONObject().put("ok", false)
                    .put("error", "adb_pair_bad_port");
        if (code == null || !code.trim().matches("[0-9]{6}"))
            return new JSONObject().put("ok", false)
                    .put("error", "adb_pair_code_must_be_6_digits");
        boolean ok = manager.pair(host.trim(), port, code.trim());
        if (ok) {
            prefs(ctx).edit().putBoolean(K_PAIRED, true)
                    .putLong(K_PAIRED_AT, System.currentTimeMillis())
                    .putString(K_LAST_HOST, host.trim())
                    .apply();
            lastError = "";
            AppState.audit(ctx, "ADB_PAIRED", "one-time pairing done");
        } else {
            lastError = "adb_pair_failed_wrong_code_or_expired";
        }
        return new JSONObject().put("ok", ok)
                .put("error", ok ? "" : lastError)
                .put("paired", paired(ctx));
    }

    public static synchronized void disconnect() {
        Manager m = manager;
        if (m == null) return;
        try { m.disconnect(); } catch (Throwable ignored) {}
        connectedAtMs = 0;
    }

    /**
     * Chạy một lệnh shell UID 2000, chờ EOF/deadline, lấy exit
     * code thật bằng marker cuối output. Timeout: đóng stream,
     * không chạy lại lệnh (không biết đã chạy tới đâu).
     */
    public static JSONObject exec(String command, int timeoutMs)
            throws Exception {
        Manager m = manager;
        if (m == null || !isConnected())
            throw new IllegalStateException("adb_shell_not_connected");
        long started = System.currentTimeMillis();
        int capMs = Math.max(1000, Math.min(timeoutMs, 180000));
        String wrapped = "exec 2>&1; " + command
                + "; echo __AEGIS_EXIT__$?";
        AdbStream stream = m.openStream("shell:" + wrapped);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AtomicReference<Exception> readError = new AtomicReference<>();
        Thread reader = new Thread(() -> {
            try {
                byte[] buf = new byte[8192]; int n;
                while ((n = stream.read(buf, 0, buf.length)) > 0) {
                    synchronized (out) {
                        if (out.size() < 262144)
                            out.write(buf, 0, Math.min(n,
                                    262144 - out.size()));
                    }
                }
            } catch (Exception e) { readError.set(e); }
        }, "adb-shell-reader");
        reader.setDaemon(true);
        reader.start();
        reader.join(capMs);
        boolean timeout = reader.isAlive();
        if (timeout) {
            try { stream.close(); } catch (Throwable ignored) {}
            reader.join(1000);
        }
        String output;
        synchronized (out) {
            output = out.toString(StandardCharsets.UTF_8.name())
                    .replace("\r\n", "\n");
        }
        int exitCode = -1;
        int marker = output.lastIndexOf("__AEGIS_EXIT__");
        if (marker >= 0) {
            String tail = output.substring(marker + 14).trim();
            output = output.substring(0, marker);
            try { exitCode = Integer.parseInt(tail.split("\\s+")[0]); }
            catch (Exception ignored) {}
        }
        return new JSONObject()
                .put("ok", !timeout && exitCode == 0)
                .put("exitCode", exitCode)
                .put("timeout", timeout)
                .put("output", output)
                .put("elapsedMs", System.currentTimeMillis() - started)
                .put("uid", 2000)
                .put("via", "adb_wireless_embedded")
                .put("error", timeout ? "adb_shell_timeout"
                        : exitCode == 0 ? ""
                        : readError.get() != null
                                ? String.valueOf(readError.get())
                                : "exit_" + exitCode);
    }

    /** Stream shell tương tác dài hạn (màn hình ảo app_process). */
    public static AdbStream openShellStream(String command)
            throws Exception {
        Manager m = manager;
        if (m == null || !isConnected())
            throw new IllegalStateException("adb_shell_not_connected");
        return m.openStream("shell:" + command);
    }

    public static JSONObject status(Context ctx) throws Exception {
        SharedPreferences p = prefs(ctx);
        return new JSONObject()
                .put("embedded", true)
                .put("paired", paired(ctx))
                .put("pairedAtMs", p.getLong(K_PAIRED_AT, 0))
                .put("connected", isConnected())
                .put("connectedAtMs", connectedAtMs)
                .put("uid", isConnected() ? 2000 : -1)
                .put("lastError", lastError)
                .put("certState", certState)
                .put("certReason", certReason)
                .put("pairingVi", paired(ctx)
                        ? "Đã ghép một lần, tự nối lại qua mDNS"
                        : "Chưa ghép: Cài đặt > Gỡ lỗi không dây > "
                                + "Ghép nối bằng mã, nhập mã 6 số "
                                + "vào Aegis một lần");
    }
}
