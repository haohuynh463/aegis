#!/usr/bin/env python3
"""Regression 0.9.118 (Code-Main, offline, không chạm máy):

1) Icon bị HyperOS ẩn ở Tùy chọn nhà phát triển: status báo
   systemHidden/visible=false thật, log/bubble ghi rõ, thoát ra
   hiện lại + emit; không đổi overlay type/lách chính sách.
2) Bubble chữ ma + mã lỗi thô: dọn text cũ + invalidate trước khi
   vẽ pha mới; bubble/panel/journal hiện câu thân thiện, mã thô
   chỉ ở status/log.
Logic thuần (heuristic dev-options, friendlyErrorVi) test JVM ở
tests/AegisLogicTest.java; file này khóa wiring nguồn.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent
FB = (ROOT / "app/src/main/java/vn/hao/phonecontrol/FloatingButton.java").read_text()
LOGIC = (ROOT / "app/src/main/java/vn/hao/phonecontrol/AegisLogic.java").read_text()
A11Y = (ROOT / "app/src/main/java/vn/hao/phonecontrol/ControlAccessibilityService.java").read_text()
HELPER = (ROOT / "app/src/main/java/vn/hao/phonecontrol/HelperStatus.java").read_text()
BUILD = (ROOT / "build.sh").read_text()

fails = []


def check(name, cond):
    print(("PASS " if cond else "FAIL ") + name)
    if not cond:
        fails.append(name)


# --- 1) systemHidden wiring ---
check("version 0.9.118/142", '--version-name "0.9.118"' in BUILD
      and "--version-code 142" in BUILD)
check("a11y forward foreground package+class",
      "TYPE_WINDOW_STATE_CHANGED" in A11Y
      and "noteForegroundWindow" in A11Y
      and "event.getClassName()" in A11Y)
check("status systemHidden/reason/foregroundClass",
      '"systemHidden"' in FB and '"systemHiddenReason"' in FB
      and '"foregroundClass"' in FB)
check("visible=false khi systemHidden",
      "&& !systemHidden" in FB.split("public static boolean isVisible()")[1][:400])
check("bounds/bubble thật khi systemHidden",
      "hiddenForCommand || systemHidden" in FB)
check("vào dev-options log+journal rõ bị hệ thống ẩn",
      "ICON_SYSTEM_HIDDEN" in FB
      and "SYSTEM_HIDDEN_LABEL_VI" in FB)
check("thoát dev-options hiện lại + emit",
      "ICON_SYSTEM_SHOWN" in FB
      and "SYSTEM_SHOWN_LABEL_VI" in FB
      and "restoreIconVisibility(base)" in FB)
check("không reattach/repair chống hệ thống khi ẩn",
      "system_hidden_dev_options_no_reattach" in FB
      and "system_hidden_no_repair" in FB)
check("heuristic settings+Development/Developer",
      "isDevOptionsForeground" in LOGIC
      and '"development"' in LOGIC and '"developer"' in LOGIC)
# Không đổi overlay type bừa trong vòng này: không thêm type mới.
check("không thêm overlay type mới",
      "TYPE_SYSTEM_OVERLAY" not in FB
      and "TYPE_PHONE" not in FB)

# --- 2) bubble chữ ma + mã lỗi thô ---
check("clearBubbleText dọn text+invalidate",
      "private static void clearBubbleText()" in FB
      and 'v.setText("")' in FB and "v.invalidate()" in FB)
upd = FB.split("private static void updateDetailBubble()")[1][:6000]
check("updateDetailBubble dọn trước vẽ + dọn khi ẩn",
      upd.count("clearBubbleText()") >= 2)
check("bubble meta friendly, không smallOpError thô",
      "friendlyErrorVi(smallOpError)" in FB
      and '" · lỗi: " + smallOpError' not in FB)
check("metaText/journal/helper friendly",
      "friendlyErrorVi(errorLabel)" in FB
      and "friendlyErrorVi(\n                        e.optString(\"errorVi\"))" in FB
      and FB.count("friendlyErrorVi(") >= 6)
check("helper panel friendly + errorRaw giữ status",
      "friendlyErrorVi(lastError)" in HELPER
      and '"errorRaw"' in HELPER)
check("status giữ mã thô + bản thân thiện",
      '"smallOpError", smallOpError' in FB
      and '"smallOpErrorVi"' in FB and '"errorFriendlyVi"' in FB)
check("friendly map freeze/certificate/pairing",
      "freeze_failed" in LOGIC and "certificateexception" in LOGIC
      and "adb_pairing_required" in LOGIC
      and "mã 6 số" in LOGIC)


# --- 3) Nhật ký mở panel cuộn dòng mới nhất ---
check("scrollJournalToLatestOnOpen wiring expand+tab",
      "scrollJournalToLatestOnOpen()" in FB
      and FB.count("scrollJournalToLatestOnOpen();") >= 2)
check("scroll-on-open gate lịch sử 5s + post layout",
      "journalScrollToLatestOnOpen" in LOGIC
      and "jScroll.post" in FB
      and "fullScroll(View.FOCUS_DOWN)" in FB)
check("status journal scroll evidence",
      '"journalScrollY"' in FB and '"journalScrolledAway"' in FB)

if fails:
    print(f"FAIL {len(fails)}: {fails}")
    sys.exit(1)
print("ALL 0.9.118 SYSTEM-HIDDEN/BUBBLE TESTS PASS")
