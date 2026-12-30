package vn.hao.phonecontrol;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bootstrap một nút Bật/Tắt (Hào chốt 29/12/2026).
 *
 * Bấm Bật một lần: mọi làn cần thiết chạy SONG SONG ở nền, không mở app
 * tiền cảnh hàng loạt, không bắt Hào ngồi chờ app chuyển màn hình từng cái:
 *  - Lõi (luôn): Trợ năng, nút nổi, phiên/relay, LLM trên máy.
 *  - Helper (chỉ khi việc cần): Shizuku bind nền nếu binder sống,
 *    Tailscale bằng broadcast CONNECT_VPN, Hail/Termux mở băng qua shell.
 *    Helper hao pin/chặn ngân hàng nên không bật thường trực vô ích;
 *    việc nào cần thì ensureHelper() mở đúng helper đó ở nền.
 *  - Lỗi từng làn: tự thử lại có backoff, báo trạng thái rõ từng thành
 *    phần; một helper kẹt không chặn lõi sẵn sàng.
 * Bấm Tắt: các làn dừng song song, đóng băng helper, ngắt Tailscale nếu
 * bootstrap đã bật nó, khôi phục trạng thái trước.
 *
 * Giới hạn thật không hứa lố: Shizuku server chết sau reboot thì app
 * thường không tự dựng lại được nếu chưa có ADB/root/Device Owner;
 * làn Shizuku báo degraded + tự kiểm tra lại, lõi vẫn dùng được.
 * Quyền một lần (Trợ năng/VPN/Shizuku) vẫn cần Hào xác nhận lần đầu.
 */
public final class BootstrapManager {
    private static final String PREFS = "phone_control";
    private static final String K_BOOT_TAILSCALE_ON = "bootstrap_turned_tailscale_on";
    private static final String K_BOOT_PREV_VPN = "bootstrap_prev_vpn";

    public static final class Component {
        public final String id;
        public final String labelVi;
        public final boolean core;
        public volatile String state = "off"; // off|starting|ready|degraded|blocked|not_needed|stopping|error|suspended_bank
        public volatile String detailVi = "";
        public volatile int attempts = 0;
        public volatile long startedAtMs = 0;
        public volatile long readyMs = -1;
        public volatile long updatedAtMs = System.currentTimeMillis();
        // Token phoneOp của riêng lane này; lane khác xong không xóa cờ.
        public volatile long phoneOpToken = 0;
        // Generation riêng component: ensure/release/start/stop mới
        // bump; lane/verify cũ (gen lệch) không mark/gỡ token của lượt mới.
        public volatile int gen = 0;
        Component(String id, String labelVi, boolean core) {
            this.id = id; this.labelVi = labelVi; this.core = core;
        }
        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("labelVi", labelVi)
                    .put("core", core).put("state", state)
                    .put("detailVi", detailVi).put("attempts", attempts)
                    .put("readyMs", readyMs).put("updatedAtMs", updatedAtMs)
                    .put("needsUser", "blocked".equals(state));
        }
    }

    private static final Map<String, Component> COMPONENTS = new LinkedHashMap<>();
    static {
        COMPONENTS.put("accessibility", new Component("accessibility", "Trợ năng", true));
        COMPONENTS.put("floating", new Component("floating", "Icon nổi", true));
        COMPONENTS.put("relay", new Component("relay", "Relay / phiên mây", true));
        COMPONENTS.put("llm", new Component("llm", "LLM trên máy", true));
        COMPONENTS.put("helper", new Component("helper", "Phiên helper", false));
        COMPONENTS.put("shizuku", new Component("shizuku", "Shizuku", false));
        COMPONENTS.put("hail", new Component("hail", "Hail", false));
        COMPONENTS.put("termux", new Component("termux", "Termux", false));
        COMPONENTS.put("virtual_display", new Component("virtual_display", "Màn hình ảo", false));
        COMPONENTS.put("vlm", new Component("vlm", "VLM nhìn màn hình", false));
        COMPONENTS.put("adb", new Component("adb", "ADB / Gỡ lỗi Wi-Fi", false));
        COMPONENTS.put("tailscale", new Component("tailscale", "Tailscale / VPN", false));
        COMPONENTS.put("rotation", new Component("rotation", "Khóa xoay màn hình", false));
        COMPONENTS.put("bank_clean", new Component("bank_clean", "Ngân hàng sạch", false));
    }

    private static final ExecutorService LANES = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "bootstrap-lane");
        t.setDaemon(true);
        return t;
    });
    private static volatile int generation = 0;
    private static volatile long bootStartedAtMs = 0;
    private static volatile long coreReadyMs = -1;
    private static volatile long fullReadyMs = -1;
    private static volatile String phase = "off"; // off|starting|core_ready|ready|degraded|stopping
    private static volatile String lastSource = "";
    // Màn hình tiến trình bật/tắt: chỉ đổi khi mark/markOff từ sự kiện thật.
    private static volatile String transitionDirection = ""; // on|off
    private static volatile boolean transitionActive = false;
    private static volatile long transitionStartedAtMs = 0;
    private static volatile long transitionCompletedAtMs = 0;
    private static volatile long helperActivityAtMs = 0;
    // Mốc lượt ensure/release-helper ngoài transition về terminal
    // thật (mọi dòng hết starting/stopping/waiting); UI tính giây
    // helper từ helperActivityAtMs tới mốc này, không dùng mốc
    // transition cũ và không phình khi app bị pause giữa lượt.
    private static volatile long helperCompletedAtMs = 0;

    private BootstrapManager() {}

    private static Component c(String id) { return COMPONENTS.get(id); }

    private static int bumpCompGen(String id) {
        Component comp = c(id);
        synchronized (comp) { return ++comp.gen; }
    }
    private static int compGen(String id) { return c(id).gen; }
    /** Mark theo generation component, nguyên tử với bump trong
     *  ensure/release/start/stop (đều giữ khóa BootstrapManager):
     *  lane/verify stale không đè trạng thái, không gỡ token lượt mới. */
    private static synchronized boolean markGen(String id, int gen,
            String state, String detailVi, long laneStartMs) {
        if (gen != c(id).gen) return false;
        mark(id, state, detailVi, laneStartMs);
        return true;
    }

    private static Context appCtx;
    private static void mark(String id, String state, String detailVi, long laneStartMs) {
        Component comp = c(id);
        comp.state = state;
        comp.detailVi = detailVi;
        comp.updatedAtMs = System.currentTimeMillis();
        if (appCtx != null && !comp.core) {
            long eventToken = 0;
            if ("starting".equals(state)) {
                // Lane bắt đầu giữ token riêng trước event helper_on, để
                // event không tạo token trùng và lane xong gỡ đúng chủ.
                synchronized (comp) {
                    if (comp.phoneOpToken == 0)
                        comp.phoneOpToken = FloatingButton.phoneOpBegin(
                                "Đang bật " + comp.labelVi, 180000);
                }
            }
            if ("blocked".equals(state)) {
                FloatingButton.event(appCtx, "needs_confirmation", comp.labelVi + " cần bạn xác nhận",
                        detailVi, "Chờ bạn xác nhận", 0, 0, 0, detailVi, 0);
            } else if ("starting".equals(state)) {
                eventToken = FloatingButton.eventIfIdle(appCtx, comp.attempts > 1 ? "retrying" : "helper_on",
                        comp.attempts > 1 ? "Thử lại bật " + comp.labelVi : "Đang bật " + comp.labelVi,
                        detailVi, "");
            } else if ("ready".equals(state)) {
                eventToken = FloatingButton.eventIfIdle(appCtx, "helper_on", comp.labelVi + " đã sẵn sàng", detailVi, "");
            } else if ("degraded".equals(state) || "error".equals(state)) {
                eventToken = FloatingButton.eventIfIdle(appCtx, "retrying", comp.labelVi + " chưa sẵn sàng, sẽ thử lại",
                        detailVi, "");
            }
            // Helper xong: chỉ gỡ token của lane này + token event/helper_on
            // vừa tạo (nếu có); lane song song khác vẫn giữ cờ/icon phụ.
            // suspended_bank cũng là trạng thái cuối của lane (ngân hàng
            // chặn helper): thiếu nó token rò tới deadline 180 giây.
            if ("ready".equals(state) || "off".equals(state)
                    || "not_needed".equals(state) || "degraded".equals(state)
                    || "error".equals(state) || "blocked".equals(state)
                    || "suspended_bank".equals(state)) {
                long laneToken;
                synchronized (comp) {
                    laneToken = comp.phoneOpToken; comp.phoneOpToken = 0;
                }
                FloatingButton.phoneOpFinished(laneToken);
                FloatingButton.phoneOpFinished(eventToken);
                // Khung helper_on/off hiển thị (vd stop) cũng khép đúng chủ
                // event; trạng thái executing của lane khác không bị đụng.
                if (eventToken == 0 && ("helper_on".equals(FloatingButton.state())
                        || "helper_off".equals(FloatingButton.state())))
                    FloatingButton.phoneOpFinishedEvent();
            }
        }
        if ("ready".equals(state) && laneStartMs > 0) {
            comp.readyMs = SystemClock.uptimeMillis() - laneStartMs;
        }
        recomputePhase();
        recomputeTransition();
        recomputeHelperCompleted();
    }

    private static synchronized void recomputeHelperCompleted() {
        if (transitionActive || helperActivityAtMs <= 0
                || helperCompletedAtMs >= helperActivityAtMs
                || helperActivityAtMs <= transitionCompletedAtMs) return;
        for (Component comp : COMPONENTS.values()) {
            if ("starting".equals(comp.state) || "stopping".equals(comp.state)
                    || "waiting".equals(comp.state)) return;
        }
        helperCompletedAtMs = System.currentTimeMillis();
    }

    private static boolean terminalForTransition(Component comp) {
        if ("on".equals(transitionDirection)) {
            return "ready".equals(comp.state) || "not_needed".equals(comp.state)
                    || "suspended_bank".equals(comp.state) || "degraded".equals(comp.state)
                    || "blocked".equals(comp.state) || "error".equals(comp.state);
        }
        if ("off".equals(transitionDirection)) {
            return "off".equals(comp.state) || "not_needed".equals(comp.state)
                    || "degraded".equals(comp.state) || "blocked".equals(comp.state)
                    || "error".equals(comp.state);
        }
        return true;
    }
    private static synchronized void recomputeTransition() {
        if (!transitionActive) return;
        for (Component comp : COMPONENTS.values()) {
            if (!terminalForTransition(comp)) return;
        }
        // Lượt tắt chỉ hoàn tất khi biên nhận tắt máy đã ghi bền xong:
        // dòng lõi/helper xong trước mà biên nhận chưa xong thì khung
        // vẫn "đang tắt", không báo xong sớm.
        if ("off".equals(transitionDirection)
                && ShutdownReceipt.shutdownInProgress()) return;
        transitionActive = false;
        transitionCompletedAtMs = System.currentTimeMillis();
        if ("off".equals(transitionDirection)) phase = "off";
    }
    /** Sequencer biên nhận gọi khi ghi bền xong để khép lượt tắt. */
    static synchronized void onReceiptFinalized() { recomputeTransition(); }
    /** CleanOffState báo từng dòng thật; không tự suy trạng thái ở UI. */
    public static void markExternal(String id, String state, String detailVi) {
        if (c(id) == null) return;
        mark(id, state, detailVi, 0);
    }
    private static int getGlobal(Context ctx, String key) {
        try {
            return android.provider.Settings.Global.getInt(
                    ctx.getContentResolver(), key, 0);
        } catch (Exception e) {
            return -1;
        }
    }
    public static boolean transitionHasProblem() {
        for (Component comp : COMPONENTS.values()) {
            if ("blocked".equals(comp.state) || "error".equals(comp.state)
                    || "degraded".equals(comp.state)) return true;
        }
        // Biên nhận tắt không sạch (lỗi/unknown) cũng là dòng cần xem,
        // dù 14 dòng component đều đã về trạng thái cuối.
        if ("off".equals(transitionDirection) && appCtx != null
                && !ShutdownReceipt.shutdownInProgress()) {
            JSONObject r = ShutdownReceipt.statusJson(appCtx);
            if ("shutdown".equals(r.optString("phase"))
                    && !"clean".equals(r.optString("result"))) return true;
        }
        return false;
    }

    private static synchronized void recomputePhase() {
        if (bootStartedAtMs == 0) { phase = "off"; return; }
        boolean coreReady = true;
        boolean allCoreTerminal = true;
        for (Component comp : COMPONENTS.values()) {
            if (!comp.core) continue;
            if (!"ready".equals(comp.state) && !"suspended_bank".equals(comp.state)) {
                coreReady = false;
            }
            if ("starting".equals(comp.state) || "off".equals(comp.state)) {
                allCoreTerminal = false;
            }
        }
        long now = SystemClock.uptimeMillis();
        if (coreReady && coreReadyMs < 0) coreReadyMs = now - bootStartedAtMs;
        boolean llmReady = "ready".equals(c("llm").state);
        if (coreReady && llmReady && fullReadyMs < 0) fullReadyMs = now - bootStartedAtMs;
        if (coreReady && llmReady) phase = "ready";
        else if (coreReady) phase = "core_ready";
        else if (allCoreTerminal) phase = "degraded";
        else phase = "starting";
    }

    /** Bấm Bật: khởi động mọi làn lõi cùng lúc ở nền. Trả về ngay. */
    public static synchronized JSONObject start(Context ctx, String source) throws Exception {
        Context app = ctx.getApplicationContext(); appCtx = app;
        // Bật lại hủy heavy clean-off lượt tắt trước NGAY, trước mọi
        // probe/lane: heavy cũ không đóng băng/ngắt VPN/mark đè nữa.
        CleanOffState.cancelHeavyOnStart();
        // Bật lại: đối chiếu biên nhận tắt trước khi bất kỳ làn nào bật lõi,
        // để mục đang bật là bằng chứng thật, không phải do lượt bật này.
        if (!LocalAgent.enabled) ShutdownReceipt.verifyPrevious(app, source);
        int gen = ++generation;
        bootStartedAtMs = SystemClock.uptimeMillis();
        coreReadyMs = -1;
        fullReadyMs = -1;
        phase = "starting";
        lastSource = source;
        transitionDirection = "on";
        transitionActive = true;
        transitionStartedAtMs = System.currentTimeMillis();
        transitionCompletedAtMs = 0;
        for (Component comp : COMPONENTS.values()) {
            comp.gen++; // vô hiệu lane/verify ensure/release của lượt trước
            comp.state = comp.core ? "starting" : "waiting";
            comp.detailVi = comp.core ? "Đang bật, chờ kiểm chứng thật…" : "Chờ kiểm tra trạng thái thật…";
            comp.attempts = 0;
            comp.readyMs = -1;
            comp.startedAtMs = bootStartedAtMs;
            comp.updatedAtMs = transitionStartedAtMs;
        }
        AppState.audit(app, "BOOTSTRAP_START", source);
        CleanOffState.snapshotOnStart(app);
        // Dòng phụ: đọc trạng thái thật ngay, không ghi "đã bật/tắt" cho có.
        boolean helperActive = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("helper_active", false);
        mark("helper", helperActive ? "ready" : "not_needed",
                helperActive ? "Phiên helper đang hoạt động (đã đọc cờ thật)"
                        : "Chưa mở phiên · chỉ mở khi việc cần", 0);
        int dev = getGlobal(app, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
        int adb = getGlobal(app, Settings.Global.ADB_ENABLED);
        int adbWifi = getGlobal(app, "adb_wifi_enabled");
        boolean adbUnknown = dev < 0 || adb < 0 || adbWifi < 0;
        mark("adb", adbUnknown ? "error"
                        : (dev == 0 && adb == 0 && adbWifi == 0)
                                ? "not_needed" : "ready",
                "Nhà phát triển/ADB/Gỡ lỗi Wi-Fi = " + dev + "/" + adb + "/" + adbWifi
                        + (adbUnknown ? " (-1 = không đọc được, không sạch giả)"
                                : " (đọc settings thật)"), 0);
        boolean vpn = PrivilegeManager.vpnActive(app);
        mark("tailscale", vpn ? "ready" : "not_needed",
                vpn ? "VPN đang nối (kiểm chứng thật)" : "VPN chưa nối · chỉ mở khi việc cần", 0);
        RotationGuard.Snapshot rot = RotationGuard.snapshot(app);
        mark("rotation", rot != null ? "ready" : "error",
                rot != null ? "Giữ nguyên khóa xoay của bạn: " + rot.accelerometer + "/" + rot.userRotation
                        : "Không đọc được khóa xoay", 0);
        boolean bank = BankMode.isActive(app);
        mark("bank_clean", bank ? "suspended_bank" : "ready",
                bank ? "Ngân hàng đang mở: quyền sâu/Trợ năng tắt thật"
                        : "Sẵn sàng dọn sạch khi vào ngân hàng/tắt Aegis", 0);
        // not_needed không khẳng định đã đóng băng/tắt khi chưa đọc thật.
        mark("hail", "not_needed",
                "Chưa mở trong lượt này · chưa kiểm chứng đóng băng · chỉ mở khi việc cần", 0);
        mark("termux", "not_needed",
                "Chưa mở trong lượt này · chưa kiểm chứng đóng băng · chỉ mở khi việc cần", 0);
        mark("virtual_display", "not_needed",
                "Chưa tạo trong lượt này · chưa kiểm chứng display cũ · chỉ tạo khi việc cần", 0);
        mark("vlm", LocalModel.vlmRunning() ? "ready"
                        : LocalModel.vlmReady(app) ? "not_needed" : "degraded",
                LocalModel.vlmRunning() ? "Process VLM đang chạy (đọc thật)"
                        : LocalModel.vlmReady(app)
                                ? "Process VLM không chạy · model sẵn sàng nạp theo nhu cầu"
                                : "Chưa có đủ model VLM", 0);
        // Lõi Aegis bật ngay trên luồng gọi (nhẹ); phần nặng ở các làn.
        LocalAgent.setEnabled(app, true);
        int accGen = compGen("accessibility"), floatGen = compGen("floating");
        int relayGen = compGen("relay"), llmGen = compGen("llm");
        int shizukuGen = compGen("shizuku");
        LANES.execute(() -> laneAccessibility(app, gen, accGen));
        LANES.execute(() -> laneFloating(app, gen, floatGen));
        LANES.execute(() -> laneRelay(app, gen, relayGen));
        LANES.execute(() -> laneLlm(app, gen, llmGen));
        // Shizuku: bind nền ngay nếu binder sống + đã cấp quyền một lần;
        // chưa sống thì degraded, không mở app tiền cảnh, tự kiểm tra lại.
        LANES.execute(() -> laneShizuku(app, gen, false, shizukuGen));
        watchdogLanes(gen, 90000);
        return status(app);
    }

    /** Việc cần helper: mở đúng helper đó ở nền, song song, không tiền cảnh. */
    public static synchronized JSONObject ensureHelper(Context ctx, JSONObject req)
            throws Exception {
        Context app = ctx.getApplicationContext(); appCtx = app;
        if (!LocalAgent.enabled) {
            return new JSONObject().put("ok", false).put("error", "ai_off")
                    .put("bootstrap", status(app));
        }
        if (BankMode.isActive(app)) {
            return new JSONObject().put("ok", false)
                    .put("error", "bank_mode_active_helpers_blocked")
                    .put("bootstrap", status(app));
        }
        int gen = generation;
        int lanes = 0;
        if (req.optBoolean("needShizuku", false)) {
            lanes++;
            int cg = bumpCompGen("shizuku");
            mark("shizuku", "starting", "Đang bind, chờ kiểm chứng thật…", 0);
            LANES.execute(() -> laneShizuku(app, gen, true, cg));
        }
        if (req.optBoolean("needTailscale", false)) {
            lanes++;
            int cg = bumpCompGen("tailscale");
            mark("tailscale", "starting", "Đang nối VPN, chờ kiểm chứng thật…", 0);
            LANES.execute(() -> laneTailscale(app, gen, cg));
        }
        if (req.optBoolean("needHail", false)) {
            lanes++;
            int cg = bumpCompGen("hail");
            mark("hail", "starting", "Đang mở băng, chờ kiểm chứng thật…", 0);
            LANES.execute(() -> laneUnfreeze(app, gen, "hail", "com.aistra.hail", cg));
        }
        if (req.optBoolean("needTermux", false)) {
            lanes++;
            int cg = bumpCompGen("termux");
            mark("termux", "starting", "Đang mở băng, chờ kiểm chứng thật…", 0);
            LANES.execute(() -> laneUnfreeze(app, gen, "termux", "com.termux", cg));
        }
        if (req.optBoolean("needVlm", false)) {
            lanes++;
            bumpCompGen("vlm"); // vô hiệu verify release VLM cũ
            // VLM chỉ nạp khi gọi /local/vlm thật; ensure chỉ kiểm tra sẵn sàng, không giữ RAM.
            boolean ready = LocalModel.vlmReady(app);
            mark("vlm", ready ? "ready" : "not_needed",
                    ready ? "Sẵn sàng nạp theo nhu cầu, xong tự tắt + khôi phục LLM" : "Chưa có đủ model VLM", SystemClock.uptimeMillis());
        }
        if (req.optBoolean("needVirtualDisplay", false)) {
            lanes++;
            int cg = bumpCompGen("virtual_display");
            mark("virtual_display", "starting", "Đang tạo màn hình ảo, chờ kiểm chứng thật…", 0);
            LANES.execute(() -> laneVirtualDisplay(app, gen, cg));
        }
        // Ensure rỗng (không lane thật) không công bố mốc helper:
        // không mở khung 0 giây, không cướp context lượt trước.
        if (lanes > 0) {
            // Mốc helper chỉ công bố SAU khi mọi dòng đã starting: khung UI
            // mở theo mốc này không poll trên dòng cũ rồi dừng sớm/stale.
            helperActivityAtMs = System.currentTimeMillis();
            helperCompletedAtMs = 0;
            recomputeHelperCompleted();
            watchdogLanes(gen, 60000);
        }
        return new JSONObject().put("ok", true).put("lanes", lanes)
                .put("bootstrap", status(app));
    }

    /** Bấm Tắt: dừng mọi làn song song, đóng băng helper, khôi phục. */
    public static synchronized JSONObject stop(Context ctx, String source) throws Exception {
        Context app = ctx.getApplicationContext(); appCtx = app;
        // Chụp before + ghi biên nhận dở dang TRƯỚC mọi hành động tắt.
        // Cô lập Throwable từng bước tắt: một bước ném lỗi không
        // crash process, các bước còn lại vẫn chạy, lỗi vào audit.
        try { ShutdownReceipt.beginShutdown(app, source); }
        catch (Throwable e) { AppState.audit(app, "STOP_STEP_FAIL",
                "beginShutdown:" + e.getClass().getSimpleName()); }
        try { FloatingButton.eventIfIdle(app, "helper_off",
                "Đang tắt/đóng băng app phụ trợ",
                "Khôi phục trạng thái trước", ""); }
        catch (Throwable e) { AppState.audit(app, "STOP_STEP_FAIL",
                "eventIfIdle:" + e.getClass().getSimpleName()); }
        int gen = ++generation; // hủy mọi làn đang thử lại
        phase = "stopping";
        lastSource = source;
        transitionDirection = "off";
        transitionActive = true;
        transitionStartedAtMs = System.currentTimeMillis();
        transitionCompletedAtMs = 0;
        for (Component comp : COMPONENTS.values()) {
            comp.gen++; // vô hiệu lane/verify ensure của lượt trước
            comp.state = "stopping";
            comp.detailVi = "Đang tắt, chờ kiểm chứng thật…";
            comp.updatedAtMs = transitionStartedAtMs;
        }
        AppState.audit(app, "BOOTSTRAP_STOP", source);
        // Tắt = máy sạch, tuần tự một làn trong CleanOffState:
        // đóng băng Hail/Termux -> đóng VD -> tắt VLM -> ngắt bind Shizuku
        // -> ngắt Tailscale nếu Aegis bật; đồng bộ dev/ADB/ADB Wi-Fi=0,
        // gỡ Trợ năng của mình, kết thúc helper, khôi phục khóa xoay.
        // (Bản cũ chạy song song đóng băng + ngắt bind nên đóng băng có
        // thể thua cuộc đua, và không hề tắt dev/ADB/Trợ năng.)
        try { CleanOffState.enforce(app, "bootstrap_stop_" + source); }
        catch (Throwable e) { AppState.audit(app, "STOP_STEP_FAIL",
                "cleanOff:" + e.getClass().getSimpleName()); }
        // Lõi tắt ngay: nút nổi/LLM/idle/relay/phiên (ControlService ACTION_OFF).
        try {
            Intent i = new Intent(app, ControlService.class)
                    .setAction(ControlService.ACTION_OFF);
            app.startService(i);
        } catch (Throwable ignored) {
            try { LocalAgent.setEnabled(app, false); }
            catch (Throwable e) { AppState.audit(app, "STOP_STEP_FAIL",
                    "setEnabled:" + e.getClass().getSimpleName()); }
        }
        // Chỉ ghi đã tắt khi kiểm chứng thật từng dòng lõi.
        mark("accessibility", BankMode.isAccessibilityListed(app) ? "error" : "off",
                BankMode.isAccessibilityListed(app) ? "Chưa gỡ được đăng ký Trợ năng"
                        : "Đã gỡ đăng ký Trợ năng (đọc settings thật)", 0);
        boolean floatingVisible = false;
        try { floatingVisible = FloatingButton.statusJson().optBoolean("visible", false); }
        catch (Exception ignored) {}
        mark("floating", floatingVisible ? "error" : "off",
                floatingVisible ? "Icon vẫn còn hiện, watchdog sẽ gỡ" : "Icon đã ẩn (kiểm chứng thật)", 0);
        mark("relay", (!AppState.sessionActive && !AppState.relayConnected) ? "off" : "stopping",
                (!AppState.sessionActive && !AppState.relayConnected)
                        ? "Đã ngắt relay/phiên (kiểm chứng thật)" : "Đang ngắt relay/phiên…", 0);
        mark("llm", LocalModel.isHealthy() ? "stopping" : "off",
                LocalModel.isHealthy() ? "Đang dừng LLM…" : "LLM đã dừng (kiểm chứng thật)", 0);
        // Dòng helper/Hail/Termux/VD/VLM/Shizuku/ADB/xoay/bank do
        // CleanOffState báo khi từng việc thật xong; chưa xong giữ "Đang tắt".
        bootStartedAtMs = 0;
        coreReadyMs = -1;
        fullReadyMs = -1;
        if (transitionActive) phase = "stopping";
        // Deadline terminal cho dòng stopping (biên nhận tổng 120s +
        // heavy freeze): quá hạn degraded rõ, không kẹt "đang tắt".
        watchdogLanes(gen, 150000);
        LANES.execute(() -> verifyOff(app, gen));
        return status(app);
    }

    /** Deadline terminal cho mọi làn: quá hạn mà dòng còn starting/
     *  stopping/waiting thì degraded rõ, không kẹt trạng thái vô hạn. */
    private static void watchdogLanes(int gen, long delayMs) {
        // Chụp generation từng component lúc hẹn: watchdog lượt cũ
        // không degraded lane ensure/release mới cùng component.
        java.util.Map<String, Integer> gens = new java.util.HashMap<>();
        for (Component comp : COMPONENTS.values()) gens.put(comp.id, comp.gen);
        Thread t = new Thread(() -> {
            sleep(delayMs);
            if (gen != generation) return;
            for (Component comp : COMPONENTS.values()) {
                if ("starting".equals(comp.state) || "stopping".equals(comp.state)
                        || "waiting".equals(comp.state)) {
                    markGen(comp.id, gens.get(comp.id), "degraded",
                            "Quá deadline " + (delayMs / 1000)
                                    + " giây chưa tới trạng thái cuối, sẽ đối soát lại",
                            0);
                }
            }
        }, "bootstrap-lane-watchdog");
        t.setDaemon(true);
        t.start();
    }

    /** Đối soát sau reboot/mở app khi AI đang bật: ghi dòng theo trạng
     *  thái thật. Tách khỏi status() để status thuần đọc, không ghi. */
    public static synchronized void reconcileOnProcessStart(Context ctx) {
        Context app = ctx.getApplicationContext(); appCtx = app;
        if (!LocalAgent.enabled || bootStartedAtMs != 0 || !"off".equals(phase)) return;
        phase = "core_ready";
        if (AppState.accessibility != null)
            mark("accessibility", "ready", "Đã nối (đối soát)", 0);
        try {
            if (FloatingButton.statusJson().optBoolean("visible", false))
                mark("floating", "ready", "Đang hiện (đối soát)", 0);
        } catch (Exception ignored) {}
        if (AppState.sessionActive)
            mark("relay", AppState.relayConnected ? "ready" : "degraded",
                    AppState.relayConnected ? "Đã nối relay (đối soát)"
                            : "Phiên sẵn sàng, relay đang nối lại", 0);
        if (LocalModel.isHealthy()) mark("llm", "ready", "Đã nạp (đối soát)", 0);
    }

    /** Đối soát lõi tắt bằng trạng thái thật, không chờ mù/không ghi cho có. */
    private static void verifyOff(Context app, int gen) {
        for (int i = 0; i < 60 && gen == generation; i++) {
            boolean a11yOff = !BankMode.isAccessibilityListed(app);
            boolean floatOff = true;
            try { floatOff = !FloatingButton.statusJson().optBoolean("visible", false); }
            catch (Exception ignored) {}
            boolean relayOff = !AppState.sessionActive && !AppState.relayConnected;
            boolean llmOff = !LocalModel.isHealthy();
            if (a11yOff && "stopping".equals(c("accessibility").state))
                mark("accessibility", "off", "Đã gỡ đăng ký Trợ năng (đọc settings thật)", 0);
            if (floatOff && "stopping".equals(c("floating").state))
                mark("floating", "off", "Icon đã ẩn (kiểm chứng thật)", 0);
            if (relayOff && "stopping".equals(c("relay").state))
                mark("relay", "off", "Đã ngắt relay/phiên (kiểm chứng thật)", 0);
            if (llmOff && "stopping".equals(c("llm").state))
                mark("llm", "off", "LLM đã dừng (kiểm chứng thật)", 0);
            if (a11yOff && floatOff && relayOff && llmOff) return;
            sleep(250);
        }
        if (gen != generation) return;
        if ("stopping".equals(c("accessibility").state))
            mark("accessibility", "error", "Quá 15 giây vẫn chưa gỡ được Trợ năng", 0);
        if ("stopping".equals(c("floating").state))
            mark("floating", "error", "Quá 15 giây icon vẫn còn hiện", 0);
        if ("stopping".equals(c("relay").state))
            mark("relay", "error", "Quá 15 giây relay/phiên vẫn còn nối", 0);
        if ("stopping".equals(c("llm").state))
            mark("llm", "error", "Quá 15 giây LLM vẫn còn khỏe/chạy", 0);
    }

    /** markOff theo generation: verify release cũ không đè ready của
     *  ensure mới, không gỡ token ensure. */
    private static synchronized boolean markOffGen(String id, int gen,
            String detailVi) {
        if (gen != c(id).gen) return false;
        markOff(id, detailVi);
        return true;
    }
    private static void markOff(String id, String detailVi) {
        Component comp = c(id);
        comp.state = "off";
        comp.detailVi = detailVi;
        comp.readyMs = -1;
        comp.updatedAtMs = System.currentTimeMillis();
        long laneToken;
        synchronized (comp) { laneToken = comp.phoneOpToken; comp.phoneOpToken = 0; }
        FloatingButton.phoneOpFinished(laneToken);
        if ("helper_on".equals(FloatingButton.state())
                || "helper_off".equals(FloatingButton.state()))
            FloatingButton.phoneOpFinishedEvent();
        recomputeTransition();
        // Thiếu dòng này helperCompletedAtMs=0, UI tính giây helper
        // phình mãi sau release xong thật.
        recomputeHelperCompleted();
    }

    // ---------- Các làn nền ----------

    private static void laneAccessibility(Context app, int gen, int cg) {
        long t0 = SystemClock.uptimeMillis();
        for (int attempt = 1; attempt <= 4 && gen == generation; attempt++) {
            c("accessibility").attempts = attempt; if (attempt > 1) FloatingButton.eventIfIdle(app, "retrying", "Thử lại nối Trợ năng", "Lần " + attempt + "/4", "");
            if (BankMode.isActive(app)) {
                markGen("accessibility", cg, "suspended_bank",
                        "Ngân hàng đang mở: Trợ năng tắt thật theo chế độ ngân hàng", t0);
                return;
            }
            if (AppState.accessibility != null) {
                markGen("accessibility", cg, "ready", "Đã nối, nhìn thay đổi màn hình trực tiếp", t0);
                return;
            }
            // Đã cấp WRITE_SECURE_SETTINGS một lần thì tự đăng ký lại ở nền,
            // không bắt Hào vào Cài đặt. Chưa có quyền thì báo blocked rõ.
            if (PrivilegeManager.hasWriteSecureSettings(app)) {
                ensureAccessibilityListed(app);
            } else {
                markGen("accessibility", cg, "blocked",
                        "Chưa có quyền ghi cài đặt: cần cấp một lần qua ADB", t0);
                return;
            }
            sleep(400L * attempt);
        }
        if (gen == generation) {
            markGen("accessibility", cg, AppState.accessibility != null ? "ready" : "degraded",
                    AppState.accessibility != null ? "Đã nối" :
                            "Đã đăng ký nhưng Android chưa nối dịch vụ, sẽ tự kiểm tra lại", t0);
        }
    }

    private static void ensureAccessibilityListed(Context app) {
        if (BankMode.isActive(app)) return; // bank vào giữa lane
        try {
            String comp = new ComponentName(app, ControlAccessibilityService.class)
                    .flattenToString();
            String cur = Settings.Secure.getString(app.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur == null) cur = "";
            boolean listed = false;
            for (String part : cur.split(":")) {
                if (comp.equals(part.trim())) listed = true;
            }
            if (!listed) {
                String next = cur.isEmpty() ? comp : cur + ":" + comp;
                Settings.Secure.putString(app.getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next);
            }
            Settings.Secure.putInt(app.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Exception ignored) {}
    }

    private static void laneFloating(Context app, int gen, int cg) {
        long t0 = SystemClock.uptimeMillis();
        for (int attempt = 1; attempt <= 4 && gen == generation; attempt++) {
            c("floating").attempts = attempt; if (attempt > 1) FloatingButton.eventIfIdle(app, "retrying", "Thử lại hiện icon nổi", "Lần " + attempt + "/4", "");
            if (BankMode.isActive(app)) {
                markGen("floating", cg, "suspended_bank", "Ẩn trong ngân hàng", t0);
                return;
            }
            try { FloatingButton.start(app); } catch (Exception ignored) {}
            sleep(250L * attempt);
            try {
                if (FloatingButton.statusJson().optBoolean("visible", false)) {
                    markGen("floating", cg, "ready", "Icon Bản 3 hiện ổn định", t0);
                    return;
                }
            } catch (Exception ignored) {}
        }
        if (gen == generation) {
            markGen("floating", cg, "degraded",
                    "Chưa thấy nút nổi: kiểm tra quyền hiển thị trên app khác/Trợ năng", t0);
        }
    }

    private static void laneRelay(Context app, int gen, int cg) {
        long t0 = SystemClock.uptimeMillis();
        for (int attempt = 1; attempt <= 4 && gen == generation; attempt++) {
            c("relay").attempts = attempt; if (attempt > 1) FloatingButton.eventIfIdle(app, "retrying", "Thử lại nối relay", "Lần " + attempt + "/4", "");
            try {
                Intent i = new Intent(app, ControlService.class)
                        .setAction(ControlService.ACTION_START);
                app.startForegroundService(i);
            } catch (Exception e) {
                markGen("relay", cg, "degraded",
                        "Android chặn khởi động nền: mở Aegis một lần (" +
                                e.getClass().getSimpleName() + ")", t0);
                return;
            }
            // Relay nối mạng có thể chậm hơn lõi: chờ có hạn, quá hạn thì
            // degraded nhưng phiên tại máy vẫn sẵn sàng, relay tự nối lại.
            for (int i = 0; i < 20 && gen == generation; i++) {
                if (AppState.sessionActive && AppState.relayConnected) {
                    markGen("relay", cg, "ready", "Đã nối relay, Lead đánh thức được", t0);
                    return;
                }
                sleep(250);
            }
            if (AppState.sessionActive) {
                markGen("relay", cg, "degraded",
                        "Phiên tại máy sẵn sàng, relay đang tự nối lại: " +
                                AppState.relayState, t0);
                return;
            }
            sleep(500L * attempt);
        }
        // Hết 4 lần mà phiên chưa active: terminal degraded rõ,
        // không kẹt starting/token chờ watchdog 90 giây.
        if (gen == generation) {
            markGen("relay", cg, "degraded",
                    "Relay/phiên chưa nối sau 4 lần thử, sẽ tự nối lại khi mở Aegis", t0);
        }
    }

    private static void laneLlm(Context app, int gen, int cg) {
        long t0 = SystemClock.uptimeMillis();
        c("llm").attempts = 1;
        LocalModel.warmupAsync(app);
        // LLM nạp vài giây là bình thường; lõi thao tác/playbook không chờ nó.
        for (int i = 0; i < 240 && gen == generation; i++) {
            if (LocalModel.isHealthy()) {
                long loadMs = -1;
                try { loadMs = LocalModel.status(app).optLong("llmServerLoadMs", -1); } catch (Exception ignored) {}
                markGen("llm", cg, "ready",
                        "Đã nạp xong" + (loadMs >= 0 ? " (" + loadMs + " ms)" : ""), t0);
                return;
            }
            sleep(250);
        }
        if (gen == generation) {
            markGen("llm", cg, "degraded",
                    "LLM chưa khỏe: playbook/phản xạ vẫn chạy, lệnh cần mô hình sẽ chờ/thử lại", t0);
        }
    }

    private static void laneShizuku(Context app, int gen, boolean required, int cg) {
        long t0 = SystemClock.uptimeMillis();
        if (BankMode.isActive(app)) {
            markGen("shizuku", cg, "suspended_bank",
                    "Ngân hàng đang mở: không bind helper", t0);
            return;
        }
        String lastBindError = "";
        for (int attempt = 1; attempt <= 3 && gen == generation
                && cg == compGen("shizuku"); attempt++) {
            if (BankMode.isActive(app)) {
                markGen("shizuku", cg, "suspended_bank",
                        "Ngân hàng đang mở: dừng bind helper giữa chừng", t0);
                return;
            }
            c("shizuku").attempts = attempt; if (attempt > 1) FloatingButton.eventIfIdle(app, "retrying", "Thử lại bind Shizuku", "Lần " + attempt + "/3", "");
            try {
                NearRootManager.init(app);
                if (!PrivilegeManager.isInstalled(app, PrivilegeManager.PKG_SHIZUKU)) {
                    markGen("shizuku", cg, "not_needed", "Chưa cài Shizuku", t0);
                    return;
                }
                if (!NearRootManager.binderAlive()) {
                    // Không mở app tiền cảnh. Server chết sau reboot cần ADB/
                    // root/Device Owner mới dựng lại được; báo rõ + kiểm tra lại.
                    // Còn lượt thử thì giữ starting + token; degraded
                    // terminal chỉ ở lần cuối (sau vòng lặp).
                    markGen("shizuku", cg,
                            !required ? "not_needed"
                                    : attempt < 3 ? "starting" : "degraded",
                            "Binder chưa sống (thường sau reboot): lõi vẫn chạy, " +
                                    "quyền sâu chờ ADB/Shizuku khởi động nền", t0);
                    if (!required) return;
                    sleep(5000L * attempt);
                    continue;
                }
                if (!NearRootManager.permissionGranted()) {
                    markGen("shizuku", cg, "blocked",
                            "Cần xác nhận cấp quyền cho Aegis một lần trong Shizuku", t0);
                    return;
                }
                JSONObject r = NearRootManager.bind(app);
                if (r.optBoolean("ok", false)) {
                    markGen("shizuku", cg, "ready", "Đã bind shell UID 2000 ở nền", t0);
                    return;
                }
                lastBindError = r.optString("error", "bind_failed");
            } catch (Exception e) {
                lastBindError = e.getClass().getSimpleName() + ":" + e.getMessage();
                markGen("shizuku", cg, attempt < 3 ? "starting" : "degraded",
                        "Bind lỗi lần " + attempt + "/3: " + lastBindError, t0);
            }
            sleep(1000L * attempt);
        }
        // Bind fail đủ 3 lần: terminal degraded + gỡ token lane,
        // không kẹt starting chờ watchdog.
        if (gen == generation) {
            markGen("shizuku", cg, "degraded",
                    "Bind Shizuku chưa đạt sau 3 lần thử ("
                            + (lastBindError.isEmpty()
                                    ? "binder_not_alive" : lastBindError)
                            + "), lõi vẫn chạy, "
                            + "ensure-helper sẽ thử lại khi việc cần", t0);
        }
    }

    private static void laneTailscale(Context app, int gen, int cg) {
        long t0 = SystemClock.uptimeMillis();
        if (BankMode.isActive(app)) {
            markGen("tailscale", cg, "suspended_bank",
                    "Ngân hàng đang mở: không nối VPN helper", t0);
            return;
        }
        SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean prevVpn = PrivilegeManager.vpnActive(app);
        // Không nhận ownership trước khi nối thật: connect fail/
        // chưa cài không để lại owned giả/dirty vĩnh viễn.
        p.edit().putBoolean(K_BOOT_PREV_VPN, prevVpn)
                .putBoolean(K_BOOT_TAILSCALE_ON, false).apply();
        if (prevVpn) {
            markGen("tailscale", cg, "ready", "VPN đã nối sẵn, giữ nguyên", t0);
            return;
        }
        if (!PrivilegeManager.isInstalled(app, PrivilegeManager.PKG_TAILSCALE)) {
            markGen("tailscale", cg, "not_needed", "Chưa cài Tailscale", t0);
            return;
        }
        for (int attempt = 1; attempt <= 3 && gen == generation
                && cg == compGen("tailscale"); attempt++) {
            c("tailscale").attempts = attempt;
            if (BankMode.isActive(app)) {
                markGen("tailscale", cg, "suspended_bank",
                        "Ngân hàng đang mở: dừng nối VPN giữa chừng", t0);
                return;
            }
            // Broadcast intent chính thức của Tailscale: nối nền, không mở
            // app tiền cảnh, không chạm nút bằng Trợ năng.
            sendTailscale(app, true);
            for (int i = 0; i < 20 && gen == generation; i++) {
                if (PrivilegeManager.vpnActive(app)) {
                    CleanOffState.markTailscaleOwned(app);
                    markGen("tailscale", cg, "ready", "Đã nối VPN bằng intent nền", t0);
                    return;
                }
                sleep(250);
            }
        }
        if (gen == generation) {
            markGen("tailscale", cg, "degraded",
                    "Chưa thấy VPN: có thể cần đăng nhập/xác nhận VPN một lần", t0);
        }
    }

    private static void sendTailscale(Context app, boolean connect) {
        try {
            Intent i = new Intent(connect
                    ? "com.tailscale.ipn.CONNECT_VPN"
                    : "com.tailscale.ipn.DISCONNECT_VPN");
            i.setPackage(PrivilegeManager.PKG_TAILSCALE);
            app.sendBroadcast(i);
        } catch (Exception ignored) {}
    }

    private static void laneUnfreeze(Context app, int gen, String id, String pkg, int cg) {
        long t0 = SystemClock.uptimeMillis();
        if (BankMode.isActive(app)) {
            markGen(id, cg, "suspended_bank",
                    "Ngân hàng đang mở: không mở băng helper", t0);
            return;
        }
        c(id).attempts = 1;
        if (!PrivilegeManager.isInstalled(app, pkg)) {
            markGen(id, cg, "not_needed", "Chưa cài, không cần mở", t0);
            return;
        }
        // Mở băng cần shell Shizuku; chưa có thì báo degraded, không mở
        // app tiền cảnh hàng loạt.
        laneShizuku(app, gen, true, compGen("shizuku"));
        if (cg != compGen(id)) return; // release mới đã thay thế
        if (BankMode.isActive(app)) {
            markGen(id, cg, "suspended_bank",
                    "Ngân hàng đang mở: dừng mở băng giữa chừng", t0);
            return;
        }
        try {
            JSONObject r = NearRootManager.helperFreeze(app,
                    new JSONObject().put("package", pkg), false);
            if (r.optBoolean("ok", true)) {
                markGen(id, cg, "ready", "Đã mở băng ở nền, xong việc sẽ đóng lại", t0);
            } else {
                markGen(id, cg, "degraded", "Mở băng chưa đạt: " + r.optString("error", ""), t0);
            }
        } catch (Exception e) {
            markGen(id, cg, "degraded",
                    "Chưa mở băng được " + pkg + " (cần Shizuku sống): " +
                            e.getClass().getSimpleName() + ":" + e.getMessage(), t0);
        }
    }

    /** Một lane release-helper: bump generation component (vô hiệu
     *  lane ensure cũ), đánh dấu stopping TRƯỚC khi công bố mốc helper
     *  cho UI, token phoneOp riêng bao trọn việc async tới finally
     *  (kể cả verifyRelease đọc lại), xong/lỗi đều gỡ đúng chủ.
     *  Work nhận generation của lane để verify/mark đúng lượt. */
    private static void releaseLane(String id,
            java.util.function.IntConsumer work) {
        Component comp = c(id);
        int cg = bumpCompGen(id);
        mark(id, "stopping", "Đang tắt " + comp.labelVi
                + ", chờ kiểm chứng thật…", 0);
        long token = FloatingButton.phoneOpBegin(
                "Đang tắt " + comp.labelVi, 180000);
        LANES.execute(() -> {
            try {
                // Ensure mới đã thay thế lượt release này trước khi
                // work chạy: không freeze/unbind đè lượt mới.
                if (cg == compGen(id)) work.accept(cg);
            } finally { FloatingButton.phoneOpFinished(token); }
        });
    }

    /** Làn tuần tự duy nhất: đóng băng Termux -> Hail -> ngắt bind
     *  Shizuku. Mỗi component bump gen + stopping + token riêng ngay
     *  từ đầu; bước nào bị ensure/start/stop mới thay thế (gen lệch)
     *  thì bỏ đúng bước đó, các bước còn lại vẫn chạy. */
    private static void releaseFreezeThenShizuku(Context app,
            boolean relTermux, boolean relHail, boolean relShizuku) {
        String[][] plan = {
                relTermux ? new String[]{"termux", "com.termux"} : null,
                relHail ? new String[]{"hail", "com.aistra.hail"} : null,
        };
        int[] gens = new int[3];
        long[] tokens = new long[3];
        String[] ids = {"termux", "hail", "shizuku"};
        boolean[] want = {relTermux, relHail, relShizuku};
        for (int i = 0; i < 3; i++) {
            if (!want[i]) continue;
            gens[i] = bumpCompGen(ids[i]);
            mark(ids[i], "stopping", "Đang tắt " + c(ids[i]).labelVi
                    + ", chờ kiểm chứng thật…", 0);
            tokens[i] = FloatingButton.phoneOpBegin(
                    "Đang tắt " + c(ids[i]).labelVi, 180000);
        }
        LANES.execute(() -> {
            try {
                for (int i = 0; i < 2; i++) {
                    if (plan[i] == null || gens[i] != compGen(ids[i])) continue;
                    String cause = "";
                    try {
                        JSONObject r = NearRootManager.helperFreeze(app,
                                new JSONObject().put("package", plan[i][1]), true);
                        if (!r.optBoolean("ok", false))
                            cause = r.optString("error",
                                    "freeze_" + plan[i][1] + "_failed");
                    } catch (Exception e) {
                        cause = "freeze_" + plan[i][1] + "_failed:"
                                + e.getClass().getSimpleName() + ":"
                                + e.getMessage();
                    }
                    verifyRelease(app, ids[i], ids[i], "frozen",
                            c(ids[i]).labelVi + " đã đóng băng (suspended=true)",
                            gens[i], cause);
                }
                if (relShizuku && gens[2] == compGen("shizuku")) {
                    String cause = "";
                    try { NearRootManager.unbind(app); }
                    catch (Exception e) {
                        cause = "unbind_failed:"
                                + e.getClass().getSimpleName() + ":"
                                + e.getMessage();
                    }
                    verifyRelease(app, "shizuku", "shizuku_bind", "off",
                            "Đã ngắt bind Shizuku (shellReady=false)",
                            gens[2], cause);
                }
            } finally {
                for (long token : tokens)
                    FloatingButton.phoneOpFinished(token);
            }
        });
    }

    /** Xong việc: đóng/tắt đúng helper đã mở, chỉ ghi đã tắt khi đọc
     *  lại thật khớp; chưa khớp = degraded, không ghi cho có. */
    public static synchronized JSONObject releaseHelper(Context ctx, JSONObject req) throws Exception {
        Context app = ctx.getApplicationContext(); appCtx = app;
        if (BankMode.isActive(app)) {
            return new JSONObject().put("ok", false)
                    .put("error", "bank_mode_active_helpers_blocked")
                    .put("bootstrap", status(app));
        }
        int lanes = 0;
        if (req.optBoolean("releaseVirtualDisplay", false) || req.optBoolean("needVirtualDisplay", false)) {
            lanes++;
            releaseLane("virtual_display", cg -> {
                try { NearRootManager.virtualDisplay(app, new JSONObject().put("action","release")); } catch (Exception ignored) {}
                verifyRelease(app, "virtual_display", "virtual_display", "off",
                        "Màn hình ảo đã đóng (đọc lại DisplayManager)", cg);
            });
        }
        if (req.optBoolean("releaseVlm", false) || req.optBoolean("needVlm", false)) {
            lanes++;
            // VLM tắt đồng bộ: vẫn stopping + token bao trọn tới finally.
            int cg = bumpCompGen("vlm");
            mark("vlm", "stopping", "Đang tắt VLM, chờ kiểm chứng thật…", 0);
            long token = FloatingButton.phoneOpBegin("Đang tắt VLM", 180000);
            try {
                LocalModel.cancelVlm(app);
                verifyRelease(app, "vlm", "vlm", "off",
                        "VLM đã tắt (process không chạy), xóa ảnh tạm", cg);
            } finally { FloatingButton.phoneOpFinished(token); }
        }
        // Freeze Termux/Hail + ngắt bind Shizuku TUẦN TỰ một làn:
        // freeze cần shell còn bind (bản cũ ba làn song song, unbind
        // có thể thắng cuộc đua làm freeze fail). Lỗi freeze nêu
        // package + nguyên nhân trong dòng degraded, không nuốt.
        boolean relTermux = req.optBoolean("releaseTermux", false);
        boolean relHail = req.optBoolean("releaseHail", false);
        boolean relShizuku = req.optBoolean("releaseShizuku", false);
        if (relTermux || relHail || relShizuku) {
            lanes += (relTermux ? 1 : 0) + (relHail ? 1 : 0)
                    + (relShizuku ? 1 : 0);
            releaseFreezeThenShizuku(app, relTermux, relHail, relShizuku);
        }
        if (req.optBoolean("releaseTailscale", false)) { lanes++; releaseLane("tailscale", cg -> {
            SharedPreferences p=app.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
            boolean aegisOn = p.getBoolean(K_BOOT_TAILSCALE_ON,false)
                    && !p.getBoolean(K_BOOT_PREV_VPN,false);
            if (aegisOn) {
                sendTailscale(app,false);
                // Chỉ xóa cờ sở hữu khi probe VPN tắt thật; chưa tắt
                // giữ cờ để lượt sau ngắt tiếp, không thành VPN của Hào.
                if (verifyRelease(app, "tailscale", "tailscale_vpn", "off",
                        "VPN Aegis bật đã ngắt (đọc lại mạng thật)", cg))
                    p.edit().putBoolean(K_BOOT_TAILSCALE_ON,false).apply();
            } else {
                p.edit().putBoolean(K_BOOT_TAILSCALE_ON,false).apply();
                markOffGen("tailscale", cg, PrivilegeManager.vpnActive(app)
                        ? "VPN của bạn giữ nguyên, Aegis không đụng"
                        : "VPN đã tắt (đọc lại mạng thật)");
            }
        }); }
        // releaseShizuku đã gộp vào làn tuần tự freeze->unbind ở trên.
        // Release rỗng không công bố mốc helper (không khung 0 giây).
        if (lanes > 0) {
            // Mốc helper công bố sau cùng: khung UI mở ra đã thấy dòng
            // stopping thật, poll không dừng sớm trên trạng thái cũ và
            // không stale; lane xong nhanh thì thấy off/degraded cuối luôn.
            helperActivityAtMs = System.currentTimeMillis();
            helperCompletedAtMs = 0;
            recomputeHelperCompleted();
            watchdogLanes(generation, 60000);
        }
        return new JSONObject().put("ok",true).put("lanes",lanes)
                .put("bootstrap",status(app));
    }

    /** Đọc lại tối đa 5 giây; khớp đích mới markOff, không khớp degraded.
     *  Generation lệch (ensure/start/stop mới) thì dừng, không mark/gỡ
     *  token của lượt mới. Trả true chỉ khi off kiểm chứng + còn gen. */
    private static boolean verifyRelease(Context app, String rowId, String probeId,
                                      String wantState, String okDetail, int cg) {
        return verifyRelease(app, rowId, probeId, wantState, okDetail, cg, "");
    }
    private static boolean verifyRelease(Context app, String rowId, String probeId,
                                      String wantState, String okDetail, int cg,
                                      String cause) {
        JSONObject probe = null;
        for (int i = 0; i < 20; i++) {
            if (cg != compGen(rowId)) return false;
            probe = ShutdownReceipt.probeItem(app, probeId);
            String state = probe.optString("state", "unknown");
            if (wantState.equals(state)
                    || ("frozen".equals(wantState) && "not_installed".equals(state))) {
                return markOffGen(rowId, cg, okDetail);
            }
            sleep(250);
        }
        markGen(rowId, cg, "degraded",
                "Chưa kiểm chứng được đã tắt: " + (probe == null ? "unknown"
                        : probe.optString("state") + " · " + probe.optString("detail"))
                        + (cause == null || cause.isEmpty() ? ""
                                : " · nguyên nhân: " + cause), 0);
        return false;
    }
    private static void laneVirtualDisplay(Context app, int gen, int cg) {
        long t0=SystemClock.uptimeMillis(); c("virtual_display").attempts=1;
        if (BankMode.isActive(app)) {
            markGen("virtual_display", cg, "suspended_bank",
                    "Ngân hàng đang mở: không tạo màn hình ảo", t0);
            return;
        }
        laneShizuku(app, gen, true, compGen("shizuku"));
        if (cg != compGen("virtual_display")) return;
        if (BankMode.isActive(app)) {
            markGen("virtual_display", cg, "suspended_bank",
                    "Ngân hàng đang mở: dừng tạo màn hình ảo giữa chừng", t0);
            return;
        }
        try { JSONObject r=NearRootManager.virtualDisplay(app,new JSONObject().put("action","create"));
            markGen("virtual_display", cg, r.optBoolean("ok",false)?"ready":"degraded",
                 r.optBoolean("ok",false)?"Đã tạo, xong việc release-helper sẽ đóng":"Tạo chưa đạt: "+r.optString("error",""), t0);
        } catch(Exception e){ markGen("virtual_display", cg,"degraded","Cần Shizuku sống: "+e.getClass().getSimpleName(),t0); }
    }
    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- Trạng thái / endpoint ----------

    /** Thuần đọc: không mark/không đổi phase/không gọi mạng. Đối soát
     *  ghi dòng nằm ở reconcileOnProcessStart/start/stop. */
    /** Checklist 14 dòng luôn hiện ở menu chính: ngoài transition,
     *  đối soát từng dòng từ probe thật (không tin cờ cũ). Trong
     *  transition lane/CleanOff là nguồn sự thật, không chen. */
    public static synchronized void reconcileChecklist(Context ctx) {
        try {
            if (transitionActive) return;
            for (Component c : COMPONENTS.values())
                if ("starting".equals(c.state) || "stopping".equals(c.state)
                        || "waiting".equals(c.state)) return;
            Context app = ctx.getApplicationContext(); appCtx = app;
            boolean on = LocalAgent.enabled;
            boolean a11yListed = BankMode.isAccessibilityListed(app);
            mark("accessibility",
                    AppState.accessibility != null ? "ready"
                            : a11yListed ? "degraded" : "off",
                    AppState.accessibility != null ? "Đã nối (probe thật)"
                            : a11yListed ? "Đã đăng ký, chưa nối"
                            : "Đã gỡ đăng ký (probe thật)", 0);
            boolean floating = false;
            try { floating = FloatingButton.statusJson()
                    .optBoolean("visible", false); } catch (Throwable ignored) {}
            mark("floating", floating ? "ready" : "off",
                    floating ? "Đang hiện (probe thật)" : "Đã ẩn (probe thật)", 0);
            mark("relay", AppState.relayConnected ? "ready"
                            : AppState.sessionActive ? "degraded" : "off",
                    AppState.relayConnected ? "Đã nối relay (probe thật)"
                            : AppState.sessionActive ? "Phiên sẵn sàng, relay đang nối lại"
                            : "Đã ngắt (probe thật)", 0);
            mark("llm", LocalModel.isHealthy() ? "ready" : "off",
                    LocalModel.isHealthy() ? "Đã nạp (probe thật)"
                            : "Đã dừng/chưa nạp (probe thật)", 0);
            SharedPreferences p = app.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE);
            boolean helper = p.getBoolean("helper_active", false);
            mark("helper", helper ? "ready" : on ? "not_needed" : "off",
                    helper ? "Phiên helper đang mở"
                            : on ? "Chưa mở, chỉ khi việc cần" : "Đã kết thúc", 0);
            boolean shell = NearRootManager.shellReady();
            boolean binder = NearRootManager.binderAlive();
            mark("shizuku", shell ? "ready" : binder ? "degraded"
                            : on ? "not_needed" : "off",
                    shell ? "Shell đã bind (probe thật)"
                            : binder ? "Binder còn sống, shell chưa bind"
                            : on ? "Chưa mở, chỉ khi việc cần" : "Đã tắt (probe thật)", 0);
            for (String[] hp : new String[][]{{"hail","com.aistra.hail"},
                    {"termux","com.termux"}}) {
                JSONObject probe = NearRootManager
                        .packageFreezeProbe(app, hp[1]);
                boolean installed = probe.optBoolean("installed", true);
                boolean frozen = probe.optBoolean("suspended")
                        || probe.optBoolean("disabled");
                mark(hp[0], !installed ? "not_needed"
                                : frozen ? (on ? "not_needed" : "off")
                                : helper ? "ready" : "degraded",
                        !installed ? "Chưa cài"
                                : frozen ? "Đã đóng băng (probe thật)"
                                : helper ? "Đang mở băng cho phiên helper"
                                : "Đang mở băng ngoài phiên helper", 0);
            }
            String vd = ShutdownReceipt.probeItem(app, "virtual_display")
                    .optString("state", "unknown");
            mark("virtual_display", "on".equals(vd) ? "ready"
                            : "off".equals(vd) ? (on ? "not_needed" : "off")
                            : "degraded",
                    "Probe thật: " + vd, 0);
            String vlm = ShutdownReceipt.probeItem(app, "vlm")
                    .optString("state", "unknown");
            mark("vlm", "on".equals(vlm) ? "ready"
                            : "off".equals(vlm) ? (on ? "not_needed" : "off")
                            : "degraded",
                    "Probe thật: " + vlm, 0);
            int dev = getGlobal(app,
                    android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
            int adb = getGlobal(app,
                    android.provider.Settings.Global.ADB_ENABLED);
            int wifi = getGlobal(app, "adb_wifi_enabled");
            boolean devOn = dev == 1 || adb == 1 || wifi == 1;
            boolean devUnknown = dev < 0 || adb < 0 || wifi < 0;
            mark("adb", devUnknown ? "degraded" : devOn ? "ready" : "off",
                    "Nhà phát triển/ADB/Gỡ lỗi Wi-Fi = "
                            + dev + "/" + adb + "/" + wifi + " (đọc thật)", 0);
            boolean vpn = PrivilegeManager.vpnActive(app);
            boolean owned = CleanOffState.tailscaleOwned(app);
            mark("tailscale", vpn ? "ready" : "off",
                    vpn ? (owned ? "VPN Aegis bật đang nối"
                                    : "VPN của bạn đang nối, giữ nguyên")
                            : owned ? "VPN đã tắt, ownership chờ dọn"
                            : "VPN không nối (probe thật)", 0);
            mark("rotation", "ready",
                    "Khóa xoay giữ nguyên của bạn (không đụng)", 0);
            org.json.JSONArray reasons = CleanOffState.dirtyReasons(app);
            boolean clean = !on && reasons.length() == 0;
            mark("bank_clean", on ? "not_needed" : clean ? "off" : "degraded",
                    on ? "AI đang bật, chưa xét sạch ngân hàng"
                            : clean ? "Máy sạch (probe thật)"
                            : "Chưa sạch: " + reasons.toString(), 0);
        } catch (Throwable ignored) {}
    }

    public static JSONObject status(Context ctx) throws Exception {
        String shownPhase = LocalAgent.enabled && bootStartedAtMs == 0
                && "off".equals(phase) ? "core_ready" : phase;
        JSONArray arr = new JSONArray();
        for (Component comp : COMPONENTS.values()) arr.put(comp.json());
        long elapsed = bootStartedAtMs == 0 ? -1
                : SystemClock.uptimeMillis() - bootStartedAtMs;
        return new JSONObject()
                .put("phase", shownPhase)
                .put("source", lastSource)
                .put("elapsedMs", elapsed)
                .put("coreReadyMs", coreReadyMs)
                .put("fullReadyMs", fullReadyMs)
                .put("foregroundCarousel", false)
                .put("policyVi", "Bật một chạm: lõi song song nền; helper chỉ mở khi việc cần; " +
                        "tắt thì dọn sạch như chưa bật: dev/ADB/Trợ năng tắt, đóng băng helper, VPN Aegis bật thì ngắt")
                .put("crash", CrashGuard.statusJson(ctx))
                .put("tailscaleOwnedByAegis",
                        CleanOffState.tailscaleOwned(ctx))
                .put("tailscalePrevVpn", CleanOffState.tailscalePrevVpn(ctx))
                .put("transitionDirection", transitionDirection)
                .put("transitionActive", transitionActive)
                .put("transitionStartedAtMs", transitionStartedAtMs)
                .put("transitionCompletedAtMs", transitionCompletedAtMs)
                .put("transitionHasProblem", transitionHasProblem())
                .put("helperActivityAtMs", helperActivityAtMs)
                .put("helperCompletedAtMs", helperCompletedAtMs)
                .put("shutdownReceipt", ShutdownReceipt.statusJson(ctx))
                .put("components", arr);
    }

    public static JSONObject handle(Context ctx, JSONObject req) throws Exception {
        String action = req.optString("action", "status");
        switch (action) {
            case "start":
                return new JSONObject().put("ok", true)
                        .put("bootstrap", start(ctx, "lead_command"));
            case "stop":
                return new JSONObject().put("ok", true)
                        .put("bootstrap", stop(ctx, "lead_command"));
            case "ensure-helper":
                return ensureHelper(ctx, req);
            case "release-helper":
                return releaseHelper(ctx, req);
            case "status":
            default:
                return new JSONObject().put("ok", true)
                        .put("bootstrap", status(ctx));
        }
    }
}
