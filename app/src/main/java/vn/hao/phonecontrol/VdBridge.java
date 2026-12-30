package vn.hao.phonecontrol;

import android.content.Context;
import android.content.ContextWrapper;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

/** Bridge chạy bằng app_process dưới shell UID 2000 qua Shizuku newProcess.
 * Dự phòng khi Shizuku UserService không khởi động trên Android/HyperOS mới. */
public final class VdBridge {
    public static void main(String[] args) throws Exception {
        System.err.println("VdBridge start");
        System.err.flush();
        try { Looper.prepareMainLooper(); } catch (Exception ignored) {}
        Context ctx = systemContext();
        System.err.println("VdBridge context ok");
        System.err.flush();
        ShellService service = new ShellService(ctx);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        String line;
        while ((line = in.readLine()) != null) {
            JSONObject req = new JSONObject(line);
            String action = req.optString("action", "status");
            String result;
            if ("exec".equals(action)) {
                result = service.exec(req.optString("command", ""), req.optInt("timeoutMs", 30000));
            } else if ("uid".equals(action)) {
                result = new JSONObject().put("ok", true).put("uid", service.uid()).toString();
            } else {
                result = service.virtualDisplay(action, req.toString());
            }
            System.out.println(result);
            System.out.flush();
            if ("release".equals(action) && req.optBoolean("exit", false)) break;
        }
    }

    private static Context systemContext() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Method systemMain = at.getMethod("systemMain");
        Object thread = systemMain.invoke(null);
        Method getSystemContext = at.getMethod("getSystemContext");
        Context base = (Context) getSystemContext.invoke(thread);
        return new ContextWrapper(base) {
            @Override public String getPackageName() { return "com.android.shell"; }
            @Override public String getOpPackageName() { return "com.android.shell"; }
        };
    }
}
