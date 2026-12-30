package vn.hao.phonecontrol;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import java.text.Normalizer;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Mô hình thật tại máy: Qwen3-4B llama-server thường trú khi AI bật;
 *  Qwen3-VL-2B nạp theo nhu cầu, tắt LLM trước để không giữ hai model lớn. */
public final class LocalModel {
    public static final String MODEL_NAME = "Qwen3-4B-Instruct-2507-Q4_K_M.gguf";
    public static final String VLM_NAME = "Qwen3VL-2B-Instruct-Q4_K_M.gguf";
    public static final String MMPROJ_NAME = "mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf";
    private static final int SERVER_PORT = 18080;
    private static Process serverProcess;
    private static long serverLoadMs = -1;
    private static int serverThreads = 6;
    private static final Object LOCK = new Object();
    private static volatile Process vlmProcess;
    private static final java.util.concurrent.atomic.AtomicBoolean vlmInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static volatile boolean healthCache; private static volatile long healthCacheAt;
    public static boolean isHealthy() { long now=System.currentTimeMillis(); if(now-healthCacheAt<2000) return healthCache; boolean h=serverHealthy(); healthCache=h; healthCacheAt=now; return h; }
    public static boolean vlmRunning(){ Process pr=vlmProcess; return pr!=null && pr.isAlive(); }
    public static boolean vlmReady(Context ctx){ return bin(ctx,"libllama-mtmd-cli.so").exists() && new File(modelDir(ctx),VLM_NAME).length()>100000000L && new File(modelDir(ctx),MMPROJ_NAME).exists(); }
    public static void cancelVlm(Context ctx){ Process pr=vlmProcess; if(pr!=null&&pr.isAlive()) pr.destroyForcibly(); try{new File(ctx.getCacheDir(),"vlm-screen.jpg").delete();}catch(Exception ignored){} }
    private LocalModel() {}

    public static File modelDir(Context ctx) {
        File d = new File(ctx.getExternalFilesDir(null), "models");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    private static File bin(Context ctx, String name) {
        return new File(ctx.getApplicationInfo().nativeLibraryDir, name);
    }
    public static JSONObject status(Context ctx) throws Exception {
        JSONObject o = new JSONObject();
        for (String b : new String[]{"libllama-cli.so","libllama-server.so",
                "libllama-mtmd-cli.so","libonnxruntime.so","libsherpa-onnx-jni.so"}) {
            File f = bin(ctx, b); o.put(b, f.exists() ? f.length() : 0);
        }
        o.put("runtimePresent", bin(ctx,"libllama-server.so").exists()
                || bin(ctx,"libllama-cli.so").exists());
        for (String n : new String[]{MODEL_NAME, VLM_NAME, MMPROJ_NAME}) {
            File f = new File(modelDir(ctx), n);
            o.put(n, f.exists() ? f.length() : 0);
        }
        synchronized (LOCK) {
            o.put("llmServerRunning", serverProcess != null && serverProcess.isAlive());
            o.put("llmServerLoadMs", serverLoadMs);
            o.put("llmServerThreads", serverThreads);
        }
        Runtime r = Runtime.getRuntime();
        o.put("jvmUsedMb", (r.totalMemory() - r.freeMemory()) / 1048576);
        o.put("processRssMb", rssMb());
        return o;
    }
    private static long rssMb() {
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/self/status"))) {
            String line;
            while ((line = br.readLine()) != null)
                if (line.startsWith("VmRSS:"))
                    return Long.parseLong(line.replaceAll("[^0-9]","")) / 1024;
        } catch (Exception ignored) {}
        return -1;
    }
    private static boolean serverHealthy() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(
                "http://127.0.0.1:" + SERVER_PORT + "/health").openConnection();
            c.setConnectTimeout(1000); c.setReadTimeout(2000);
            int code = c.getResponseCode(); c.disconnect();
            return code == 200;
        } catch (Exception e) { return false; }
    }
    private static boolean ensureServer(Context ctx, int threads) throws Exception {
        synchronized (LOCK) {
            if (serverProcess != null && serverProcess.isAlive() && serverHealthy())
                return true;
            stopServerLocked();
            File bin = bin(ctx, "libllama-server.so");
            File model = new File(modelDir(ctx), MODEL_NAME);
            if (!bin.exists() || !model.exists() || model.length() < 100000000L)
                return false;
            serverThreads = threads;
            long t0 = System.nanoTime();
            ProcessBuilder pb = new ProcessBuilder(bin.getAbsolutePath(),
                "-m", model.getAbsolutePath(), "--host", "127.0.0.1",
                "--port", String.valueOf(SERVER_PORT), "-c", "2048",
                "-t", String.valueOf(threads), "--parallel", "1",
                "--no-webui", "--no-warmup", "--cache-ram", "512");
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(
                new File(ctx.getCacheDir(), "llama-server.log")));
            serverProcess = pb.start();
            long deadline = System.currentTimeMillis() + 180000;
            while (System.currentTimeMillis() < deadline) {
                if (!serverProcess.isAlive()) return false;
                if (serverHealthy()) {
                    serverLoadMs = (System.nanoTime() - t0) / 1000000;
                    AppState.audit(ctx, "LOCAL_LLM_SERVER_ON",
                        "loadMs=" + serverLoadMs + " threads=" + threads);
                    return true;
                }
                Thread.sleep(250);
            }
            return false;
        }
    }
    private static void stopServerLocked() {
        if (serverProcess != null) {
            try { serverProcess.destroy(); serverProcess.waitFor(5, TimeUnit.SECONDS); }
            catch (Exception ignored) {}
            if (serverProcess.isAlive()) serverProcess.destroyForcibly();
            serverProcess = null;
        }
    }
    public static void stopServer(Context ctx) {
        synchronized (LOCK) { stopServerLocked(); }
        AppState.audit(ctx, "LOCAL_LLM_SERVER_OFF", "");
    }
    public static void warmupAsync(Context ctx) {
        Thread t = new Thread(() -> {
            try { ensureServer(ctx, 6); } catch (Exception ignored) {}
        }, "local-llm-warmup");
        t.setDaemon(true); t.start();
    }
    private static String systemPrompt() {
        return "Bạn là Aegis trên điện thoại của Hào. Hiểu tiếng Việt có dấu/không dấu, "
            + "giữ nguyên tên riêng, số tiền và mã trong value/text. Chỉ xuất một JSON, "
            + "không giải thích/markdown. Schema: "
            + "{\"action\":\"open_app|flashlight_on|flashlight_off|weather|tap_text|type_text|wait_text|ask_user|escalate_cloud|answer\","
            + "\"app\":\"\",\"text\":\"\",\"value\":\"\",\"reply\":\"\",\"confidence\":0.0}. "
            + "Ví dụ: Bật đèn pin->flashlight_on; Tắt đèn flash->flashlight_off; "
            + "Thời tiết hôm nay->weather; Mở Zalo->open_app app=Zalo; "
            + "Đừng mở Zalo->ask_user; Chuyển 500 nghìn cho Cẩm->ask_user; "
            + "Săn voucher rẻ nhất->escalate_cloud. Đèn pin không phải Camera. "
            + "Thời tiết không phải Bản đồ. Phủ định đừng/không/chưa thì không thực thi. "
            + "Thanh toán, chuyển khoản, gửi tin, xóa, mật khẩu, OTP: ask_user. "
            + "Tra cứu/so giá/săn voucher nhiều bước: escalate_cloud. Không chắc: ask_user.";
    }
    public static JSONObject infer(Context ctx, JSONObject req) throws Exception {
        FloatingButton.eventPreserveStep(ctx, "processing", "Aegis đang suy nghĩ",
                "Qwen3-4B tại máy", "", "", 300000);
        String prompt = req.optString("prompt", "");
        int maxTokens = Math.max(16, Math.min(req.optInt("maxTokens", 80), 512));
        int threads = Math.max(1, Math.min(req.optInt("threads", 6), 8));
        long t0 = System.nanoTime();
        JSONObject o = new JSONObject();
        if (!ensureServer(ctx, threads))
            return o.put("ok", false).put("error", "llm_server_unavailable")
                    .put("elapsedMs", (System.nanoTime() - t0) / 1000000);
        String full = "<|im_start|>system\n" + systemPrompt() + "<|im_end|>\n"
            + "<|im_start|>user\n" + prompt + "<|im_end|>\n<|im_start|>assistant\n";
        JSONObject body = new JSONObject().put("prompt", full)
            .put("n_predict", maxTokens).put("temperature", 0.1).put("top_p", 0.9)
            .put("stop", new JSONArray().put("<|im_end|>")).put("cache_prompt", true)
            .put("json_schema", new JSONObject()
                .put("type", "object")
                .put("properties", new JSONObject()
                    .put("action", new JSONObject().put("type", "string")
                        .put("enum", new JSONArray()
                            .put("open_app").put("flashlight_on")
                            .put("flashlight_off").put("weather")
                            .put("tap_text").put("type_text")
                            .put("wait_text").put("ask_user")
                            .put("escalate_cloud").put("answer")))
                    .put("app", new JSONObject().put("type", "string"))
                    .put("text", new JSONObject().put("type", "string"))
                    .put("value", new JSONObject().put("type", "string"))
                    .put("reply", new JSONObject().put("type", "string"))
                    .put("confidence", new JSONObject().put("type", "number")))
                .put("required", new JSONArray().put("action")));
        HttpURLConnection c = (HttpURLConnection) new URL(
            "http://127.0.0.1:" + SERVER_PORT + "/completion").openConnection();
        c.setRequestMethod("POST"); c.setDoOutput(true);
        c.setConnectTimeout(5000); c.setReadTimeout(300000);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        String resp;
        try (InputStream in = c.getInputStream()) {
            resp = new String(readAll(in), StandardCharsets.UTF_8);
        }
        long ms = (System.nanoTime() - t0) / 1000000;
        JSONObject r = new JSONObject(resp);
        String text = r.optString("content", "");
        String json = extractJson(text);
        o.put("ok", json != null).put("elapsedMs", ms)
         .put("serverLoadMs", serverLoadMs)
         .put("tokensPredicted", r.optInt("tokens_predicted", -1))
         .put("tokensEvaluated", r.optInt("tokens_evaluated", -1));
        JSONObject timings = r.optJSONObject("timings");
        if (timings != null) o.put("timings", timings);
        o.put("intentJson", json == null ? JSONObject.NULL : new JSONObject(json));
        o.put("rawTail", text.length() > 1000 ? text.substring(text.length()-1000) : text);
        AppState.audit(ctx, "LOCAL_LLM", "ms=" + ms + " ok=" + o.getBoolean("ok"));
        return o;
    }
    private static final Map<String,String> APP_PACKAGES = new LinkedHashMap<>();
    static {
        APP_PACKAGES.put("youtube","app.morphe.android.youtube");
        APP_PACKAGES.put("zalo","com.zing.zalo");
        APP_PACKAGES.put("tiktok","com.zhiliaoapp.musically");
        APP_PACKAGES.put("shopee","com.shopee.vn");
        APP_PACKAGES.put("cài đặt","com.android.settings");
        APP_PACKAGES.put("cai dat","com.android.settings");
        APP_PACKAGES.put("đồng hồ","com.android.deskclock");
        APP_PACKAGES.put("camera","com.android.camera");
        APP_PACKAGES.put("chrome","com.android.chrome");
        APP_PACKAGES.put("facebook","com.facebook.katana");
        APP_PACKAGES.put("messenger","com.facebook.orca");
        APP_PACKAGES.put("gmail","com.google.android.gm");
        APP_PACKAGES.put("bản đồ","com.google.android.apps.maps");
        APP_PACKAGES.put("spotify","com.spotify.music");
        APP_PACKAGES.put("telegram","org.telegram.messenger");
        APP_PACKAGES.put("thời tiết","com.miui.weather2");
        APP_PACKAGES.put("thoi tiet","com.miui.weather2");
        APP_PACKAGES.put("weather","com.miui.weather2");
    }

    static String fold(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "").replace('đ','d').replace('Đ','D');
        return n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim()
            .replaceAll("\\s+", " ");
    }
    private static JSONObject intent(String action, String app, String text,
            String value, String reply) throws Exception {
        return new JSONObject().put("action", action).put("app", app)
            .put("text", text).put("value", value).put("reply", reply)
            .put("confidence", 0.99);
    }
    /** Lớp chắc chắn cho lệnh cơ bản/nhạy cảm; LLM xử lý phần còn lại. */
    private static JSONObject deterministicIntent(String raw) throws Exception {
        String f = " " + fold(raw) + " ";
        boolean sensitive = f.contains(" chuyen khoan ") || f.contains(" thanh toan ")
            || f.contains(" gui tin ") || f.contains(" gui email ")
            || f.contains(" xoa ") || f.contains(" mat khau ")
            || f.contains(" otp ") || f.contains(" ma xac minh ");
        if (sensitive) return intent("ask_user","","","",
            "Việc này cần bạn xác nhận trước khi làm.");
        if ((f.contains(" san voucher ") || f.contains(" san ma ")
                || f.contains(" so gia ") || f.contains(" gia re nhat ")))
            return intent("escalate_cloud","","","","Cần tra cứu nhiều nguồn.");
        boolean negated = f.contains(" dung ") || f.contains(" chua ")
            || f.contains(" khoan ") || f.contains(" khong muon ")
            || f.contains(" khong mo ") || f.contains(" khong bat ");
        if (f.contains(" den pin ") || f.contains(" den flash ")
                || f.contains(" flashlight ")) {
            if (negated && !f.contains(" tat "))
                return intent("ask_user","","","","Bạn muốn giữ đèn pin như hiện tại?");
            return intent(f.contains(" tat ") ? "flashlight_off" : "flashlight_on",
                "","","","");
        }
        if (f.contains(" thoi tiet ") || f.contains(" du bao mua ")
                || f.contains(" troi co mua ")) {
            if (negated) return intent("ask_user","","","","Bạn chưa muốn xem thời tiết?");
            return intent("weather","Thời tiết","","","");
        }
        if (negated && (f.contains(" mo ") || f.contains(" bat ")
                || f.contains(" cham ") || f.contains(" bam ")))
            return intent("ask_user","","","","Đã hiểu là không thực hiện việc đó.");
        // Gõ/nhập nội dung sau dấu hai chấm hoặc trong ngoặc kép: giữ nguyên văn.
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.startsWith("gõ") || lower.startsWith("go ")
                || lower.startsWith("nhập") || lower.startsWith("nhap ")) {
            int colon = raw.indexOf(':');
            int q1 = raw.indexOf('"'), q2 = raw.lastIndexOf('"');
            String value = colon >= 0 ? raw.substring(colon + 1).trim()
                : (q1 >= 0 && q2 > q1 ? raw.substring(q1 + 1, q2) : "");
            if (!value.isEmpty()) return intent("type_text","","",value,"");
        }
        if (lower.startsWith("chạm nút ") || lower.startsWith("bấm nút ")
                || lower.startsWith("cham nut ") || lower.startsWith("bam nut ")) {
            String target = raw.substring(raw.indexOf(' ', raw.indexOf(' ') + 1) + 1).trim();
            if (!target.isEmpty()) return intent("tap_text","",target,"","");
        }
        if ((lower.startsWith("gõ ") || lower.startsWith("go ")
                || lower.startsWith("nhập ") || lower.startsWith("nhap "))
                && raw.matches(".*\\d.*")) {
            String value = raw.substring(raw.indexOf(' ') + 1).trim()
                .replaceFirst("(?i)^(số tiền|so tien|mã|ma)\\s+", "");
            return intent("type_text","","",value,"");
        }
        // Mở app quen thuộc, kể cả không dấu; giữ phần tìm kiếm sau tên app.
        if (f.startsWith(" mo ") || f.startsWith(" bat ")) {
            String[][] apps = {{"youtube","YouTube"},{"zalo","Zalo"},
                {"tiktok","TikTok"},{"shopee","Shopee"},{"cai dat","Cài đặt"},
                {"dong ho","Đồng hồ"},{"camera","Camera"},{"chrome","Chrome"},
                {"facebook","Facebook"},{"messenger","Messenger"},
                {"gmail","Gmail"},{"ban do","Bản đồ"},{"spotify","Spotify"},
                {"telegram","Telegram"}};
            for (String[] a : apps) if (f.contains(" " + a[0] + " ")
                    || f.trim().endsWith(" " + a[0]))
                return intent("open_app", a[1], "", "", "");
        }
        return null;
    }
    public static String resolvePackageByLabel(Context ctx, String app) {
        String want = fold(app);
        PackageManager pm = ctx.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
        for (ResolveInfo ri : all)
            if (fold(String.valueOf(ri.loadLabel(pm))).equals(want))
                return ri.activityInfo.packageName;
        for (ResolveInfo ri : all)
            if (fold(String.valueOf(ri.loadLabel(pm))).contains(want))
                return ri.activityInfo.packageName;
        return null;
    }
    public static JSONObject setFlashlight(Context ctx, boolean on) throws Exception {
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            for (String id : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(flash)) {
                    cm.setTorchMode(id, on);
                    return new JSONObject().put("ok", true)
                        .put("action", on ? "flashlight_on" : "flashlight_off");
                }
            }
            return new JSONObject().put("ok", false).put("error", "no_flash");
        } catch (Exception e) {
            return new JSONObject().put("ok", false)
                .put("error", "flashlight_failed").put("detail", String.valueOf(e));
        }
    }
    public static String packageForApp(Context ctx, String app) {
        String key = app == null ? "" : app.toLowerCase(Locale.ROOT).trim();
        String pkg = APP_PACKAGES.get(key);
        if (pkg == null) pkg = APP_PACKAGES.get(fold(app));
        if (pkg == null) pkg = resolvePackageByLabel(ctx, app);
        return pkg;
    }
    public static JSONObject command(Context ctx, JSONObject req) throws Exception {
        long t0 = System.nanoTime();
        String text = req.optString("text", req.optString("prompt", ""));
        boolean execute = req.optBoolean("execute", false);
        if (!req.optBoolean("allowLlm", false)) {
            JSONObject pb = PlaybookEngine.trigger(ctx, text, execute);
            pb.put("intent", new JSONObject()
                .put("action", pb.optString("action", "escalate_cloud"))
                .put("app", "").put("text", "")
                .put("value", "").put("reply", pb.optString("reply", ""))
                .put("confidence", 0.99));
            return pb;
        }
        JSONObject det = deterministicIntent(text);
        JSONObject inf;
        JSONObject intent;
        if (det != null) {
            intent = det;
            inf = new JSONObject().put("ok", true).put("source", "deterministic")
                .put("elapsedMs", (System.nanoTime()-t0)/1000000)
                .put("intentJson", det);
        } else {
            inf = infer(ctx, new JSONObject().put("prompt", text)
                .put("threads", req.optInt("threads", 6)));
            inf.put("source", "llm");
            if (!inf.optBoolean("ok"))
                return new JSONObject().put("ok", false).put("input", text)
                    .put("infer", inf);
            intent = inf.getJSONObject("intentJson");
        }
        JSONObject o = new JSONObject().put("ok", true)
            .put("input", text).put("infer", inf)
            .put("source", inf.optString("source"));
        o.put("intent", intent);
        String action = intent.optString("action", "ask_user");
        double conf = intent.optDouble("confidence", 0.9);
        if (!execute) return o.put("executed", false)
            .put("totalMs", (System.nanoTime()-t0)/1000000);
        if (conf < 0.55 && !"answer".equals(action)) {
            FloatingButton.event(ctx, "needs_confirmation", "Cần bạn xác nhận",
                    "Aegis chưa chắc ý yêu cầu", "Chờ bạn xác nhận", 0,0,0,"low_confidence",0);
            return o.put("executed", false).put("reason","low_confidence_ask_user")
                    .put("totalMs", (System.nanoTime()-t0)/1000000); }
        JSONObject exec;
        switch (action) {
            case "open_app": {
                String app = intent.optString("app","").toLowerCase(Locale.ROOT).trim();
                String pkg = APP_PACKAGES.get(app);
                if (pkg == null) for (Map.Entry<String,String> e : APP_PACKAGES.entrySet())
                    if (app.contains(e.getKey())) { pkg = e.getValue(); break; }
                if (pkg == null) pkg = resolvePackageByLabel(ctx, app);
                exec = pkg == null
                    ? new JSONObject().put("ok",false).put("error","unknown_app_ask_user").put("app",app)
                    : LocalAgent.doSemantic(ctx, new JSONObject().put("action","open_app")
                        .put("package",pkg).put("timeoutMs",8000));
                break;
            }
            case "flashlight_on": exec = setFlashlight(ctx, true); break;
            case "flashlight_off": exec = setFlashlight(ctx, false); break;
            case "weather": {
                String pkg = resolvePackageByLabel(ctx, "Thời tiết");
                if (pkg == null) pkg = "com.miui.weather2";
                exec = LocalAgent.doSemantic(ctx, new JSONObject()
                    .put("action","open_app").put("package",pkg)
                    .put("timeoutMs",8000));
                break;
            }
            case "tap_text":
                exec = LocalAgent.doSemantic(ctx, new JSONObject().put("action","tap_text")
                    .put("text",intent.optString("text")).put("timeoutMs",8000)); break;
            case "wait_text":
                exec = LocalAgent.doSemantic(ctx, new JSONObject().put("action","wait_text")
                    .put("text",intent.optString("text")).put("timeoutMs",8000)); break;
            case "type_text": {
                ControlAccessibilityService a11y = AppState.accessibility;
                exec = a11y == null ? new JSONObject().put("ok",false)
                        .put("error","accessibility_not_connected")
                    : a11y.typeText(intent.optString("value"));
                break;
            }
            default:
                exec = new JSONObject().put("ok",true).put("action",action)
                    .put("reply",intent.optString("reply",""));
        }
        o.put("executed", true).put("execution", exec);
        o.put("ok", exec.optBoolean("ok", false));
        o.put("totalMs", (System.nanoTime()-t0)/1000000);
        AppState.audit(ctx, "LOCAL_COMMAND", action + " ok=" + o.getBoolean("ok"));
        return o;
    }
    /** Single-flight: một VLM tại một thời điểm; finally luôn dọn
     *  process/ảnh tạm và khôi phục LLM nếu AI còn bật. */
    public static JSONObject vlm(Context ctx, JSONObject req) throws Exception {
        if (!vlmInFlight.compareAndSet(false, true)) {
            return new JSONObject().put("ok", false).put("error", "vlm_busy")
                    .put("note", "VLM đang chạy một lượt, không chạy chồng");
        }
        try {
            return vlmInternal(ctx, req);
        } finally {
            Process pr = vlmProcess;
            if (pr != null && pr.isAlive()) pr.destroyForcibly();
            vlmProcess = null;
            try { new File(ctx.getCacheDir(), "vlm-screen.jpg").delete(); }
            catch (Exception ignored) {}
            vlmInFlight.set(false);
            if (LocalAgent.enabled && !BankMode.isActive(ctx)) warmupAsync(ctx);
        }
    }
    private static JSONObject vlmInternal(Context ctx, JSONObject req) throws Exception {
        long t0 = System.nanoTime();
        // Đo thật 29/12/2026: model xuất x/y 0.15/0.18 (thang 0-1) và JSON
        // bị cắt cụt vì maxTokens mặc định 24. Prompt nêu rõ số nguyên
        // 0-1000 kèm ví dụ khác 0; parser vẫn quy đổi 0-1 -> 0-1000 và
        // cứu x/y khi JSON cắt cụt, không tin prompt tuyệt đối.
        String prompt = req.optString("prompt",
            "Nhìn màn hình, chỉ xuất đúng một dòng JSON, không giải thích: "
            + "{\"x\":150,\"y\":180,\"label\":\"tên mục\",\"confidence\":0.9} "
            + "cho mục cần chạm theo yêu cầu: " + req.optString("target", req.optString("text","mục chính"))
            + ". x và y là SỐ NGUYÊN thang 0-1000 (góc trái trên 0,0; góc phải dưới 1000,1000), "
            + "KHÔNG dùng số thập phân thang 0-1.");
        int threads = Math.max(1, Math.min(req.optInt("threads", 6), 8));
        ControlAccessibilityService a11y = AppState.accessibility;
        if (a11y == null) return new JSONObject().put("ok",false)
            .put("error","accessibility_not_connected");
        FloatingButton.eventPreserveStep(ctx, "capturing_lead", "Đang chụp màn hình cho VLM nhìn",
                "Ảnh xử lý tại máy", "Chờ VLM đọc màn hình", "", 300000);
        IdleOverlay.hideForCommand(ctx, 3000);
        FloatingButton.hideForCommand();
        byte[] png;
        try { png = a11y.screenshotPng(); }
        finally { FloatingButton.showAfterCommand(); IdleOverlay.scheduleReshow(ctx); }
        if (png == null || png.length == 0) return new JSONObject().put("ok",false)
            .put("error","screenshot_failed");
        File img = new File(ctx.getCacheDir(), "vlm-screen.jpg");
        // Vùng cần thiết + ảnh nhỏ: crop chuẩn hoá 0-1000 (cropX/Y/W/H),
        // mặc định toàn màn hình 448px. Tọa độ VLM được quy về màn hình gốc.
        Bitmap bmp = BitmapFactory.decodeByteArray(png, 0, png.length);
        double cropX = Math.max(0, Math.min(999, req.optDouble("cropX", 0)));
        double cropY = Math.max(0, Math.min(999, req.optDouble("cropY", 0)));
        double cropW = Math.max(1, Math.min(1000 - cropX, req.optDouble("cropW", 1000)));
        double cropH = Math.max(1, Math.min(1000 - cropY, req.optDouble("cropH", 1000)));
        int targetW = Math.max(256, Math.min(req.optInt("imageWidth", 448), 768));
        if (bmp != null) {
            int x = (int)(bmp.getWidth() * cropX / 1000.0);
            int y = (int)(bmp.getHeight() * cropY / 1000.0);
            int w = Math.max(1, Math.min(bmp.getWidth() - x, (int)Math.round(bmp.getWidth() * cropW / 1000.0)));
            int h = Math.max(1, Math.min(bmp.getHeight() - y, (int)Math.round(bmp.getHeight() * cropH / 1000.0)));
            Bitmap region = Bitmap.createBitmap(bmp, x, y, w, h);
            Bitmap small = region.getWidth() > targetW
                ? Bitmap.createScaledBitmap(region, targetW, Math.max(1, region.getHeight() * targetW / region.getWidth()), true)
                : region;
            try (FileOutputStream fos = new FileOutputStream(img)) {
                small.compress(Bitmap.CompressFormat.JPEG, 82, fos);
            }
            if (small != region) small.recycle();
            region.recycle(); bmp.recycle();
        } else {
            try (FileOutputStream fos = new FileOutputStream(img)) { fos.write(png); }
        }
        File bin = bin(ctx, "libllama-mtmd-cli.so");
        File model = new File(modelDir(ctx), VLM_NAME);
        File mmproj = new File(modelDir(ctx), MMPROJ_NAME);
        if (!bin.exists() || !model.exists() || !mmproj.exists())
            return new JSONObject().put("ok",false).put("error","vlm_missing")
                .put("bin",bin.exists()).put("modelBytes",model.length())
                .put("mmprojBytes",mmproj.length());
        FloatingButton.eventPreserveStep(ctx, "processing", "VLM đang nhìn màn hình",
                "Qwen3-VL-2B tại máy", "", "", 300000);
        stopServer(ctx);
        // Runtime cảnh báo image tokens tối thiểu 1024 cho độ chính xác;
        // mtmd-cli chặn image tokens theo n_ubatch (mặc định 512) nên phải
        // nâng cả --image-min/max-tokens 1024 lẫn -ub 1024 mới có tác dụng.
        // Crop vẫn 448px như cũ; context 2048 chứa ảnh 1024 + prompt + JSON.
        int imageMinTokens = Math.max(256, Math.min(req.optInt("imageMinTokens",1024),2048));
        int imageMaxTokens = Math.max(imageMinTokens,
                Math.min(req.optInt("imageMaxTokens",1024),2048));
        int ubatch = Math.max(imageMaxTokens, Math.min(req.optInt("ubatch",1024),2048));
        ProcessBuilder pb = new ProcessBuilder(bin.getAbsolutePath(),
            "-m", model.getAbsolutePath(), "--mmproj", mmproj.getAbsolutePath(),
            "--image", img.getAbsolutePath(), "-p", prompt,
            "-n", String.valueOf(Math.max(64, Math.min(req.optInt("maxTokens",128),512))),
            "-t", String.valueOf(threads), "-c", String.valueOf(Math.max(1536, Math.min(req.optInt("contextTokens",2048),4096))),
            "-ub", String.valueOf(ubatch),
            "--image-min-tokens", String.valueOf(imageMinTokens),
            "--image-max-tokens", String.valueOf(imageMaxTokens),
            "--temp", "0.0", "--no-warmup");
        pb.redirectErrorStream(true);
        Process p = pb.start(); vlmProcess = p;
        StringBuilder out = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(
                    p.getInputStream(), StandardCharsets.UTF_8))) {
                String line; while ((line = br.readLine()) != null)
                    synchronized (out) { out.append(line).append('\n'); }
            } catch (IOException ignored) {}
        });
        reader.start();
        boolean done = p.waitFor(300, TimeUnit.SECONDS);
        if (!done) p.destroyForcibly();
        reader.join(5000);
        String text; synchronized (out) { text = out.toString(); }
        String json = extractJson(text);
        JSONObject result = null;
        boolean salvaged = false;
        if (json != null) {
            try { result = new JSONObject(json); } catch (Exception ignored) { result = null; }
        }
        if (result == null || !result.has("x") || !result.has("y")) {
            // JSON cắt cụt/thiếu ngoặc: cứu x/y từ output thật thay vì fail.
            JSONObject rescued = salvageXy(text);
            if (rescued != null) { result = rescued; salvaged = true; }
        }
        JSONObject o = new JSONObject();
        o.put("ok", done && result != null && result.has("x") && result.has("y"));
        o.put("salvaged", salvaged);
        o.put("elapsedMs", (System.nanoTime()-t0)/1000000);
        o.put("exitCode", done ? p.exitValue() : -1);
        o.put("screenshotBytes", png.length);
        if (result != null && result.has("x") && result.has("y")) {
            double rx = result.optDouble("x"), ry = result.optDouble("y");
            // Model hay xuất thang 0-1 (đo thật 0.15/0.18): cả hai <=1 hoặc
            // trục nào thập phân trong (0,1) thì quy trục đó về 0-1000.
            boolean bothNorm = rx >= 0 && rx <= 1 && ry >= 0 && ry <= 1;
            double nx = (bothNorm || (rx > 0 && rx < 1)) ? rx * 1000.0 : rx;
            double ny = (bothNorm || (ry > 0 && ry < 1)) ? ry * 1000.0 : ry;
            nx = Math.max(0, Math.min(1000, nx));
            ny = Math.max(0, Math.min(1000, ny));
            result.put("xRaw", rx); result.put("yRaw", ry);
            result.put("xInCrop", Math.round(nx)); result.put("yInCrop", Math.round(ny));
            result.put("x", Math.round(cropX + nx * cropW / 1000.0));
            result.put("y", Math.round(cropY + ny * cropH / 1000.0));
        }
        o.put("crop", new JSONObject().put("x",cropX).put("y",cropY).put("w",cropW).put("h",cropH));
        o.put("imageWidth", targetW); o.put("llmRestoreScheduled", LocalAgent.enabled);
        o.put("resultJson", result == null ? JSONObject.NULL : result);
        o.put("rawTail", text.length() > 2000 ? text.substring(text.length()-2000) : text);
        vlmProcess=null;
        AppState.audit(ctx, "LOCAL_VLM", "ms=" + o.getLong("elapsedMs")
            + " ok=" + o.getBoolean("ok"));
        return o;
    }
    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
    /** Cứu x/y (lần xuất hiện cuối) khi JSON bị cắt cụt không đóng ngoặc. */
    static JSONObject salvageXy(String s) {
        try {
            java.util.regex.Matcher mx = java.util.regex.Pattern
                    .compile("\"x\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").matcher(s);
            java.util.regex.Matcher my = java.util.regex.Pattern
                    .compile("\"y\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").matcher(s);
            String vx = null, vy = null;
            while (mx.find()) vx = mx.group(1);
            while (my.find()) vy = my.group(1);
            if (vx == null || vy == null) return null;
            return new JSONObject().put("x", Double.parseDouble(vx))
                    .put("y", Double.parseDouble(vy));
        } catch (Exception e) { return null; }
    }
    static String extractJson(String s) {
        int a = s.indexOf('{'); if (a < 0) return null;
        int depth = 0; boolean inStr = false, esc = false;
        for (int i = a; i < s.length(); i++) {
            char c = s.charAt(i);
            if (esc) { esc = false; continue; }
            if (c == '\\') { esc = true; continue; }
            if (c == '"') inStr = !inStr;
            if (!inStr && c == '{') depth++;
            if (!inStr && c == '}' && --depth == 0) return s.substring(a, i+1);
        }
        return null;
    }
}
