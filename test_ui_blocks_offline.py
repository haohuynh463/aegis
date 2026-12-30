#!/usr/bin/env python3
"""UI-Emulator offline static test (KHÔNG chạm máy/relay/mạng).

Khóa 4 điểm giao diện 30/12/2026 trong FloatingButton.java:
1. Hộp thoại tách khối Đang làm (màu pha) / Sắp làm (mờ), tiêu đề
   ai làm + nhiệm vụ, meta ai thao tác máy + bước/%/giây, bỏ Đã xong,
   chữ wrap không ellipsis/maxLines.
2. Tab Helper đủ 14 dòng checklist cùng nguồn MainActivity
   (BootstrapManager.status().components), trạng thái thật.
3. Thẻ xác nhận: 1 nút trọn hàng hoặc 2 nút 50/50 cao 48dp, thẻ
   lựa chọn ẩn Xác nhận/Hủy (không nút thừa/chồng).
4. Một icon duy nhất: done giữ 4,5s rồi về sẵn sàng, processing sau
   done khôi phục VISIBLE, không kẹt GONE.
Chạy: python3 test_ui_blocks_offline.py ; exit 0 = đạt.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SRC = ROOT / "app/src/main/java/vn/hao/phonecontrol"
FB = (SRC / "FloatingButton.java").read_text(encoding="utf-8")
AL = (SRC / "AegisLogic.java").read_text(encoding="utf-8")
BM = (SRC / "BootstrapManager.java").read_text(encoding="utf-8")
MA = (SRC / "MainActivity.java").read_text(encoding="utf-8")
results = []


def check(name, cond, detail=""):
    results.append((name, bool(cond)))
    print(("PASS" if cond else "FAIL"), name, detail)


def segment(src, start, end):
    i = src.index(start)
    return src[i:src.index(end, i)]


# Chống cắt cụt file (sự cố -1943 dòng): marker + kích thước sàn.
check("file:khong-cat-cut",
      len(FB.encode()) > 300000 and "bubbleVisibleAt" in FB
      and FB.count("phoneOpBegin") >= 3,
      f"FloatingButton {len(FB.encode())} bytes")

# --- 1. Hộp thoại Đang/Sắp tách màu ---
ub = segment(FB, "private static void updateDetailBubble()",
             "private static int screenWidth")
check("bubble:khoi-dang-mau-pha",
      '"Đang làm: " + doing' in ub and "nowBg" in ub
      and "Color.argb(46, Color.red(color)" in ub)
check("bubble:khoi-sap-mo-rieng",
      '"Sắp làm: " + AegisLogic.friendlyErrorVi(' in ub
      and "systemPhaseNextDetail" in ub and "detailNext" in ub
      and "Color.argb(22, 148, 163, 184)" in ub
      and "Color.rgb(148,163,184)" in FB)
check("bubble:bo-da-xong", "Đã xong:" not in ub and "doneDetail" not in ub)
check("bubble:tieu-de-ai-lam-nhiem-vu",
      '"AI đang làm: "' in ub
      and '"Đang làm: " + doing' in ub
      and '"Sắp làm: "' in ub
      and "agentVi(state)" in ub and "smallOpAgent" in ub)
check("bubble:meta-ai-thao-tac-may-buoc-phantram-giay",
      '"Thao tác máy: " + smallOpAgent' in ub
      and "metaText(" in ub and "progressPercent" in FB)
check("bubble:chu-wrap-khong-cat",
      "detailText.setEllipsize(null)" in FB
      and "detailNext.setEllipsize(null)" in FB
      and "detailTitle.setMaxLines" not in FB
      and "detailText.setMaxLines" not in FB
      and "detailNext.setMaxLines" not in FB)
check("bubble:khong-chan-cam-ung",
      "FLAG_NOT_TOUCHABLE" in FB or "bubbleRoot.setClickable(false)" in FB)

# --- 2. Helper 14 dòng khớp MainActivity ---
rh = segment(FB, "private static void refreshHelperPanel()",
             "private static String helperStateVi")
check("helper:cung-nguon-mainactivity",
      "BootstrapManager.reconcileChecklist(ctx)" in rh
      and 'optJSONArray("components")' in rh
      and "HelperStatus.snapshot(ctx)" not in rh
      and 'optJSONArray("components")' in MA)
comp_ids = re.findall(r'COMPONENTS\.put\("([a-z_]+)"', BM)
check("helper:du-14-dong", len(comp_ids) == 14, f"{len(comp_ids)} {comp_ids}")
check("helper:header-dem-dong-that",
      '"Helper / tác vụ (" + rows.length()' in FB
      and '"helperChecklistRows", helperPanelRows.length()' in FB)
for state, vi in [("ready", "Đã bật"), ("starting", "Đang bật"),
                  ("stopping", "Đang tắt"), ("not_needed", "Chờ nhu cầu"),
                  ("blocked", "Kẹt"), ("degraded", "Chưa kiểm chứng")]:
    check(f"helper:nhan-{state}",
          f'"{state}".equals(state)) return "{vi}"' in FB
          or f'"{state}".equals(state)' in FB and vi in FB)

# --- 3. Thẻ xác nhận ---
uc = segment(FB, "private static void updateConfirmVisibility()",
             "private static void updateCancelVisibility()")
check("confirm:the-lua-chon-an-xacnhan-huy",
      "boolean showConfirm = card == null" in uc
      and "boolean showCancel = expanded && card == null" in uc)
check("confirm:1-tron-hang-2-5050-48dp",
      "AegisLogic.confirmLayout(" in uc
      and uc.count("dp(confirmButton.getContext(), 48)") >= 1
      and "dp(cancelButton.getContext(), 48)" in uc)
check("confirm:lua-chon-hang-doi-48dp",
      "i % 2 == 0" in uc and "dp(appContext, 48), 1f" in uc
      and "MATCH_PARENT,\n                                        dp(appContext, 48))" in uc
      and "setMinHeight(dp(appContext, 52))" not in uc)
check("confirm:lua-chon-chu-wrap",
      "b.setSingleLine(false)" in uc and "b.setEllipsize(null)" in uc)
cb = segment(FB, "private static View choiceButton(int index)",
             "private static void updateConfirmVisibility()")
check("confirm:choiceButton-phang-hang-con",
      "instanceof LinearLayout" in cb)

# --- 4. Một icon, done -> sẵn sàng, processing sau done hiện lại ---
ap = segment(FB, "private static void applyPhaseLocked(QueuedPhase item)",
             "private static void scheduleAutoIdle")
check("icon:apply-khoi-phuc-visible",
      "root.setVisibility(View.VISIBLE); root.setAlpha(1f)" in ap
      and "circle.setVisibility(View.VISIBLE)" in ap
      and "orbView.setVisibility(View.VISIBLE)" in ap
      and "iconBlocked" in ap)
check("icon:done-giu-4500-roi-idle",
      "DONE_MIN_HOLD_MS = 4500L" in AL
      and "autoIdleDelayMs" in ap
      and "scheduleAutoIdle" in ap)
check("icon:mot-icon-duy-nhat",
      '"singleIconPolicy"' in FB and "orphanRoot" in FB
      and FB.count("new OrbView(base)") == 2)  # icon chính + statusOrb panel

passed = sum(1 for _, ok in results if ok)
print(f"SUMMARY {passed}/{len(results)}")
sys.exit(0 if passed == len(results) else 1)
