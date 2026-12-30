package vn.hao.phonecontrol;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** P0 0.9.115: Hào bấm Tắt Aegis crash lặp ("tiếp tục dừng").
 *  Handler duy nhất cài ở Application.onCreate (mọi process/entry):
 *  ghi bằng chứng crash bền (thread/loại/stack rút gọn/mốc) vào
 *  filesDir/aegis-crash.json + audit TRƯỚC khi chuyển handler mặc
 *  định, để lần mở sau/status đọc được root cause thật thay vì
 *  đoán. Không nuốt crash, không giả đã sửa: đường tắt còn cô lập
 *  từng bước bằng Throwable để một bước lỗi không giết cả teardown. */
public final class CrashGuard {
    private static volatile boolean installed = false;
    private static volatile Context appCtx;

    private CrashGuard() {}

    public static synchronized void install(Context ctx) {
        if (installed || ctx == null) return;
        installed = true;
        appCtx = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try { record(thread, error); } catch (Throwable ignored) {}
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    static void record(Thread thread, Throwable error) throws Exception {
        Context app = appCtx;
        if (app == null || error == null) return;
        StringBuilder stack = new StringBuilder();
        StackTraceElement[] frames = error.getStackTrace();
        for (int i = 0; i < Math.min(frames.length, 12); i++)
            stack.append(frames[i].toString()).append('\n');
        JSONObject o = new JSONObject()
                .put("atMs", System.currentTimeMillis())
                .put("thread", thread == null ? "" : thread.getName())
                .put("error", error.getClass().getName())
                .put("message", String.valueOf(error.getMessage()))
                .put("stack", stack.toString())
                .put("localAgentEnabled", LocalAgent.enabled)
                .put("sessionActive", AppState.sessionActive);
        File tmp = new File(app.getFilesDir(), "aegis-crash.json.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        // Rename nguyên tử: crash giữa ghi không để file hỏng.
        if (!tmp.renameTo(new File(app.getFilesDir(), "aegis-crash.json")))
            tmp.delete();
        AppState.audit(app, "CRASH",
                error.getClass().getSimpleName() + " thread="
                        + (thread == null ? "" : thread.getName()));
    }

    public static JSONObject statusJson(Context ctx) {
        try {
            File f = new File(ctx.getApplicationContext().getFilesDir(),
                    "aegis-crash.json");
            if (!f.isFile()) return new JSONObject().put("hasCrash", false);
            String text = new String(java.nio.file.Files.readAllBytes(
                    f.toPath()), StandardCharsets.UTF_8);
            return new JSONObject(text).put("hasCrash", true);
        } catch (Throwable e) {
            try {
                return new JSONObject().put("hasCrash", false)
                        .put("crashReadError", e.getClass().getSimpleName());
            } catch (Exception ignored) { return new JSONObject(); }
        }
    }
}
