package vn.hao.phonecontrol;

import android.content.Context;
import android.os.PowerManager;

/** Giữ màn hình thức khi AI bật/đang làm việc (Hào chốt 29/12/2026):
 *  không để timeout hệ thống tắt màn hình giữa lúc thao tác.
 *  Idle overlay cũng giữ thức qua FLAG_KEEP_SCREEN_ON của chính nó. */
public final class ScreenWake {
    private static PowerManager.WakeLock lock;
    private ScreenWake() {}
    public static synchronized void acquire(Context ctx) {
        try {
            if (lock == null) {
                PowerManager pm = (PowerManager) ctx.getApplicationContext()
                        .getSystemService(Context.POWER_SERVICE);
                if (pm == null) return;
                lock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "LocalAI:ai-working");
                lock.setReferenceCounted(false);
            }
            if (!lock.isHeld()) lock.acquire();
        } catch (Exception ignored) {}
    }
    public static synchronized void release() {
        try { if (lock != null && lock.isHeld()) lock.release(); }
        catch (Exception ignored) {}
    }
    public static synchronized boolean held() {
        return lock != null && lock.isHeld();
    }
}
