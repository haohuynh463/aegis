package vn.hao.phonecontrol;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.app.AlarmManager;
import java.util.Calendar;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;
import java.util.UUID;

/**
 * Executor tại máy theo kiến trúc Hào chốt 29/12/2026:
 * Lead mây soạn playbook bằng tiếng Anh; câu kích hoạt tiếng Việt khớp
 * playbook thì máy thực thi ngay, không gọi LLM. Chưa có playbook thì
 * xếp hàng chuyển Lead, không tự đoán. Mỗi bước có kiểm chứng và
 * onFail=stop|ask_user|escalate_cloud; không chạm mù khi màn hình lệch.
 */
public final class PlaybookEngine {
    private static final String PREFS = "phone_control";
    private static final String KEY_BOOKS = "playbooks_json_v1";
    private static final String KEY_PENDING = "pending_lead_request";
    private static final String KEY_CONFIRM = "pending_confirm_request";
    private static final String KEY_DRAFTS = "playbook_drafts_v1";
    private static final String KEY_REPEAT = "playbook_repeat_counts_v1";
    private static volatile boolean confirmClaimed = false;
    private PlaybookEngine() {}
    // Hủy yêu cầu (Hào chốt 29/12/2026): một yêu cầu đang hoạt động tại
    // một thời điểm. Hủy tăng generation, xóa pending chờ Lead và dừng
    // playbook trước bước tiếp theo. Bước đã chạm màn hình không hoàn tác
    // giả; kết quả báo rõ số bước đã làm. Không xóa playbook.
    private static volatile long activeGeneration = 0;
    private static volatile long cancelledGeneration = -1;
    private static volatile String activeText = "";
    private static volatile String activePlaybookId = "";
    private static volatile int activeStepsDone = 0;
    private static volatile String lastCancelledText = "";
    private static volatile int lastCancelledStepsDone = 0;
    private static synchronized long beginRequest(String text) {
        activeText = text == null ? "" : text;
        activePlaybookId = "";
        activeStepsDone = 0;
        return ++activeGeneration;
    }
    private static boolean isCancelled(long gen) {
        return gen > 0 && cancelledGeneration == gen;
    }
    private static synchronized void finishRequest(long gen) {
        if (gen == activeGeneration && !isCancelled(gen)) {
            activeText = ""; activePlaybookId = ""; activeStepsDone = 0;
        }
    }
    /** Yêu cầu thật có thể hủy: đang chạy tại máy hoặc đang chờ Lead.
     *  Thao tác remote/heartbeat không tính, tránh nút Hủy nhấp nháy. */
    public static boolean hasCancellableRequest(Context ctx) {
        if (activeGeneration > 0 && !activeText.isEmpty()
                && !isCancelled(activeGeneration)) return true;
        try { return ctx != null && pendingJson(ctx) != null; }
        catch (Exception e) { return false; }
    }
    public static synchronized JSONObject cancelCurrent(Context ctx) throws Exception {
        boolean hadConfirm = pendingConfirmJson(ctx) != null;
        if (hadConfirm) clearPendingConfirm(ctx);
        if (confirmClaimed) {
            // Đã bấm Xác nhận nhưng chưa kịp chạy: hủy generation sắp tới.
            cancelledGeneration = activeGeneration + 1;
            confirmClaimed = false;
            hadConfirm = true;
        }
        JSONObject pending = pendingJson(ctx);
        String text = pending != null ? pending.optString("text", activeText) : activeText;
        long gen = activeGeneration;
        boolean hadActive = gen > 0 && !activeText.isEmpty() && !isCancelled(gen);
        if (hadActive) {
            cancelledGeneration = gen;
            lastCancelledText = text;
            lastCancelledStepsDone = activeStepsDone;
        }
        boolean pendingCleared = false;
        if (pending != null) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_PENDING).apply();
            pending.put("status", "cancelled_by_user");
            wakeLead("lead_cancelled", pending);
            pendingCleared = true;
            if (!hadActive) {
                lastCancelledText = text;
                lastCancelledStepsDone = 0;
            }
        }
        if (hadConfirm && !hadActive && pending == null) {
            lastCancelledStepsDone = 0;
        }
        String cancelledPlaybookId = activePlaybookId;
        boolean cancelled = hadActive || pendingCleared || hadConfirm;
        if (hadActive) { activeText = ""; activePlaybookId = ""; activeStepsDone = 0; }
        if (cancelled) {
            FloatingButton.progress(ctx, "cancelled",
                lastCancelledStepsDone > 0
                    ? "Đã hủy yêu cầu. Đã dừng trước bước tiếp theo; "
                        + lastCancelledStepsDone + " bước đã làm không tự hoàn tác."
                    : "Đã hủy yêu cầu");
            AppState.audit(ctx, "REQUEST_CANCELLED", text);
        }
        return new JSONObject().put("ok", true).put("cancelled", cancelled)
            .put("pendingCleared", pendingCleared)
            .put("text", text).put("playbookId", cancelledPlaybookId)
            .put("stepsDone", lastCancelledStepsDone)
            .put("noteVi", lastCancelledStepsDone > 0
                ? "Đã dừng trước bước tiếp theo; bước đã làm không tự hoàn tác."
                : "Chưa có bước nào chạm màn hình.");
    }

    private static JSONArray seed() throws Exception {
        JSONArray a = new JSONArray();
        a.put(book("flashlight-on",
            new String[]{"Bật đèn pin","bat den pin","Bật đèn flash","Mở đèn pin"},
            "Turn the phone flashlight on. Stop and ask the user if no flash is available.",
            new JSONArray().put(step("flashlight_on"))));
        a.put(book("flashlight-off",
            new String[]{"Tắt đèn pin","tat den pin","Tắt đèn flash"},
            "Turn the phone flashlight off.",
            new JSONArray().put(step("flashlight_off"))));
        a.put(book("weather",
            new String[]{"Thời tiết","thoi tiet","Thời tiết hôm nay thế nào",
                "Thời tiết ngày mai","Trời có mưa không","Dự báo mưa"},
            "Open the Weather app. Do not open Maps. Stop if Weather is not installed.",
            new JSONArray().put(step("weather"))));
        a.put(book("open-zalo",
            new String[]{"Mở Zalo","mo zalo"},
            "Open Zalo and verify the Zalo home screen is visible.",
            new JSONArray().put(step("open_app").put("package","com.zing.zalo")
                .put("verifyPackage","com.zing.zalo").put("timeoutMs",8000))));
        // Không seed open-settings-wifi: tap_text "Wi-Fi" trong Cài đặt
        // HyperOS có thể trúng hàng/công tắc và tự tắt Wi-Fi (29/12/2026).
        // Mở Cài đặt tổng quát/theo mục: dynamicSettings (không tap Wi-Fi).
        a.put(book("open-settings",
            new String[]{"Mở Cài đặt","mo cai dat","Vào Cài đặt"},
            "Open Android Settings and verify com.android.settings is "
                + "foreground. Do not tap Wi-Fi or any toggle.",
            new JSONArray().put(step("open_app")
                .put("package","com.android.settings")
                .put("verifyPackage","com.android.settings")
                .put("timeoutMs",10000))));
        a.put(book("open-youtube",
            new String[]{"Mở Youtube","Mở YouTube","mo youtube","Mở Youtube cho tôi"},
            "Open YouTube. On this phone YouTube is the Morphe build "
                + "app.morphe.android.youtube; verify that package is foreground.",
            new JSONArray().put(step("open_app")
                .put("package","app.morphe.android.youtube")
                .put("verifyPackage","app.morphe.android.youtube")
                .put("timeoutMs",10000))));
        a.put(book("open-lien-quan-mobile",
            new String[]{"Mở Liên Quân Mobile","mo lien quan mobile","Mở Liên Quân"},
            "Open Lien Quan Mobile (com.garena.game.kgvn) and verify that "
                + "package is foreground. Do not tap through login or matchmaking.",
            new JSONArray().put(step("open_app")
                .put("package","com.garena.game.kgvn")
                .put("verifyPackage","com.garena.game.kgvn")
                .put("timeoutMs",15000))));
        // Hào chốt 29/12/2026: bật idle bằng nút chủ động trên nút tròn
        // nổi, không dùng playbook idle-on nữa. books() cũng lọc bản cũ
        // đã lưu trên máy để trigger cũ không còn chạy sau khi cập nhật.
        a.put(book("set-alarm-generic",
            new String[]{"Cài báo thức","Đặt báo thức","cai bao thuc","dat bao thuc"},
            "Set a one-time alarm at the hour/minute parsed from the Vietnamese request. "
                + "Parameterized: any time, relative minutes supported. Verify next alarm clock.",
            new JSONArray().put(step("set_alarm").put("onFail","escalate_cloud"))));
        // Tác vụ hệ thống lặp lại (30/12/2026): mở Tùy chọn nhà
        // phát triển + Gỡ lỗi Wi-Fi tham số on/off/toggle, kiểm
        // chứng trạng thái thật trước/sau, đúng rồi không chạm.
        a.put(book("open-dev-options",
            new String[]{"Mở Tùy chọn nhà phát triển",
                "mo tuy chon nha phat trien","Vào Tùy chọn nhà phát triển"},
            "Open Developer options and verify the Settings developer "
                + "screen is foreground via accessibility. The floating "
                + "icon may be system-hidden there; report that real "
                + "state, do not bypass it.",
            new JSONArray().put(step("open_dev_options")
                .put("timeoutMs", 10000))));
        a.put(book("adb-wifi-on",
            new String[]{"Bật Gỡ lỗi Wi-Fi","bat go loi wifi",
                "Bật Gỡ lỗi không dây"},
            "Turn Wireless debugging ON (mode=on). Read "
                + "adb_wifi_enabled first; if already on, do not touch "
                + "anything; otherwise toggle the real switch in "
                + "Developer options and read back to verify. Never "
                + "enable while banking mode or Aegis OFF.",
            new JSONArray().put(step("set_adb_wifi").put("mode", "on")
                .put("timeoutMs", 15000))));
        a.put(book("adb-wifi-off",
            new String[]{"Tắt Gỡ lỗi Wi-Fi","tat go loi wifi",
                "Tắt Gỡ lỗi không dây"},
            "Turn Wireless debugging OFF (mode=off) with the same "
                + "read-before/read-after verification; already off "
                + "means no touch.",
            new JSONArray().put(step("set_adb_wifi").put("mode", "off")
                .put("timeoutMs", 15000))));
        a.put(book("adb-wifi-toggle",
            new String[]{"Đổi Gỡ lỗi Wi-Fi","doi go loi wifi",
                "Bật tắt Gỡ lỗi không dây"},
            "Toggle Wireless debugging (mode=toggle): read the real "
                + "state, flip it once via the Developer options "
                + "switch, read back to verify.",
            new JSONArray().put(step("set_adb_wifi").put("mode", "toggle")
                .put("timeoutMs", 15000))));
        a.put(book("idle-off",
            new String[]{"Tắt màn hình idle","tat man hinh idle",
                "Tắt màn hình treo máy","Thoát màn hình idle"},
            "Turn the idle overlay screen off and verify it is hidden.",
            new JSONArray().put(step("idle_off").put("timeoutMs",3000))));
        return a;
    }
    private static JSONObject book(String id, String[] triggers, String en,
            JSONArray steps) throws Exception {
        JSONArray t = new JSONArray();
        for (String s : triggers) t.put(s);
        return new JSONObject().put("id", id).put("triggersVi", t)
            .put("instructionsEn", en).put("steps", steps)
            .put("confirmBeforeExecute", false).put("version", 1);
    }
    private static JSONObject step(String action) throws Exception {
        return new JSONObject().put("action", action).put("onFail", "stop");
    }
    public static synchronized JSONArray books(Context ctx) throws Exception {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = p.getString(KEY_BOOKS, "");
        if (raw == null || raw.isEmpty()) {
            JSONArray a = seed();
            p.edit().putString(KEY_BOOKS, a.toString()).apply();
            return a;
        }
        JSONArray storedRaw = new JSONArray(raw);
        JSONArray stored = new JSONArray(); boolean changed = false;
        for (int i = 0; i < storedRaw.length(); i++) {
            JSONObject b = storedRaw.getJSONObject(i);
            // Playbook đã bãi bỏ: xóa khỏi máy, trigger cũ không còn chạy.
            if ("idle-on".equals(b.optString("id"))
                    || "open-settings-wifi".equals(b.optString("id"))
                    || b.optString("id").matches("set-alarm-\\d{4}")) { changed = true; continue; }
            stored.put(b);
        }
        JSONArray seeds = seed();
        for (int i = 0; i < seeds.length(); i++) {
            JSONObject seedBook = seeds.getJSONObject(i); boolean found = false;
            for (int j = 0; j < stored.length(); j++) {
                if (seedBook.optString("id").equals(stored.getJSONObject(j).optString("id"))) {
                    if (!seedBook.toString().equals(stored.getJSONObject(j).toString())) {
                        stored.put(j, seedBook); changed = true;
                    }
                    found = true; break;
                }
            }
            if (!found) { stored.put(seedBook); changed = true; }
        }
        if (changed) save(ctx, stored);
        return stored;
    }
    private static void save(Context ctx, JSONArray a) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_BOOKS, a.toString()).apply();
    }
    public static JSONObject pendingJson(Context ctx) throws Exception {
        String pending = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PENDING, "");
        return pending == null || pending.isEmpty() ? null : new JSONObject(pending);
    }
    private static void savePending(Context ctx, JSONObject pending) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PENDING, pending.toString()).apply();
    }
    /** Yêu cầu chờ Hào xác nhận thật (nút Xác nhận không được là nút giả):
     *  lưu kind+text bền trong prefs; bấm Xác nhận gọi confirmPending. */
    private static void savePendingConfirm(Context ctx, String kind, String text,
                                           String detailVi) {
        savePendingConfirm(ctx, kind, text, detailVi, null);
    }
    private static void savePendingConfirm(Context ctx, String kind, String text,
                                           String detailVi, JSONObject extra) {
        try {
            JSONObject c = new JSONObject().put("id", "confirm-" + System.currentTimeMillis())
                .put("kind", kind).put("text", text == null ? "" : text)
                .put("detailVi", detailVi == null ? "" : detailVi)
                .put("at", System.currentTimeMillis());
            if (extra != null) {
                java.util.Iterator<String> keys = extra.keys();
                while (keys.hasNext()) { String k = keys.next();
                    c.put(k, extra.opt(k)); }
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_CONFIRM, c.toString()).apply();
        } catch (Exception ignored) {}
    }
    public static JSONObject pendingConfirmJson(Context ctx) {
        try {
            String v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CONFIRM, "");
            if (v == null || v.isEmpty()) return null;
            JSONObject c = new JSONObject(v);
            // Pending mồ côi quá 5 phút không được thực thi nữa.
            if (System.currentTimeMillis() - c.optLong("at", 0) > 300000) {
                clearPendingConfirm(ctx); return null;
            }
            return c;
        } catch (Exception e) { return null; }
    }
    private static void clearPendingConfirm(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_CONFIRM).apply();
    }
    /** Bấm Xác nhận: nối đúng luồng thật theo kind. Không có pending thật
     *  thì báo kẹt rõ ràng, không giả vờ đang xử lý. */
    public static JSONObject confirmPending(Context ctx) throws Exception {
        JSONObject c;
        synchronized (PlaybookEngine.class) {
            // Claim nguyên tử: hai lần bấm/confirm+cancel không chạy trùng.
            c = pendingConfirmJson(ctx);
            if (c == null) return new JSONObject().put("ok", false)
                .put("action", "no_pending_confirm")
                .put("reply", "Không có yêu cầu nào đang chờ xác nhận thật.");
            clearPendingConfirm(ctx);
            confirmClaimed = true;
        }
        String kind = c.optString("kind"), text = c.optString("text");
        AppState.audit(ctx, "CONFIRM_APPROVED", kind + ":" + text);
        if ("negated".equals(kind)) {
            confirmClaimed = false;
            return new JSONObject().put("ok", true).put("action", "confirmed_negated")
                .put("executed", false)
                .put("reply", "Đã xác nhận: không thực hiện việc đó.");
        }
        if ("sensitive".equals(kind) || "failed_step".equals(kind)) {
            // Việc nhạy cảm/bước lệch: Hào đã xác nhận thì chuyển Lead soạn
            // playbook/chỉ thị, Aegis không tự chạm việc nhạy cảm.
            JSONObject pending = new JSONObject().put("text", text)
                .put("id", "lead-" + System.currentTimeMillis())
                .put("at", System.currentTimeMillis()).put("status", "waiting_ack")
                .put("reason", "user_confirmed_" + kind);
            captureScreenContext(ctx, pending);
            savePending(ctx, pending);
            wakeLead("lead_request", pending);
            FloatingButton.event(ctx, "waiting_lead",
                "Đã xác nhận, đã gửi Lead xử lý tiếp", text, "Chờ Lead nhận việc",
                0, 0, 0, "", 0);
            confirmClaimed = false;
            return new JSONObject().put("ok", true).put("action", "escalate_cloud")
                .put("executed", false)
                .put("reply", "Đã xác nhận, đã gửi Lead xử lý tiếp.");
        }
        if ("junk_delete".equals(kind)) {
            // Chỉ xóa đúng danh sách đã liệt kê + Hào vừa xác nhận trên
            // thẻ; LocalAgent fail-closed nếu listId sai/hết hạn/file đổi.
            try {
                JSONObject del = LocalAgent.doSemantic(ctx, new JSONObject()
                        .put("action", "delete_confirmed_junk")
                        .put("listId", c.optString("listId", ""))
                        .put("confirmed", true));
                boolean ok = del.optBoolean("ok");
                FloatingButton.event(ctx, ok ? "done" : "stuck",
                        ok ? "Đã dọn rác theo danh sách đã xác nhận"
                                : "Dọn rác chưa trọn, đã dừng an toàn",
                        del.optInt("deletedCount") + " file · "
                                + humanBytes(del.optLong("freedBytes")),
                        "", 0, 0, 0, ok ? "" : del.optString("error", ""), 0);
                return new JSONObject().put("ok", ok)
                        .put("action", "delete_confirmed_junk")
                        .put("executed", true).put("result", del)
                        .put("reply", ok
                            ? "Đã xóa " + del.optInt("deletedCount")
                                + " file rác (" + humanBytes(del.optLong("freedBytes"))
                                + ") đúng danh sách bạn xác nhận."
                            : "Chưa xóa trọn danh sách rác: "
                                + del.optString("error", "lỗi chưa rõ")
                                + ". File còn lại giữ nguyên.");
            } finally { confirmClaimed = false; }
        }
        if ("confirm_before_execute".equals(kind)) {
            // Bypass truyền theo tham số đúng luồng này, không phải cờ
            // toàn cục: yêu cầu đồng thời khác vẫn qua cổng xác nhận.
            try { return trigger(ctx, text, true, true); }
            finally { confirmClaimed = false; }
        }
        confirmClaimed = false;
        return new JSONObject().put("ok", false).put("action", "bad_confirm_kind")
            .put("reply", "Loại xác nhận không hợp lệ, đã dừng an toàn.");
    }
    private static void wakeLead(String type, JSONObject pending) {
        RelayClient relay = AppState.relayClient;
        if (relay != null && pending != null) relay.sendLeadEvent(type, pending);
    }
    public static JSONObject status(Context ctx) throws Exception {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String pending = p.getString(KEY_PENDING, "");
        return new JSONObject().put("count", books(ctx).length())
            .put("architecture", "lead-playbook-local-executor")
            .put("pendingLeadRequest", pending == null || pending.isEmpty()
                ? JSONObject.NULL : new JSONObject(pending))
            .put("activeRequest", activeText.isEmpty() ? JSONObject.NULL
                : new JSONObject().put("text", activeText)
                    .put("playbookId", activePlaybookId)
                    .put("stepsDone", activeStepsDone)
                    .put("cancelled", isCancelled(activeGeneration)))
            .put("pendingConfirm", pendingConfirmJson(ctx) == null ? JSONObject.NULL : pendingConfirmJson(ctx))
            .put("lastCancelledText", lastCancelledText)
            .put("lastCancelledStepsDone", lastCancelledStepsDone)
            .put("playbookDrafts", draftsJson(ctx));
    }
    public static JSONObject handle(Context ctx, JSONObject req) throws Exception {
        String op = req.optString("op", "list");
        if ("draft_list".equals(op))
            return new JSONObject().put("ok", true)
                .put("playbookDrafts", draftsJson(ctx));
        if ("draft_approve".equals(op))
            return approveDraft(ctx, req.optString("id", ""),
                    req.optJSONObject("playbook"));
        if ("draft_reject".equals(op))
            return rejectDraft(ctx, req.optString("id", ""));
        if ("list".equals(op))
            return new JSONObject().put("ok", true).put("playbooks", books(ctx))
                .put("status", status(ctx));
        if ("upsert".equals(op)) {
            JSONObject b = req.getJSONObject("playbook");
            validate(b);
            FloatingButton.event(ctx, "transferring_playbook",
                    "Đang chuyển playbook xuống máy", b.optString("id"),
                    "Chờ playbook xuống máy", 0, 0, 0, "", 0);
            JSONArray a = books(ctx); boolean replaced = false;
            for (int i = 0; i < a.length(); i++)
                if (b.getString("id").equals(a.getJSONObject(i).optString("id"))) {
                    a.put(i, b); replaced = true; break;
                }
            if (!replaced) a.put(b);
            save(ctx, a);
            if (pendingJson(ctx) != null) {
                FloatingButton.event(ctx, "transferring_playbook",
                        "Playbook đã xuống máy", b.getString("id") + " · chờ Aegis thực thi",
                        "Chờ Aegis thực thi", 0, 0, 0, "", 0);
            } else {
                FloatingButton.event(ctx, "done", "Playbook đã xuống máy",
                        b.getString("id"), "", 0, 0, 0, "", 0);
            }
            AppState.audit(ctx, "PLAYBOOK_UPSERT", b.getString("id"));
            return new JSONObject().put("ok", true).put("replaced", replaced)
                .put("count", a.length());
        }
        if ("delete".equals(op)) {
            String id = req.getString("id"); JSONArray a = books(ctx), out = new JSONArray();
            for (int i = 0; i < a.length(); i++)
                if (!id.equals(a.getJSONObject(i).optString("id"))) out.put(a.getJSONObject(i));
            save(ctx, out);
            return new JSONObject().put("ok", true).put("count", out.length());
        }
        if ("ack-pending".equals(op)) {
            JSONObject pending = pendingJson(ctx);
            if (pending == null) return new JSONObject().put("ok", true).put("acked", false);
            long now = System.currentTimeMillis();
            pending.put("status", "acked").put("ackAt", now);
            savePending(ctx, pending);
            wakeLead("lead_ack", pending);
            FloatingButton.event(ctx, "lead_creating",
                    "Lead đã nhận việc, đang nghĩ/soạn playbook", pending.optString("text"),
                    "Chờ Lead nghĩ/soạn playbook", 0, 0, 0, "", 0);
            AppState.audit(ctx, "LEAD_ACK", pending.optString("id"));
            return new JSONObject().put("ok", true).put("acked", true)
                .put("id", pending.optString("id")).put("ackAt", now)
                .put("waitMs", now - pending.optLong("at", now));
        }
        if ("clear-pending".equals(op)) {
            JSONObject pending = pendingJson(ctx);
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_PENDING).apply();
            boolean activeFinished = false;
            if (pending != null && !activeText.isEmpty()
                    && pending.optString("text").equals(activeText)
                    && !isCancelled(activeGeneration)) {
                finishRequest(activeGeneration); activeFinished = true;
            }
            if (pending != null) wakeLead("lead_resolved", pending);
            FloatingButton.event(ctx, "done", "Lead đã xử lý yêu cầu chờ",
                    pending == null ? "" : pending.optString("text"), "", 0, 0, 0, "", 0);
            return new JSONObject().put("ok", true).put("activeFinished", activeFinished)
                .put("status", status(ctx));
        }
        if ("cancel".equals(op)) return cancelCurrent(ctx);
        if ("trigger".equals(op))
            return trigger(ctx, req.optString("text", ""), req.optBoolean("execute", true));
        if ("run".equals(op)) {
            String id = req.getString("id"); JSONArray a = books(ctx);
            for (int i = 0; i < a.length(); i++) {
                JSONObject b = a.getJSONObject(i);
                if (id.equals(b.optString("id"))) {
                    boolean exec = req.optBoolean("execute", true);
                    String runText = req.optString("text", id);
                    return run(ctx, b, runText, exec,
                        SystemClock.uptimeMillis(), exec ? beginRequest(runText) : 0);
                }
            }
            return new JSONObject().put("ok", false).put("error", "playbook_not_found");
        }
        return new JSONObject().put("ok", false).put("error", "unknown_op:" + op);
    }
    // ---- Tự thích nghi an toàn: nháp playbook chờ duyệt ----
    // Việc lạ lặp >= DRAFT_REPEAT_THRESHOLD: soạn nháp
    // draft -> pending_approval, gửi Lead duyệt qua status/relay
    // + thẻ xác nhận cho Hào. Nháp KHÔNG nằm trong books() nên
    // trigger không bao giờ tự chạy khi chưa duyệt
    // (fail-closed). Duyệt = Lead gửi playbook hoàn chỉnh qua
    // op draft_approve, validate đạt mới lưu vào books + audit.
    public static synchronized JSONArray draftsJson(Context ctx) {
        try {
            String raw = ctx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE).getString(KEY_DRAFTS, "[]");
            return new JSONArray(raw == null ? "[]" : raw);
        } catch (Exception e) { return new JSONArray(); }
    }
    private static synchronized void saveDrafts(Context ctx,
            JSONArray drafts) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_DRAFTS, drafts.toString()).apply();
    }
    static synchronized void noteRepeatedUnknown(Context ctx,
            String text) {
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE);
            JSONObject counts = new JSONObject(
                    p.getString(KEY_REPEAT, "{}"));
            String key = LocalModel.fold(text).trim();
            if (key.isEmpty()) return;
            int count = counts.optInt(key, 0) + 1;
            counts.put(key, count);
            p.edit().putString(KEY_REPEAT, counts.toString()).apply();
            if (count < AegisLogic.DRAFT_REPEAT_THRESHOLD) return;
            JSONArray drafts = draftsJson(ctx);
            for (int i = 0; i < drafts.length(); i++) {
                JSONObject d = drafts.getJSONObject(i);
                if (key.equals(d.optString("foldedTrigger"))
                        && !"rejected".equals(d.optString("state"))) {
                    d.put("repeatCount", count)
                     .put("lastSeenAtMs", System.currentTimeMillis());
                    saveDrafts(ctx, drafts);
                    return;
                }
            }
            String id = "draft-" + System.currentTimeMillis();
            JSONObject draft = new JSONObject()
                .put("id", id).put("state", "draft")
                .put("triggerVi", text).put("foldedTrigger", key)
                .put("repeatCount", count)
                .put("createdAtMs", System.currentTimeMillis())
                .put("steps", new JSONArray())
                .put("noteVi", "Việc lặp " + count
                        + " lần, chờ Lead soạn/duyệt playbook");
            String next = AegisLogic.draftNextState("draft", "submit");
            draft.put("state", next);
            drafts.put(draft);
            saveDrafts(ctx, drafts);
            AppState.audit(ctx, "PLAYBOOK_DRAFT_PENDING_APPROVAL",
                    id + ":" + text + " x" + count);
            ConfirmCardQueue.enqueue(ctx, new JSONObject()
                .put("id", id)
                .put("titleVi", "Việc lặp: soạn playbook mới?")
                .put("detailVi", "“" + text + "” đã lặp " + count
                        + " lần. Nháp đang chờ Lead duyệt, chưa tự chạy.")
                .put("choices", new JSONArray()
                        .put("Duyệt soạn playbook").put("Bỏ qua")));
        } catch (Exception ignored) {}
    }
    static synchronized JSONObject approveDraft(Context ctx,
            String id, JSONObject playbook) throws Exception {
        JSONArray drafts = draftsJson(ctx);
        for (int i = 0; i < drafts.length(); i++) {
            JSONObject d = drafts.getJSONObject(i);
            if (!id.equals(d.optString("id"))) continue;
            String next = AegisLogic.draftNextState(
                    d.optString("state"), "approve");
            if (next.isEmpty() || playbook == null)
                return new JSONObject().put("ok", false)
                    .put("error", "draft_not_pending_approval");
            validate(playbook);
            JSONArray a = books(ctx); boolean replaced = false;
            for (int j = 0; j < a.length(); j++)
                if (playbook.getString("id").equals(
                        a.getJSONObject(j).optString("id"))) {
                    a.put(j, playbook); replaced = true; break;
                }
            if (!replaced) a.put(playbook);
            save(ctx, a);
            d.put("state", next)
             .put("approvedPlaybookId", playbook.getString("id"))
             .put("approvedAtMs", System.currentTimeMillis());
            saveDrafts(ctx, drafts);
            AppState.audit(ctx, "PLAYBOOK_DRAFT_APPROVED",
                    id + "->" + playbook.getString("id"));
            return new JSONObject().put("ok", true).put("draft", d);
        }
        return new JSONObject().put("ok", false)
            .put("error", "draft_not_found");
    }
    static synchronized JSONObject rejectDraft(Context ctx, String id)
            throws Exception {
        JSONArray drafts = draftsJson(ctx);
        for (int i = 0; i < drafts.length(); i++) {
            JSONObject d = drafts.getJSONObject(i);
            if (!id.equals(d.optString("id"))) continue;
            String next = AegisLogic.draftNextState(
                    d.optString("state"), "reject");
            if (next.isEmpty())
                return new JSONObject().put("ok", false)
                    .put("error", "draft_not_pending_approval");
            d.put("state", next)
             .put("rejectedAtMs", System.currentTimeMillis());
            saveDrafts(ctx, drafts);
            AppState.audit(ctx, "PLAYBOOK_DRAFT_REJECTED", id);
            return new JSONObject().put("ok", true).put("draft", d);
        }
        return new JSONObject().put("ok", false)
            .put("error", "draft_not_found");
    }
    private static void validate(JSONObject b) throws Exception {
        if (b.optString("id").isEmpty()) throw new Exception("playbook_id_required");
        if ("idle-on".equals(b.optString("id")))
            throw new Exception("playbook_retired:idle-on");
        if (b.optJSONArray("triggersVi") == null
                || b.getJSONArray("triggersVi").length() == 0)
            throw new Exception("triggersVi_required");
        if (b.optString("instructionsEn").isEmpty())
            throw new Exception("instructionsEn_required");
        JSONArray steps = b.optJSONArray("steps");
        if (steps == null || steps.length() == 0) throw new Exception("steps_required");
        for (int i = 0; i < steps.length(); i++) {
            String action = steps.getJSONObject(i).optString("action");
            if ("delete_confirmed_junk".equals(action)
                    && !b.optBoolean("confirmBeforeExecute", false))
                throw new Exception("delete_confirmed_junk_requires_confirm");
            if ("set_adb_wifi".equals(action)
                    && !AegisLogic.isValidAdbWifiMode(
                        steps.getJSONObject(i).optString("mode")))
                throw new Exception("invalid_adb_wifi_mode:"
                    + steps.getJSONObject(i).optString("mode"));
            if (!action.matches("open_app|tap_text|type_text|wait_text|assert_text|"
                    + "assert_absent|flashlight_on|flashlight_off|weather|"
                    + "idle_on|idle_off|ask_user|stop|wait_ms|set_alarm|open_conversation|set_play_protect"
                    + "|list_junk|delete_confirmed_junk|open_dev_options|set_adb_wifi"))
                throw new Exception("bad_step_action:" + action);
        }
    }
    public static JSONObject trigger(Context ctx, String text, boolean execute)
            throws Exception {
        return trigger(ctx, text, execute, false);
    }
    private static JSONObject trigger(Context ctx, String text, boolean execute,
                                      boolean confirmBypass) throws Exception {
        long t0 = SystemClock.uptimeMillis();
        long gen = execute ? beginRequest(text) : 0;
        if (execute) FloatingButton.event(ctx, "processing", "Đang xử lý yêu cầu",
                text, "", 0, 0, 0, "", 0);
        String f = " " + LocalModel.fold(text) + " ";
        // "nội dung" không phải phủ định "đừng": chỉ phủ định khi đừng/
        // chưa/khoan đứng đầu hoặc trước động từ hành động rõ ràng.
        String ft = f.trim();
        boolean negated = ft.startsWith("dung ") || ft.startsWith("chua ")
            || ft.startsWith("khoan ") || f.contains(" dung mo ")
            || f.contains(" dung bat ") || f.contains(" dung gui ")
            || f.contains(" dung cai ") || f.contains(" dung nhan ")
            || f.contains(" dung xoa ") || f.contains(" dung cham ")
            || f.contains(" dung bam ") || f.contains(" khong muon ")
            || f.contains(" khong mo ") || f.contains(" khong bat ");
        if (negated && !confirmBypass) { finishRequest(gen);
            if (execute) savePendingConfirm(ctx, "negated", text,
                    "Yêu cầu có phủ định, chưa thực thi");
            if (execute) FloatingButton.event(ctx, "needs_confirmation", "Cần bạn xác nhận",
                    "Yêu cầu có phủ định, chưa thực thi", "Chờ bạn xác nhận",
                    0, 0, 0, "Đã hiểu là không thực hiện việc đó", 0);
            return base(text, t0).put("ok", true)
            .put("action", "ask_user").put("executed", false)
            .put("reply", "Đã hiểu là không thực hiện việc đó."); }
        String foldedAll = LocalModel.fold(text);
        // Playbook tổng quát có tham số chạy TRƯỚC cổng nhạy cảm chung:
        // gửi Messenger/xóa rác tự mang confirmBeforeExecute/xác nhận
        // hai pha riêng (thẻ hiện đúng người/nội dung/danh sách), không
        // bị cổng "gui tin/xoa" chung nuốt thành escalate Lead.
        JSONObject playProtect = dynamicPlayProtect(text);
        if (playProtect != null) return run(ctx, playProtect, text, execute, t0, gen, confirmBypass);
        JSONObject compound = dynamicMessengerAlarm(text);
        if (compound != null) return run(ctx, compound, text, execute, t0, gen, confirmBypass);
        JSONObject messenger = dynamicMessenger(text);
        if (messenger != null) return run(ctx, messenger, text, execute, t0, gen, confirmBypass);
        JSONObject junk = dynamicJunk(text);
        if (junk != null) return run(ctx, junk, text, execute, t0, gen, confirmBypass);
        JSONObject devOptions = dynamicDevOptions(text);
        if (devOptions != null) return run(ctx, devOptions, text, execute, t0, gen, confirmBypass);
        JSONObject settings = dynamicSettings(text);
        if (settings != null) return run(ctx, settings, text, execute, t0, gen, confirmBypass);
        JSONObject tapText = dynamicTapText(text);
        if (tapText != null) return run(ctx, tapText, text, execute, t0, gen, confirmBypass);
        boolean sensitive = f.contains(" chuyen khoan ") || f.contains(" thanh toan ")
            || f.contains(" gui tin ") || f.contains(" gui email ")
            || f.contains(" xoa ") || f.contains(" mat khau ")
            || f.contains(" otp ") || f.contains(" ma xac minh ");
        if (sensitive && !confirmBypass) { finishRequest(gen);
            if (execute) savePendingConfirm(ctx, "sensitive", text,
                    "Việc nhạy cảm: thanh toán/gửi tin/xóa/mật khẩu/OTP");
            if (execute) FloatingButton.event(ctx, "needs_confirmation", "Cần bạn xác nhận",
                    "Việc nhạy cảm: thanh toán/gửi tin/xóa/mật khẩu/OTP", "Chờ bạn xác nhận",
                    0, 0, 0, "Cần bạn xác nhận trước khi làm", 0);
            return base(text, t0).put("ok", true)
            .put("action", "ask_user").put("executed", false)
            .put("reply", "Việc này cần bạn xác nhận trước khi làm."); }
        JSONObject alarm = (foldedAll.contains("messenger") || foldedAll.contains("nhan "))
                ? null : dynamicAlarm(text);
        if (alarm != null) return run(ctx, alarm, text, execute, t0, gen, confirmBypass);
        // Fail-closed Gate C: đích Gỡ lỗi Wi-Fi/dev-options mà
        // parse không rõ ràng (hỏi/kiểm tra/phủ định/bật+tắt)
        // thì KHÔNG cho seed trigger khớp chuỗi con chạy thay
        // (vd "kiểm tra bật gỡ lỗi wifi chưa" chứa trigger bật).
        String fw = f.replace("wi fi", "wifi");
        boolean adbTarget = fw.contains("go loi wifi")
                || fw.contains("go loi khong day")
                || fw.contains("wireless debugging")
                || fw.contains("adb wifi");
        boolean devTarget = f.contains("tuy chon nha phat trien")
                || f.contains("developer options");
        boolean devBlocked = (adbTarget
                    && AegisLogic.adbWifiMode(text).isEmpty())
                || (devTarget && !adbTarget
                    && !AegisLogic.devOptionsOpenRequest(text));
        JSONArray a = books(ctx);
        JSONObject best = null; int bestScore = -1;
        for (int i = 0; !devBlocked && i < a.length(); i++) {
            JSONObject b = a.getJSONObject(i);
            if ((foldedAll.contains("messenger") || foldedAll.contains("nhan "))
                    && "set-alarm-generic".equals(b.optString("id"))) continue;
            JSONArray triggers = b.optJSONArray("triggersVi");
            if (triggers == null) continue;
            for (int j = 0; j < triggers.length(); j++) {
                String trig = LocalModel.fold(triggers.optString(j));
                int score = f.trim().equals(trig) ? 1000 + trig.length()
                    : (f.contains(" " + trig + " ") ? trig.length() : -1);
                if (score > bestScore) { bestScore = score; best = b; }
            }
        }
        if (best == null) {
            // Đích gỡ lỗi/dev-options bị chặn thì không cho
            // dynamicOpenApp ("bật ..." mở app) chạm máy thay thế.
            JSONObject dynamic = devBlocked ? null
                    : dynamicOpenApp(ctx, text);
            if (dynamic != null) return run(ctx, dynamic, text, execute, t0, gen, confirmBypass);
            long now = System.currentTimeMillis();
            JSONObject pending = new JSONObject().put("text", text)
                .put("id", "lead-" + now + "-" + UUID.randomUUID().toString().substring(0, 8))
                .put("at", now).put("status", "waiting_ack")
                .put("reason", "no_playbook");
            if (isCancelled(gen)) return cancelledResult(text, t0, 0);
            if (execute) captureScreenContext(ctx, pending);
            savePending(ctx, pending);
            noteRepeatedUnknown(ctx, text);
            wakeLead("lead_request", pending);
            AppState.audit(ctx, "PLAYBOOK_MISS_ESCALATE_LEAD", text);
            FloatingButton.event(ctx, "waiting_lead", "Đã gửi việc lạ, đang đánh thức Lead",
                    text, "Chờ Lead nhận việc", 0, 0, 0, "", 0);
            return base(text, t0).put("ok", true).put("action", "escalate_cloud")
                .put("executed", false).put("needsLead", true)
                .put("pendingId", pending.optString("id"))
                .put("reply", "Chưa có playbook cho việc này, đã đánh thức Lead soạn.");
        }
        return run(ctx, best, text, execute, t0, gen, confirmBypass);
    }
    /** Đọc cấu trúc màn hình thật trước khi wake Lead: chỉ gói tiền cảnh +
     *  số node + phiên bản cấu trúc, không chụp ảnh/chữ riêng tư. */
    private static void captureScreenContext(Context ctx, JSONObject pending) {
        FloatingButton.event(ctx, "capturing_lead", "Đang đọc màn hình hỏi Lead",
                "Đọc cấu trúc màn hình thật, không chụp ảnh", "Chờ gửi màn hình cho Lead",
                0, 0, 0, "", 0);
        try {
            ControlAccessibilityService a11y = AppState.accessibility;
            android.view.accessibility.AccessibilityNodeInfo root =
                    a11y == null ? null : a11y.getRootInActiveWindow();
            JSONObject screen = new JSONObject()
                .put("foregroundPackage", root == null ? LocalAgent.lastPackage
                        : String.valueOf(root.getPackageName()))
                .put("nodeCount", LocalAgent.lastNodeCount)
                .put("structureVersion", ControlAccessibilityService.structureVersion)
                .put("capturedAt", System.currentTimeMillis());
            pending.put("screenContext", screen);
        } catch (Exception ignored) {}
    }
    /** Yêu cầu ghép tổng quát có tham số: nhắn Messenger cho X là "Y",
     *  sau đó cài báo thức sau N phút / lúc HH:mm. Tách hai mục tiêu con,
     *  kiểm chứng tin đã hiện rồi mới đặt báo thức; không playbook hẹp
     *  theo từng người/nội dung/giờ. */
    /** Play Protect tổng quát bật/tắt có tham số enabled (Hào hỏi
     *  29/12/2026 sao không phải bật/tắt): trigger tiếng Việt
     *  "bật/tắt (Quét ứng dụng bằng) Play Protect", kiểm chứng trạng
     *  thái thật, đã đúng thì không chạm/ghi gì. */
    private static JSONObject dynamicPlayProtect(String text) throws Exception {
        String f = " " + LocalModel.fold(text).trim() + " ";
        if (!f.contains("play protect")) return null;
        Boolean enabled = null;
        if (f.contains(" bat ")) enabled = Boolean.TRUE;
        else if (f.contains(" tat ")) enabled = Boolean.FALSE;
        if (enabled == null) return null;
        return book("set-play-protect",
            new String[]{"Bật Play Protect", "Tắt Play Protect",
                "Bật Quét ứng dụng bằng Play Protect",
                "Tắt Quét ứng dụng bằng Play Protect",
                "bat play protect", "tat play protect"},
            "Set Google Play Protect app scanning to enabled=" + enabled
                + " parsed from the Vietnamese request. Read the current"
                + " package_verifier_user_consent state first; if it already"
                + " matches, do not touch anything; otherwise set it and"
                + " read back to verify. Escalate if state cannot be verified.",
            new JSONArray().put(step("set_play_protect")
                .put("enabled", enabled.booleanValue())
                .put("timeoutMs", 8000).put("onFail", "escalate_cloud")));
    }
    /** Playbook hệ thống tổng quát có tham số: mở Tùy chọn nhà
     *  phát triển; bật/tắt/đổi Gỡ lỗi Wi-Fi (mode on/off/toggle).
     *  Kiểm chứng trạng thái thật trước/sau trong executeStep,
     *  đúng trạng thái thì không chạm; không tự bật ADB khi
     *  ngân hàng/Aegis OFF (guard ở executeStep). */
    private static JSONObject dynamicDevOptions(String text) throws Exception {
        String f = " " + LocalModel.fold(text).trim() + " ";
        String fw = f.replace("wi fi", "wifi");
        boolean adbWifi = fw.contains("go loi wifi")
                || fw.contains("go loi khong day")
                || fw.contains("wireless debugging")
                || fw.contains("adb wifi");
        boolean devOpts = f.contains("tuy chon nha phat trien")
                || f.contains("developer options");
        if (!adbWifi && !devOpts) return null;
        if (!adbWifi) {
            // Fail-closed: câu hỏi/kiểm tra/phủ định không mở gì.
            if (!AegisLogic.devOptionsOpenRequest(text)) return null;
            return book("open-dev-options",
                new String[]{"Mở Tùy chọn nhà phát triển"},
                "Open Developer options and verify via accessibility; "
                    + "icon may be system-hidden there, report real state.",
                new JSONArray().put(step("open_dev_options")
                    .put("timeoutMs", 10000)));
        }
        // Fail-closed (Gate C): chỉ bật/tắt/đổi rõ ràng mới chạy;
        // câu hỏi/kiểm tra/phủ định/bật+tắt/mở/mode lạ -> null,
        // không chạm máy, không mặc định on.
        String mode = AegisLogic.adbWifiMode(text);
        if (mode.isEmpty()) return null;
        return book("adb-wifi-" + mode,
            new String[]{"Bật Gỡ lỗi Wi-Fi", "Tắt Gỡ lỗi Wi-Fi",
                "Đổi Gỡ lỗi Wi-Fi"},
            "Set Wireless debugging mode=" + mode + " parsed from the "
                + "Vietnamese request. Read adb_wifi_enabled first; "
                + "already correct means no touch; otherwise open "
                + "Developer options, flip the real switch via "
                + "accessibility and read back to verify. Never enable "
                + "while banking mode or Aegis OFF.",
            new JSONArray().put(step("set_adb_wifi").put("mode", mode)
                .put("timeoutMs", 15000).put("onFail", "escalate_cloud")));
    }
    private static JSONObject dynamicMessengerAlarm(String text) throws Exception {
        String f = LocalModel.fold(text);
        if (!f.contains("messenger") || !f.contains("bao thuc")) return null;
        java.util.regex.Matcher q = java.util.regex.Pattern
            .compile("[\"\u201c]([^\"\u201d]+)[\"\u201d]").matcher(text);
        java.util.List<String> quoted = new java.util.ArrayList<>();
        while (q.find()) quoted.add(q.group(1).trim());
        if (quoted.size() < 2) return null;
        String recipient = quoted.get(0), message = quoted.get(1);
        JSONObject alarmStep = step("set_alarm").put("timeoutMs", 10000)
                .put("onFail", "escalate_cloud");
        java.util.regex.Matcher rel = java.util.regex.Pattern
            .compile("(\\d{1,3})\\s*(?:p|phut)\\s*(?:nua)?").matcher(f);
        java.util.regex.Matcher hm = java.util.regex.Pattern
            .compile("(\\d{1,2})\\s*(?:h|gio|:)\\s*(\\d{1,2})?").matcher(f);
        if (f.contains("nua") && rel.find()) {
            alarmStep.put("relativeMinutes", Integer.parseInt(rel.group(1)));
        } else if (hm.find()) {
            int hour = Integer.parseInt(hm.group(1));
            int minute = hm.group(2) == null ? 0 : Integer.parseInt(hm.group(2));
            if ((f.contains("chieu") || f.contains("toi")) && hour < 12) hour += 12;
            if (hour > 23 || minute > 59) return null;
            alarmStep.put("hour", hour).put("minute", minute);
        } else return null;
        JSONArray steps = new JSONArray()
            .put(step("open_app").put("package", "com.facebook.orca")
                .put("verifyPackage", "com.facebook.orca").put("timeoutMs", 10000))
            .put(step("assert_text").put("text", recipient).put("timeoutMs", 8000)
                .put("onFail", "ask_user"))
            .put(step("open_conversation").put("text", recipient).put("timeoutMs", 8000)
                .put("onFail", "ask_user"))
            .put(step("assert_text").put("text", recipient).put("timeoutMs", 8000)
                .put("onFail", "ask_user"))
            .put(step("tap_text").put("text", "Nhắn tin").put("timeoutMs", 8000))
            .put(step("type_text").put("value", message).put("timeoutMs", 8000))
            .put(step("tap_text").put("text", "Gửi").put("timeoutMs", 8000)
                .put("verifyText", message))
            .put(step("assert_text").put("text", message).put("timeoutMs", 8000))
            .put(alarmStep);
        return book("messenger-alarm-generic", new String[]{text},
            "Parameterized compound request: open Messenger, verify the unique visible conversation <recipient>, send <message>, verify it is visible, then set the parsed alarm. Stop/ask if the conversation is not unique or visible. confirmBeforeExecute=true: never send before the user confirms on the Aegis card.",
            steps).put("confirmBeforeExecute", true)
            .put("confirmDetailVi", "Gửi Messenger cho " + recipient
                    + ": \u201c" + message + "\u201d, rồi cài báo thức. "
                    + "Chưa gửi khi bạn chưa xác nhận.");
    }

    private static java.util.List<String> quotedParts(String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.regex.Matcher q = java.util.regex.Pattern
            .compile("[\"\u201c]([^\"\u201d]+)[\"\u201d]").matcher(text);
        while (q.find()) out.add(q.group(1).trim());
        return out;
    }
    private static JSONArray messengerSteps(String recipient, String message)
            throws Exception {
        return new JSONArray()
            .put(step("open_app").put("package", "com.facebook.orca")
                .put("verifyPackage", "com.facebook.orca").put("timeoutMs", 10000))
            .put(step("assert_text").put("text", recipient).put("timeoutMs", 8000)
                .put("onFail", "ask_user"))
            .put(step("open_conversation").put("text", recipient)
                .put("timeoutMs", 8000).put("onFail", "ask_user"))
            .put(step("assert_text").put("text", recipient).put("timeoutMs", 8000)
                .put("onFail", "ask_user"))
            .put(step("tap_text").put("text", "Nhắn tin").put("timeoutMs", 8000))
            .put(step("type_text").put("value", message).put("timeoutMs", 8000))
            .put(step("tap_text").put("text", "Gửi").put("timeoutMs", 8000)
                .put("verifyText", message))
            .put(step("assert_text").put("text", message).put("timeoutMs", 8000));
    }
    /** Nhắn Messenger đơn lẻ tổng quát: người X + nội dung Y có tham số.
     *  Trigger VN: nhắn/gửi Messenger cho "X" là "Y" | cho X: Y | cho X
     *  là Y. confirmBeforeExecute=true: thẻ Aegis hiện đúng người+nội
     *  dung, Hào xác nhận mới gửi, không tự gửi. Hội thoại phải duy
     *  nhất (open_conversation đếm node trùng tên, >1 thì dừng hỏi). */
    private static JSONObject dynamicMessenger(String text) throws Exception {
        String f = LocalModel.fold(text);
        if (!f.contains("messenger") || f.contains("bao thuc")) return null;
        if (!(f.contains("nhan") || f.contains("gui"))) return null;
        String recipient = null, message = null;
        java.util.List<String> quoted = quotedParts(text);
        if (quoted.size() >= 2) {
            recipient = quoted.get(0); message = quoted.get(1);
        } else if (quoted.size() == 1) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?iu)cho\\s+(.+?)\\s+(?:là|la|nội dung|noi dung|:)\\s*[\"\u201c]")
                .matcher(text);
            if (m.find()) { recipient = m.group(1).trim(); message = quoted.get(0); }
        } else {
            java.util.regex.Matcher colon = java.util.regex.Pattern.compile(
                "(?iu)cho\\s+(.+?)\\s*:\\s*(.+)$").matcher(text.trim());
            java.util.regex.Matcher la = java.util.regex.Pattern.compile(
                "(?iu)cho\\s+(.+?)\\s+(?:là|la|nội dung|noi dung)\\s+(.+)$")
                .matcher(text.trim());
            if (colon.find()) {
                recipient = colon.group(1).trim(); message = colon.group(2).trim();
            } else if (la.find()) {
                recipient = la.group(1).trim(); message = la.group(2).trim();
            }
        }
        if (recipient == null || message == null) return null;
        recipient = recipient.replaceAll("(?iu)^(bạn|ban|anh|chị|chi|em)\\s+", "")
                .trim();
        if (recipient.isEmpty() || recipient.length() > 60
                || message.isEmpty() || message.length() > 1000) return null;
        if (LocalModel.fold(recipient).contains("messenger")) return null;
        return book("messenger-send-generic", new String[]{text},
            "Parameterized single Messenger message: open Messenger "
                + "(com.facebook.orca), verify the unique visible conversation "
                + "for recipient <" + recipient + "> (stop and ask if zero or "
                + "more than one exact-name conversation row is visible), open "
                + "it, re-verify the recipient header, type the message, tap "
                + "Send, then verify the sent message text is visible. "
                + "confirmBeforeExecute=true: never send before the user "
                + "confirms recipient and content on the Aegis card.",
            messengerSteps(recipient, message))
            .put("confirmBeforeExecute", true)
            .put("confirmDetailVi", "Gửi Messenger cho " + recipient
                    + ": \u201c" + message + "\u201d. "
                    + "Chưa gửi khi bạn chưa xác nhận.")
            .put("recipient", recipient).put("message", message);
    }
    private static JSONObject blockedBook(String id, String text, String en,
                                          String detailVi) throws Exception {
        return book(id, new String[]{text}, en,
            new JSONArray().put(step("ask_user").put("reply", detailVi)
                .put("onFail", "ask_user")));
    }
    /** Tìm/chạm chữ tổng quát có tham số text: chạm/bấm/nhấn "X"
     *  (kiểm chứng thấy "Y"), hoặc chạm chữ X / bấm nút X không ngoặc.
     *  Verify trước (assert_text) + sau (verifyText/screenChanged).
     *  Chặn chạm Wi-Fi trong Cài đặt và Shizuku/Hail (guard máy ở
     *  LocalAgent.tapBlockReason theo package tiền cảnh thật). */
    private static JSONObject dynamicTapText(String text) throws Exception {
        String f = LocalModel.fold(text);
        boolean verb = f.startsWith("cham ") || f.startsWith("bam ")
                || f.startsWith("nhan ") || f.startsWith("tap ")
                || f.contains(" tim va cham ") || f.contains(" tim roi cham ");
        if (!verb) return null;
        String target = null, verify = "";
        java.util.List<String> quoted = quotedParts(text);
        if (!quoted.isEmpty()) {
            target = quoted.get(0);
            if (quoted.size() >= 2) verify = quoted.get(1);
        } else {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?iu)^(?:tìm và chạm|tim va cham|tìm rồi chạm|tim roi cham|"
                + "chạm|cham|bấm|bam|nhấn|nhan|tap)\\s+"
                + "(?:vào\\s+|vao\\s+)?(?:chữ\\s+|chu\\s+|nút\\s+|nut\\s+)?(.+)$")
                .matcher(text.trim());
            if (m.find()) target = m.group(1).trim()
                    .replaceAll("(?iu)\\s+(cho tôi|cho minh|đi|di|nhé|nhe|nha)$", "")
                    .trim();
        }
        if (target == null || target.isEmpty() || target.length() > 80)
            return null;
        String ft = LocalModel.fold(target);
        if (ft.equals("shizuku") || ft.equals("hail")
                || ft.contains("moe shizuku") || ft.contains("com aistra hail"))
            return blockedBook("tap-blocked-helper", text,
                "Blocked: never tap inside Shizuku (moe.shizuku.privileged.api) "
                    + "or Hail (com.aistra.hail). Stop and ask the user.",
                "Đã chặn: không chạm Shizuku/Hail.");
        if (LocalAgent.isWifiText(target)
                && (f.contains("cai dat") || f.contains("settings")))
            return blockedBook("tap-blocked-wifi-settings", text,
                "Blocked: never tap Wi-Fi inside Settings; the row/toggle can "
                    + "turn Wi-Fi off. Stop and ask the user.",
                "Đã chặn chạm Wi-Fi trong Cài đặt để không tự tắt Wi-Fi.");
        JSONArray steps = new JSONArray()
            .put(step("assert_text").put("text", target).put("timeoutMs", 8000)
                .put("onFail", "ask_user"));
        JSONObject tap = step("tap_text").put("text", target)
                .put("timeoutMs", 8000);
        if (!verify.isEmpty()) tap.put("verifyText", verify);
        steps.put(tap);
        if (!verify.isEmpty())
            steps.put(step("assert_text").put("text", verify)
                    .put("timeoutMs", 8000));
        return book("tap-text-generic", new String[]{text},
            "Parameterized find-and-tap: verify text <" + target + "> is "
                + "visible before tapping (never blind-tap), tap it once, then "
                + "verify " + (verify.isEmpty()
                    ? "the screen structure changed after the tap"
                    : "text <" + verify + "> is visible")
                + ". Blocked: tapping Wi-Fi inside Settings, and any tap "
                + "while Shizuku (moe.shizuku.privileged.api) or Hail "
                + "(com.aistra.hail) is foreground.",
            steps).put("targetText", target).put("verifyText", verify);
    }
    /** Mở Cài đặt tổng quát theo mục: mở Cài đặt [mục X]. Không tap
     *  Wi-Fi/Shizuku/Hail; mục khác verify trước/sau bằng chính tên mục. */
    private static JSONObject dynamicSettings(String text) throws Exception {
        String f = LocalModel.fold(text);
        if (!(f.startsWith("mo cai dat") || f.startsWith("vao cai dat")
                || f.startsWith("bat cai dat") || f.startsWith("mo settings")
                || f.startsWith("vao settings"))) return null;
        String section = "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
            "(?iu)^(?:mở|mo|vào|vao|bật|bat)\\s+(?:cài đặt|cai dat|settings)"
            + "\\s*(?:mục|muc|phần|phan|>|/|:)?\\s*(.*)$")
            .matcher(text.trim());
        if (m.find()) section = m.group(1).trim()
                .replaceAll("(?iu)\\s+(cho tôi|cho minh|đi|di|nhé|nhe|nha)$", "")
                .trim();
        if (section.length() > 60) return null;
        String fs = LocalModel.fold(section);
        if (LocalAgent.isWifiText(section))
            return blockedBook("settings-blocked-wifi", text,
                "Blocked: do not tap Wi-Fi inside Settings. Open Settings "
                    + "only if the user confirms another section.",
                "Đã chặn mở mục Wi-Fi trong Cài đặt để không tự tắt Wi-Fi.");
        if (fs.equals("shizuku") || fs.equals("hail"))
            return blockedBook("settings-blocked-helper", text,
                "Blocked: never open/tap Shizuku or Hail.",
                "Đã chặn: không mở/chạm Shizuku/Hail.");
        JSONArray steps = new JSONArray()
            .put(step("open_app").put("package", "com.android.settings")
                .put("verifyPackage", "com.android.settings")
                .put("timeoutMs", 10000));
        if (!section.isEmpty()) {
            steps.put(step("assert_text").put("text", section)
                    .put("timeoutMs", 8000).put("onFail", "ask_user"));
            steps.put(step("tap_text").put("text", section)
                    .put("timeoutMs", 8000).put("verifyText", section));
            steps.put(step("assert_text").put("text", section)
                    .put("timeoutMs", 8000));
        }
        return book(section.isEmpty() ? "open-settings"
                : "open-settings-section", new String[]{text},
            "Open Android Settings (com.android.settings) and verify that "
                + "package is foreground"
                + (section.isEmpty() ? ". Stop there; do not tap any row/toggle."
                    : ", verify section <" + section + "> is visible, tap it "
                    + "once, then verify the section title is visible.")
                + " Never tap Wi-Fi in Settings; never open Shizuku/Hail.",
            steps).put("section", section);
    }
    static String humanBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return (bytes / 1024) + " KB";
        if (bytes < 1024L * 1024 * 1024)
            return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0);
    }
    /** Dọn tập tin rác tổng quát, hai pha: pha 1 chỉ LIỆT KÊ
     *  (cache/log/temp/APK cũ/file tải xuống lớn/trùng nội dung theo
     *  phạm vi) + dung lượng, hiện thẻ xác nhận đúng danh sách; pha 2
     *  (confirmPending junk_delete) mới xóa đúng listId đã xác nhận.
     *  Không xóa mù, mặc định không đụng ảnh/tài liệu cá nhân. */
    private static JSONObject dynamicJunk(String text) throws Exception {
        String f = " " + LocalModel.fold(text) + " ";
        boolean junk = f.contains(" don rac ") || f.contains(" xoa rac ")
                || f.contains(" liet ke rac ") || f.contains(" xem rac ")
                || f.contains(" don cache ") || f.contains(" xoa cache ")
                || f.contains(" don bo nho dem ")
                || f.contains(" xoa apk cu ") || f.contains(" don apk ")
                || (f.contains(" don dep ") && (f.contains(" bo nho ")
                    || f.contains(" file ") || f.contains(" tai xuong ")
                    || f.contains(" apk ") || f.contains(" cache ")));
        if (!junk) return null;
        String scope = "all";
        if (f.contains(" apk ")) scope = "apk";
        else if (f.contains(" tai xuong ") || f.contains(" download "))
            scope = "downloads";
        else if (f.contains(" cache ") || f.contains(" bo nho dem "))
            scope = "cache";
        else if (f.contains(" log ") || f.contains(" temp "))
            scope = "log_temp";
        boolean listOnly = f.contains(" liet ke ") || f.contains(" xem rac ")
                || f.contains(" chi liet ke ");
        return book("junk-cleanup-generic", new String[]{text},
            "Parameterized junk cleanup, scope=" + scope + ". Phase 1 only "
                + "lists junk (app cache, old logs/temp files, old APKs, "
                + "large downloads, exact-content duplicates) with sizes; "
                + "never delete in phase 1 and never touch personal photos, "
                + "videos, audio, documents or archives by default. Show the "
                + "exact list and total size on the Aegis confirmation card; "
                + "only after the user confirms that exact list may "
                + "delete_confirmed_junk delete those files (fail-closed on "
                + "listId mismatch, expiry, or changed size/mtime).",
            new JSONArray().put(step("list_junk").put("scope", scope)
                .put("timeoutMs", 60000).put("onFail", "ask_user")))
            .put("junkTwoPhase", !listOnly).put("junkScope", scope);
    }
    /** Báo thức tổng quát có tham số: 12h, 6h30, 06:30, 15 phút nữa. */
    private static JSONObject dynamicAlarm(String text) throws Exception {
        String f = LocalModel.fold(text);
        if (!(f.contains("bao thuc") && (f.contains("cai") || f.contains("dat") || f.contains("hen"))))
            return null;
        int hour = -1, minute = 0;
        java.util.regex.Matcher rel = java.util.regex.Pattern
            .compile("(\\d{1,3})\\s*(?:p|phut)\\s*(?:nua)?").matcher(f);
        java.util.regex.Matcher hm = java.util.regex.Pattern
            .compile("(\\d{1,2})\\s*(?:h|gio|:|\\.)\\s*(\\d{1,2})?").matcher(f);
        if (f.contains("nua") && rel.find()) {
            Calendar c = Calendar.getInstance();
            c.add(Calendar.MINUTE, Integer.parseInt(rel.group(1)));
            hour = c.get(Calendar.HOUR_OF_DAY); minute = c.get(Calendar.MINUTE);
        } else if (java.util.regex.Pattern.compile("(\\d{1,2})\\s+(\\d{2})\\b").matcher(f).find()) {
            java.util.regex.Matcher sp = java.util.regex.Pattern
                .compile("(\\d{1,2})\\s+(\\d{2})\\b").matcher(f);
            sp.find(); hour = Integer.parseInt(sp.group(1)); minute = Integer.parseInt(sp.group(2));
            if (f.contains("chieu") || f.contains("toi")) { if (hour < 12) hour += 12; }
        } else if (hm.find()) {
            hour = Integer.parseInt(hm.group(1));
            minute = hm.group(2) == null ? 0 : Integer.parseInt(hm.group(2));
            if (f.contains("chieu") || f.contains("toi")) { if (hour < 12) hour += 12; }
            if (f.contains("sang") && hour == 12) hour = 0;
        }
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return null;
        return book("set-alarm-generic", new String[]{text},
            "Set a one-time alarm at " + hour + ":" + String.format(Locale.US, "%02d", minute)
                + " parsed from the Vietnamese request. Verify the next alarm clock matches.",
            new JSONArray().put(step("set_alarm").put("hour", hour).put("minute", minute)
                .put("onFail", "escalate_cloud")));
    }
    /** Luật tổng quát mở app: "mở <tên app>" -> tìm app đã cài theo nhãn. */
    private static JSONObject dynamicOpenApp(Context ctx, String text) throws Exception {
        String f = LocalModel.fold(text);
        String name = null;
        for (String prefix : new String[]{"mo ", "bat ", "open "})
            if (f.startsWith(prefix)) { name = f.substring(prefix.length()).trim(); break; }
        if (name == null || name.isEmpty()) return null;
        name = name.replaceAll(" (cho toi|cho minh|di|nhe|nha)$", "").trim();
        String pkg;
        if (name.equals("youtube") || name.equals("you tube"))
            pkg = "app.morphe.android.youtube";
        else if (name.contains("lien quan"))
            pkg = "com.garena.game.kgvn";
        else pkg = LocalModel.packageForApp(ctx, name);
        if (LocalAgent.isBlockedHelperPackage(pkg)
                || name.equals("shizuku") || name.equals("hail")) return null;
        if (pkg == null || ctx.getPackageManager()
                .getLaunchIntentForPackage(pkg) == null) return null;
        return book("open-app:" + pkg,
            new String[]{text},
            "Open the installed app requested by the user (" + name + ", "
                + pkg + ") and verify that package is foreground. "
                + "Stop after opening; do not tap inside the app.",
            new JSONArray().put(step("open_app").put("package", pkg)
                .put("verifyPackage", pkg).put("timeoutMs", 15000)));
    }
    private static JSONObject base(String text, long t0) throws Exception {
        return new JSONObject().put("input", text).put("source", "playbook")
            .put("triggerMs", SystemClock.uptimeMillis() - t0);
    }
    private static JSONObject cancelledResult(String text, long t0, int stepsDone)
            throws Exception {
        return base(text, t0).put("ok", true).put("action", "cancelled")
            .put("executed", stepsDone > 0).put("cancelled", true)
            .put("stepsDone", stepsDone)
            .put("reply", stepsDone > 0
                ? "Đã hủy yêu cầu. Đã dừng trước bước tiếp theo; "
                    + stepsDone + " bước đã làm không tự hoàn tác."
                : "Đã hủy yêu cầu")
            .put("totalMs", SystemClock.uptimeMillis() - t0);
    }
    private static JSONObject run(Context ctx, JSONObject book, String text,
            boolean execute, long t0, long gen) throws Exception {
        return run(ctx, book, text, execute, t0, gen, false);
    }
    private static JSONObject run(Context ctx, JSONObject book, String text,
            boolean execute, long t0, long gen, boolean confirmBypass)
            throws Exception {
        activePlaybookId = book.optString("id");
        JSONArray stepActions = new JSONArray();
        JSONArray bookSteps = book.optJSONArray("steps");
        if (bookSteps != null) for (int i = 0; i < bookSteps.length(); i++)
            stepActions.put(bookSteps.getJSONObject(i).optString("action"));
        JSONObject out = base(text, t0).put("playbookId", book.optString("id"))
            .put("instructionsEn", book.optString("instructionsEn"))
            .put("confirmBeforeExecute",
                    book.optBoolean("confirmBeforeExecute", false))
            .put("confirmDetailVi", book.optString("confirmDetailVi", ""))
            .put("stepActions", stepActions)
            .put("action", "playbook");
        if (!execute) return out.put("ok", true).put("executed", false)
            .put("totalMs", SystemClock.uptimeMillis() - t0);
        if (book.optBoolean("confirmBeforeExecute", false) && !confirmBypass) {
            finishRequest(gen);
            String detail = book.optString("confirmDetailVi", "");
            if (detail.isEmpty())
                detail = "Playbook " + book.optString("id")
                        + " cần xác nhận trước khi chạy";
            savePendingConfirm(ctx, "confirm_before_execute", text, detail);
            FloatingButton.event(ctx, "needs_confirmation", "Cần bạn xác nhận trước khi chạy",
                    detail, "Chờ bạn xác nhận", 0, 0, 0, detail, 0);
            return out.put("ok", true).put("action", "ask_user")
                .put("executed", false)
                .put("reply", detail);
        }
        JSONArray steps = book.getJSONArray("steps");
        RotationGuard.Snapshot rotationBefore = RotationGuard.snapshot(ctx);
        FloatingButton.event(ctx, "executing", "Đang thực thi playbook",
                book.optString("id"), "", 0, steps.length(), 0, "", 0);
        JSONArray results = new JSONArray();
        for (int i = 0; i < steps.length(); i++) {
            if (isCancelled(gen)) { RotationGuard.restore(ctx, rotationBefore);
                return cancelledResult(text, t0, i)
                .put("playbookId", book.optString("id")).put("steps", results); }
            JSONObject s = steps.getJSONObject(i);
            String act = s.optString("action");
            String phase = ("wait_text".equals(act) || "wait_ms".equals(act)
                    || "open_app".equals(act) || "weather".equals(act)) ? "waiting_app"
                    : ("assert_text".equals(act) || "assert_absent".equals(act)
                    || "set_alarm".equals(act) || "set_play_protect".equals(act)
                    || "list_junk".equals(act) || "idle_on".equals(act)
                    || "idle_off".equals(act)) ? "verifying" : "executing";
            FloatingButton.event(ctx, phase,
                    "Bước " + (i + 1) + "/" + steps.length() + " · " + actionLabelVi(act),
                    stepTargetVi(s), "waiting_app".equals(phase) ? "Chờ app/màn hình đổi"
                            : "verifying".equals(phase) ? "Chờ kiểm chứng kết quả" : "",
                    i + 1, steps.length(), i, "",
                    Math.max(90000, s.optLong("timeoutMs", 8000) + 15000));
            long stepT0 = SystemClock.uptimeMillis();
            JSONObject r;
            try { r = executeStep(ctx, s, gen); }
            catch (Exception e) {
                r = new JSONObject().put("ok", false)
                    .put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            r.put("step", i).put("stepAction", s.optString("action"))
             .put("stepMs", SystemClock.uptimeMillis() - stepT0);
            results.put(r);
            if (r.optBoolean("ok")) {
                activeStepsDone = i + 1;
                FloatingButton.event(ctx, "verifying",
                        "Bước " + (i + 1) + "/" + steps.length() + " xong · " + actionLabelVi(s.optString("action")),
                        stepTargetVi(s), "", i + 1, steps.length(),
                        i + 1, "", 0);
            }
            if (isCancelled(gen)) { RotationGuard.restore(ctx, rotationBefore);
                return cancelledResult(text, t0, activeStepsDone)
                .put("playbookId", book.optString("id")).put("steps", results); }
            if (!r.optBoolean("ok")) {
                String onFail = s.optString("onFail", "stop");
                out.put("ok", false).put("executed", true).put("steps", results)
                   .put("failedStep", i).put("onFail", onFail)
                   .put("totalMs", SystemClock.uptimeMillis() - t0);
                if ("ask_user".equals(onFail)) out.put("action", "ask_user");
                if ("escalate_cloud".equals(onFail)) {
                    out.put("action", "escalate_cloud").put("needsLead", true);
                }
                finishRequest(gen);
                String rotationNote = RotationGuard.restore(ctx, rotationBefore);
                if (!rotationNote.isEmpty()) out.put("rotationGuard", rotationNote);
                AppState.audit(ctx, "PLAYBOOK_FAIL",
                    book.optString("id") + " step=" + i);
                if ("ask_user".equals(onFail)) {
                    savePendingConfirm(ctx, "failed_step", text,
                            "Bước " + (i + 1) + "/" + steps.length() + " lệch: "
                            + r.optString("error", ""));
                    FloatingButton.event(ctx, "needs_confirmation", "Cần bạn xác nhận",
                            "Bước " + (i + 1) + "/" + steps.length(), "Chờ bạn xác nhận",
                            i + 1, steps.length(), i, r.optString("error", ""), 0);
                } else if ("escalate_cloud".equals(onFail)) {
                    JSONObject pending = new JSONObject().put("text", text)
                        .put("id", "lead-" + System.currentTimeMillis())
                        .put("at", System.currentTimeMillis()).put("status", "waiting_ack")
                        .put("reason", "playbook_step_failed:" + book.optString("id") + ":" + i);
                    captureScreenContext(ctx, pending);
                    savePending(ctx, pending);
                    wakeLead("lead_request", pending);
                    FloatingButton.event(ctx, "waiting_lead", "Bước lệch, đã gửi Lead xử lý tiếp",
                            "Bước " + (i + 1) + "/" + steps.length() + " · " + r.optString("error", ""),
                            "Chờ Lead nhận việc", i + 1, steps.length(), i, "", 0);
                } else {
                    FloatingButton.event(ctx, "stuck", "Kẹt ở bước " + (i + 1) + ", đã dừng an toàn",
                            actionLabelVi(s.optString("action")) + " · " + stepTargetVi(s), "", i + 1, steps.length(), i,
                            r.optString("error", ""), 0);
                }
                return out;
            }
        }
        String rotationNoteDone = RotationGuard.restore(ctx, rotationBefore);
        if (!rotationNoteDone.isEmpty()) out.put("rotationGuard", rotationNoteDone);
        out.put("ok", true).put("executed", true).put("steps", results)
           .put("totalMs", SystemClock.uptimeMillis() - t0);
        finishRequest(gen);
        try {
            JSONObject pending = pendingJson(ctx);
            if (pending != null && text.equals(pending.optString("text"))) {
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().remove(KEY_PENDING).apply();
                wakeLead("lead_resolved", pending);
            }
        } catch (Exception ignored) {}
        if (book.optBoolean("junkTwoPhase", false) && results.length() > 0) {
            JSONObject listed = results.getJSONObject(results.length() - 1);
            int count = listed.optInt("count", 0);
            long totalBytes = listed.optLong("totalBytes", 0);
            StringBuilder summary = new StringBuilder();
            JSONArray items = listed.optJSONArray("items");
            if (items != null) for (int i = 0; i < Math.min(5, items.length()); i++) {
                JSONObject it = items.getJSONObject(i);
                if (summary.length() > 0) summary.append("; ");
                summary.append(it.optString("name")).append(" (")
                        .append(it.optString("category")).append(", ")
                        .append(humanBytes(it.optLong("sizeBytes"))).append(")");
            }
            JSONArray inaccessible = listed.optJSONArray("inaccessibleRoots");
            String warn = inaccessible != null && inaccessible.length() > 0
                    ? " Một phần phạm vi Aegis chưa đọc được nên chưa liệt kê."
                    : "";
            out.put("junkList", listed);
            if (count == 0) {
                out.put("reply", "Không thấy tập tin rác nào trong phạm vi "
                        + "được phép đọc; chưa xóa gì." + warn);
            } else {
                String detail = "Xóa " + count + " file rác ("
                        + humanBytes(totalBytes) + "): " + summary
                        + (count > 5 ? "; và " + (count - 5) + " file nữa" : "")
                        + ". Chỉ xóa đúng danh sách này, không đụng ảnh/"
                        + "tài liệu cá nhân." + warn;
                savePendingConfirm(ctx, "junk_delete", text, detail,
                        new JSONObject().put("listId",
                                listed.optString("listId", "")));
                FloatingButton.event(ctx, "needs_confirmation",
                        "Xác nhận xóa đúng danh sách rác này", detail,
                        "Chờ bạn xác nhận danh sách", steps.length(),
                        steps.length(), steps.length(), detail, 0);
                AppState.audit(ctx, "JUNK_LIST_AWAIT_CONFIRM",
                        listed.optString("listId", "") + " count=" + count);
                return out.put("action", "ask_user").put("reply", detail);
            }
        }
        AppState.audit(ctx, "PLAYBOOK_DONE",
            book.optString("id") + " totalMs=" + out.getLong("totalMs"));
        FloatingButton.event(ctx, "done", "Đã làm xong theo playbook",
                book.optString("id") + " · đã kiểm chứng " + steps.length() + "/" + steps.length(),
                "", steps.length(), steps.length(), steps.length(), "", 0);
        return out;
    }
    /** Mục tiêu cụ thể của một thao tác nhỏ để icon/hộp thoại/nhật ký
     *  hiện đúng việc đang làm, không chỉ mã playbook/kết quả cuối.
     *  Không ghi nội dung nhập nhạy cảm: type_text chỉ ghi độ dài. */
    static String stepTargetVi(JSONObject s) {
        String act = s.optString("action");
        if ("type_text".equals(act)) return "Nhập " + s.optString("value", s.optString("text")).length() + " ký tự";
        String t = s.optString("text");
        if (!t.isEmpty()) return "\u201c" + t + "\u201d";
        String pkg = s.optString("package");
        if (!pkg.isEmpty()) return pkg;
        String v = s.optString("verifyText");
        if (!v.isEmpty()) return "\u201c" + v + "\u201d";
        if ("set_play_protect".equals(act))
            return s.optBoolean("enabled", true) ? "bật" : "tắt";
        if ("list_junk".equals(act) || "delete_confirmed_junk".equals(act))
            return "phạm vi " + s.optString("scope", "all");
        if ("set_alarm".equals(act)) return s.has("relativeMinutes")
                ? "sau " + s.optInt("relativeMinutes") + " phút"
                : s.optInt("hour") + ":" + String.format("%02d", s.optInt("minute"));
        return actionLabelVi(act);
    }
    static String actionLabelVi(String action) {
        switch (action == null ? "" : action) {
            case "open_app": return "Mở app";
            case "tap_text": return "Chạm chữ/nút";
            case "type_text": return "Nhập chữ";
            case "wait_text": return "Chờ chữ xuất hiện";
            case "assert_text": return "Kiểm chứng chữ có mặt";
            case "assert_absent": return "Kiểm chứng chữ đã biến mất";
            case "flashlight_on": return "Bật đèn pin";
            case "flashlight_off": return "Tắt đèn pin";
            case "weather": return "Mở Thời tiết";
            case "idle_on": return "Bật AFK";
            case "idle_off": return "Tắt AFK";
            case "wait_ms": return "Chờ theo playbook";
            case "set_alarm": return "Cài và kiểm chứng báo thức";
            case "set_play_protect": return "Bật/tắt và kiểm chứng Play Protect";
            case "open_dev_options": return "Mở Tùy chọn nhà phát triển";
            case "set_adb_wifi": return "Bật/tắt Gỡ lỗi Wi-Fi";
            case "open_conversation": return "Mở đúng cuộc trò chuyện";
            case "list_junk": return "Liệt kê tập tin rác (chưa xóa)";
            case "delete_confirmed_junk": return "Xóa rác đã xác nhận";
            case "ask_user": return "Hỏi bạn xác nhận";
            case "stop": return "Dừng theo playbook";
            default: return action;
        }
    }
    private static JSONObject executeStep(Context ctx, JSONObject s, long gen) throws Exception {
        String action = s.optString("action");
        switch (action) {
            case "flashlight_on": return LocalModel.setFlashlight(ctx, true);
            case "flashlight_off": return LocalModel.setFlashlight(ctx, false);
            case "idle_on": case "idle_off": {
                boolean on = "idle_on".equals(action);
                if (on) IdleOverlay.show(ctx);
                else IdleOverlay.exitIdle(ctx, "playbook");
                long deadline = SystemClock.uptimeMillis()
                    + Math.max(500, Math.min(s.optLong("timeoutMs", 3000), 10000));
                while (SystemClock.uptimeMillis() < deadline) {
                    if (on ? (AppState.idleActive && AppState.idleVisible)
                            : (!AppState.idleActive && !AppState.idleVisible))
                        break;
                    Thread.sleep(50);
                }
                boolean ok = on ? (AppState.idleActive && AppState.idleVisible)
                    : (!AppState.idleActive && !AppState.idleVisible);
                return new JSONObject().put("ok", ok)
                    .put("idleActive", AppState.idleActive)
                    .put("idleVisible", AppState.idleVisible)
                    .put("idleTouchLocked", AppState.idleTouchLocked);
            }
            case "weather": {
                String pkg = ctx.getPackageManager()
                        .getLaunchIntentForPackage("com.miui.weather2") != null
                    ? "com.miui.weather2"
                    : LocalModel.resolvePackageByLabel(ctx, "Thời tiết");
                return LocalAgent.doSemantic(ctx, new JSONObject()
                    .put("action", "open_app").put("package", pkg)
                    .put("timeoutMs", s.optLong("timeoutMs", 8000)));
            }
            case "open_app": {
                String pkg = s.optString("package", "");
                if (pkg.isEmpty()) pkg = LocalModel.packageForApp(ctx, s.optString("app", ""));
                if (pkg == null || pkg.isEmpty())
                    return new JSONObject().put("ok", false).put("error", "app_not_found");
                JSONObject req = new JSONObject().put("action", "open_app")
                    .put("package", pkg).put("timeoutMs", s.optLong("timeoutMs", 8000));
                if (!s.optString("verifyText", "").isEmpty())
                    req.put("waitText", s.optString("verifyText"));
                if (!s.optString("verifyPackage", "").isEmpty())
                    req.put("verifyPackage", s.optString("verifyPackage"));
                return LocalAgent.doSemantic(ctx, req);
            }
            case "tap_text": case "wait_text": case "assert_text": case "assert_absent": {
                JSONObject req = new JSONObject().put("action", action)
                    .put("text", s.optString("text"))
                    .put("timeoutMs", s.optLong("timeoutMs", 8000));
                if (!s.optString("verifyText", "").isEmpty())
                    req.put("verifyText", s.optString("verifyText"));
                if (!s.optString("verifyGone", "").isEmpty())
                    req.put("verifyGone", s.optString("verifyGone"));
                return LocalAgent.doSemantic(ctx, req);
            }
            case "type_text": {
                ControlAccessibilityService a11y = AppState.accessibility;
                return a11y == null
                    ? new JSONObject().put("ok", false).put("error", "accessibility_not_connected")
                    : a11y.typeText(s.optString("value"));
            }
            case "wait_ms": {
                long wait = Math.max(0, Math.min(s.optLong("timeoutMs", 1000), 120000));
                long deadline = SystemClock.uptimeMillis() + wait;
                while (SystemClock.uptimeMillis() < deadline) {
                    if (isCancelled(gen))
                        return new JSONObject().put("ok", false)
                            .put("error", "cancelled_by_user");
                    Thread.sleep(Math.min(50, Math.max(1,
                        deadline - SystemClock.uptimeMillis())));
                }
                return new JSONObject().put("ok", true).put("waitedMs", wait);
            }
            case "set_alarm": {
                int hour = s.optInt("hour", -1), minute = s.optInt("minute", 0);
                int relativeMinutes = s.optInt("relativeMinutes", 0);
                if (relativeMinutes > 0) {
                    Calendar rc = Calendar.getInstance();
                    rc.add(Calendar.MINUTE, relativeMinutes);
                    hour = rc.get(Calendar.HOUR_OF_DAY);
                    minute = rc.get(Calendar.MINUTE);
                }
                if (hour < 0) return new JSONObject().put("ok", false).put("error", "alarm_time_missing");
                Intent it = new Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                Thread.sleep(1200);
                AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
                AlarmManager.AlarmClockInfo info = am == null ? null : am.getNextAlarmClock();
                boolean ok = false; long trigger = 0;
                if (info != null) {
                    trigger = info.getTriggerTime();
                    Calendar c = Calendar.getInstance(); c.setTimeInMillis(trigger);
                    ok = c.get(Calendar.HOUR_OF_DAY) == hour && c.get(Calendar.MINUTE) == minute;
                }
                boolean verifiedInClockList = false;
                int enabledMatches = 0;
                if (!ok) {
                    // Báo thức sớm hơn có thể che nextAlarmClock: mở danh
                    // sách Đồng hồ và kiểm chứng đúng giờ + công tắc bật.
                    try {
                        LocalAgent.doSemantic(ctx, new JSONObject()
                            .put("action", "open_app")
                            .put("package", "com.android.deskclock")
                            .put("verifyPackage", "com.android.deskclock")
                            .put("timeoutMs", 8000));
                        Thread.sleep(1200);
                        ControlAccessibilityService a11y = AppState.accessibility;
                        JSONObject tree = a11y == null ? new JSONObject() : a11y.uiTree();
                        JSONArray nodes = tree.optJSONArray("nodes");
                        String target = String.format(Locale.US, "%02d:%02d", hour, minute);
                        if (nodes != null) {
                            for (int i = 0; i < nodes.length(); i++) {
                                JSONObject n = nodes.getJSONObject(i);
                                if (!target.equals(n.optString("text"))) continue;
                                JSONArray nb = n.optJSONArray("bounds");
                                if (nb == null) continue;
                                for (int j = 0; j < nodes.length(); j++) {
                                    JSONObject sw = nodes.getJSONObject(j);
                                    if (!"com.android.deskclock:id/clock_onoff"
                                            .equals(sw.optString("viewId"))) continue;
                                    JSONArray sb = sw.optJSONArray("bounds");
                                    if (sb != null && Math.abs(sb.optInt(1) - nb.optInt(1)) < 220
                                            && sw.optBoolean("checked")) enabledMatches++;
                                }
                            }
                        }
                        verifiedInClockList = enabledMatches > 0;
                        ok = verifiedInClockList;
                    } catch (Exception ignored) {}
                }
                return new JSONObject().put("ok", ok).put("hour", hour).put("minute", minute)
                    .put("nextAlarmTriggerMs", trigger)
                    .put("verifiedInClockList", verifiedInClockList)
                    .put("enabledMatches", enabledMatches)
                    .put("error", ok ? "" : "alarm_verify_failed");
            }
            case "set_play_protect": {
                boolean enabled = s.optBoolean("enabled", true);
                int want = enabled ? 1 : 0;
                int before = Settings.Global.getInt(ctx.getContentResolver(),
                        "package_verifier_user_consent", -1);
                boolean touched = false;
                if (before != want) {
                    touched = Settings.Global.putInt(ctx.getContentResolver(),
                            "package_verifier_user_consent", want);
                    Thread.sleep(600);
                }
                int after = Settings.Global.getInt(ctx.getContentResolver(),
                        "package_verifier_user_consent", -1);
                return new JSONObject().put("ok", after == want)
                    .put("enabled", enabled).put("before", before)
                    .put("after", after).put("touched", touched)
                    .put("alreadyCorrect", before == want)
                    .put("error", after == want ? "" : "play_protect_verify_failed");
            }
            case "open_dev_options":
                return openDevOptions(ctx, s.optLong("timeoutMs", 10000));
            case "set_adb_wifi":
                return setAdbWifi(ctx, s);
            case "open_conversation": {
                String name = s.optString("text");
                JSONObject assertName = LocalAgent.doSemantic(ctx, new JSONObject()
                    .put("action", "assert_text").put("text", name).put("timeoutMs", 3000));
                if (!assertName.optBoolean("ok")) return assertName;
                // Hội thoại duy nhất: đếm node chữ khớp đúng tên. >1 hàng
                // trùng tên trong danh sách = dừng hỏi, không chạm đoán.
                int exactMatches = 0;
                ControlAccessibilityService a11yCount = AppState.accessibility;
                if (a11yCount != null) {
                    JSONArray nodes = a11yCount.uiTree().optJSONArray("nodes");
                    if (nodes != null) for (int i = 0; i < nodes.length(); i++)
                        if (name.equalsIgnoreCase(
                                nodes.getJSONObject(i).optString("text").trim()))
                            exactMatches++;
                }
                JSONObject input = LocalAgent.doSemantic(ctx, new JSONObject()
                    .put("action", "assert_text").put("text", "Nhắn tin").put("timeoutMs", 1000));
                if (input.optBoolean("ok") && exactMatches >= 1)
                    return new JSONObject().put("ok", true)
                            .put("alreadyInConversation", true)
                            .put("exactMatches", exactMatches);
                if (exactMatches != 1)
                    return new JSONObject().put("ok", false)
                            .put("error", "ambiguous_conversation_not_unique")
                            .put("exactMatches", exactMatches)
                            .put("text", name);
                JSONObject tap = LocalAgent.doSemantic(ctx, new JSONObject()
                    .put("action", "tap_text").put("text", name)
                    .put("timeoutMs", s.optLong("timeoutMs", 8000))
                    .put("verifyText", "Nhắn tin"));
                return tap;
            }
            case "list_junk": case "delete_confirmed_junk": {
                JSONObject req = new JSONObject().put("action", action)
                        .put("scope", s.optString("scope", "all"))
                        .put("timeoutMs", s.optLong("timeoutMs", 60000));
                if ("delete_confirmed_junk".equals(action)) {
                    // Bước xóa trong playbook chỉ chạy khi playbook đã qua
                    // cổng confirmBeforeExecute (validate ép) và mang
                    // listId cụ thể; thiếu là fail-closed ở LocalAgent.
                    req.put("listId", s.optString("listId", ""))
                       .put("confirmed", s.optBoolean("confirmed", false));
                }
                return LocalAgent.doSemantic(ctx, req);
            }
            case "ask_user":
                return new JSONObject().put("ok", false).put("error", "ask_user")
                    .put("reply", s.optString("reply", "Cần bạn xác nhận."));
            case "stop":
                return new JSONObject().put("ok", true).put("stopped", true);
            default:
                return new JSONObject().put("ok", false).put("error", "bad_action:" + action);
        }
    }
    /** Mở Tùy chọn nhà phát triển + kiểm chứng qua accessibility
     *  (package Cài đặt tiền cảnh + chữ dev-options/Gỡ lỗi). Icon
     *  có thể bị hệ thống ẩn ở màn này: báo systemHidden thật,
     *  không lách; thoát ra icon hiện lại (FloatingButton). */
    private static JSONObject openDevOptions(Context ctx, long timeoutMs)
            throws Exception {
        Intent it = new Intent(
                Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { ctx.startActivity(it); }
        catch (Exception e) {
            Intent fallback = new Intent().setClassName(
                    "com.android.settings",
                    "com.android.settings.Settings$DevelopmentSettingsActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(fallback);
        }
        long deadline = SystemClock.uptimeMillis()
                + Math.max(1000, Math.min(timeoutMs, 30000));
        String pkg = "", cls = "";
        boolean seenText = false;
        while (SystemClock.uptimeMillis() < deadline) {
            ControlAccessibilityService a11y = AppState.accessibility;
            android.view.accessibility.AccessibilityNodeInfo root =
                    a11y == null ? null : a11y.getRootInActiveWindow();
            if (root != null) {
                pkg = String.valueOf(root.getPackageName());
                cls = String.valueOf(root.getClassName());
                if (AegisLogic.isSettingsPackage(pkg)) {
                    JSONObject tree = a11y.uiTree();
                    JSONArray nodes = tree.optJSONArray("nodes");
                    if (nodes != null) for (int i = 0; i < nodes.length(); i++) {
                        String t = nodes.getJSONObject(i).optString("text");
                        if (t.contains("nhà phát triển")
                                || t.contains("Developer")
                                || t.contains("Gỡ lỗi")) {
                            seenText = true; break;
                        }
                    }
                    if (seenText) break;
                }
            }
            Thread.sleep(150);
        }
        boolean ok = AegisLogic.isSettingsPackage(pkg) && seenText;
        return new JSONObject().put("ok", ok)
                .put("foregroundPackage", pkg)
                .put("foregroundClass", cls)
                .put("systemHidden",
                        AegisLogic.isDevOptionsForeground(pkg, cls))
                .put("error", ok ? "" : "dev_options_not_verified");
    }
    /** Gỡ lỗi Wi-Fi tham số mode=on/off/toggle: đọc trạng thái
     *  thật trước, đúng rồi không chạm (không mở màn hình luôn);
     *  sai mới mở dev-options, chạm đúng công tắc qua
     *  accessibility, đọc lại kiểm chứng. Không tự bật ADB khi
     *  ngân hàng đang hoạt động hoặc Aegis OFF. */
    private static JSONObject setAdbWifi(Context ctx, JSONObject s)
            throws Exception {
        // Fail-closed: mode ngoài on|off|toggle (thiếu/rỗng/lạ)
        // reject ngay, không mặc định on, không chạm máy.
        String mode = s.optString("mode", "")
                .trim().toLowerCase(Locale.ROOT);
        if (!AegisLogic.isValidAdbWifiMode(mode))
            return new JSONObject().put("ok", false)
                .put("mode", mode).put("touched", false)
                .put("error", "invalid_adb_wifi_mode");
        int before = Settings.Global.getInt(ctx.getContentResolver(),
                "adb_wifi_enabled", -1);
        int want = "toggle".equals(mode) ? (before == 1 ? 0 : 1)
                : "off".equals(mode) ? 0 : 1;
        JSONObject out = new JSONObject().put("mode", mode)
                .put("before", before).put("want", want);
        if (before == want)
            return out.put("ok", true).put("after", before)
                    .put("touched", false).put("alreadyCorrect", true);
        if (want == 1 && BankMode.isActive(ctx))
            return out.put("ok", false).put("touched", false)
                    .put("error", "bank_mode_no_adb_enable");
        if (want == 1 && !AppState.sessionActive)
            return out.put("ok", false).put("touched", false)
                    .put("error", "aegis_off_no_adb_enable");
        JSONObject opened = openDevOptions(ctx,
                s.optLong("timeoutMs", 15000));
        out.put("systemHidden", opened.optBoolean("systemHidden"));
        if (!opened.optBoolean("ok"))
            return out.put("ok", false).put("touched", false)
                    .put("error", "dev_options_not_verified");
        ControlAccessibilityService a11y = AppState.accessibility;
        if (a11y == null)
            return out.put("ok", false).put("touched", false)
                    .put("error", "accessibility_not_connected");
        boolean touched = false;
        long deadline = SystemClock.uptimeMillis()
                + Math.max(3000, Math.min(s.optLong("timeoutMs", 15000), 30000));
        // Chạm switch đúng 1 lần (chạm lại có thể đảo ngược);
        // mở trang con qua nhãn đúng 1 lần, vẫn thiếu switch
        // cùng hàng thì dừng, không chạm hàng kề/nhãn lần nữa.
        // Chưa thấy nhãn thì cuộn tối đa 2 lần tìm.
        boolean labelOpened = false;
        int scrolls = 0;
        for (int attempt = 0; attempt < 5
                && SystemClock.uptimeMillis() < deadline; attempt++) {
            int now = Settings.Global.getInt(ctx.getContentResolver(),
                    "adb_wifi_enabled", -1);
            if (now == want) break;
            int r = tapAdbWifiSwitch(a11y);
            if (r == TAP_ADB_WIFI_NONE) {
                if (scrolls >= 2) break;
                scrolls++;
                a11y.swipe(540, 1600, 540, 700, 350);
                Thread.sleep(600);
                continue;
            }
            if (r == TAP_ADB_WIFI_LABEL) {
                if (labelOpened) break;
                labelOpened = true;
                touched = true;
                Thread.sleep(700);
                continue;
            }
            touched = true;
            long waitEnd = Math.min(deadline,
                    SystemClock.uptimeMillis() + 4000);
            while (SystemClock.uptimeMillis() < waitEnd) {
                if (Settings.Global.getInt(ctx.getContentResolver(),
                        "adb_wifi_enabled", -1) == want) break;
                Thread.sleep(150);
            }
            break;
        }
        int after = Settings.Global.getInt(ctx.getContentResolver(),
                "adb_wifi_enabled", -1);
        return out.put("ok", after == want).put("after", after)
                .put("touched", touched).put("alreadyCorrect", false)
                .put("error", after == want ? ""
                        : "adb_wifi_verify_failed");
    }
    private static final int TAP_ADB_WIFI_NONE = 0;
    private static final int TAP_ADB_WIFI_SWITCH = 1;
    private static final int TAP_ADB_WIFI_LABEL = 2;
    /** Chạm switch CHỈ khi cùng hàng/bounds nhãn Gỡ lỗi không
     *  dây/Wireless debugging/Gỡ lỗi Wi-Fi (tâm switch trong
     *  bounds dọc nhãn, xem AegisLogic.switchSameRowAsLabel).
     *  Không có switch cùng hàng (kể cả switch hàng kề rất gần,
     *  nhiều switch cùng hàng gây mơ hồ, thiếu bounds): chạm
     *  nhãn đúng vai mở trang con, caller chỉ cho 1 lần rồi
     *  dừng. Không thấy nhãn: NONE để caller cuộn tìm. */
    private static int tapAdbWifiSwitch(
            ControlAccessibilityService a11y) throws Exception {
        JSONObject tree = a11y.uiTree();
        JSONArray nodes = tree.optJSONArray("nodes");
        if (nodes == null) return TAP_ADB_WIFI_NONE;
        java.util.List<JSONObject> labels = new java.util.ArrayList<>();
        for (int i = 0; i < nodes.length(); i++) {
            JSONObject n = nodes.getJSONObject(i);
            String t = n.optString("text");
            if (t.contains("Gỡ lỗi không dây")
                    || t.contains("Wireless debugging")
                    || t.contains("Gỡ lỗi Wi-Fi")) labels.add(n);
        }
        if (labels.isEmpty()) return TAP_ADB_WIFI_NONE;
        for (JSONObject label : labels) {
            JSONArray lb = label.optJSONArray("bounds");
            if (lb == null || lb.length() < 4) continue;
            int labelTop = lb.optInt(1), labelBottom = lb.optInt(3);
            JSONObject sameRow = null;
            int sameRowCount = 0;
            for (int i = 0; i < nodes.length(); i++) {
                JSONObject n = nodes.getJSONObject(i);
                if (!n.optBoolean("checkable")) continue;
                JSONArray nb = n.optJSONArray("bounds");
                if (nb == null || nb.length() < 4) continue;
                if (AegisLogic.switchSameRowAsLabel(labelTop,
                        labelBottom, nb.optInt(1), nb.optInt(3))) {
                    sameRowCount++;
                    sameRow = n;
                }
            }
            if (sameRowCount == 1)
                return a11y.tap(sameRow.optInt("centerX"),
                        sameRow.optInt("centerY"))
                        ? TAP_ADB_WIFI_SWITCH : TAP_ADB_WIFI_NONE;
        }
        JSONObject label = labels.get(0);
        return a11y.tap(label.optInt("centerX"),
                label.optInt("centerY"))
                ? TAP_ADB_WIFI_LABEL : TAP_ADB_WIFI_NONE;
    }
}
