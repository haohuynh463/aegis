package vn.hao.phonecontrol;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Process;
import android.util.Base64;
import android.view.Display;
import android.view.Surface;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;

/**
 * UserService chạy trong tiến trình shell UID 2000 qua Shizuku.
 * Không root: mọi quyền bị giới hạn bởi quyền của shell/SELinux.
 */
public final class ShellService extends IShellService.Stub {
    private final Context context;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int vdWidth;
    private int vdHeight;

    public ShellService() {
        this.context = null;
    }

    public ShellService(Context context) {
        this.context = context;
    }

    @Override
    public int uid() {
        return Process.myUid();
    }

    @Override
    public String exec(String command, int timeoutMs) {
        long started = System.currentTimeMillis();
        try {
            java.lang.Process process = new ProcessBuilder("sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (InputStream in = process.getInputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (out.size() < 262144) out.write(buf, 0, Math.min(n, 262144 - out.size()));
                    }
                } catch (Exception ignored) {}
            }, "shell-reader");
            reader.setDaemon(true);
            reader.start();
            boolean finished = process.waitFor(Math.max(1000, Math.min(timeoutMs, 120000)),
                    TimeUnit.MILLISECONDS);
            if (!finished) process.destroyForcibly();
            reader.join(1000);
            return new JSONObject()
                    .put("ok", finished && process.exitValue() == 0)
                    .put("exitCode", finished ? process.exitValue() : -1)
                    .put("timeout", !finished)
                    .put("output", out.toString("UTF-8"))
                    .put("elapsedMs", System.currentTimeMillis() - started)
                    .put("uid", Process.myUid())
                    .toString();
        } catch (Exception e) {
            try {
                return new JSONObject().put("ok", false)
                        .put("error", String.valueOf(e))
                        .put("uid", Process.myUid()).toString();
            } catch (Exception ignored) {
                return "{\"ok\":false}";
            }
        }
    }

    @Override
    public synchronized String virtualDisplay(String action, String json) {
        try {
            JSONObject req = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
            switch (action) {
                case "create": return vdCreate(req);
                case "status": return vdStatus();
                case "screenshot": return vdScreenshot(req);
                case "release": return vdRelease();
                default:
                    return new JSONObject().put("ok", false)
                            .put("error", "unknown_vd_action").toString();
            }
        } catch (Exception e) {
            try {
                return new JSONObject().put("ok", false)
                        .put("error", String.valueOf(e)).toString();
            } catch (Exception ignored) {
                return "{\"ok\":false}";
            }
        }
    }

    private String vdCreate(JSONObject req) throws Exception {
        if (context == null) {
            return new JSONObject().put("ok", false)
                    .put("error", "shell_context_unavailable").toString();
        }
        vdRelease();
        vdWidth = Math.max(360, Math.min(req.optInt("width", 720), 1440));
        vdHeight = Math.max(640, Math.min(req.optInt("height", 1560), 3200));
        int dpi = Math.max(160, Math.min(req.optInt("dpi", 320), 560));
        imageReader = ImageReader.newInstance(vdWidth, vdHeight, PixelFormat.RGBA_8888, 2);
        Surface surface = imageReader.getSurface();
        DisplayManager dm;
        try {
            java.lang.reflect.Constructor<DisplayManager> ctor =
                    DisplayManager.class.getDeclaredConstructor(Context.class);
            ctor.setAccessible(true);
            dm = ctor.newInstance(context);
        } catch (Exception e) {
            dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        }
        // PUBLIC|PRESENTATION|OWN_CONTENT_ONLY|SUPPORTS_TOUCH|ROTATES_WITH_CONTENT|
        // DESTROY_CONTENT_ON_REMOVAL|TRUSTED|OWN_DISPLAY_GROUP|ALWAYS_UNLOCKED|
        // TOUCH_FEEDBACK_DISABLED|OWN_FOCUS. Không SHOULD_SHOW_SYSTEM_DECORATIONS:
        // không thanh hệ thống/heads-up thông báo trên màn hình ảo.
        int flags = 1 | 2 | 8 | 64 | 128 | 256 | 1024 | 2048 | 4096 | 8192 | 16384;
        virtualDisplay = dm.createVirtualDisplay("LocalAI-NearRoot",
                vdWidth, vdHeight, dpi, surface, flags);
        Display display = virtualDisplay.getDisplay();
        int displayId = display == null ? -1 : display.getDisplayId();
        String ime = setImePolicyHide(displayId);
        return new JSONObject().put("ok", displayId >= 0)
                .put("displayId", displayId)
                .put("width", vdWidth).put("height", vdHeight).put("dpi", dpi)
                .put("flags", flags).put("imePolicy", ime)
                .put("systemDecorations", false)
                .put("uid", Process.myUid()).toString();
    }

    private String setImePolicyHide(int displayId) {
        // DISPLAY_IME_POLICY_HIDE = 2. Một IME toàn hệ thống: ẩn trên display
        // ảo, gõ bằng input/commit trực tiếp, không cướp bàn phím màn hình thật.
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, "window");
            Class<?> stub = Class.forName("android.view.IWindowManager$Stub");
            Object wm = stub.getMethod("asInterface", android.os.IBinder.class)
                    .invoke(null, binder);
            Method m = wm.getClass().getMethod("setDisplayImePolicy", int.class, int.class);
            m.invoke(wm, displayId, 2);
            return "hide";
        } catch (Exception e) {
            return "unavailable:" + e.getClass().getSimpleName();
        }
    }

    private String vdStatus() throws Exception {
        Display display = virtualDisplay == null ? null : virtualDisplay.getDisplay();
        return new JSONObject().put("ok", true)
                .put("active", display != null)
                .put("displayId", display == null ? -1 : display.getDisplayId())
                .put("width", vdWidth).put("height", vdHeight)
                .put("uid", Process.myUid()).toString();
    }

    private String vdScreenshot(JSONObject req) throws Exception {
        if (imageReader == null) {
            return new JSONObject().put("ok", false)
                    .put("error", "vd_not_created").toString();
        }
        Image image = null;
        for (int i = 0; i < 20 && image == null; i++) {
            image = imageReader.acquireLatestImage();
            if (image == null) Thread.sleep(100);
        }
        if (image == null) {
            return new JSONObject().put("ok", false)
                    .put("error", "vd_no_frame").toString();
        }
        try {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * vdWidth;
            Bitmap bitmap = Bitmap.createBitmap(
                    vdWidth + rowPadding / pixelStride, vdHeight, Bitmap.Config.ARGB_8888);
            bitmap.copyPixelsFromBuffer(buffer);
            Bitmap cropped = Bitmap.createBitmap(bitmap, 0, 0, vdWidth, vdHeight);
            int maxWidth = Math.max(240, Math.min(req.optInt("maxWidth", 540), vdWidth));
            if (maxWidth < vdWidth) {
                int h = Math.max(1, vdHeight * maxWidth / vdWidth);
                cropped = Bitmap.createScaledBitmap(cropped, maxWidth, h, true);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            cropped.compress(Bitmap.CompressFormat.JPEG,
                    Math.max(30, Math.min(req.optInt("quality", 70), 95)), bytes);
            return new JSONObject().put("ok", true)
                    .put("format", "jpeg")
                    .put("width", cropped.getWidth())
                    .put("height", cropped.getHeight())
                    .put("base64", Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))
                    .toString();
        } finally {
            image.close();
        }
    }

    private String vdRelease() throws Exception {
        if (virtualDisplay != null) virtualDisplay.release();
        if (imageReader != null) imageReader.close();
        virtualDisplay = null;
        imageReader = null;
        return new JSONObject().put("ok", true).put("active", false).toString();
    }

    @Override
    public void destroy() {
        try { vdRelease(); } catch (Exception ignored) {}
        System.exit(0);
    }
}
