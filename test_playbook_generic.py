#!/usr/bin/env python3
"""Offline contract test: playbook việc thường gặp tổng quát có tham số.

Không chạm máy thật/relay/emulator. Kiểm chứng hợp đồng an toàn trong
source PlaybookEngine/LocalAgent + case emulator đã khai trong
scripts/emulator-ui.sh:
1. Messenger đơn lẻ X/Y confirmBeforeExecute, hội thoại duy nhất.
2. Tìm/chạm chữ có tham số, verify trước/sau, chặn Wi-Fi trong
   Settings + chặn Shizuku/Hail theo package tiền cảnh.
3. Mở Cài đặt theo mục, không tap Wi-Fi.
4. Play Protect giữ kiểm chứng đọc-trước/ghi/đọc-lại.
5. Dọn rác hai pha: list_junk chỉ liệt kê, delete_confirmed_junk
   fail-closed đúng listId đã xác nhận, không đụng file cá nhân.
Chạy: python3 test_playbook_generic.py
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
PB = (ROOT / "app/src/main/java/vn/hao/phonecontrol/PlaybookEngine.java").read_text(encoding="utf-8")
LA = (ROOT / "app/src/main/java/vn/hao/phonecontrol/LocalAgent.java").read_text(encoding="utf-8")
EMU = (ROOT / "scripts/emulator-ui.sh").read_text(encoding="utf-8")
results = []


def check(name, cond, detail=""):
    results.append((name, bool(cond)))
    print(("PASS" if cond else "FAIL"), name, detail)


def seg(src, start, end):
    i = src.index(start)
    return src[i:src.index(end, i)]


# --- Thứ tự trigger: dynamics (tự mang xác nhận riêng) trước cổng
# nhạy cảm chung, phủ định trước dynamics ---
trig = seg(PB, "private static JSONObject trigger(Context ctx, String text, boolean execute,",
           "private static void captureScreenContext")
check("order:negated-truoc-dynamics",
      trig.index("boolean negated") < trig.index("dynamicMessenger(text)"))
check("order:dynamics-truoc-sensitive",
      trig.index("dynamicMessenger(text)") < trig.index("boolean sensitive")
      and trig.index("dynamicJunk(text)") < trig.index("boolean sensitive"),
      "gui tin/xoa chung không nuốt Messenger/dọn rác thành escalate")
for fn in ("dynamicPlayProtect", "dynamicMessengerAlarm", "dynamicMessenger",
           "dynamicJunk", "dynamicSettings", "dynamicTapText"):
    check(f"order:co-{fn}", f"{fn}(text)" in trig)

# --- 1. Messenger đơn lẻ ---
msg = seg(PB, "private static JSONObject dynamicMessenger(String text)",
          "private static JSONObject blockedBook")
check("messenger:id+confirm", '"messenger-send-generic"' in msg
      and '.put("confirmBeforeExecute", true)' in msg
      and "confirmDetailVi" in msg)
check("messenger:parse-quoted+colon+la",
      "quotedParts(text)" in msg and "colon" in msg and "nội dung" in msg)
check("messenger:instructions-en-confirm",
      "confirmBeforeExecute=true: never send before the user" in msg
      and "unique visible conversation" in msg)
steps = seg(PB, "private static JSONArray messengerSteps",
            "private static JSONObject dynamicMessenger")
for act in ("open_app", "assert_text", "open_conversation", "type_text"):
    check(f"messenger:step-{act}", f'step("{act}")' in steps)
check("messenger:verify-gui", '"Gửi"' in steps and '"verifyText", message' in steps)
check("messenger:khong-bao-thuc", 'f.contains("bao thuc")' in msg,
      "compound Messenger+báo thức đi đường riêng")
alarm_msg = seg(PB, "private static JSONObject dynamicMessengerAlarm",
                "private static java.util.List<String> quotedParts")
check("messenger-alarm:confirm", '.put("confirmBeforeExecute", true)' in alarm_msg)
conv = seg(PB, 'case "open_conversation": {', 'case "list_junk": case')
check("conversation:duy-nhat", "ambiguous_conversation_not_unique" in conv
      and "exactMatches != 1" in conv)

# --- 2. Tìm/chạm chữ + guard ---
tap = seg(PB, "private static JSONObject dynamicTapText",
          "private static JSONObject dynamicSettings")
check("tap:id+verify-truoc", '"tap-text-generic"' in tap
      and 'step("assert_text")' in tap and 'step("tap_text")' in tap)
check("tap:verify-sau", '"verifyText", verify' in tap)
check("tap:chan-wifi-settings", "tap-blocked-wifi-settings" in tap)
check("tap:chan-helper", "tap-blocked-helper" in tap
      and "moe.shizuku.privileged.api" in tap and "com.aistra.hail" in tap)
check("guard:tapBlockReason", "static String tapBlockReason" in LA
      and "blocked_wifi_tap_in_settings" in LA
      and "blocked_helper_package:" in LA)
check("guard:packages", 'PKG_SHIZUKU = "moe.shizuku.privileged.api"' in LA
      and 'PKG_HAIL = "com.aistra.hail"' in LA)
tap_case = seg(LA, 'case "tap_text": {', 'case "assert_text": {')
check("guard:tap-text-ap-dung", "tapBlockReason(fgPkg, text)" in tap_case
      and "screenChangedAfterTap" in tap_case)
check("guard:watch+dismiss",
      LA.count("tapBlockReason(") >= 4,
      "watch/dismiss/tap_text/open_app cùng guard")
check("guard:open-app-helper", "isBlockedHelperPackage(pkg)" in LA)
check("guard:dynamic-open-app", "isBlockedHelperPackage(pkg)" in PB
      and 'name.equals("shizuku")' in PB)

# --- 3. Cài đặt theo mục ---
st = seg(PB, "private static JSONObject dynamicSettings",
         "static String humanBytes")
check("settings:id+section", '"open-settings-section"' in st
      and '"com.android.settings"' in st and '"verifyPackage"' in st)
check("settings:verify-truoc-sau", st.count('step("assert_text")') >= 2
      and 'step("tap_text")' in st)
check("settings:chan-wifi", "settings-blocked-wifi" in st
      and "isWifiText(section)" in st)
check("settings:seed", '"open-settings"' in PB)

# --- 4. Play Protect giữ kiểm chứng ---
pp = seg(PB, "private static JSONObject dynamicPlayProtect",
         "private static JSONObject dynamicMessengerAlarm")
check("playprotect:parse-bat-tat", '"set-play-protect"' in pp
      and "package_verifier_user_consent" in pp)
exec_pp = seg(PB, 'case "set_play_protect": {', 'case "open_conversation":')
check("playprotect:doc-truoc-ghi-doc-lai",
      "before" in exec_pp and "alreadyCorrect" in exec_pp
      and "after == want" in exec_pp and "touched" in exec_pp)

# --- 5. Dọn rác hai pha ---
junk = seg(PB, "private static JSONObject dynamicJunk",
           "/** Báo thức tổng quát")
check("junk:id+list-only-phase1", '"junk-cleanup-generic"' in junk
      and 'step("list_junk")' in junk and '"junkTwoPhase"' in junk)
check("junk:scope", all(f'"{x}"' in junk for x in
      ("apk", "downloads", "cache", "log_temp")))
check("junk:instructions-en", "never delete in phase 1" in junk
      and "never touch personal photos" in junk)
run = seg(PB, "private static JSONObject run(Context ctx, JSONObject book, String text,",
          "static String stepTargetVi")
check("junk:the-xac-nhan-danh-sach", '"junk_delete"' in run
      and "needs_confirmation" in run and "listId" in run)
confirm = seg(PB, "public static JSONObject confirmPending",
              "private static void wakeLead")
check("junk:confirm-moi-xoa", '"junk_delete".equals(kind)' in confirm
      and '"delete_confirmed_junk"' in confirm
      and '.put("confirmed", true)' in confirm)
check("validate:delete-can-confirm",
      "delete_confirmed_junk_requires_confirm" in PB
      and "|list_junk|delete_confirmed_junk" in PB)

lj = seg(LA, "public static JSONObject listJunk",
         "public static JSONObject deleteConfirmedJunk")
check("list-junk:khong-xoa", ".delete()" not in lj and '"deleted", false' in lj)
check("list-junk:fail-closed-scope", "junk_scope_inaccessible" in lj)
check("list-junk:listid+expiry", "listId" in lj and "expiresAt" in lj
      and "KEY_PENDING_JUNK" in lj)
check("list-junk:emit-truoc", "eventPreserveStep" in lj)
cat = seg(LA, "static String junkCategory", "private static List<File> junkRoots")
for c in ("apk_old", "log", "temp", "cache", "large_download"):
    check(f"junk-category:{c}", f'"{c}"' in cat)
check("junk:duplicate-hash", '"duplicate"' in LA and "sha256File" in LA
      and "keptPath" in LA)
check("junk:ca-nhan-bi-loai", "isPersonalExt" in LA
      and all(f'case "{e}"' in LA for e in ("jpg", "mp4", "pdf", "docx", "zip")))
dj = seg(LA, "public static JSONObject deleteConfirmedJunk",
         "// ---------- Trạng thái")
for err in ("junk_delete_not_confirmed", "no_confirmed_junk_list",
            "junk_list_id_mismatch", "junk_list_expired",
            "junk_paths_mismatch_confirmed_list", "outside_allowed_roots",
            "personal_file_excluded", "changed_since_listing"):
    check(f"delete-junk:fail-closed-{err}", err in dj)
check("delete-junk:mot-lan-dung", dj.index("remove(KEY_PENDING_JUNK)")
      < dj.index("f.delete()"))
check("delete-junk:emit-truoc", "eventPreserveStep" in dj)
check("junk:khong-can-tro-nang",
      LA.index('if ("list_junk".equals(action))')
      < LA.index("accessibility_not_connected"))

# --- Icon/bước trước thao tác: run() emit step trước executeStep ---
check("icon:emit-truoc-step",
      run.index("FloatingButton.event(ctx, phase,")
      < run.index("r = executeStep(ctx, s, gen)"))
check("icon:label-junk", '"Liệt kê tập tin rác (chưa xóa)"' in PB)

# --- Emulator case đã khai (không chạy ở đây) ---
for marker in ("messenger-send-generic", "tap-text-generic",
               "open-settings-section", "settings-blocked-wifi",
               "junk-cleanup-generic", "list_junk",
               "junk_delete_not_confirmed", "set-play-protect"):
    check(f"emulator:co-case-{marker}", marker in EMU)

# (exit ở cuối file: mọi check mục 6-7 chạy trước khi kết luận)

# --- 6. Dev options + Gỡ lỗi Wi-Fi tham số ---
dev = seg(PB, "private static JSONObject dynamicDevOptions",
          "private static JSONObject dynamicMessengerAlarm")
check("dev:dynamic-mode-on-off-toggle",
      '"adb-wifi-" + mode' in dev
      and "AegisLogic.adbWifiMode(text)" in dev
      and 'step("set_adb_wifi")' in dev
      and 'step("open_dev_options")' in dev)
check("dev:trigger-truoc-settings",
      PB.index("dynamicDevOptions(text)")
      < PB.index("dynamicSettings(text)"))
adb = seg(PB, "private static JSONObject setAdbWifi",
          "private static final int TAP_ADB_WIFI_NONE")
check("adb-wifi:doc-truoc-dung-khong-cham",
      '"alreadyCorrect", true' in adb
      and adb.index("before == want")
          < adb.index("openDevOptions(ctx"))
check("adb-wifi:guard-bank-off",
      "bank_mode_no_adb_enable" in adb
      and "aegis_off_no_adb_enable" in adb
      and "BankMode.isActive(ctx)" in adb
      and "!AppState.sessionActive" in adb)
check("adb-wifi:doc-lai-kiem-chung",
      '"adb_wifi_verify_failed"' in adb
      and adb.count('"adb_wifi_enabled"') >= 3)
opened = seg(PB, "private static JSONObject openDevOptions",
             "private static JSONObject setAdbWifi")
check("dev:mo-kiem-chung-system-hidden",
      "ACTION_APPLICATION_DEVELOPMENT_SETTINGS" in opened
      and "isDevOptionsForeground" in opened
      and '"systemHidden"' in opened)
check("dev:seed+validate-actions",
      '"open-dev-options"' in PB and '"adb-wifi-toggle"' in PB
      and "open_dev_options|set_adb_wifi" in PB)

# --- 7. Tự thích nghi: nháp chờ duyệt fail-closed ---
check("draft:lap-3-tao-pending-approval",
      "noteRepeatedUnknown(ctx, text)" in PB
      and "DRAFT_REPEAT_THRESHOLD" in PB
      and "PLAYBOOK_DRAFT_PENDING_APPROVAL" in PB
      and "ConfirmCardQueue.enqueue" in PB)
check("draft:chua-duyet-khong-trong-books",
      "KEY_DRAFTS" in PB and "draftsJson(ctx)" in PB
      and PB.index("noteRepeatedUnknown")
          < PB.index("PLAYBOOK_MISS_ESCALATE_LEAD"))
check("draft:duyet-validate-moi-luu-audit",
      '"draft_approve"' in PB and '"draft_reject"' in PB
      and "validate(playbook)" in PB
      and "PLAYBOOK_DRAFT_APPROVED" in PB
      and "draft_not_pending_approval" in PB)

# --- 6b. Gate C BUG-09118-01/02/03 regression ---
check("gatec:parse-fail-closed-khong-mac-dinh-on",
      "AegisLogic.adbWifiMode(text)" in dev
      and "if (mode.isEmpty()) return null;" in dev
      and '? "toggle" : "on"' not in dev)
check("gatec:seed-khong-nuoi-cau-hoi",
      "devBlocked" in PB and "!devBlocked && i < a.length()" in PB)
check("gatec:setAdbWifi-reject-mode-la-truoc-cham",
      '"invalid_adb_wifi_mode"' in adb
      and "isValidAdbWifiMode(mode)" in adb
      and adb.index("invalid_adb_wifi_mode")
          < adb.index("openDevOptions(ctx"))
check("gatec:validate-mode-la",
      "invalid_adb_wifi_mode:" in PB)
tapsw = seg(PB, "private static int tapAdbWifiSwitch", "\n}\n")
check("gatec:switch-chi-cung-hang-bounds-nhan",
      "switchSameRowAsLabel(labelTop" in tapsw
      and "bestDy" not in tapsw and "220" not in tapsw
      and "sameRowCount == 1" in tapsw)
check("gatec:thieu-switch-mo-trang-con-mot-lan-roi-dung",
      "TAP_ADB_WIFI_LABEL" in adb and "labelOpened" in adb
      and "if (labelOpened) break;" in adb)
logic_test = (ROOT / "tests/AegisLogicTest.java").read_text(encoding="utf-8")
for q in ("Gỡ lỗi Wi-Fi đang bật hay tắt?", "Kiểm tra Gỡ lỗi Wi-Fi",
          "Đừng bật Gỡ lỗi Wi-Fi", "Bật tắt Gỡ lỗi Wi-Fi",
          "Đặt Gỡ lỗi Wi-Fi mode auto"):
    check(f"gatec:regression-cau-{q}", q in logic_test)

failed = [n for n, ok in results if not ok]
print(f"\n{len(results) - len(failed)}/{len(results)} PASS")
if failed:
    print("FAIL:", ", ".join(failed))
    sys.exit(1)
print("PLAYBOOK-GENERIC OFFLINE PASS")
