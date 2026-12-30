package vn.hao.phonecontrol;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Mắt + tay: đọc cây giao diện, chạm/vuốt/gõ, chụp màn hình, phím toàn cục. */
public class ControlAccessibilityService extends AccessibilityService {
    private JSONObject compactCache; private long compactCacheAt; private long compactVersion=-1;
    public static volatile long structureVersion=0; public static volatile long cacheHits=0, cacheMisses=0;
    public synchronized void invalidateUiCache(){ structureVersion++; compactCache=null; }
    public JSONObject uiTreeCompactCached(long maxAgeMs) throws JSONException {
        long now=SystemClock.uptimeMillis();
        synchronized(this){ if(compactCache!=null && compactVersion==structureVersion && now-compactCacheAt<=Math.max(0,Math.min(maxAgeMs,5000))){ cacheHits++; return new JSONObject(compactCache.toString()).put("cacheHit",true).put("cacheAgeMs",now-compactCacheAt).put("structureVersion",structureVersion); } }
        cacheMisses++; JSONObject fresh=uiTreeCompact(); fresh.put("cacheHit",false).put("cacheAgeMs",0).put("structureVersion",structureVersion);
        synchronized(this){ compactCache=new JSONObject(fresh.toString()); compactCacheAt=SystemClock.uptimeMillis(); compactVersion=structureVersion; }
        return fresh;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        AppState.accessibility = this;
        IdleOverlay.registerPowerReceiver(this);
        LocalAgent.init(this);
        BankMode.startMonitor(this);
        if (LocalAgent.enabled && !BankMode.isActive(this)) FloatingButton.start(this);
        AppState.audit(this, "ACCESSIBILITY_CONNECTED", "");
    }

    @Override
    public void onDestroy() {
        if (AppState.accessibility == this) AppState.accessibility = null;
        AppState.audit(this, "ACCESSIBILITY_DESTROYED", "");
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        int et=event.getEventType(); if(et==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED||et==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED||et==AccessibilityEvent.TYPE_WINDOWS_CHANGED) invalidateUiCache();
        // Foreground thật (package+class activity) cho icon:
        // phát hiện HyperOS ẩn overlay ở Tùy chọn nhà phát triển
        // để status báo systemHidden/visible=false thật, thoát ra
        // hiện lại + emit. Chỉ TYPE_WINDOW_STATE_CHANGED mang
        // class activity đáng tin; content-changed class là view.
        if (et == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence pkg = event.getPackageName();
            CharSequence cls = event.getClassName();
            if (pkg != null) LocalAgent.lastPackage = pkg.toString();
            if (cls != null) LocalAgent.lastClass = cls.toString();
            FloatingButton.noteForegroundWindow(this,
                    pkg == null ? "" : pkg.toString(),
                    cls == null ? "" : cls.toString());
        }
        // Ngân hàng lên tiền cảnh: tự tắt Trợ năng + nhà phát triển, khỏi nút.
        BankMode.onAccessibilityEvent(this, event);
        // Tầng 1 AI trên máy: tắt thì LocalAgent trả về ngay, không đọc gì.
        LocalAgent.onEvent(this, event);
    }

    @Override
    public void onInterrupt() {}

    /**
     * Dự phòng nút nguồn: nếu hệ thống chuyển phím nguồn tới Trợ năng thì
     * thoát idle ngay, không nuốt phím (trả false để màn hình vẫn tắt/bật
     * bình thường). Đường chính đáng tin cậy là ACTION_SCREEN_OFF trong
     * IdleOverlay.registerPowerReceiver.
     */
    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_POWER
                && event.getAction() == KeyEvent.ACTION_DOWN
                && AppState.idleActive) {
            IdleOverlay.exitIdle(this, "power_button");
        }
        return false;
    }

    // ---------- Cây giao diện ----------

    public JSONObject uiTree() throws JSONException {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        JSONObject out = new JSONObject();
        if (root == null) {
            out.put("error", "no_active_window");
            out.put("nodes", new JSONArray());
            return out;
        }
        out.put("package", root.getPackageName() == null ? "" : root.getPackageName().toString());
        JSONArray nodes = new JSONArray();
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        stack.push(root);
        depths.push(0);
        int count = 0;
        while (!stack.isEmpty() && count < 600) {
            AccessibilityNodeInfo n = stack.pop();
            int depth = depths.pop();
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            CharSequence text = n.getText();
            CharSequence desc = n.getContentDescription();
            boolean interesting = (text != null && text.length() > 0)
                    || (desc != null && desc.length() > 0)
                    || n.isClickable() || n.isEditable() || n.isScrollable();
            if (interesting && b.width() > 0 && b.height() > 0) {
                JSONObject o = new JSONObject();
                o.put("text", text == null ? "" : text.toString());
                o.put("contentDesc", desc == null ? "" : desc.toString());
                o.put("class", n.getClassName() == null ? "" : n.getClassName().toString());
                o.put("viewId", n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName());
                o.put("bounds", new JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom));
                o.put("centerX", b.centerX());
                o.put("centerY", b.centerY());
                o.put("clickable", n.isClickable());
                o.put("editable", n.isEditable());
                o.put("scrollable", n.isScrollable());
                o.put("focused", n.isFocused());
                o.put("enabled", n.isEnabled());
                o.put("checkable", n.isCheckable());
                o.put("checked", n.isChecked());
                o.put("depth", depth);
                nodes.put(o);
                count++;
            }
            for (int i = n.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) {
                    stack.push(c);
                    depths.push(depth + 1);
                }
            }
        }
        out.put("nodes", nodes);
        out.put("nodeCount", nodes.length());
        return out;
    }

    /** Cây rút gọn cho batch: chỉ node có chữ/mô tả hoặc tương tác được. */
    public JSONObject uiTreeCompact() throws JSONException {
        JSONObject full = uiTree();
        JSONObject out = new JSONObject();
        out.put("package", full.optString("package", ""));
        if (full.has("error")) out.put("error", full.optString("error"));
        JSONArray nodes = new JSONArray();
        JSONArray src = full.optJSONArray("nodes");
        if (src != null) {
            for (int i = 0; i < src.length(); i++) {
                JSONObject n = src.getJSONObject(i);
                String t = n.optString("text"), d = n.optString("contentDesc");
                if (t.isEmpty() && d.isEmpty() && !n.optBoolean("clickable")
                        && !n.optBoolean("editable")) continue;
                JSONObject o = new JSONObject();
                if (!t.isEmpty()) o.put("text", t);
                if (!d.isEmpty()) o.put("contentDesc", d);
                o.put("bounds", n.optJSONArray("bounds"));
                o.put("centerX", n.optInt("centerX"));
                o.put("centerY", n.optInt("centerY"));
                if (n.optBoolean("clickable")) o.put("clickable", true);
                if (n.optBoolean("editable")) o.put("editable", true);
                nodes.put(o);
            }
        }
        out.put("nodes", nodes);
        out.put("nodeCount", nodes.length());
        return out;
    }

    /** Chờ text xuất hiện (tối đa timeoutMs) rồi chạm. */
    public JSONObject tapTextWait(String needle, long timeoutMs) throws JSONException {
        long deadline = System.currentTimeMillis() + Math.max(0, Math.min(timeoutMs, 30000));
        while (true) {
            // Ngân hàng vào giữa lúc chờ: dừng ngay, không chạm tiếp.
            if (BankMode.isActive(this))
                return new JSONObject().put("ok", false)
                        .put("error", "bank_mode_active_stopped");
            JSONObject r = tapText(needle);
            if (r.optBoolean("ok")) return r;
            if (!"text_not_found".equals(r.optString("error"))
                    || System.currentTimeMillis() >= deadline) return r;
            try { Thread.sleep(80); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return r;
            }
        }
    }

    // ---------- Cử chỉ ----------

    public boolean tap(int x, int y) {
        if (BankMode.isActive(this)) return false;
        AppState.aiActionUntil = SystemClock.uptimeMillis() + 2000; // thao tác AI, không reset đếm idle
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 70))
                .build();
        return dispatchAndWait(g);
    }

    public boolean swipe(int x1, int y1, int x2, int y2, long durationMs) {
        if (BankMode.isActive(this)) return false;
        AppState.aiActionUntil = SystemClock.uptimeMillis() + 2000; // thao tác AI, không reset đếm idle
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(60, durationMs)))
                .build();
        return dispatchAndWait(g);
    }

    private boolean dispatchAndWait(GestureDescription g) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Boolean> ok = new AtomicReference<>(false);
        boolean dispatched = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gestureDescription) {
                ok.set(true);
                latch.countDown();
            }
            @Override public void onCancelled(GestureDescription gestureDescription) {
                latch.countDown();
            }
        }, new Handler(Looper.getMainLooper()));
        if (!dispatched) return false;
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ok.get();
    }

    /** Chạm theo chữ: tìm node chứa text/contentDesc, bấm node bấm được gần nhất, không thì chạm tâm. */
    public JSONObject tapText(String needle) throws JSONException {
        if (BankMode.isActive(this))
            return new JSONObject().put("ok", false)
                    .put("error", "bank_mode_active_stopped");
        AccessibilityNodeInfo root = getRootInActiveWindow();
        JSONObject out = new JSONObject();
        if (root == null) return out.put("ok", false).put("error", "no_active_window");
        // Chặn lặp sự cố 29/12/2026: batch chạm "Wi-Fi" trong Cài đặt
        // trúng hàng/công tắc Wi-Fi và tự tắt mạng. Muốn đổi Wi-Fi phải
        // dùng lệnh chuyên dụng có xác nhận, không tap_text mơ hồ.
        CharSequence pkg = root.getPackageName();
        if (needle != null && needle.trim().equalsIgnoreCase("Wi-Fi")
                && pkg != null && "com.android.settings".contentEquals(pkg)) {
            return out.put("ok", false).put("error", "wifi_toggle_guard")
                    .put("text", needle);
        }
        AccessibilityNodeInfo found = findByText(root, needle.toLowerCase());
        if (found == null) return out.put("ok", false).put("error", "text_not_found").put("text", needle);
        AppState.aiActionUntil = SystemClock.uptimeMillis() + 2000;
        AccessibilityNodeInfo clickable = found;
        while (clickable != null && !clickable.isClickable()) clickable = clickable.getParent();
        Rect b = new Rect();
        found.getBoundsInScreen(b);
        boolean ok;
        String method;
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            ok = true;
            method = "node_click";
        } else {
            ok = tap(b.centerX(), b.centerY());
            method = "gesture_center";
        }
        return out.put("ok", ok).put("method", method)
                .put("centerX", b.centerX()).put("centerY", b.centerY());
    }

    /** Tìm node theo chữ/mô tả (LocalAgent dùng). Ưu tiên khớp đúng, rồi chứa. */
    public AccessibilityNodeInfo findNodeByText(AccessibilityNodeInfo node, String needleLower) {
        return findByText(node, needleLower);
    }

    private AccessibilityNodeInfo findByText(AccessibilityNodeInfo node, String needleLower) {
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(node);
        AccessibilityNodeInfo partial = null;
        while (!stack.isEmpty()) {
            AccessibilityNodeInfo n = stack.pop();
            CharSequence t = n.getText();
            CharSequence d = n.getContentDescription();
            String ts = t == null ? "" : t.toString().toLowerCase();
            String ds = d == null ? "" : d.toString().toLowerCase();
            if (ts.equals(needleLower) || ds.equals(needleLower)) return n;
            if (partial == null && (ts.contains(needleLower) || ds.contains(needleLower))) partial = n;
            for (int i = n.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) stack.push(c);
            }
        }
        return partial;
    }

    // ---------- Gõ chữ ----------

    public JSONObject typeText(String text) throws JSONException {
        if (BankMode.isActive(this))
            return new JSONObject().put("ok", false)
                    .put("error", "bank_mode_active_stopped");
        AppState.aiActionUntil = SystemClock.uptimeMillis() + 2000; // thao tác AI, không reset đếm idle
        JSONObject out = new JSONObject();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return out.put("ok", false).put("error", "no_active_window");
        AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (target == null || !target.isEditable()) target = firstEditable(root);
        if (target == null) return out.put("ok", false).put("error", "no_editable_node");
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return out.put("ok", true).put("method", "set_text");
        }
        // Dự phòng: clipboard + dán (Android 10+ có thể chặn clipboard nền).
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("phone-control", text));
            boolean pasted = target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            return out.put("ok", pasted).put("method", "clipboard_paste");
        } catch (Exception e) {
            return out.put("ok", false).put("error", "paste_failed:" + e.getClass().getSimpleName());
        }
    }

    private AccessibilityNodeInfo firstEditable(AccessibilityNodeInfo node) {
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(node);
        while (!stack.isEmpty()) {
            AccessibilityNodeInfo n = stack.pop();
            if (n.isEditable() && n.isEnabled()) return n;
            for (int i = n.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) stack.push(c);
            }
        }
        return null;
    }

    // ---------- Toàn cục + chụp màn hình ----------

    public boolean global(String action) {
        if (BankMode.isActive(this)) return false;
        AppState.aiActionUntil = SystemClock.uptimeMillis() + 2000; // thao tác AI, không reset đếm idle
        switch (action) {
            case "back": return performGlobalAction(GLOBAL_ACTION_BACK);
            case "home": return performGlobalAction(GLOBAL_ACTION_HOME);
            case "recents": return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case "notifications": return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
            default: return false;
        }
    }

    /** PNG bytes hoặc null (tương thích bản cũ). */
    public byte[] screenshotPng() {
        JSONObject r = screenshotJson("png", 0, 100);
        if (!r.optBoolean("ok")) return null;
        return Base64.decode(r.optString("base64"), Base64.DEFAULT);
    }

    /**
     * Chụp màn hình dạng JSON: {ok, format, width, height, bytes, base64}.
     * format "jpeg" (thu nhỏ theo maxWidth, quality 1-100) hoặc "png"
     * (maxWidth > 0 thì vẫn thu nhỏ). Thất bại (FLAG_SECURE/khóa) -> ok=false.
     */
    public JSONObject screenshotJson(String format, int maxWidth, int quality) {
        JSONObject out = new JSONObject();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JSONObject> result = new AtomicReference<>(null);
        final String fmt = "jpeg".equalsIgnoreCase(format) ? "jpeg"
                : "webp".equalsIgnoreCase(format) ? "webp" : "png";
        final int q = Math.max(1, Math.min(quality, 100));
        takeScreenshot(Display.DEFAULT_DISPLAY,
                r -> new Handler(Looper.getMainLooper()).post(r),
                new TakeScreenshotCallback() {
                    @Override
                    public void onSuccess(ScreenshotResult screenshot) {
                        try {
                            Bitmap bmp = Bitmap.wrapHardwareBuffer(
                                    screenshot.getHardwareBuffer(), screenshot.getColorSpace());
                            if (bmp != null) {
                                Bitmap copy = bmp.copy(Bitmap.Config.ARGB_8888, false);
                                Bitmap scaled = copy;
                                if (maxWidth > 0 && copy.getWidth() > maxWidth) {
                                    int h = Math.max(1, Math.round(
                                            (float) copy.getHeight() * maxWidth / copy.getWidth()));
                                    scaled = Bitmap.createScaledBitmap(copy, maxWidth, h, true);
                                }
                                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                                scaled.compress("jpeg".equals(fmt)
                                        ? Bitmap.CompressFormat.JPEG
                                        : "webp".equals(fmt)
                                        ? Bitmap.CompressFormat.WEBP_LOSSY
                                        : Bitmap.CompressFormat.PNG, q, bos);
                                byte[] bytes = bos.toByteArray();
                                result.set(new JSONObject()
                                        .put("ok", true)
                                        .put("format", fmt)
                                        .put("width", scaled.getWidth())
                                        .put("height", scaled.getHeight())
                                        .put("bytes", bytes.length)
                                        .put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP)));
                                if (scaled != copy) scaled.recycle();
                                copy.recycle();
                            }
                        } catch (Exception ignored) {
                        } finally {
                            screenshot.getHardwareBuffer().close();
                            latch.countDown();
                        }
                    }

                    @Override
                    public void onFailure(int errorCode) {
                        latch.countDown();
                    }
                });
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        JSONObject r = result.get();
        if (r != null) return r;
        try {
            out.put("ok", false).put("error", "screenshot_failed_flag_secure_or_locked");
        } catch (JSONException ignored) {}
        return out;
    }
}
