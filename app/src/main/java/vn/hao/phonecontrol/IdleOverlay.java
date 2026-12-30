package vn.hao.phonecontrol;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Màn hình treo máy idle dạng lớp phủ Trợ năng (TYPE_ACCESSIBILITY_OVERLAY):
 * nền đen, sáng tối thiểu, giữ máy thức, trạng thái thật, chạm hai lần thoát.
 * Lớp phủ ẩn/hiện tức thì và không bị chặn mở activity từ nền như
 * IdleActivity trên HyperOS.
 *
 * Thiết kế bắt buộc: idle tự ẩn trước mọi lệnh cần màn hình (chụp, đọc
 * giao diện, chạm, vuốt, gõ, mở app, batch) và chờ khuất hẳn mới thực thi;
 * thao tác xong hiện lại sau khoảng chờ. Status/log không ẩn idle.
 */
public final class IdleOverlay {
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static View view;
    private static TextView clockView;
    private static TextView statusView;
    private static Runnable reshowRunnable;
    private static Runnable tickRunnable;
    private static Runnable safetyRunnable;
    private static BroadcastReceiver powerReceiver;
    private static TextView hintView;

    private IdleOverlay() {}

    public static void show(Context ctx) {
        // Auto-idle: chỉ clear token event đúng chủ; lane thật đang chạy
        // vẫn giữ cờ, deadline của nó tự ẩn khi xong/quá hạn.
        FloatingButton.phoneOpFinishedEvent();
        AppState.idleActive = true;
        if (AppState.idleStartedAt == 0L) {
            AppState.idleStartedAt = System.currentTimeMillis();
        }
        cancelReshow();
        registerPowerReceiver(ctx);
        mainHandler.post(() -> attach(ctx.getApplicationContext()));
        AppState.audit(ctx, "IDLE_ON", "");
    }

    public static void hideCompletely(Context ctx) {
        AppState.idleActive = false;
        AppState.idleTouchLocked = false;
        AppState.idleStartedAt = 0L;
        cancelReshow();
        mainHandler.post(IdleOverlay::detach);
        AppState.audit(ctx, "IDLE_OFF", "");
    }

    /**
     * Thoát idle hoàn toàn kèm lý do — đường thoát duy nhất dùng chung cho
     * nút nguồn, giữ lâu, tự mở an toàn và lệnh Lead. Cập nhật mốc chạm
     * người dùng để idle tự động không bật lại ngay khóa máy Hào.
     */
    public static void exitIdle(Context ctx, String reason) {
        if (!AppState.idleActive && !AppState.idleVisible) return;
        AppState.idleLastExitReason = reason;
        if ("power_button".equals(reason)) AppState.idlePowerUnlocks++;
        LocalAgent.lastUserTouchAt = android.os.SystemClock.uptimeMillis();
        hideCompletely(ctx);
        AppState.audit(ctx, "IDLE_EXIT", reason);
    }

    /**
     * Thoát idle bằng nút nguồn (Hào chốt sau sự cố 28/12/2026): bấm nút
     * nguồn tắt màn hình -> hệ thống phát ACTION_SCREEN_OFF, receiver này
     * thoát idle/khóa cảm ứng ngay; bật màn hình lại idle đã mất. Đây là
     * cơ chế hệ thống đáng tin cậy nhất cho app Trợ năng (phím nguồn không
     * phải lúc nào cũng tới onKeyEvent). Đăng ký một lần, chỉ hành động
     * khi idle đang bật.
     */
    public static synchronized void registerPowerReceiver(Context ctx) {
        if (powerReceiver != null) return;
        Context app = ctx.getApplicationContext();
        powerReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) {
                String a = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(a) && AppState.idleActive) {
                    exitIdle(app, "power_button");
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        try { app.registerReceiver(powerReceiver, f); }
        catch (Exception e) {
            AppState.audit(app, "IDLE_POWER_RECEIVER_FAILED",
                    e.getClass().getSimpleName());
            powerReceiver = null;
        }
    }

    /** Ẩn trước lệnh cần màn hình, chờ khuất hẳn. Gọi từ thread lệnh. */
    public static boolean hideForCommand(Context ctx, long timeoutMs) {
        cancelReshow();
        if (!AppState.idleActive || !AppState.idleVisible) return true;
        mainHandler.post(IdleOverlay::detach);
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!AppState.idleVisible) {
                try { Thread.sleep(250); } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                return true;
            }
            try { Thread.sleep(50); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        AppState.audit(ctx, "IDLE_HIDE_TIMEOUT", "visible=" + AppState.idleVisible);
        return !AppState.idleVisible;
    }

    public static void scheduleReshow(Context ctx) {
        if (!AppState.idleActive) return;
        cancelReshow();
        Context app = ctx.getApplicationContext();
        reshowRunnable = () -> {
            if (AppState.idleActive) show(app);
        };
        mainHandler.postDelayed(reshowRunnable, AppState.idleReshowDelayMs);
    }

    private static void cancelReshow() {
        if (reshowRunnable != null) {
            mainHandler.removeCallbacks(reshowRunnable);
            reshowRunnable = null;
        }
    }

    private static void attach(Context ctx) {
        if (view != null) {
            AppState.idleVisible = true;
            return;
        }
        ControlAccessibilityService a11y = AppState.accessibility;
        Context base = a11y != null ? a11y : ctx;
        WindowManager wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;

        LinearLayout root = new LinearLayout(base);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.BLACK);
        int pad = (int) (24 * base.getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        MinimalRingView ring = new MinimalRingView(base);
        LinearLayout.LayoutParams ringLp = new LinearLayout.LayoutParams(
                (int)(72*base.getResources().getDisplayMetrics().density),
                (int)(72*base.getResources().getDisplayMetrics().density));
        ringLp.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(ring, ringLp);
        TextView title = new TextView(base);
        title.setText("Đang treo máy");
        title.setTextColor(Color.rgb(203, 213, 225));
        title.setTextSize(20);
        title.setLetterSpacing(0.04f);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        clockView = new TextView(base);
        clockView.setTextColor(Color.rgb(170, 180, 190));
        clockView.setTextSize(56);
        clockView.setGravity(Gravity.CENTER);
        root.addView(clockView);

        statusView = new TextView(base);
        statusView.setTextColor(Color.rgb(110, 120, 130));
        statusView.setTextSize(15);
        statusView.setGravity(Gravity.CENTER);
        root.addView(statusView);

        hintView = new TextView(base);
        hintView.setText("\nCảm ứng đang khóa\nGiữ yên 1 giây để thoát · hoặc bấm nút nguồn");
        hintView.setTextColor(Color.rgb(150, 160, 170));
        hintView.setTextSize(15);
        hintView.setGravity(Gravity.CENTER);
        root.addView(hintView);

        // Khóa cảm ứng idle (Hào chốt): lớp phủ nuốt mọi chạm, app bên dưới
        // không nhận được. Mở khóa giữ yên — SỬA sau sự cố 28/12/2026:
        // bản cũ hủy mở khóa khi MotionEvent.getSize() > 0,25, mà ngón tay
        // thật thường vượt ngưỡng đó nên Hào bị khóa khỏi máy phải restart.
        // Bản mới: không xét diện tích chạm ngón tay (chỉ chặn lòng bàn tay
        // cực lớn), dung sai trượt rộng, mở khóa ngay khi giữ đủ 1 giây
        // (không chờ thả tay), có chữ hướng dẫn sáng rõ. Đường thoát dự
        // phòng: nút nguồn (ACTION_SCREEN_OFF) + tự mở an toàn 10 phút +
        // lệnh Lead POST /idle off.
        final float[] downX = {0f};
        final float[] downY = {0f};
        final boolean[] cancelled = {false};
        final Runnable[] holdRunnable = {null};
        final float slop = 90 * base.getResources().getDisplayMetrics().density;
        root.setOnTouchListener((v, e) -> {
            try {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        downX[0] = e.getX();
                        downY[0] = e.getY();
                        cancelled[0] = e.getSize() > 0.95f; // chỉ lòng bàn tay/vải phủ kín
                        if (hintView != null) {
                            hintView.setText("\nĐang giữ… giữ yên 1 giây để thoát"
                                    + "\nhoặc bấm nút nguồn");
                        }
                        if (holdRunnable[0] != null) {
                            mainHandler.removeCallbacks(holdRunnable[0]);
                        }
                        holdRunnable[0] = () -> {
                            if (!cancelled[0] && AppState.idleActive) {
                                AppState.idleUnlocks++;
                                exitIdle(ctx, "long_press");
                            }
                        };
                        mainHandler.postDelayed(holdRunnable[0], 1000);
                        break;
                    }
                    case MotionEvent.ACTION_POINTER_DOWN:
                        cancelled[0] = true; // nhiều ngón/cấn -> chặn
                        if (holdRunnable[0] != null) {
                            mainHandler.removeCallbacks(holdRunnable[0]);
                        }
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getX() - downX[0]) > slop
                                || Math.abs(e.getY() - downY[0]) > slop) {
                            cancelled[0] = true;
                            if (holdRunnable[0] != null) {
                                mainHandler.removeCallbacks(holdRunnable[0]);
                            }
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        if (holdRunnable[0] != null) {
                            mainHandler.removeCallbacks(holdRunnable[0]);
                            holdRunnable[0] = null;
                        }
                        if (AppState.idleActive) {
                            AppState.idleBlockedTouches++;
                            if (hintView != null) {
                                hintView.setText("\nCảm ứng đang khóa"
                                        + "\nGiữ yên 1 giây để thoát • hoặc bấm nút nguồn");
                            }
                        }
                        break;
                    }
                    default:
                        break;
                }
            } catch (Exception ex) {
                // Bất kỳ lỗi nào ở lớp phủ cũng phải thả máy cho Hào.
                exitIdle(ctx, "touch_error_failsafe");
            }
            return true; // luôn nuốt chạm, không lọt xuống app bên dưới
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        lp.screenBrightness = 0.01f;
        try {
            wm.addView(root, lp);
            view = root;
            AppState.idleVisible = true;
            AppState.idleTouchLocked = true;
            scheduleSafetyUnlock(ctx);
            startTick(ctx);
        } catch (Exception e) {
            AppState.audit(ctx, "IDLE_ATTACH_FAILED",
                    e.getClass().getSimpleName());
            AppState.idleVisible = false;
        }
    }

    private static void scheduleSafetyUnlock(Context ctx) {
        cancelSafetyUnlock();
        Context app = ctx.getApplicationContext();
        AppState.idleSafetyUnlockAt =
                System.currentTimeMillis() + AppState.IDLE_SAFETY_UNLOCK_MS;
        safetyRunnable = () -> {
            if (AppState.idleActive) exitIdle(app, "safety_timeout");
        };
        mainHandler.postDelayed(safetyRunnable, AppState.IDLE_SAFETY_UNLOCK_MS);
    }

    private static void cancelSafetyUnlock() {
        if (safetyRunnable != null) {
            mainHandler.removeCallbacks(safetyRunnable);
            safetyRunnable = null;
        }
        AppState.idleSafetyUnlockAt = 0L;
    }

    private static void detach() {
        cancelSafetyUnlock();
        if (tickRunnable != null) {
            mainHandler.removeCallbacks(tickRunnable);
            tickRunnable = null;
        }
        if (view != null) {
            try {
                WindowManager wm = (WindowManager) view.getContext()
                        .getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) wm.removeView(view);
            } catch (Exception ignored) {}
            view = null;
            clockView = null;
            statusView = null;
            hintView = null;
        }
        AppState.idleVisible = false;
        AppState.idleTouchLocked = false;
    }

    private static void startTick(Context ctx) {
        if (tickRunnable != null) mainHandler.removeCallbacks(tickRunnable);
        tickRunnable = new Runnable() {
            @Override
            public void run() {
                updateStatus(ctx);
                if (view != null) mainHandler.postDelayed(this, 1000);
            }
        };
        mainHandler.post(tickRunnable);
    }

    private static void updateStatus(Context ctx) {
        if (clockView == null || statusView == null) return;
        SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        SimpleDateFormat day = new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault());
        Date now = new Date();
        clockView.setText(clock.format(now));

        String battery = "?";
        String temp = "?";
        String charging = "";
        Intent b = ctx.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) battery = (level * 100 / scale) + "%";
            int t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            if (t > 0) temp = String.format(Locale.US, "%.1f°C", t / 10.0);
            if (b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) {
                charging = " (đang sạc)";
            }
        }
        long idleSec = AppState.idleStartedAt == 0 ? 0
                : (System.currentTimeMillis() - AppState.idleStartedAt) / 1000;
        String lastCmd = AppState.lastCommandAt == 0 ? "chưa có"
                : new SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                        .format(new Date(AppState.lastCommandAt));
        String task = AppState.lastEvent.isEmpty() ? "đang chờ lệnh" : AppState.lastEvent;
        String aiState = AppState.sessionActive ? "AI đang bật" : "AI đang tắt";
        statusView.setText(day.format(now)
                + "\nPin " + battery + charging + " · " + temp
                + "\n" + aiState + " · đã treo " + (idleSec / 3600) + " giờ "
                + ((idleSec % 3600) / 60) + " phút");
    }

    /** Vòng Minimal Ring + trăng mảnh, đồng bộ icon nổi Bản 3. */
    private static final class MinimalRingView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        MinimalRingView(Context c) { super(c); setWillNotDraw(false); }
        @Override protected void onDraw(Canvas canvas) {
            float cx=getWidth()/2f, cy=getHeight()/2f;
            float r=Math.min(getWidth(),getHeight())*0.42f;
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(10,16,28));
            canvas.drawCircle(cx,cy,r,paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1.5f,r*0.045f));
            paint.setColor(Color.argb(215,226,232,240)); canvas.drawCircle(cx,cy,r,paint);
            float mr=r*0.52f, mx=cx-r*0.08f;
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(186,230,253));
            canvas.drawCircle(mx,cy,mr,paint);
            paint.setColor(Color.rgb(10,16,28));
            canvas.drawCircle(mx+mr*0.48f,cy-mr*0.08f,mr*0.88f,paint);
            paint.setColor(Color.rgb(56,189,248));
            canvas.drawCircle(cx,cy-r,Math.max(2.5f,r*0.10f),paint);
        }
    }
}
