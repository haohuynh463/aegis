package vn.hao.phonecontrol;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Hàng đợi thẻ xác nhận bền (vd dọn APK rác): Lead/relay gửi thẻ
 *  với các lựa chọn, icon/bubble báo chờ Hào, Hào chọn trong panel,
 *  lựa chọn ghi bền để Lead đọc qua status rồi mới làm đúng phạm vi.
 *  Không tự chọn/xóa mù khi chưa có lựa chọn. */
public final class ConfirmCardQueue {
    private ConfirmCardQueue() {}
    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), "aegis-confirm-queue.json");
    }
    private static synchronized JSONObject load(Context ctx) {
        try {
            File f = file(ctx);
            if (f.exists()) return new JSONObject(new String(
                    Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
        return new JSONObject();
    }
    private static synchronized void save(Context ctx, JSONObject o) {
        try {
            File tmp = new File(ctx.getFilesDir(), "aegis-confirm-queue.tmp");
            Files.write(tmp.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(file(ctx))) Files.write(file(ctx).toPath(),
                    o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }
    public static synchronized JSONObject enqueue(Context ctx, JSONObject in)
            throws Exception {
        String id = in.optString("id", "");
        if (id.isEmpty()) id = "card-" + System.currentTimeMillis();
        JSONArray choices = in.optJSONArray("choices");
        if (choices == null || choices.length() == 0)
            return new JSONObject().put("ok", false)
                    .put("error", "validation:no_choices");
        JSONObject card = new JSONObject()
                .put("id", id)
                .put("titleVi", in.optString("titleVi", "Cần bạn chọn"))
                .put("detailVi", in.optString("detailVi", ""))
                .put("choices", choices)
                .put("createdAtMs", System.currentTimeMillis())
                .put("choice", "");
        JSONObject o = load(ctx);
        JSONArray q = o.optJSONArray("queue");
        if (q == null) q = new JSONArray();
        // Chống replay: id đã có thì không xếp trùng.
        for (int i = 0; i < q.length(); i++)
            if (id.equals(q.getJSONObject(i).optString("id")))
                return new JSONObject().put("ok", true)
                        .put("duplicate", true).put("card", q.getJSONObject(i));
        q.put(card);
        o.put("queue", q);
        save(ctx, o);
        FloatingButton.event(ctx, "needs_confirmation",
                card.optString("titleVi"),
                card.optString("detailVi").isEmpty()
                        ? "Chạm icon mở bảng điều khiển để chọn"
                        : card.optString("detailVi"),
                "Chờ Hào chọn trong bảng điều khiển", 0, 0, 0, "", 0);
        return new JSONObject().put("ok", true).put("card", card);
    }
    public static synchronized JSONObject pending(Context ctx) {
        if (ctx == null) return null;
        try {
            JSONArray q = load(ctx).optJSONArray("queue");
            if (q != null) for (int i = 0; i < q.length(); i++) {
                JSONObject c = q.getJSONObject(i);
                if (c.optString("choice").isEmpty()) return c;
            }
        } catch (Throwable ignored) {}
        return null;
    }
    public static synchronized JSONObject choose(Context ctx, String id,
            String choice) throws Exception {
        JSONObject o = load(ctx);
        JSONArray q = o.optJSONArray("queue");
        if (q != null) for (int i = 0; i < q.length(); i++) {
            JSONObject c = q.getJSONObject(i);
            if (!id.equals(c.optString("id"))) continue;
            if (!c.optString("choice").isEmpty())
                return new JSONObject().put("ok", false)
                        .put("error", "already_chosen")
                        .put("choice", c.optString("choice"));
            boolean valid = false;
            JSONArray ch = c.optJSONArray("choices");
            if (ch != null) for (int j = 0; j < ch.length(); j++)
                if (choice.equals(ch.optString(j))) valid = true;
            if (!valid) return new JSONObject().put("ok", false)
                    .put("error", "validation:choice_not_in_card");
            c.put("choice", choice)
             .put("chosenAtMs", System.currentTimeMillis());
            o.put("lastChoice", c);
            save(ctx, o);
            AppState.audit(ctx, "CONFIRM_CARD_CHOICE", id + "=" + choice);
            FloatingButton.event(ctx, "processing",
                    "Đã nhận lựa chọn của bạn", choice,
                    "Lead sẽ làm đúng phạm vi đã chọn", 1, 2, 1, "", 0);
            return new JSONObject().put("ok", true).put("card", c);
        }
        return new JSONObject().put("ok", false).put("error", "card_not_found");
    }
    public static synchronized JSONObject statusJson(Context ctx) {
        JSONObject o = load(ctx);
        JSONObject p = pending(ctx);
        JSONObject out = new JSONObject();
        try {
            out.put("pending", p == null ? JSONObject.NULL : p)
               .put("pendingCount", p == null ? 0 : 1)
               .put("lastChoice", o.optJSONObject("lastChoice") == null
                       ? JSONObject.NULL : o.optJSONObject("lastChoice"));
        } catch (Throwable ignored) {}
        return out;
    }
}
