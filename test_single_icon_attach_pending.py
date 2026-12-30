#!/usr/bin/env python3
"""Regression 14:21 30/12/2026: 2 icon/2 bubble lúc Bật Aegis.

Root cause: ensureVisible thấy root vừa addView chưa kịp
isAttachedToWindow (attach bất đồng bộ), tưởng rớt cửa sổ, null
tham chiếu rồi attach root+bubble thứ hai (FLOATING_ON hai lần
cách nhau 16ms). Test này khóa: attach-pending grace, detach qua
sweepOrphan cả root+bubble, không null root trực tiếp trong
ensureVisible, Bootstrap dedupe degraded/error lặp.
Chỉ đọc source, không chạm điện thoại/relay.
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
FB = (ROOT / "app/src/main/java/vn/hao/phonecontrol/FloatingButton.java").read_text(encoding="utf-8")
BM = (ROOT / "app/src/main/java/vn/hao/phonecontrol/BootstrapManager.java").read_text(encoding="utf-8")
results = []


def check(name, cond):
    results.append(bool(cond))
    print(("PASS" if cond else "FAIL"), name)


def segment(src, start, end):
    i = src.index(start)
    return src[i:src.index(end, i)]


ensure = segment(FB, "public static void ensureVisible",
                 "public static String state()")
check("attach-pending grace giữ root", "attach_pending_keep_root" in ensure
      and "attachPendingSinceMs" in ensure)
check("ensureVisible không null root trực tiếp", "root = null" not in ensure)
check("root rớt đi qua detach", "reattach_detached_root_via_detach" in ensure)
attach = segment(FB, "private static void attach(Context ctx)",
                 "private static void activateIdle")
check("attach đặt pending trước addView",
      attach.index("attachPendingSinceMs = System.currentTimeMillis()")
      < attach.index("wm.addView(container, params)"))
check("onAttached xóa pending đúng root",
      "if (root == v) attachPendingSinceMs = 0" in attach)
check("attach quét orphan root+bubble",
      "sweepOrphan(orphanRoot)" in attach
      and "sweepOrphan(orphanBubbleRoot)" in attach)
detach = segment(FB, "private static void detach()",
                 "private static final class AfkSlideView")
check("detach sweep bubble + giữ orphan",
      "sweepOrphan(bubbleRoot)" in detach
      and "orphanBubbleRoot = bubbleRoot" in detach)
check("status expose orphan/pending",
      '"attachPending"' in FB and '"orphanRootAttached"' in FB
      and '"orphanBubbleAttached"' in FB)
mark = segment(BM, "private static void mark(", "recomputePhase();")
check("Bootstrap dedupe degraded/error lặp",
      '"degraded".equals(state)' in mark.split("comp.state = state;")[0]
      and '"error".equals(state)' in mark.split("comp.state = state;")[0])

AL = (ROOT / "app/src/main/java/vn/hao/phonecontrol/AegisLogic.java").read_text(encoding="utf-8")
check("active window 360s checkpoint+grace", "AGENT_ACTIVE_MS = 360000L" in AL)
check("stale khung riêng tách Đang làm",
      "detailStale.setText(\"Dữ kiện cũ" in FB
      and 'detailText.setText("Dữ kiện cũ' not in FB)
check("hoãn đổi owner khi panel mở/thao tác + cooldown",
      "expanded || phoneOpActive" in FB and '!"idle".equals(state)' in FB and "lastOwnerSwitchMs" in FB)
event_if_idle = segment(FB, "public static synchronized long eventIfIdle",
                        "private static long defaultTimeout")
check("done/cancelled giữ không bị helper cướp pha",
      '"done".equals(state)' not in event_if_idle
      and '"cancelled".equals(state)' not in event_if_idle)
relay = segment(FB, "public static synchronized void noteRelayReconnected",
                "private static void showDetailBubbleBriefly()")
check("relay nối lại không đè done/cancelled",
      '"done".equals(state)' not in relay
      and '"cancelled".equals(state)' not in relay)
check("reattach khôi phục bubble đang hiện",
      "main.post(FloatingButton::updateDetailBubble)" in attach)
emu = (ROOT / "scripts/emulator-ui.sh").read_text(encoding="utf-8")
check("emulator poll 0,25s trong cửa sổ done 4,5s",
      "time.sleep(0.25)" in emu and "wait {name}" in emu)
check("bubble window width tường minh không WRAP đo 0 ở done",
      "bubbleParams.width = bubbleW" in FB)
print(f"{sum(results)}/{len(results)} đạt")
sys.exit(0 if all(results) else 1)
