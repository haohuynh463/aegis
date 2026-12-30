package vn.hao.phonecontrol;

import android.content.Context;
import android.provider.Settings;

/** Giữ nguyên khóa xoay màn hình của Hào quanh mỗi thao tác Aegis.
 *  Chụp accelerometer_rotation + user_rotation trước, khôi phục sau
 *  nếu app/màn hình đích đã đổi. Không tự bật/tắt khóa xoay theo ý Lead. */
public final class RotationGuard {
    private RotationGuard() {}
    public static final class Snapshot {
        public final int accelerometer; public final int userRotation;
        Snapshot(int a, int u) { accelerometer = a; userRotation = u; }
    }
    public static Snapshot snapshot(Context ctx) {
        try {
            return new Snapshot(
                Settings.System.getInt(ctx.getContentResolver(),
                    Settings.System.ACCELEROMETER_ROTATION, 0),
                Settings.System.getInt(ctx.getContentResolver(),
                    Settings.System.USER_ROTATION, 0));
        } catch (Exception e) { return null; }
    }
    /** Trả mô tả khôi phục (rỗng nếu không đổi/không chụp được). */
    public static String restore(Context ctx, Snapshot s) {
        if (ctx == null || s == null) return "";
        try {
            int a = Settings.System.getInt(ctx.getContentResolver(),
                    Settings.System.ACCELEROMETER_ROTATION, 0);
            int u = Settings.System.getInt(ctx.getContentResolver(),
                    Settings.System.USER_ROTATION, 0);
            if (a == s.accelerometer && u == s.userRotation) return "";
            boolean okA = Settings.System.putInt(ctx.getContentResolver(),
                    Settings.System.ACCELEROMETER_ROTATION, s.accelerometer);
            boolean okU = Settings.System.putInt(ctx.getContentResolver(),
                    Settings.System.USER_ROTATION, s.userRotation);
            String note = "Khóa xoay đã đổi " + a + "/" + u + " -> khôi phục "
                    + s.accelerometer + "/" + s.userRotation
                    + (okA && okU ? "" : " (ghi settings chưa trọn)");
            AppState.audit(ctx, "ROTATION_GUARD", note);
            return note;
        } catch (Exception e) {
            AppState.audit(ctx, "ROTATION_GUARD_FAIL", String.valueOf(e.getMessage()));
            return "Không khôi phục được khóa xoay: " + e.getMessage();
        }
    }
    public static org.json.JSONObject statusJson(Context ctx) {
        Snapshot s = snapshot(ctx);
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("accelerometerRotation", s == null ? -1 : s.accelerometer)
             .put("userRotation", s == null ? -1 : s.userRotation)
             .put("rotationLocked", s != null && s.accelerometer == 0);
        } catch (Exception ignored) {}
        return o;
    }
}
