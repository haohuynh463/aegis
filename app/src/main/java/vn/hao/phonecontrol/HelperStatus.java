package vn.hao.phonecontrol;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Trạng thái helper thật cho trang Helper trong bảng điều khiển.
 * Chỉ đọc trạng thái hệ thống/process/cờ phiên; không tự bật helper để
 * kiểm tra và không ghi "đã tắt/đã đóng băng" khi chưa kiểm chứng được.
 */
public final class HelperStatus {
    private HelperStatus() {}

    /** Mục đích phiên dạng mã (install_0.9.95) -> câu tiếng Việt đọc được. */
    private static String purposeVi(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (raw.matches("install_\\d.*"))
            return "Mục đích bật: cài/kiểm chứng bản cập nhật " + raw.substring(8);
        if ("install_or_diagnose".equals(raw))
            return "Mục đích bật: cài đặt/chẩn đoán";
        return "Mục đích bật: " + raw;
    }

    private static int getGlobal(Context ctx, String key) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), key, 0);
        } catch (Exception e) {
            return -1;
        }
    }

    private static JSONObject row(String id, String label, String state,
                                  String stateVi, String detail, boolean verified)
            throws Exception {
        return new JSONObject().put("id", id).put("labelVi", label)
                .put("state", state).put("stateVi", stateVi)
                .put("detailVi", detail).put("verified", verified);
    }

    private static JSONObject packageRow(Context ctx, String id, String label,
                                         String pkg, String readyDetail)
            throws Exception {
        // Probe canonical khớp biên nhận/CleanOff: chưa cài là sạch
        // kiểm chứng, probe lỗi là chưa kiểm chứng (không gộp hai
        // ca thành "Lỗi/Chưa cài" verified=true như bản cũ), disabled
        // chưa suspended chưa phải đóng băng.
        JSONObject probe = NearRootManager.packageFreezeProbe(ctx, pkg);
        if (!probe.optBoolean("verified", false)) {
            return row(id, label, "unknown", "Chưa kiểm chứng",
                    "Không đọc được package: "
                            + probe.optString("detail", "probe_failed"),
                    false);
        }
        if (!probe.optBoolean("installed", true)) {
            return row(id, label, "off", "Chưa cài",
                    "Chưa cài, không có gì để đóng băng", true);
        }
        boolean suspended = probe.optBoolean("suspended");
        boolean stopped = probe.optBoolean("stopped");
        if (suspended) {
            return row(id, label, "frozen", "Đóng băng",
                    "Package suspended=true"
                            + (stopped ? ", stopped=true" : ""), true);
        }
        if (probe.optBoolean("disabled")) {
            return row(id, label, "disabled", "Đang tắt (disabled)",
                    "Package disabled, chưa kiểm chứng đóng băng "
                            + "suspended=true", false);
        }
        // AI tắt mà helper còn mở = chưa sạch thật, không ghi
        // "Chờ nhu cầu" như trạng thái bình thường.
        if (!LocalAgent.enabled) {
            return row(id, label, "error", "Chưa đóng băng",
                    "AI đang tắt nhưng package chưa suspended"
                            + (stopped ? " (process stopped)" : "")
                            + "; CleanOff sẽ tự bật Shizuku đóng băng "
                            + "khi có Wi-Fi + Trợ năng", true);
        }
        return row(id, label, "waiting", "Chờ nhu cầu",
                readyDetail + (stopped ? " · process đang stopped"
                        : " · chưa đóng băng"), true);
    }

    public static JSONArray snapshot(Context ctx) throws Exception {
        Context app = ctx.getApplicationContext();
        JSONArray a = new JSONArray();
        SharedPreferences p = app.getSharedPreferences("phone_control", Context.MODE_PRIVATE);
        boolean helperActive = p.getBoolean("helper_active", false);
        long expires = p.getLong("helper_expires", 0);
        long now = System.currentTimeMillis();
        if (helperActive && expires > 0 && expires <= now) {
            a.put(row("helper", "Phiên helper", "error", "Lỗi",
                    "Cờ phiên còn bật nhưng đã quá hạn, chờ watchdog dọn", true));
        } else if (helperActive) {
            long remainMin = expires > now ? Math.max(1, (expires - now + 59999) / 60000) : 0;
            String purpose = p.getString("helper_purpose", "");
            // detail không lặp mục đích thô: mục đích hiện riêng ở
            // purposeVi, detail giữ thời gian còn lại.
            a.put(row("helper", "Phiên helper", "on", "Đang bật",
                    remainMin > 0 ? "Còn khoảng " + remainMin + " phút"
                            : "Đang hoạt động", true));
        } else {
            a.put(row("helper", "Phiên helper", "off", "Đã tắt",
                    "Chỉ mở khi việc cần", true));
        }

        JSONObject near = NearRootManager.status(app);
        boolean installed = near.optBoolean("shizukuInstalled");
        boolean binder = near.optBoolean("shizukuBinderAlive");
        boolean permission = near.optBoolean("shizukuPermissionGranted");
        boolean shellReady = near.optBoolean("shellReady");
        String shellError = near.optString("shellFallbackError", "");
        String lastError = near.optString("lastError", "");
        if (!installed) {
            a.put(row("shizuku", "Shizuku", "error", "Lỗi", "Chưa cài", true));
        } else if (shellReady) {
            a.put(row("shizuku", "Shizuku", "on", "Đang bật",
                    near.optBoolean("shellServiceBound")
                            ? "UserService shell đã nối" : "Shell fallback UID 2000 đã nối", true));
        } else if (binder && permission && helperActive
                && p.getBoolean("helper_need_shizuku", false)) {
            a.put(row("shizuku", "Shizuku", "error", "Chưa bật được",
                    "Binder sống, đã cấp quyền nhưng shell/UserService chưa nối"
                    + (!shellError.isEmpty() ? " · " + shellError : ""), true));
        } else if (binder && permission) {
            a.put(row("shizuku", "Shizuku", "waiting", "Chờ nhu cầu",
                    "Binder sống, đã cấp quyền, shell chưa nối", true));
        } else if (binder) {
            a.put(row("shizuku", "Shizuku", "error", "Cần xác nhận",
                    "Binder sống nhưng chưa cấp quyền cho Aegis", true));
        } else if (helperActive && p.getBoolean("helper_need_shizuku", false)) {
            a.put(row("shizuku", "Shizuku", "error", "Chưa bật được",
                    "Binder chưa sống, UID/UserService chưa nối"
                            + (!lastError.isEmpty() ? " · " + lastError
                            : !shellError.isEmpty() ? " · " + shellError
                            : " · thử Wireless ADB chưa thành"), true));
        } else if (!CleanOffState.freezeClean(app)) {
            // Binder chết + Hail/Termux chưa đóng băng: đây là lỗi
            // chặn cleanVerified, không phải "Đã tắt" bình thường.
            // Nêu điều kiện tự bật còn thiếu để biết bước tiếp.
            JSONObject pre = near.optJSONObject(
                    "autoStartPrerequisites");
            String missing = "";
            if (pre != null && !pre.optBoolean("canAutoStart")) {
                if (!pre.optBoolean("wifiConnected"))
                    missing += " Wi-Fi";
                if (!pre.optBoolean("writeSecureSettings"))
                    missing += " WRITE_SECURE_SETTINGS";
                if (pre.optBoolean("bankActive"))
                    missing += " (ngân hàng đang mở)";
            }
            a.put(row("shizuku", "Shizuku", "error",
                    "Chưa bật được để đóng băng",
                    "Binder chưa sống, Hail/Termux chưa đóng băng"
                            + (missing.isEmpty()
                                    ? "; CleanOff/freeze sẽ tự bật qua "
                                            + "Gỡ lỗi không dây"
                                    : "; còn thiếu:" + missing)
                            + (!lastError.isEmpty()
                                    ? " · " + lastError : ""), true));
        } else {
            a.put(row("shizuku", "Shizuku", "off", "Đã tắt",
                    "Binder chưa sống, helper đã đóng băng"
                            + (!lastError.isEmpty() ? " · " + lastError
                            : !shellError.isEmpty()
                                    ? " · " + shellError : ""), true));
        }

        a.put(packageRow(app, "hail", "Hail", "com.aistra.hail",
                "Sẵn sàng đóng băng/mở băng khi cần"));
        a.put(packageRow(app, "termux", "Termux", "com.termux",
                "Sẵn sàng chạy Linux/RUN_COMMAND khi cần"));

        boolean vpn = PrivilegeManager.vpnActive(app);
        JSONObject tailscale = packageRow(app, "tailscale", "Tailscale / VPN",
                PrivilegeManager.PKG_TAILSCALE, "VPN chưa nối");
        if (vpn) {
            tailscale.put("state", "on").put("stateVi", "Đang bật")
                    .put("detailVi", "VPN đang nối (kiểm chứng mạng thật)");
        } else if ("waiting".equals(tailscale.optString("state"))) {
            tailscale.put("state", "off").put("stateVi", "Đã tắt")
                    .put("detailVi", "VPN chưa nối · chỉ mở khi việc cần");
        }
        a.put(tailscale);

        int dev = getGlobal(app, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
        int adb = getGlobal(app, Settings.Global.ADB_ENABLED);
        int adbWifi = getGlobal(app, "adb_wifi_enabled");
        boolean adbUnknown = dev < 0 || adb < 0 || adbWifi < 0;
        boolean adbOn = dev > 0 || adb > 0 || adbWifi > 0;
        a.put(row("adb", "ADB / Gỡ lỗi Wi-Fi",
                adbUnknown ? "error" : adbOn ? "on" : "off",
                adbUnknown ? "Chưa kiểm chứng" : adbOn ? "Đang bật" : "Đã tắt",
                "Nhà phát triển/ADB/Gỡ lỗi Wi-Fi = " + dev + "/" + adb + "/" + adbWifi
                        + (adbUnknown ? " (-1 = không đọc được, không sạch giả)" : ""),
                !adbUnknown));

        JSONObject vd = NearRootManager.virtualDisplayPanelStatus(app);
        a.put(row("virtual_display", "Màn hình ảo",
                vd.optString("state", "unknown"), vd.optString("stateVi", "Chưa kiểm chứng"),
                vd.optString("detailVi", ""), vd.optBoolean("verified")));

        if (LocalModel.vlmRunning()) {
            a.put(row("vlm", "VLM nhìn màn hình", "on", "Đang bật",
                    "Process VLM đang chạy tại máy", true));
        } else if (LocalModel.vlmReady(app)) {
            a.put(row("vlm", "VLM nhìn màn hình", "waiting", "Chờ nhu cầu",
                    "Model sẵn sàng, chưa nạp", true));
        } else {
            a.put(row("vlm", "VLM nhìn màn hình", "error", "Lỗi",
                    "Chưa đủ model/runtime VLM", true));
        }
        // Thời gian/mục đích từ sự kiện trạng thái Aegis ghi nhận thật.
        // Lần đầu thấy một trạng thái thì since là lúc ghi nhận, không
        // suy đoán thời điểm hệ thống đã bật trước đó. Mục đích chỉ giữ
        // Chốt cuối: chỉ giữ mục đích bật, bỏ mục đích tắt.
        SharedPreferences.Editor ed = p.edit();
        boolean prefsDirty = false;
        String sessionPurpose = p.getString("helper_purpose", "");
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.getJSONObject(i);
            String id = r.optString("id");
            String state = r.optString("state");
            String keyState = "helper_panel_" + id + "_state";
            String keySince = "helper_panel_" + id + "_since";
            String keyPurpose = "helper_panel_" + id + "_purpose";
            long since = p.getLong(keySince, 0);
            if (!state.equals(p.getString(keyState, "")) || since <= 0) {
                since = now;
                if ("helper".equals(id) && helperActive) {
                    long realSince = p.getLong("helper_since", 0);
                    if (realSince > 0) since = realSince;
                }
                ed.putString(keyState, state).putLong(keySince, since);
                prefsDirty = true;
            }
            String purpose = "";
            if ("on".equals(state)) {
                if ("helper".equals(id)) purpose = purposeVi(sessionPurpose);
                else if ("shizuku".equals(id) && helperActive
                        && p.getBoolean("helper_need_shizuku", false)) purpose = purposeVi(sessionPurpose);
                else if ("tailscale".equals(id) && helperActive
                        && p.getBoolean("helper_need_tailscale", false)) purpose = purposeVi(sessionPurpose);
                else if ("adb".equals(id) && helperActive
                        && p.getBoolean("helper_need_adb_wifi", false)) purpose = purposeVi(sessionPurpose);
                else if ("vlm".equals(id)) purpose = "Mục đích bật: nhìn màn hình dự phòng tại máy";
                else if ("virtual_display".equals(id)) purpose = "Mục đích bật: chạy app/game trên màn hình ảo";
                if (purpose.isEmpty()) purpose = "Chưa ghi mục đích bật";
            } else if ("error".equals(state) && helperActive && !sessionPurpose.isEmpty()
                    && ("shizuku".equals(id) || "helper".equals(id))) {
                purpose = "Đang thử bật cho: " + purposeVi(sessionPurpose).replace("Mục đích bật: ", "");
            }
            if (!purpose.equals(p.getString(keyPurpose, ""))) {
                ed.putString(keyPurpose, purpose);
                prefsDirty = true;
            }
            long durationMs = Math.max(0, now - since);
            r.put("sinceMs", since).put("durationMs", durationMs)
             .put("durationVi", durationVi(durationMs))
             .put("purposeVi", purpose);
        }
        if (prefsDirty) ed.apply();
        return a;
    }

    private static String durationVi(long ms) {
        long sec = ms / 1000;
        if (sec < 60) return sec + " giây";
        long min = sec / 60;
        if (min < 60) return min + " phút";
        long hour = min / 60;
        if (hour < 24) return hour + " giờ " + (min % 60) + " phút";
        return (hour / 24) + " ngày " + (hour % 24) + " giờ";
    }

    public static String text(Context ctx) {
        try {
            JSONArray a = snapshot(ctx);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length(); i++) {
                JSONObject r = a.getJSONObject(i);
                if (i > 0) sb.append('\n');
                sb.append("● ").append(r.optString("labelVi"))
                        .append(" — ").append(r.optString("stateVi"))
                        .append(" · ").append(r.optString("durationVi"));
                if (!r.optString("purposeVi").isEmpty()) {
                    sb.append(" · ").append(r.optString("purposeVi"));
                }
                sb.append('\n').append("    ").append(r.optString("detailVi"));
            }
            return sb.toString();
        } catch (Exception e) {
            return "Chưa đọc được trạng thái helper: " + e.getClass().getSimpleName();
        }
    }
}
