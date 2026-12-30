package vn.hao.phonecontrol;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;

/**
 * Preplan/batch tại máy cho Lead: một request chứa cả chuỗi bước, kiểm tra
 * toàn bộ kế hoạch TRƯỚC khi chạm màn hình (bước sai -> không chạy bước nào),
 * rồi thực thi tuần tự tại máy chờ theo sự kiện/chữ xuất hiện, không mở app
 * rồi chờ mù, không screenshot trừ khi bước screenshot tường minh hoặc
 * onErrorScreenshot=true. UI tree qua cache theo structureVersion.
 * Bước nhạy cảm (thanh toán/OTP/mật khẩu/gửi/xóa/chuyển khoản) bị từ chối
 * ở preplan: cần Hào xác nhận riêng ngoài batch.
 */
public final class PlanExecutor {
    private static final Set<String> TYPES = new HashSet<>(java.util.Arrays.asList(
            "open_app","tap_text","wait_text","assert_text","assert_absent",
            "tap_xy","swipe","type","type_text","global","wait","wait_ms",
            "ui_tree","screenshot","idle"));
    private static final String[] SENSITIVE = {"thanh toán","thanh toan","chuyển khoản",
            "chuyen khoan","otp","mật khẩu","mat khau","xóa dữ liệu","xoa du lieu",
            "gửi tin","gui tin","pay now","confirm payment"};
    private PlanExecutor() {}

    public static JSONObject run(Context ctx, JSONObject req) throws Exception {
        long t0 = SystemClock.uptimeMillis();
        JSONArray steps = req.optJSONArray("steps");
        JSONObject out = new JSONObject();
        if (!LocalAgent.enabled) return out.put("ok",false).put("error","local_ai_off");
        if (BankMode.isActive(ctx)) return out.put("ok",false).put("error","bank_mode_active_plan_blocked");
        if (steps == null || steps.length()==0 || steps.length()>50)
            return out.put("ok",false).put("error","steps_must_be_1_to_50");
        String priorState = FloatingButton.state();
        FloatingButton.event(ctx,"processing","Lead đang lập chuỗi thao tác",
                steps.length()+" bước, kiểm tra toàn bộ trước khi chạm","",0,steps.length(),0,"",0);
        // ---- Preplan: validate hết trước khi thực thi ----
        for (int i=0;i<steps.length();i++) {
            JSONObject st = steps.optJSONObject(i);
            String err = validate(st);
            if (err != null) { boolean sensitive = err.contains("confirmation");
                FloatingButton.event(ctx,sensitive?"needs_confirmation":"stuck",
                    sensitive?"Cần bạn xác nhận":"Chuỗi thao tác bị từ chối trước khi chạy",
                    "Bước "+(i+1)+"/"+steps.length()+" · "+err,
                    sensitive?"Chờ bạn xác nhận":"",i+1,steps.length(),0,err,0);
                return out.put("ok",false).put("error","preplan_rejected")
                    .put("failedStep",i).put("reason",err)
                    .put("executedSteps",0).put("totalMs",SystemClock.uptimeMillis()-t0); }
        }
        long preplanMs = SystemClock.uptimeMillis()-t0;
        AppState.audit(ctx,"PLAN","steps="+steps.length()+" preplanMs="+preplanMs);
        RotationGuard.Snapshot rotationBefore = RotationGuard.snapshot(ctx);
        JSONArray results = new JSONArray();
        boolean allOk = true; int failed = -1;
        for (int i=0;i<steps.length();i++) {
            // Ngân hàng vào giữa chuỗi: dừng async ngay, không chạy
            // bước còn lại (kể cả wait/open_app) trong ngân hàng.
            if (BankMode.isActive(ctx)) {
                return out.put("ok",false)
                    .put("error","bank_mode_active_plan_stopped")
                    .put("failedStep",i)
                    .put("executedSteps",results.length())
                    .put("steps",results)
                    .put("totalMs",SystemClock.uptimeMillis()-t0);
            }
            JSONObject st = steps.getJSONObject(i);
            String type = typeOf(st);
            boolean optional = st.optBoolean("optional",false);
            long s0 = SystemClock.uptimeMillis();
            String phase = ("wait_text".equals(type)||"wait".equals(type)||"wait_ms".equals(type)||"open_app".equals(type)) ? "waiting_app"
                    : ("assert_text".equals(type)||"assert_absent".equals(type)) ? "verifying"
                    : ("screenshot".equals(type)||"ui_tree".equals(type)) ? "capturing_lead" : "executing";
            FloatingButton.event(ctx,phase,"Bước "+(i+1)+"/"+steps.length()+" · "+typeLabelVi(type),
                    stepTargetVi(st), "waiting_app".equals(phase)?"Chờ app/màn hình đổi":
                    "verifying".equals(phase)?"Chờ kiểm chứng kết quả":
                    "capturing_lead".equals(phase)?"Chờ gửi màn hình cho Lead":"",
                    i+1,steps.length(),i,"",Math.max(90000,st.optLong("timeoutMs",8000)+15000));
            JSONObject r;
            try { r = execStep(ctx, type, st);
                if (!r.optBoolean("ok",false) && isSafeRetry(type)) {
                    FloatingButton.event(ctx,"retrying","Thử lại an toàn bước "+(i+1)+"/"+steps.length(),
                            typeLabelVi(type)+" · "+stepTargetVi(st)+" · lần 2","",i+1,steps.length(),i,r.optString("error",""),0);
                    Thread.sleep(400);
                    if (BankMode.isActive(ctx)) {
                        r = new JSONObject().put("ok",false)
                            .put("error","bank_mode_active_plan_stopped");
                    } else r = execStep(ctx, type, st);
                }
            }
            catch (Exception e) { r = new JSONObject().put("ok",false)
                    .put("error",e.getClass().getSimpleName()+": "+e.getMessage()); }
            boolean ok = r.optBoolean("ok",false);
            if (ok) FloatingButton.event(ctx,"verifying",
                    "Bước "+(i+1)+"/"+steps.length()+" xong · "+typeLabelVi(type),stepTargetVi(st),"",
                    i+1,steps.length(),i+1,"",0);
            results.put(new JSONObject().put("index",i).put("type",type).put("ok",ok)
                    .put("optional",optional).put("ms",SystemClock.uptimeMillis()-s0)
                    .put("result",r));
            if (!ok && !optional) { allOk=false; failed=i; break; }
        }
        String rotationNote = RotationGuard.restore(ctx, rotationBefore);
        if(!rotationNote.isEmpty()) out.put("rotationGuard",rotationNote);
        out.put("ok",allOk).put("preplanMs",preplanMs)
           .put("totalMs",SystemClock.uptimeMillis()-t0)
           .put("executedSteps",results.length()).put("steps",results)
           .put("screenshotPolicy","only_explicit_step_or_on_error_opt_in");
        if (failed>=0) {
            out.put("failedStep",failed);
            JSONObject fr = results.length()>0 ? results.getJSONObject(results.length()-1).optJSONObject("result") : null;
            FloatingButton.event(ctx,"stuck","Kẹt ở bước "+(failed+1)+"/"+steps.length(),
                    typeLabelVi(typeOf(steps.getJSONObject(failed))),"",failed+1,steps.length(),failed,
                    fr==null?"":fr.optString("error",""),0);
            if (req.optBoolean("onErrorScreenshot",false) && AppState.accessibility!=null) {
                FloatingButton.event(ctx,"capturing_lead","Chụp màn hình lỗi hỏi Lead",
                        "Bước "+(failed+1)+"/"+steps.length(),"Chờ gửi màn hình cho Lead",
                        failed+1,steps.length(),failed,"",0);
                try { out.put("errorScreenshot",
                        AppState.accessibility.screenshotJson("webp",720,70)); }
                catch (Exception ignored) {}
            }
        }
        if (allOk) {
            boolean pendingStill = false;
            try { pendingStill = PlaybookEngine.pendingJson(ctx) != null; } catch (Exception ignored) {}
            if (pendingStill && ("waiting_lead".equals(priorState)
                    || "lead_creating".equals(priorState)
                    || "transferring_playbook".equals(priorState))) {
                FloatingButton.event(ctx,priorState,
                    "waiting_lead".equals(priorState) ? "Đã gửi việc lạ, đang đánh thức Lead"
                    : "lead_creating".equals(priorState) ? "Lead đã nhận việc, đang nghĩ/soạn playbook"
                    : "Playbook đã xuống máy",
                    "Chuỗi thao tác phụ đã xong, việc chính vẫn chờ Lead",
                    "waiting_lead".equals(priorState) ? "Chờ Lead nhận việc"
                    : "lead_creating".equals(priorState) ? "Chờ Lead nghĩ/soạn playbook"
                    : "Chờ Aegis thực thi",0,0,0,"",0);
            } else {
                FloatingButton.event(ctx,"done","Chuỗi thao tác đã xong",
                    "Đã kiểm chứng "+steps.length()+"/"+steps.length()+" bước","",
                    steps.length(),steps.length(),steps.length(),"",0);
            }
        }
        return out;
    }
    private static boolean isSafeRetry(String type){
        return "wait_text".equals(type)||"assert_text".equals(type)||"assert_absent".equals(type)
            ||"ui_tree".equals(type)||"screenshot".equals(type);
    }
    private static String stepTargetVi(JSONObject st){
        String type=typeOf(st);
        if("type".equals(type)||"type_text".equals(type))
            return "Nhập "+(st.has("text")?st.optString("text"):st.optString("value")).length()+" ký tự";
        String t=st.optString("text"); if(!t.isEmpty()) return "\u201c"+t+"\u201d";
        String pkg=st.optString("package"); if(!pkg.isEmpty()) return pkg;
        if("tap_xy".equals(type)) return "("+st.optInt("x")+","+st.optInt("y")+")";
        if("swipe".equals(type)) return "("+st.optInt("x1")+","+st.optInt("y1")+")->("+st.optInt("x2")+","+st.optInt("y2")+")";
        if("global".equals(type)) return st.optString("global",st.optString("action"));
        return typeLabelVi(type);
    }
    private static String typeLabelVi(String type){
        switch(type==null?"":type){
            case "open_app": return "Mở app"; case "tap_text": return "Chạm chữ/nút";
            case "wait_text": return "Chờ chữ xuất hiện"; case "assert_text": return "Kiểm chứng chữ có mặt";
            case "assert_absent": return "Kiểm chứng chữ đã biến mất"; case "tap_xy": return "Chạm tọa độ";
            case "swipe": return "Vuốt màn hình"; case "type": case "type_text": return "Nhập chữ";
            case "global": return "Thao tác hệ thống"; case "wait": case "wait_ms": return "Chờ theo chuỗi";
            case "ui_tree": return "Đọc cấu trúc màn hình"; case "screenshot": return "Chụp màn hình";
            case "idle": return "Đổi AFK"; default: return type;
        }
    }
    private static String typeOf(JSONObject st){
        return st==null?"":st.optString("type",st.optString("action",st.optString("op","")));
    }
    private static String validate(JSONObject st){
        if (st==null) return "step_not_object";
        String type=typeOf(st);
        if (!TYPES.contains(type)) return "unknown_step_type:"+type;
        String blob=(st.optString("text","")+" "+st.optString("value","")).toLowerCase();
        for (String s:SENSITIVE) if (blob.contains(s)) return "sensitive_step_needs_user_confirmation";
        switch(type){
            case "open_app": if(st.optString("package","").isEmpty()) return "package_required"; break;
            case "tap_text": case "wait_text": case "assert_text": case "assert_absent":
                if(st.optString("text","").isEmpty()) return "text_required"; break;
            case "tap_xy": if(!st.has("x")||!st.has("y")) return "x_y_required"; break;
            case "swipe": if(!st.has("x1")||!st.has("y1")||!st.has("x2")||!st.has("y2")) return "swipe_coords_required"; break;
            case "type": case "type_text": if(!st.has("text")&&!st.has("value")) return "text_required"; break;
            case "global": if(st.optString("action","").isEmpty()&&st.optString("global","").isEmpty()) return "global_action_required"; break;
            default: break;
        }
        long to=st.optLong("timeoutMs",8000);
        if (to<0||to>60000) return "timeoutMs_out_of_range";
        return null;
    }

    private static JSONObject execStep(Context ctx,String type,JSONObject st) throws Exception {
        if (BankMode.isActive(ctx))
            return new JSONObject().put("ok",false)
                .put("error","bank_mode_active_plan_stopped");
        ControlAccessibilityService a11y = AppState.accessibility;
        switch(type){
            case "open_app": case "tap_text": case "wait_text":
            case "assert_text": case "assert_absent": {
                JSONObject sem=new JSONObject(st.toString()); sem.put("action",type);
                if(!sem.has("timeoutMs")) sem.put("timeoutMs",8000);
                return LocalAgent.doSemantic(ctx,sem);
            }
            case "wait": case "wait_ms": {
                long ms=Math.max(0,Math.min(st.optLong("ms",st.optLong("waitMs",0)),30000));
                long waited=0;
                while (waited<ms) {
                    if (BankMode.isActive(ctx))
                        return new JSONObject().put("ok",false)
                            .put("error","bank_mode_active_plan_stopped");
                    long chunk=Math.min(200,ms-waited);
                    Thread.sleep(chunk); waited+=chunk;
                }
                return new JSONObject().put("ok",true).put("ms",ms);
            }
            case "idle":
                if(st.optBoolean("on",true)) IdleOverlay.show(ctx); else IdleOverlay.exitIdle(ctx,"plan");
                return new JSONObject().put("ok",true).put("idleActive",AppState.idleActive);
            default: break;
        }
        if (a11y==null) return new JSONObject().put("ok",false).put("error","accessibility_not_connected");
        switch(type){
            case "tap_xy": return new JSONObject().put("ok",a11y.tap(st.getInt("x"),st.getInt("y")));
            case "swipe": return new JSONObject().put("ok",a11y.swipe(st.getInt("x1"),st.getInt("y1"),st.getInt("x2"),st.getInt("y2"),st.optLong("durationMs",300)));
            case "type": case "type_text":
                return a11y.typeText(st.has("text")?st.getString("text"):st.getString("value"));
            case "global": return new JSONObject().put("ok",a11y.global(
                    st.optString("global",st.optString("action",""))));
            case "ui_tree": return a11y.uiTreeCompactCached(st.optLong("cacheMaxAgeMs",1500)).put("ok",true);
            case "screenshot": return a11y.screenshotJson(st.optString("format","webp"),st.optInt("maxWidth",720),st.optInt("quality",70));
            default: return new JSONObject().put("ok",false).put("error","unknown_step_type:"+type);
        }
    }
}
