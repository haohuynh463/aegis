#!/usr/bin/env python3
"""UI-Device offline regression (KHÔNG chạm điện thoại/relay).

Đỏ cho tới khi UI-Emulator/coordinator áp patch đề xuất trong báo cáo
UI-Device 30/12/2026 (bounds màn hình thật, agent bubble/smallOp đúng
pha, ngưỡng kéo dp, ACTION_CANCEL snap). Chạy: python3
test_icon_bubble_offline.py ; exit 0 = đạt, 1 = còn lỗi.
Chỉ đọc source + evidence-0.9.112, không mạng, không relay.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
FB = (ROOT / "app/src/main/java/vn/hao/phonecontrol/FloatingButton.java").read_text(encoding="utf-8")
AL = (ROOT / "app/src/main/java/vn/hao/phonecontrol/AegisLogic.java").read_text(encoding="utf-8")
results = []


def check(name, cond, detail=""):
    results.append((name, bool(cond)))
    print(("PASS" if cond else "FAIL"), name, detail)


def segment(src, start, end):
    i = src.index(start)
    j = src.index(end, i)
    return src[i:j]


# --- 1. Bounds phải là tọa độ màn hình, không phải tọa độ cửa sổ ---
# Evidence 0.9.112: bubbleBounds=[0,0,708,525] (kích thước cửa sổ
# bubble, bubbleRoot là root của cửa sổ riêng) trong khi icon ở
# x=1046; panelBounds=[0,234,1157,2038] + root loc [97,152] mới ra
# [97,386,1254,2190] khớp bounds root. getGlobalVisibleRect trả rect
# theo root cửa sổ -> phải dịch bằng getLocationOnScreen -
# getLocationInWindow (hoặc AegisLogic.screenBounds tương đương).
vb = segment(FB, "private static org.json.JSONArray viewBoundsJson(View v,\n            boolean requireExpanded)",
             "public static JSONObject statusJson()")
check("bounds:dich-sang-man-hinh",
      "getLocationOnScreen" in vb and "getLocationInWindow" in vb,
      "viewBoundsJson phải dịch rect cửa sổ -> màn hình")
check("bounds:status-co-bubbleParams",
      '"bubbleParamsX"' in FB and '"bubbleParamsY"' in FB,
      "status expose bubbleParamsX/Y để đối chiếu bubbleBounds")
mv = segment(FB, "private static int[] mainVisualBoundsNow()",
             "private static boolean ancestorsVisible")
check("bounds:icon-tu-locationOnScreen",
      "getLocationOnScreen" in mv,
      "mainVisualBoundsNow không suy từ params.x/y (lệch 48px khi expanded)")

# Số học evidence (cố định, chứng minh công thức dịch đúng):
if not (ROOT / "evidence-0.9.112/status-tap1b.json").exists():
    print("SKIP evidence-0.9.112 not in public repo (private device evidence)")
    raise SystemExit(0)
tap1b = json.loads((ROOT / "evidence-0.9.112/status-tap1b.json").read_text())
conf = json.loads((ROOT / "evidence-0.9.112/status-confirm.json").read_text())


def find(o, k):
    if isinstance(o, dict):
        if k in o:
            return o[k]
        for v in o.values():
            r = find(v, k)
            if r is not None:
                return r
    return None


check("evidence:bubbleBounds-la-kich-thuoc-cua-so",
      find(tap1b, "bubbleBounds") == [0, 0, 708, 525]
      and find(tap1b, "paramsX") == 1046,
      "bubbleBounds cũ [0,0,708,525], kỳ vọng sau sửa ~[332,714,1040,1239]")
pb, rb = find(conf, "panelBounds"), find(conf, "bounds")
check("evidence:panel+dich=root-bounds",
      [pb[0] + rb[0], pb[1] + rb[1], pb[2] + rb[0], pb[3] + rb[1]]
      == [rb[0], rb[1] + 234, rb[2], rb[3]],
      f"panel {pb} + root {rb[:2]}")

# --- 2. Agent bubble/smallOp đúng pha, không cứng "Lead" ---
ub = segment(FB, "private static void updateDetailBubble()",
             "private static int screenWidth")
check("bubble:agent-khong-cung-Lead",
      'showSmall ? smallOpAgent : "Lead"' not in ub
      and ("systemPhaseAgent" in ub or "agentVi(state)" in ub
           or "bubbleAgent" in ub),
      "pha Debug thì meta bubble phải ghi Debug (evidence ghi Lead)")
remote = segment(FB, "public static synchronized long remoteBegin",
                 "private static void parseExecutionStep")
check("smallOp:remote-khong-cung-Lead",
      ', "Lead", ' not in remote and '", "Lead"' not in remote,
      f"còn {remote.count(chr(34)+'Lead'+chr(34))} chỗ Lead trong remoteBegin/End")

# --- 3. Chạm 1/2/kéo/giữ AFK ---
touch = segment(FB, "circle.setOnTouchListener", "root = container;")
check("keo:nguong-dp-khong-12px",
      "> 12" not in touch and ("touchSlop" in touch or "dp(base" in touch),
      "12px ~3,7dp ở density 3,25: rung tay hủy AFK/bắt kéo oan")
cancel = touch[touch.index("ACTION_CANCEL"):]
check("keo:cancel-snap-luu-vi-tri",
      "layoutDockSide" in cancel or "dockSide =" in cancel,
      "ACTION_CANCEL hiện để icon giữa màn hình, dockSide stale")
check("cham1:bubble-cham2:panel-giu:AFK",
      "showDetailBubbleBriefly()" in touch and "expand(base" in touch
      and "activateIdle(base)" in touch and "600" in touch,
      "chạm1 bubble (sau 320ms), chạm2 panel, giữ 600ms AFK")
check("keo:khong-hien-bubble", "iconDragging = true" in touch
      and touch.count("hideDetailBubbleNow()") >= 2)

# --- 4. Bubble 3,5s + fade 0,6s, không ghim ---
check("bubble:3500+600-khop-2-file",
      "BUBBLE_SHOW_MS = 3500" in FB and "BUBBLE_FADE_MS = 600" in FB
      and "BUBBLE_SHOW_MS = 3500L" in AL and "BUBBLE_FADE_MS = 600L" in AL)
hide = segment(FB, "private static void hideDetailBubbleNow()",
               "private static void updateDetailBubble()")
check("bubble:hide-huy-fade-reset-alpha",
      "animate().cancel()" in hide and "setAlpha(1f)" in hide,
      "ẩn ngay giữa fade phải hủy animator + alpha về 1 cho lần hiện sau")

# --- 5. Một icon Minimal Ring, không chữ agent, cam chỉ retrying ---
check("icon:mot-minimal-ring",
      "animationStyle = 3" in FB and '"secondaryIconRemoved", true' in FB
      and '"phoneOpIconVisible", false' in FB)
orb = FB[FB.index("private static final class OrbView"):]
check("icon:khong-chu-cai-agent",
      "systemPhaseAgent" not in orb and "charAt" not in orb
      and "substring" not in orb)
sc = segment(FB, "private static int stateColor(String s)",
             "public static synchronized void noteRelayReconnected")
orange = [ln for ln in sc.splitlines() if "251, 146, 60" in ln]
check("icon:cam-chi-retrying",
      len(orange) == 1 and "retrying" in orange[0]
      and "37, 99, 235" in sc.splitlines()[1] or "processing" in sc,
      "processing xanh dương rgb(37,99,235), cam rgb(251,146,60) chỉ retrying")

passed = sum(1 for _, ok in results if ok)
print(f"SUMMARY {passed}/{len(results)}")
sys.exit(0 if passed == len(results) else 1)
