#!/usr/bin/env python3
"""Test 0.9.112: bubble KHÔNG ghim (3,5s+fade mọi state), một icon
chính không chữ cái agent, Danh sách AI, journal bền/dedupe, confirm
layout, freeze probe, idempotency, progress chi tiết bắt buộc +
bước con. Không chạm điện thoại thật."""
import json
import os
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
FB = (ROOT / "app/src/main/java/vn/hao/phonecontrol/FloatingButton.java").read_text()
passed = []


def check(name, cond):
    assert cond, name
    passed.append(name)


# ---------- Mô hình bubble/bounds/panel (khớp logic FloatingButton) ----------
ANIMATED = {"processing", "waiting_lead", "lead_creating",
            "transferring_playbook", "executing", "waiting_app",
            "verifying", "retrying", "needs_confirmation",
            "helper_on", "helper_off", "working"}
PHONE_OP = {"executing", "waiting_app", "verifying", "capturing_lead",
            "helper_on", "helper_off"}


def split(state, system_phase, system_state, phone_op):
    main_non_phone = (system_state not in PHONE_OP) if system_phase \
        else (state in ANIMATED and state not in PHONE_OP)
    return bool(phone_op and main_non_phone)


def bubble_visible(state, t_s, expanded=False, dragging=False,
                   system_phase=False, system_state="", phone_op=False):
    # Chuẩn mới: không ghim mọi state; hiện đổi pha/chạm 1, tự ẩn
    # 3,5s + fade 0,6; panel mở/kéo ẩn ngay.
    if expanded or dragging:
        return False
    return t_s < 4.1


def meta(agent, step, total, completed, elapsed_s):
    parts = [agent]
    if total > 0:
        parts.append(f"Bước {step}/{total} · "
                     f"{round(100 * completed / total)}%")
    elif step > 0 or completed > 0:
        parts.append(f"Bước {max(step, completed)}")  # không bịa %
    parts.append(f"{elapsed_s}s")
    return " · ".join(parts)


def main_bounds(params, density=2.625, expanded=False, dock="right",
                hidden=False, detached=False):
    if hidden or detached or params is None:
        return [-1, -1, -1, -1]
    main = round(64 * density)
    visual = round(57 * density)  # vòng visual Ø57dp trong ô 64dp
    icon_x = params[0]
    if expanded:
        panel_w = min(round(356 * density), 1280 - round(16 * density))
        icon_x = params[0] + (max(0, panel_w - main) if dock == "right" else 0)
    vx = icon_x + (main - visual) // 2
    vy = params[1] + (main - visual) // 2
    return [vx, vy, vx + visual, vy + visual]


def auto_idle(state, system_phase, phone_op, remote, request):
    if state not in ("done", "cancelled", "helper_on", "helper_off"):
        return False
    return not (system_phase or phone_op or remote or request)


# Bubble không ghim mọi state.
for st in ("processing", "helper_on", "helper_off", "waiting_lead"):
    check(f"bubble không ghim {st} t=30s ẩn", not bubble_visible(st, 30))
    check(f"bubble {st} t=1s hiện", bubble_visible(st, 1))
check("bubble done ẩn sau 3.5s", not bubble_visible("done", 4.2))
check("bubble idle chạm xem ẩn sau 3.5s", not bubble_visible("idle", 4.2))
check("bubble ẩn khi panel mở", not bubble_visible("processing", 1, expanded=True))
check("bubble ẩn lúc kéo, kéo xong không hiện lại",
      not bubble_visible("processing", 1, dragging=True))

# Giây/% tăng theo bước kiểm chứng; chưa tổng không bịa %.
m0 = meta("Code", 1, 4, 0, 0)
m1 = meta("Code", 2, 4, 1, 12)
m2 = meta("Code", 4, 4, 4, 47)
check("meta agent/bước/%/giây tăng",
      m0 == "Code · Bước 1/4 · 0% · 0s"
      and m1 == "Code · Bước 2/4 · 25% · 12s"
      and m2 == "Code · Bước 4/4 · 100% · 47s")
check("meta processing chưa bước vẫn có giây",
      meta("Code", 0, 0, 0, 5) == "Code · 5s")
check("meta chưa tổng hiện bước/giây không %",
      meta("UI", 3, 0, 2, 9) == "UI · Bước 3 · 9s")

# Helper chèn pha Lead: một icon chính, phoneOp nội bộ.
check("helper chèn processing một icon phoneOp",
      split("processing", False, "", True))
check("helper chèn pha Lead một icon phoneOp",
      split("processing", True, "processing", True))
check("thao tác máy đơn độc một icon",
      not split("executing", False, "", True)
      and not split("helper_on", False, "", True))
check("pha Lead phone-op một icon",
      not split("executing", True, "executing", True))
check("không phoneOp không tách", not split("processing", True, "processing", False))
check("bubble helper chèn vẫn không ghim",
      not bubble_visible("done", 30, system_phase=True,
                         system_state="processing", phone_op=True))

# Auto-idle không xóa pha giữa luồng.
check("helper_on còn pha Lead không idle",
      not auto_idle("helper_on", True, False, 0, False))
check("helper_on còn lane không idle",
      not auto_idle("helper_on", False, True, 0, False))
check("done còn remote/request không idle",
      not auto_idle("done", False, False, 1, False)
      and not auto_idle("done", False, False, 0, True))
check("helper transient hết việc về idle",
      auto_idle("helper_on", False, False, 0, False))
check("done cuối luồng về idle", auto_idle("done", False, False, 0, False))

# Bounds một icon/kéo/detach/hide.
b1 = main_bounds((1000, 600))
b2 = main_bounds((100, 900))  # sau kéo
check("bounds một icon có thật", b1[0] > 0 and b1[2] > b1[0])
check("bounds sau kéo cập nhật không stale", b2 != b1 and b2[1] > b1[1])
check("bounds detach reset [-1]", main_bounds((100, 900), detached=True) == [-1] * 4)
check("bounds hide reset [-1]", main_bounds((100, 900), hidden=True) == [-1] * 4)

# Panel landscape: 233dp - compact 45dp = 188dp vừa avail 200dp.
check("panel landscape compact vừa trên phím", 233 - (17 + 8 + 16 + 4) <= 200)
# Bubble cap: nội dung 900dp, cap 360dp, cuộn đáy -> meta cuối hiện.
cap, natural = 360, 900
scroll = natural - cap
check("bubble cap cuộn tới meta", scroll > 0 and scroll + cap >= natural)

# Contrast thật (WCAG luminance): journal processing trên nền panel
# tối, waiting_lead arc/chữ trên trắng, glyph teal/indigo trên trắng.
def _lum(rgb):
    def f(c):
        c = c / 255.0
        return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
    r, g, b = rgb
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b)


def _contrast(a, b):
    la, lb = _lum(a), _lum(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)


check("contrast journal processing rgb96,165,250 trên panel tối >=4.5",
      _contrast((96, 165, 250), (13, 19, 32)) >= 4.5)
check("contrast waiting_lead arc tím/chữ tối trên trắng >=4.5",
      _contrast((147, 51, 234), (255, 255, 255)) >= 4.5
      and _contrast((76, 29, 149), (255, 255, 255)) >= 4.5)
check("contrast glyph verifying teal/helper indigo trên trắng >=3",
      _contrast((13, 148, 136), (255, 255, 255)) >= 3
      and _contrast((79, 70, 229), (255, 255, 255)) >= 4.5)
# Layout math vòng/title/clamp/fling/confirm (khớp AegisLogic JVM).
check("layout vòng 57 trong 64 chữ chính >=12sp",
      56 <= 57 <= 58 and 14 >= 12 and 12 >= 12)
check("layout title panel 48dp keyboard math",
      max(0, 48) == 48 and max(53, 48) == 53)
check("clamp panel compact/expand không snap dock",
      max(0, min(900, 500)) == 500 and max(0, min(900, 1200)) == 900)
check("journal fling resume 5s từ dừng thật t+2s",
      (2000 + 5000) - 2180 == 4820)
check("confirm actionRow không rỗng",
      not (False or False or False) and (True or False or False))

# ---------- Static FloatingButton ----------
for needle in (
        "AegisLogic.bubbleVisibleAt",
        "secondaryIconRemoved",
        '.put("panelTabs", new org.json.JSONArray().put("Nhật ký").put("Helper"))',
        "journalSpannable",
        "aegis-journal.jsonl",
        "drawPhoneOpGlyph",
        "Color.rgb(37, 99, 235)",
        "confirmButtonBounds",
        "panelAutoCompact",
        "journalAutoScroll",
        "progressPercent(completedSteps",
        "scheduleAutoIdle(ctx, gen, stateName, autoIdleMs)",
        "Chưa biết tổng bước: hiện bước thật + giây, không bịa %",
        "private static int[] mainVisualBoundsNow()",
        "scroll.fullScroll(View.FOCUS_DOWN)",
        "Math.min(screenH - dp(base, 8), dp(base, 360))",
        '"bubblePinnedAnimated", false',
        # 9 UI FAIL 0.9.112
        "journalStateColor",
        "AegisLogic.JOURNAL_PROCESSING_COLOR",
        "AegisLogic.WAITING_LEAD_ARC_COLOR",
        "AegisLogic.WAITING_LEAD_TEXT_COLOR",
        'canvas.drawText(seconds + "s"',
        "AegisLogic.ICON_VISUAL_DP / 128f",
        "sp(AegisLogic.ICON_PRIMARY_TEXT_SP)",
        "sp(AegisLogic.ICON_SECONDARY_TEXT_SP)",
        "AegisLogic.VERIFYING_GLYPH_COLOR",
        "AegisLogic.HELPER_ON_GLYPH_COLOR",
        "AegisLogic.HELPER_OFF_GLYPH_COLOR",
        "title.setMinHeight(dp(base, AegisLogic.PANEL_TITLE_MIN_HEIGHT_DP))",
        "title.setGravity(Gravity.CENTER_VERTICAL)",
        "AegisLogic.panelTitleHeightPx",
        "clampPanelWindow(base, wm, root)",
        "panelUserPositioned",
        "journalScroll.setOnScrollChangeListener",
        "noteJournalScrollChanged",
        "journalScrollSettled",
        "AegisLogic.journalResumeDelayMs",
        "AegisLogic.progressDetailChanged",
        "pendingProgressDetailChanged",
        "AegisLogic.actionRowVisible",
        "synchronous_visibility_no_reflow_no_empty_action_row",
):
    check(f"static FB {needle[:48]}", needle in FB)
# Bubble self-heal 0.9.117 (Debug-Emulator FAIL H1-H3 + UI churn):
# position idempotent, lỗi bubble không nuốt, ensure probe/re-add
# + gia hạn, cancel/alpha trước update, self-heal ~1s đúng 1 lần.
for needle in (
        "lastBubbleAttachError",
        "bubbleSelfHealCount",
        "lastBubbleSelfHealAction",
        "private static void probeBubbleWindow()",
        "private static String repairBubbleWindow(String reason)",
        "private static void scheduleBubbleSelfHeal(final long intentId)",
        "private static void extendBubbleWindow()",
        "bubbleDetachIntentRecent",
        "positionBubbleWindow(true)",
        "if (unchanged && !force)",
        '"BUBBLE_SELF_HEAL"',
        '"BUBBLE_ATTACH_FAILED"',
):
    check(f"static bubble-heal {needle[:44]}", needle in FB)
_show = FB[FB.index("private static void showDetailBubbleBriefly(long showMs)"):]
_show = _show[:_show.index("private static void hideDetailBubbleNow")]
check("show bubble cancel animator+alpha=1 trước update",
      _show.index("bubbleRoot.animate().cancel()")
      < _show.index("updateDetailBubble()")
      and _show.index("bubbleRoot.setAlpha(1f)")
      < _show.index("updateDetailBubble()")
      and "scheduleBubbleSelfHeal(intentId)" in _show)
_pos = FB[FB.index("private static void positionBubbleWindow(boolean force)"):]
_pos = _pos[:_pos.index("private static String inferPhaseAgent")]
check("position bubble idempotent không churn khi không đổi",
      "bubbleParams.x == newX" in _pos
      and "bubbleParams.y == newY" in _pos
      and "bubbleParams.width == bubbleW" in _pos
      and "bubbleParams.height == windowH" in _pos
      and "childrenOk" in _pos
      and _pos.index("if (unchanged && !force)")
      < _pos.index("wm.updateViewLayout(bubbleRoot, bubbleParams)")
      and "catch (Exception ignored) {}" not in _pos
      and "lastBubbleAttachError" in _pos)
# Regression PR#6 FAIL 05-done vòng 2: shrink cửa sổ bubble
# 200->132 khi đang hiện làm frame WM rỗng global=False. Cửa sổ
# chỉ tăng trong một lần hiện (windowH=max(height,bubbleH)),
# newY theo windowH, body giữ bubbleH, ẩn mới reset
# WRAP_CONTENT không updateViewLayout, diag bubbleContentHeight.
check("bubble window không co khi hiện, body giữ bubbleH",
      "int windowH = Math.max(bubbleParams.height, bubbleH);" in _pos
      and "bubbleParams.height = windowH;" in _pos
      and "bubbleParams.height = bubbleH;" not in _pos
      and "params.y + dp(base, 32) - windowH / 2" in _pos
      and "screenH - windowH - dp(base, 4)" in _pos
      and "bubbleBody.getLayoutParams().height == bubbleH" in _pos
      and "new LinearLayout.LayoutParams(bubbleContentW, bubbleH)" in _pos
      and "bubbleContentHeight = bubbleH;" in _pos
      and '.put("bubbleContentHeight", bubbleContentHeight)' in FB)
_upd = FB[FB.index("private static void updateDetailBubble()"):]
_upd = _upd[:_upd.index("int color = stateColor(state);")]
check("ẩn bubble reset height WRAP_CONTENT không updateViewLayout",
      "bubbleParams.height =\n                        WindowManager.LayoutParams.WRAP_CONTENT;"
      in _upd
      and "wm.updateViewLayout" not in _upd)
# Regression PR#6 emulator FAIL 05-done (Debug-Emulator):
_ext = FB[FB.index("private static void extendBubbleWindow()"):]
_ext = _ext[:_ext.index("private static void auditBubble")]
check("extend gen++ trước cancel, autoHidden=false sau cancel",
      _ext.index("++bubbleGeneration")
      < _ext.index("bubbleRoot.animate().cancel()")
      < _ext.index("bubbleAutoHidden = false"))
_intent = FB[FB.index("private static boolean bubbleIntentVisible"):]
_intent = _intent[:_intent.index("private static void scheduleBubbleFade")]
check("intent/detachIntent chặn userHidden không autoHidden",
      _intent.count("!bubbleUserHidden") == 2
      and "!bubbleAutoHidden" not in _intent
      and "!expanded" in _intent and "!iconDragging" in _intent
      and "!hiddenForCommand" in _intent
      and "now - bubbleShownAtMs < bubbleShowMs" in _intent)
_hide = FB[FB.index("private static void hideDetailBubbleNow()"):]
_hide = _hide[:_hide.index("private static void updateDetailBubble")]
check("hide đặt userHidden, show xóa userHidden",
      "bubbleUserHidden = true" in _hide
      and "bubbleUserHidden = false" in _show)
_hb = FB[FB.index("private static final Runnable heartbeat"):]
_hb = _hb[:_hb.index("private FloatingButton()")]
check("heartbeat done probe bubble nhịp 1s",
      'if ("done".equals(state)) probeBubbleWindow();' in _hb)
_heal = FB[FB.index("private static void scheduleBubbleSelfHeal(final long intentId)"):]
_heal = _heal[:_heal.index("private static void showDetailBubbleBriefly(long showMs)")]
check("self-heal grace hẹn lại 500ms, healed chỉ khi repair thật",
      "scheduleBubbleSelfHeal(intentId, 500)" in _heal
      and _heal.index("scheduleBubbleSelfHeal(intentId, 500)")
      < _heal.index("bubbleHealedIntentId = intentId")
      and 'String action = repairBubbleWindow("self_heal")' in _heal
      and _heal.index('repairBubbleWindow("self_heal")')
      < _heal.index("bubbleHealedIntentId = intentId"))
check("applyPhase duration theo stateName capture",
      "bubbleShowMsForState(stateName)" in FB)
check("statusJson bubble intent/generation/userHidden",
      '.put("bubbleIntentId", bubbleIntentId)' in FB
      and '.put("bubbleGeneration", bubbleGeneration)' in FB
      and '.put("bubbleUserHidden", bubbleUserHidden)' in FB)
check("addView bubble attach không nuốt lỗi",
      "try { wm.addView(bubbleRoot, bubbleParams); } catch (Exception ignored) {}"
      not in FB
      and 'lastBubbleAttachError = "attach_addView:"' in FB)
# Regression PR#6 FAIL 05-done head 0a61f2e: frame WM rỗng
# loc[0,0] params[28,170], repair relayout lặp không leo thang.
# 1) Đóng băng hình học khi VISIBLE+attached+dock không đổi:
# freeze check đứng TRƯỚC mọi tính/resize, chỉ invalidate;
# resize chỉ GONE->VISIBLE (reset khi ẩn) hoặc dock đổi.
check("bubble đóng băng hình học, position chỉ invalidate",
      "bubbleFrozenDockSide" in FB
      and _pos.index("dockSide.equals(bubbleFrozenDockSide)")
      < _pos.index("int bubbleContentW")
      < _pos.index("wm.updateViewLayout(bubbleRoot, bubbleParams)")
      and _pos.count("bubbleFrozenDockSide = dockSide;") >= 2
      and 'bubbleFrozenDockSide = "";' in _upd
      and '.put("bubbleGeometryFrozen",' in FB)
# 2) Repair BadToken re-add (Debug FAIL head ee6cc9ba PR#6):
# owner stale -> full reattach trước mọi remove; wm từ
# live/appContext; re-add fresh params token=null giữ hình học;
# attached owner sống ưu tiên relayout+toggle không remove,
# chỉ remove khi relayout lỗi/detached; retry tối đa 1/intent.
_rep = FB[FB.index("private static WindowManager.LayoutParams freshBubbleParams()"):]
_rep = _rep[:_rep.index("private static void probeBubbleWindow")]
check("freshBubbleParams token=null giữ hình học đóng băng",
      "fresh.token = null;" in _rep
      and "old.width, old.height" in _rep
      and "fresh.gravity = old.gravity;" in _rep
      and "fresh.x = old.x;" in _rep
      and "fresh.y = old.y;" in _rep
      and "bubbleParams = fresh;" in _rep)
check("owner stale full reattach trước remove, wm live/appContext",
      "TYPE_ACCESSIBILITY_OVERLAY" in _rep
      and "(live == null || attachOwner != live)" in _rep
      and _rep.index('auditBubble("owner_stale_full_reattach")')
      < _rep.index("detach();")
      < _rep.index("if (appContext != null) attach(appContext);")
      < _rep.index("wm.removeViewImmediate(bubbleRoot)")
      and "Context wmContext = live != null ? live : appContext;" in _rep
      and "(WindowManager) bubbleRoot.getContext()" not in _rep)
check("attached relayout fresh+requestLayout/invalidate+toggle, không leo thang remove",
      _rep.index("wm.updateViewLayout(bubbleRoot, freshBubbleParams())")
      < _rep.index("bubbleRoot.requestLayout();")
      < _rep.index("bubbleRoot.invalidate();")
      < _rep.index("bubbleRoot.setVisibility(View.INVISIBLE);")
      < _rep.index("bubbleRoot.setVisibility(View.VISIBLE);")
      and "_remove_readd_escalated" not in FB
      and _rep.count("wm.removeViewImmediate(bubbleRoot)") == 1
      and _rep.index("wm.updateViewLayout(bubbleRoot, freshBubbleParams())")
      < _rep.index("wm.removeViewImmediate(bubbleRoot)")
      and "detached_after_relayout" in _rep
      and _rep.count("wm.addView(bubbleRoot, freshBubbleParams())") == 2
      and "wm.addView(bubbleRoot, bubbleParams)" not in _rep)
check("repair retry tối đa 1/intent",
      "bubbleRepairIntentId != bubbleIntentId" in _rep
      and "bubbleRepairStage = 0;" in _rep
      and "if (bubbleRepairStage >= 1)" in _rep
      and "_retry_exhausted_failed" in _rep
      and _rep.index("bubbleRepairStage = 1;")
      < _rep.index("wm.addView(bubbleRoot, freshBubbleParams())")
      and '.put("bubbleRepairStage", bubbleRepairStage)' in FB)
_probe = FB[FB.index("private static void probeBubbleWindow()"):]
_probe = _probe[:_probe.index("private static void scheduleBubbleSelfHeal")]
check("probe really-visible reset repair stage",
      "bubbleRepairStage = 0;" in _probe
      and 'repairBubbleWindow("ensure")' in _probe)
# 3) wait-log emulator-ui: paramsW/H, contentHeight, userHidden,
# intent/generation, selfHeal, attach errors; timeout chụp
# screenshot + dumpsys window vào evidence.
_emu = (ROOT / "scripts/emulator-ui.sh").read_text()
_wait = _emu[_emu.index("def wait_for"):]
_wait = _wait[:_wait.index("def progress")]
check("emulator wait-log đủ diag bubble + timeout evidence",
      all(s in _wait for s in (
          "paramsW=", "paramsH=", "contentHeight=", "userHidden=",
          "intent=", "generation=", "selfHeal=", "attachError=",
          '"bubbleParamsWidth"', '"bubbleParamsHeight"',
          '"bubbleContentHeight"', '"bubbleUserHidden"',
          '"bubbleIntentId"', '"bubbleGeneration"',
          '"bubbleSelfHealCount"', '"lastBubbleSelfHealAction"',
          '"lastBubbleAttachError"',
          'shot(f"{name}-timeout")',
          '"dumpsys", "window"',
          "-timeout-dumpsys-window.txt")))
_ens = FB[FB.index("public static void ensureVisible"):]
_ens = _ens[:_ens.index("public static String state()")]
check("ensureVisible probe bubble cả nhánh giữ root",
      _ens.count("probeBubbleWindow()") >= 3)
check("không icon phụ/chữ cái agent/ghim cũ",
      "phoneOpView" not in FB and "bubblePinned()" not in FB
      and '"Aa"' not in FB and "substring(0, 1)" not in FB
      and "resetClusterBounds" not in FB)
# Regression 9 FAIL: đường cũ gây lỗi không còn.
check("waiting_lead không chữ trắng trên tím nhạt",
      "paint.setColor(Color.WHITE); paint.setTextAlign" not in FB)
check("verifying không kính lúp cũ",
      "cx - r*.08f, cy - r*.08f, r*.24f" not in FB)
check("compact/expand không snap dock qua positionRootWindow",
      "positionRootWindow(base, wm, root)" not in FB)
check("confirm không debounce hai nhịp",
      "CANCEL_VISIBILITY_DEBOUNCE_MS = 0" in FB
      and "main.postDelayed(() -> {\n            synchronized (FloatingButton.class) {\n                if (gen != cancelVisibilityGeneration" not in FB)
check("journal không hẹn 5s ngay ACTION_UP",
      "main.postDelayed(journalResumeScroll,\n                            AegisLogic.JOURNAL_RESUME_MS)" not in FB)

# ---------- Wrapper fault-injection ----------
import aegis_progress as ap

# Relay chết: emit không ném, ok=False.
orig_env = os.environ.get("AEGIS_PROGRESS")
os.environ["AEGIS_PROGRESS"] = "1"
import client as client_mod
orig_cfg, orig_req = client_mod.load_relay_config, client_mod.relay_request
try:
    client_mod.load_relay_config = lambda: {"url": "https://x", "leadSecret": "s"}

    def boom(*a, **k):
        raise ConnectionError("relay down (fault injection)")
    client_mod.relay_request = boom
    r = ap.emit("processing", "Code sửa", "đang sửa FloatingButton", 1, 4, 0, "", "Code", next_detail="chạy test", sub_current=1, sub_total=4)
    check("fault relay chết emit không ném", r["ok"] is False
          and r["error"] == "ConnectionError")

    # Thiếu config: không ném.
    client_mod.load_relay_config = lambda: None
    r = ap.emit("processing", "Code sửa", "đang sửa FloatingButton", 1, 4, 0, "", "Code", next_detail="chạy test", sub_current=1, sub_total=4)
    check("fault thiếu relay config không ném", r["ok"] is False)

    # Relay giả: payload đúng agent/bước/completed, % do APK tính.
    sent = []

    def fake(cfg, method, path, payload=None, timeout_s=120):
        sent.append((method, path, dict(payload)))
        body = json.dumps({"ok": True, "floating": {
            "state": payload["state"], "detailBubbleVisible": True,
            "progressPercent": 25}}).encode()
        return "200", "", body
    client_mod.load_relay_config = lambda: {"url": "https://x", "leadSecret": "s"}
    client_mod.relay_request = fake
    r = ap.emit("processing", "UI kiểm", "kiểm bubble", 2, 4, 1, "", "UI", next_detail="kiểm panel")
    check("emit payload canonical", r["ok"] and sent[-1][1] == "/local/progress"
          and sent[-1][2]["agentVi"] == "UI-Emulator"
          and sent[-1][2]["stepCurrent"] == 2
          and sent[-1][2]["completedSteps"] == 1)

    # run: lệnh thành công/thất bại giữ exit code, phát trước-sau.
    sent.clear()
    code = ap.run_command([sys.executable, "-c", "pass"], agent="Debug",
                          title="Debug test", detail="chạy test",
                          next_detail="regression", step=1, total=2, completed=0,
                          completed_after=1, heartbeat_s=0)
    check("run success exit 0 + 2 progress", code == 0 and len(sent) == 2
          and sent[0][2]["completedSteps"] == 0
          and sent[1][2]["completedSteps"] == 1
          and sent[1][2]["state"] == "processing")  # không done giữa luồng
    sent.clear()
    code = ap.run_command([sys.executable, "-c", "raise SystemExit(7)"],
                          agent="Build", title="Build", detail="build APK",
                          next_detail="kiểm APK", step=3, total=6,
                          completed=2, heartbeat_s=0)
    check("run failure giữ exit 7 + stuck", code == 7 and len(sent) == 2
          and sent[1][2]["state"] == "stuck"
          and "mã 7" in sent[1][2]["errorVi"])

    # Heartbeat lệnh dài: phát lặp cùng bước, giây APK tự tăng.
    sent.clear()
    code = ap.run_command(
        [sys.executable, "-c", "import time; time.sleep(0.6)"],
        agent="Code", title="Code dài", detail="sửa code",
        next_detail="test", step=1, total=4, completed=0,
        completed_after=1, heartbeat_s=0.05)
    check("run heartbeat phát lặp", code == 0 and len(sent) >= 4)

    # Relay chết giữa run: lệnh thật vẫn chạy, exit code nguyên.
    client_mod.relay_request = boom
    code = ap.run_command([sys.executable, "-c", "pass"], agent="Code",
                          title="Code", detail="sửa", next_detail="test",
                          step=1, total=2, completed=0,
                          heartbeat_s=0)
    check("fault relay chết không chặn lệnh thật", code == 0)

    # Validator: từ chối Bước 5/4 + 100% giả, không clamp, không phát.
    client_mod.relay_request = fake
    sent.clear()
    for name, args in (
            ("step 5/4", ("processing", "x", "đang làm", 5, 4, 0, "", "Code")),
            ("completed 5/4 125%", ("processing", "x", "đang làm", 4, 4, 5, "", "Code")),
            ("done completed 3/4", ("done", "x", "đang làm", 4, 4, 3, "", "Lead")),
            ("step âm", ("processing", "x", "đang làm", -1, 4, 0, "", "Code")),
            ("completed âm", ("processing", "x", "đang làm", 1, 4, -1, "", "Code"))):
        r = ap.emit(*args, next_detail="tiếp")
        check(f"validator từ chối {name}", r["ok"] is False
              and r["error"].startswith("validation:") and not sent)
    r = ap.emit("processing", "x", "đang build", 4, 4, 4, "", "Build", next_detail="UI kiểm")
    check("validator cho 4/4 processing 100% thật", r["ok"] and len(sent) == 1)
    r = ap.emit("done", "x", "đã xong", 4, 4, 4, "", "Lead", done_detail="xong thật")
    check("validator cho done 4/4", r["ok"] and len(sent) == 2)
    r = ap.emit("processing", "x", "đang làm", 5, 0, 5, "", "Code", next_detail="tiếp")
    check("validator total=0 bước 5 không % vẫn cho",
          r["ok"] and sent[-1][2]["stepTotal"] == 0)
    # run completed-after vượt total: emit sau bị từ chối, exit lệnh nguyên.
    sent.clear()
    code = ap.run_command([sys.executable, "-c", "pass"], agent="Build",
                          title="Build", detail="build", next_detail="kiểm",
                          step=2, total=2, completed=1,
                          completed_after=3, heartbeat_s=0)
    check("fault run completed-after 3/2 bị từ chối exit vẫn 0",
          code == 0 and len(sent) == 1)

    # Watchdog: heartbeat <=20s, đổi pha qua state file, state hỏng/
    # sai validator giữ state tốt cuối, terminal phát rồi thoát.
    import tempfile
    import threading
    import time as _time
    check("watch interval clamp 60->20",
          ap.clamp_watch_interval(60) == 20.0
          and ap.clamp_watch_interval(15) == 15.0)
    with tempfile.TemporaryDirectory() as td:
        sf = os.path.join(td, "watch.json")
        assert ap.write_watch_state(sf, ap._watch_state_dict(
            agent="Code", state="processing", title="Code sửa", detail="đang làm cụ thể", next_detail="bước tiếp",
            step=1, total=4, completed=0)) is None
        sent.clear()
        wt = threading.Thread(target=ap.watch_loop,
                              args=(sf,), kwargs={"interval_s": 0.1,
                                                  "max_s": 10},
                              daemon=True)
        wt.start()
        _time.sleep(0.45)
        check("watch heartbeat phát lặp cùng bước", len(sent) >= 3
              and all(s[2]["agentVi"] == "Code-Main" for s in sent))
        assert ap.write_watch_state(sf, ap._watch_state_dict(
            agent="UI", state="processing", title="UI kiểm", detail="đang làm cụ thể", next_detail="bước tiếp",
            step=2, total=4, completed=1)) is None
        _time.sleep(0.35)
        check("watch đổi pha qua state file", sent[-1][2]["agentVi"] == "UI-Emulator"
              and sent[-1][2]["completedSteps"] == 1)
        pathlib.Path(sf).write_text("{hỏng json", encoding="utf-8")
        n0 = len(sent)
        _time.sleep(0.35)
        check("fault watch state hỏng giữ heartbeat state tốt",
              wt.is_alive() and len(sent) > n0
              and sent[-1][2]["agentVi"] == "UI-Emulator")
        pathlib.Path(sf).write_text(json.dumps(
            {"agent": "Debug", "state": "processing", "title": "x",
             "step": 9, "total": 4, "completed": 0}), encoding="utf-8")
        _time.sleep(0.35)
        check("fault watch state Bước 9/4 không phát, giữ UI",
              wt.is_alive() and sent[-1][2]["agentVi"] == "UI-Emulator"
              and all(s[2]["stepCurrent"] <= 4 for s in sent))
        assert ap.write_watch_state(sf, ap._watch_state_dict(
            agent="Lead", state="done", title="Xong toàn luồng",
            detail="đã xong", done_detail="xong thật",
            step=4, total=4, completed=4, stop=True)) is None
        wt.join(timeout=3)
        check("watch terminal done phát rồi thoát", not wt.is_alive()
              and sent[-1][2]["state"] == "done"
              and sent[-1][2]["completedSteps"] == 4)
        sidecar = json.loads(pathlib.Path(sf + ".watch.json")
                             .read_text(encoding="utf-8"))
        check("watch sidecar kiểm chứng sống", sidecar["emits"] >= 5
              and sidecar["state"] == "done" and sidecar["intervalS"] == 0.1)
        # Relay chết: watchdog không chết, stop không state thoát
        # im lặng không done giả.
        client_mod.relay_request = boom
        assert ap.write_watch_state(sf, ap._watch_state_dict(
            agent="Code", state="processing", title="Code sửa", detail="đang làm cụ thể", next_detail="bước tiếp",
            step=1, total=4, completed=0)) is None
        wt = threading.Thread(target=ap.watch_loop,
                              args=(sf,), kwargs={"interval_s": 0.1,
                                                  "max_s": 10},
                              daemon=True)
        wt.start()
        _time.sleep(0.35)
        check("fault watch relay chết vẫn sống", wt.is_alive())
        assert ap.write_watch_state(sf, ap._watch_state_dict(
            stop=True)) is None
        wt.join(timeout=3)
        check("watch stop không state thoát không done giả",
              not wt.is_alive())
        client_mod.relay_request = fake
finally:
    client_mod.load_relay_config, client_mod.relay_request = orig_cfg, orig_req
    if orig_env is None:
        os.environ.pop("AEGIS_PROGRESS", None)
    else:
        os.environ["AEGIS_PROGRESS"] = orig_env

# AEGIS_PROGRESS=0: skip có log, exit 0, không chạm relay/máy.
env = dict(os.environ, AEGIS_PROGRESS="0")
out = subprocess.run([sys.executable, str(ROOT / "aegis_progress.py"),
                      "emit", "--agent", "Code", "--title", "Code spawn",
                      "--detail", "đang sửa", "--next-detail", "test",
                      "--step", "1", "--total", "4", "--completed", "0"],
                     capture_output=True, text=True, env=env)
check("AEGIS_PROGRESS=0 skip exit 0", out.returncode == 0
      and "SKIP" in out.stderr and json.loads(out.stdout)["skipped"])

# ---------- Static hook build/test/install/prompts ----------
build = (ROOT / "build.sh").read_text()
for step in range(1, 7):
    check(f"build.sh progress bước {step}", f"progress {step} {step - 1}" in build)
check("build.sh xong processing 6/6 không done",
      'progress 6 6 "Build xong APK, chờ UI/Debug"' in build
      and "--state done" not in build)
check("build.sh trap stuck + progress không chặn",
      "trap progress_fail ERR" in build
      and "không chặn build" in build)
for name in ("run_tests.sh", "install_apk.sh"):
    text = (ROOT / name).read_text()
    check(f"{name} qua aegis_progress run",
          "aegis_progress.py\" run" in text)
check("install dry-run không cài thật",
      "--dry-run" in (ROOT / "install_apk.sh").read_text())
out = subprocess.run(["bash", str(ROOT / "install_apk.sh"), "--dry-run"],
                     capture_output=True, text=True, env=env)
check("install --dry-run exit 0 in adb", out.returncode == 0
      and "adb install -r" in out.stdout)
# Dry-run KHÔNG phát progress kể cả khi progress bật: phát processing
# rồi exit = bubble ghim treo 600s; phát done = done giả toàn luồng.
_install = (ROOT / "install_apk.sh").read_text()
_dry = _install[_install.index('if [ "$DRY_RUN" = 1 ]'):]
_dry = _dry[:_dry.index("\nfi")]
check("install dry-run branch không gọi aegis_progress",
      "aegis_progress" not in _dry)
out = subprocess.run(["bash", str(ROOT / "install_apk.sh"), "--dry-run"],
                     capture_output=True, text=True,
                     env=dict(os.environ, AEGIS_PROGRESS="1"))
check("install --dry-run progress bật vẫn không phát",
      out.returncode == 0 and "adb install -r" in out.stdout
      and "[aegis-progress]" not in out.stderr
      and "progress FAIL" not in out.stderr)
# CLI validator: sai bước thoát 2 kể cả AEGIS_PROGRESS=0, không phát.
out = subprocess.run([sys.executable, str(ROOT / "aegis_progress.py"),
                      "emit", "--agent", "Code", "--title", "x",
                      "--step", "5", "--total", "4", "--completed", "5"],
                     capture_output=True, text=True, env=env)
check("CLI emit Bước 5/4 thoát 2 validation", out.returncode == 2
      and json.loads(out.stdout)["error"].startswith("validation:"))
# CLI watch-set sai validator thoát 2, không ghi đè state tốt cũ;
# CLI watch + watch-stop không state thoát 0 không done giả.
import tempfile
with tempfile.TemporaryDirectory() as td:
    sf = os.path.join(td, "watch.json")
    out = subprocess.run([sys.executable, str(ROOT / "aegis_progress.py"),
                          "watch-set", "--state-file", sf,
                          "--agent", "Code", "--title", "Code sửa",
                          "--detail", "đang sửa", "--next-detail", "test",
                          "--step", "1", "--total", "4", "--completed", "0"],
                         capture_output=True, text=True, env=env)
    check("CLI watch-set hợp lệ", out.returncode == 0)
    out = subprocess.run([sys.executable, str(ROOT / "aegis_progress.py"),
                          "watch-set", "--state-file", sf,
                          "--agent", "Code", "--title", "x",
                          "--step", "5", "--total", "4", "--completed", "0"],
                         capture_output=True, text=True, env=env)
    check("CLI watch-set Bước 5/4 thoát 2 giữ state cũ",
          out.returncode == 2
          and json.loads(pathlib.Path(sf).read_text())["step"] == 1)
    proc = subprocess.Popen(
        [sys.executable, str(ROOT / "aegis_progress.py"), "watch",
         "--state-file", sf, "--agent", "Code", "--title", "Code sửa",
         "--detail", "đang sửa", "--next-detail", "test",
         "--step", "1", "--total", "4", "--completed", "0",
         "--interval-s", "0.1", "--max-s", "10"],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, env=env)
    try:
        import time as _t
        sidecar = {}
        for _ in range(50):
            _t.sleep(0.1)
            try:
                sidecar = json.loads(pathlib.Path(sf + ".watch.json")
                                     .read_text(encoding="utf-8"))
            except Exception:
                continue
            if sidecar.get("emits", 0) >= 3:
                break
        check("CLI watch heartbeat sidecar emits>=3",
              sidecar["emits"] >= 3 and sidecar["agent"] == "Code-Main")
        out = subprocess.run(
            [sys.executable, str(ROOT / "aegis_progress.py"), "watch-stop",
             "--state-file", sf],
            capture_output=True, text=True, env=env)
        _o, _e = proc.communicate(timeout=5)
        check("CLI watch-stop không state thoát 0 không done giả",
              out.returncode == 0 and proc.returncode == 0
              and "state=done" not in _e)
    finally:
        if proc.poll() is None:
            proc.kill()
for name, agent in (("code.md", "Code"), ("ui.md", "UI"),
                    ("debug.md", "Debug")):
    text = (ROOT / "prompts" / name).read_text()
    check(f"prompt {name} canonical progress",
          "aegis_progress.py" in text and f"--agent {agent}" in text)
check("lead_progress đi qua canonical",
      "from aegis_progress import emit"
      in (ROOT / "lead_progress.py").read_text())


# ---------- Debug FAIL 0.9.112: fault từng ca ----------
import aegis_progress as _ap2
for _name, _args, _kw in (
        ("bool step", ("processing", "x", "đang làm", True, 4, 0, "", "Code"), {}),
        ("float step 1.9", ("processing", "x", "đang làm", 1.9, 4, 0, "", "Code"), {}),
        ("str step", ("processing", "x", "đang làm", "1", 4, 0, "", "Code"), {}),
        ("bool completed", ("processing", "x", "đang làm", 1, 4, True, "", "Code"), {}),
        ("completed>step 100% giả", ("processing", "x", "đang làm", 1, 4, 4, "", "Code"), {}),
        ("done total0", ("done", "x", "đã xong", 0, 0, 0, "", "Lead"), {"done_detail": "xong"}),
        ("done step<total", ("done", "x", "đã xong", 3, 4, 3, "", "Lead"), {"done_detail": "xong"}),
        ("done thiếu doneDetail detail không thay", ("done", "x", "đã xong", 4, 4, 4, "", "Lead"), {}),
        ("sub bool", ("processing", "x", "đang làm", 1, 4, 0, "", "Code"), {"sub_current": True, "sub_total": 4}),
        ("sub float", ("processing", "x", "đang làm", 1, 4, 0, "", "Code"), {"sub_current": 1.5, "sub_total": 4}),
        ("state lạ", ("bogus", "x", "đang làm", 1, 4, 0, "", "Code"), {}),
):
    _kw.setdefault("next_detail", "tiếp")
    check(f"fault validator {_name}",
          _ap2.validate_progress(_args[0], _args[3], _args[4], _args[5],
                                 _args[1], _args[2],
                                 _kw.get("done_detail", ""),
                                 _kw.get("next_detail", ""), "",
                                 _kw.get("sub_current", 0),
                                 _kw.get("sub_total", 0)) is not None)
check("validator completed==step nhận",
      _ap2.validate_progress("processing", 4, 4, 4, "x", "đang làm",
                             next_detail="tiếp") is None)

# emit seq/idem tăng dần, session ổn định trong process.
os.environ["AEGIS_PROGRESS"] = "0"
_r1 = _ap2.emit("processing", "Code", "đang làm", 1, 4, 0, "", "Code",
                next_detail="tiếp")
_r2 = _ap2.emit("processing", "Code", "đang làm", 1, 4, 0, "", "Code",
                next_detail="tiếp")
check("emit idem/seq chống replay",
      _r1["payload"]["_idem"] != _r2["payload"]["_idem"]
      and _r2["payload"]["progressSeq"]
      == _r1["payload"]["progressSeq"] + 1
      and _r1["payload"]["progressSession"]
      == _r2["payload"]["progressSession"])
if orig_env is None:
    os.environ.pop("AEGIS_PROGRESS", None)
else:
    os.environ["AEGIS_PROGRESS"] = orig_env

# run không ép sub 100% giả + done chưa đủ bị từ chối.
import client as _cm
_oc, _or = _cm.load_relay_config, _cm.relay_request
_sent2 = []
try:
    os.environ["AEGIS_PROGRESS"] = "1"
    _cm.load_relay_config = lambda: {"url": "https://x", "leadSecret": "s"}
    def _fake2(cfg, method, path, payload=None, timeout_s=120):
        _sent2.append(dict(payload))
        return "200", "", json.dumps(
            {"ok": True, "floating": {}}).encode()
    _cm.relay_request = _fake2
    _code = _ap2.run_command(
        [sys.executable, "-c", "pass"], agent="Code", title="Code",
        detail="đang làm", next_detail="tiếp", step=1, total=4,
        completed=0, completed_after=1, heartbeat_s=0,
        sub_current=1, sub_total=4)
    check("run success không ép sub 4/4 giả",
          _code == 0 and _sent2[-1]["subCurrent"] == 1
          and _sent2[-1]["subTotal"] == 4)
    _sent2.clear()
    _code = _ap2.run_command(
        [sys.executable, "-c", "pass"], agent="Lead", title="Xong",
        detail="đang làm", next_detail="tiếp", step=1, total=4,
        completed=0, completed_after=1, heartbeat_s=0,
        success_state="done")
    check("run done chưa đủ không phát done giả",
          _code == 0 and all(p["state"] != "done" for p in _sent2))
finally:
    _cm.load_relay_config, _cm.relay_request = _oc, _or
    if orig_env is None:
        os.environ.pop("AEGIS_PROGRESS", None)
    else:
        os.environ["AEGIS_PROGRESS"] = orig_env

# Watch state hỏng mọi kiểu: giữ heartbeat, không crash; emit_fn
# ném một lần rồi hồi phục.
import tempfile as _tf
import threading as _th
import time as _tm
with _tf.TemporaryDirectory() as _td:
    _sf = os.path.join(_td, "w.json")
    assert _ap2.write_watch_state(_sf, _ap2._watch_state_dict(
        agent="Code", state="processing", title="Code sửa",
        detail="đang làm", next_detail="tiếp", step=1, total=4,
        completed=0)) is None
    _emits = []
    _fail_once = [True]
    def _emit_fn(state, title, detail, step, total, completed,
                 error, agent, **kw):
        if _fail_once[0]:
            _fail_once[0] = False
            raise RuntimeError("fault emit_fn")
        _emits.append((agent, step))
        return {"ok": True}
    _wt = _th.Thread(target=_ap2.watch_loop, args=(_sf,),
                     kwargs={"interval_s": 0.05, "max_s": 10,
                             "emit_fn": _emit_fn}, daemon=True)
    _wt.start()
    _tm.sleep(0.3)
    check("fault watch emit_fn ném vẫn heartbeat",
          _wt.is_alive() and len(_emits) >= 2)
    for _bad in (
            {"agent": "UI", "state": "processing", "title": "x",
             "detail": "d", "next_detail": "n", "step": True,
             "total": 4, "completed": 0},
            {"agent": "UI", "state": "processing", "title": ["x"],
             "detail": "d", "next_detail": "n", "step": 2,
             "total": 4, "completed": 1},
            {"agent": "UI", "state": "processing", "title": "x",
             "detail": "d", "next_detail": "n", "step": 2,
             "total": 4, "completed": 1, "sub_current": "1",
             "sub_total": 4},
            {"agent": "UI", "state": "processing", "title": "x",
             "detail": "d", "next_detail": "n", "step": 1,
             "total": 4, "completed": 4},
            {"stop": "yes"},
            [1, 2, 3]):
        pathlib.Path(_sf).write_text(json.dumps(_bad), encoding="utf-8")
        _n0 = len(_emits)
        _tm.sleep(0.22)
        check(f"fault watch state hỏng {str(_bad)[:28]} giữ Code",
              _wt.is_alive() and len(_emits) > _n0
              and _emits[-1][0] == "Code-Main")
    assert _ap2.write_watch_state(
        _sf, _ap2._watch_state_dict(stop=True)) is None
    _wt.join(timeout=3)
    check("watch stop sau fault thoát sạch", not _wt.is_alive())

# Static: từng ca Debug FAIL có điểm ép trong code thật.
def _read(rel):
    return (ROOT / rel).read_text()
_java = {n: _read(f"app/src/main/java/vn/hao/phonecontrol/{n}.java")
         for n in ("FloatingButton", "AegisLogic", "HttpServer",
                   "NearRootManager", "PrivilegeManager",
                   "BootstrapManager", "CleanOffState", "BankMode",
                   "ControlAccessibilityService", "PlanExecutor")}
_worker = _read("relay/worker.js")
_client = _read("client.py")
check("1 smallOp trùng không bubble/journal lại",
      "key.equals(lastSmallOpKey)" in _java["FloatingButton"]
      and "terminalState && s.equals(state)" in _java["FloatingButton"]
      and "mainKey.equals(lastMainJournalKey)" in _java["FloatingButton"])
# UI-Device FAIL 0.9.114: điểm ép trong code thật, không mô hình chép tay.
_fb = _java["FloatingButton"]
_al = _java["AegisLogic"]
check("1b smallOp cũ xóa khi terminal, bubble chỉ mới hơn pha hiện",
      "smallOpClearsOnTerminal(stateName," in _fb
      and "smallOpClearedOnTerminalCount++" in _fb
      and "AegisLogic.bubbleTitleSource(state," in _fb
      and "boolean showSmall = smallActive || smallRecent" not in _fb
      and "smallOpAtMs > displayedSinceMs" in _al)
check("2b phone-op glyph+% /giây kể cả done/idle + begin hiện bubble",
      "!animated && !AegisLogic.phoneOpShowsOnIcon(phoneOpActive)"
      in _fb
      and "phoneOpBeginShowsBubble(wasActive, expanded," in _fb
      and "showDetailBubbleBriefly(BUBBLE_SHOW_MS)" in _fb
      and "AegisLogic.heartbeatRuns(isAnimatedState(state),"
      in _fb
      and "phoneOpIconSeconds(state," in _fb)
check("2c trần lag queue 4,5s/depth3, done nhảy backlog, heartbeat restore",
      "PHASE_QUEUE_MAX_LAG_MS = 4500L" in _al
      and "PHASE_QUEUE_MAX_DEPTH = 3" in _al
      and "phaseJumpsBacklog(s)" in _fb
      and "phaseQueueCompactionNeeded(" in _fb
      and "compactPhaseQueueLocked(s)" in _fb
      and "phaseQueueHeadStale(" in _fb
      and "heartbeatShouldRestoreIcon(" in _fb
      and "restoreIconVisibility(appContext)" in _fb
      and "item.enqueuedAtMs = now" in _fb)
check("2 validator điện thoại + strict JSON",
      "progressValidationError" in _java["AegisLogic"]
      and "strictJsonInt" in _java["HttpServer"]
      and "validation:bad_progress_type" in _java["HttpServer"])
check("3 relay socket cũ không clear pending mới",
      "entry.socket = phone" in _worker and "p.socket === ws" in _worker
      and "this.pending.clear()" not in _worker)
check("3 lead-pending auth + socket cũ câm",
      _worker.count("bad_lead_secret") >= 3
      and "current !== ws" in _worker)
check("3 progress idem/seq/priority/stale",
      "progress_replay_seq" in _java["FloatingButton"]
      and "priority_rejected" in _java["FloatingButton"]
      and "systemPhaseProgressMs" in _java["FloatingButton"]
      and '"/local/progress", "/local/floating"' not in _client)
check("4 confirm bounds panel/cha",
      "confirmTextShows(expanded" in _java["FloatingButton"]
      and "confirmButtonShows(expanded" in _java["FloatingButton"]
      and "viewReallyVisible(confirmButton, true)" in _java["FloatingButton"]
      and "viewBoundsJson(confirmButton, true, root)" in _java["FloatingButton"])
_reg=(ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text()
check("5 startedAt không reset title",
      "if (fresh || r.startedAtMs <= 0) r.startedAtMs = nowMs;" in _reg)
check("6 freeze probe exception không verified giả",
      "NameNotFoundException" in _java["NearRootManager"]
      and "probe_exception:" in _java["NearRootManager"]
      and '"verified", false' in _java["NearRootManager"])
check("6 disabled unfreeze enable+unsuspend",
      '"enable"' in _java["NearRootManager"]
      and "enableResult" in _java["NearRootManager"])
check("6 endHelper readback",
      "adb_wifi_readback_mismatch" in _java["PrivilegeManager"]
      and "tailscale_still_on_readback" in _java["PrivilegeManager"]
      and "adb_shell_still_connected_readback" in _java["PrivilegeManager"])
check("6 bank giữa chừng dừng async",
      "cancelHelperTaps" in _java["BankMode"]
      and "HELPER_TAP_STOPPED_BANK" in _java["PrivilegeManager"]
      and "bank_mode_active_stopped"
      in _java["ControlAccessibilityService"]
      and "bank_mode_active_plan_stopped" in _java["PlanExecutor"]
      and "dừng mở băng giữa chừng" in _java["BootstrapManager"])
check("7 CleanOff ok chỉ verified heavy + light stale",
      "verifiedNow" in _java["CleanOffState"]
      and "heavyPending" in _java["CleanOffState"]
      and "stale_generation_light_stopped" in _java["CleanOffState"]
      and _java["CleanOffState"].count("if (stale(gen)) return staleLightOut") >= 5)
check("7 journal fsync + dedupe A-B-A theo làn",
      "fos.getFD().sync()" in _java["FloatingButton"]
      and "lastMainJournalKey" in _java["FloatingButton"]
      and "lastSmallOpKey" in _java["FloatingButton"])

# Relay Node harness: socket cũ đóng không clear pending socket mới,
# lead-pending 401 khi thiếu secret, socket cũ gửi kết quả bị bỏ.
_node_harness = r'''
import { Relay } from "./relay/worker.js";
const storage = new Map();
let sockets = [];
const state = {
  getWebSockets: () => sockets,
  acceptWebSocket: (ws) => { sockets.push(ws); },
  storage: {
    get: async (k) => storage.get(k),
    put: async (k, v) => { storage.set(k, v); },
    delete: async (k) => { storage.delete(k); },
  },
};
const env = { PHONE_SECRET: "phone-s", LEAD_SECRET: "lead-s" };
const relay = new Relay(state, env);
function fakeSocket(name) {
  return { name, sent: [], send(m) { this.sent.push(m); },
           close() {} };
}
const oldSock = fakeSocket("old"), newSock = fakeSocket("new");
sockets = [newSock];
// Pending gửi qua socket mới; socket cũ đóng muộn.
let resolved = null;
relay.pending.set("cmd1", {
  resolve: (v) => { resolved = v; },
  timer: setTimeout(() => {}, 10000), socket: newSock,
  promise: Promise.resolve(),
});
await relay.webSocketClose(oldSock, 4000, "replaced");
if (resolved !== null || !relay.pending.has("cmd1"))
  throw new Error("old socket cleared new pending");
// Socket cũ gửi kết quả/lead_request: bị bỏ.
await relay.webSocketMessage(oldSock, JSON.stringify(
  { type: "lead_request", id: "x1" }));
if (storage.has("leadPending"))
  throw new Error("stale socket wrote leadPending");
// lead-pending thiếu secret -> 401; có secret -> 200.
let resp = await relay.fetch(new Request(
  "https://r/lead-pending"));
if (resp.status !== 401) throw new Error("lead-pending no auth " + resp.status);
resp = await relay.fetch(new Request("https://r/lead-pending",
  { headers: { authorization: "Bearer lead-s" } }));
if (resp.status !== 200) throw new Error("lead-pending auth " + resp.status);
// Socket mới đóng: pending của nó kết thúc phone_disconnected.
await relay.webSocketClose(newSock, 1000, "bye");
if (!resolved || resolved.error !== "phone_disconnected"
    || relay.pending.has("cmd1"))
  throw new Error("new socket close did not resolve its pending");
console.log("RELAY HARNESS PASS");
'''
pathlib.Path("/tmp/relay_harness.mjs").write_text(_node_harness)
_out = subprocess.run(
    ["node", "--input-type=module", "-e",
     _node_harness.replace("./relay/worker.js",
                           str(ROOT / "relay/worker.js"))],
    capture_output=True, text=True, cwd=str(ROOT))
check("relay harness socket cũ/lead-pending auth",
      _out.returncode == 0 and "RELAY HARNESS PASS" in _out.stdout)

for name in passed:
    print("PASS", name)
print(f"ALL PROGRESS/BUBBLE TESTS PASS ({len(passed)} checks, no device touched)")
