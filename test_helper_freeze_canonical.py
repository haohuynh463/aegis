#!/usr/bin/env python3
"""P0 sau 0.9.113, chuẩn 0.9.116: Shizuku/Hail đã bỏ, freeze Termux
qua ADB không dây nhúng (ghép một lần, shell UID 2000).

Đường canonical phải là: probe đã đóng băng thì không cần shell;
chưa đóng băng thì ensureShell tự nối ADB nhúng (đã ghép + Wi-Fi +
write-secure, bật dev/ADB/Gỡ lỗi Wi-Fi + đọc lại, bind + probe
uid=2000), freeze Termux, teardown đúng phần đã bật (ngắt ADB +
đọc lại adb_shell, khôi phục dev snapshot). Hail trả hail_removed.
CleanOff hoãn tắt dev + gỡ Trợ năng tới sau freeze, freeze fail vẫn
dọn dev/Trợ năng và cleanVerified=false thật kèm dirtyReasons.
Không chạm điện thoại/build/install.
"""
import os
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent
os.environ["AEGIS_PROGRESS"] = "0"
passed = []


def check(name, cond):
    if not cond:
        raise AssertionError(name)
    passed.append(name)


def read(name):
    return (ROOT / "app/src/main/java/vn/hao/phonecontrol" / name).read_text(
        encoding="utf-8")


NR = read("NearRootManager.java")
CO = read("CleanOffState.java")
PM = read("PrivilegeManager.java")
HS = read("HelperStatus.java")

# ---- ensureShell canonical ----
check("ensureShell tồn tại + endpoint ensure-shell/stop-adb, "
      "hail_removed (stop-shizuku chỉ alias tương thích)",
      "public static JSONObject ensureShell(" in NR
      and 'case "ensure-shell":' in NR
      and 'case "freeze-helpers":' in NR
      and 'case "stop-adb":' in NR
      and "hail_removed_use_helper_freeze_adb_embedded" in NR)
check("shell sẵn thì already_bound, không bật lại",
      '"already_bound"' in NR and "if (shellReady())" in NR)
check("ADB chưa nối thiếu điều kiện nêu đúng missing/chưa ghép, "
      "không giả sạch (không cần Trợ năng chạm Start nữa)",
      "adb_shell_cannot_auto_start:missing=" in NR
      and 'missing.put("wifi")' in NR
      and 'missing.put("write_secure_settings")' in NR
      and 'missing.put("accessibility_connected")' not in NR
      and "adb_pairing_required_needs_user_code" in NR
      and '"nextActionVi"' in NR)
_ensure = NR.split("private static JSONObject ensureShellAttempt")[1].split(
    "public static JSONObject stopAdbShell")[0]
check("tự bật: dev/ADB/wifi on + đọc lại 1/1/1 + bind ADB nhúng "
      "tới deadline, fail nêu adb_connect_failed",
      '"adb_wifi_enabled", 1' in _ensure
      and '"adb_wifi_enabled") == 1' in _ensure
      and "bound = bind(ctx);" in _ensure
      and "adb_connect_failed:" in _ensure
      and '"adb_wireless_auto_start"' in _ensure)
check("ensure ADB nhúng không chạm/mở tiền cảnh Shizuku/Hail",
      "tapInApp(" not in _ensure
      and "waitForeground(" not in _ensure
      and "openForeground(" not in _ensure
      and "Start via Wireless debugging" not in _ensure)
check("ngân hàng chặn ensure/pair/shell/freeze-unfreeze",
      NR.count("BankMode.isActive") >= 6
      and "bank_mode_active_shell_blocked" in NR
      and "bank_mode_active_pair_blocked" in NR
      and "bank_mode_active_freeze_blocked" in NR
      and "bank_mode_active_unfreeze_blocked" in NR)
check("chưa ghép: freeze/clean không tự ghép/dialog, begin mới "
      "mới xin ghép một lần (allowPermissionRequest)",
      "adb_pairing_required_needs_user_code" in NR
      and "if (allowPermissionRequest) requestPermission(ctx);" in NR
      and "ensureShell(ctx,\n                    \"phiên helper cần ADB shell\", true, null)" in PM
      and '"đóng băng Termux", false, abort' in NR)
check("ensure ADB không đăng ký Trợ năng tạm; cờ temp cũ vẫn gỡ "
      "ở teardown/fail + đọc lại",
      "tempA11y[0] = true" not in NR
      and "removeTempAccessibility(ctx)" in NR
      and '"tempAccessibilityRemoved"' in NR
      and "tempA11yRemoved" in NR)

# ---- freezePackages batch + teardown ----
check("freezePackages probe trước, đã đóng băng hết không bật shell",
      "public static JSONObject freezePackages(" in NR
      and '"alreadyFrozen", true' in NR)
check("freezePackages ensure một lần + teardown kể cả fail (finally)",
      NR.count("freezePackages(ctx,") >= 1
      and "teardownEnsured(ctx, ensure, abort)" in NR
      and "} finally {" in NR)
check("teardown chỉ tắt dev ensure đã bật, ngắt ADB + khôi phục "
      "dev snapshot; dev có từ trước chỉ ngắt kết nối của Aegis",
      '"dev_not_started_by_ensure"' in NR
      and "restoreDevSnapshot(ctx, snap)" in NR
      and "stopAdbShell(ctx, abort)" in NR
      and "unbind(ctx);" in NR)
_td = NR.split("public static JSONObject teardownEnsured")[1].split(
    "private static final Pattern SU_TOKEN")[0]
check("teardown P1 disconnect fail+dev restored+adb còn nối => FAIL "
      "dirtyReasons/probe gồm adb_shell readback",
      "boolean ok = devRestored && !shellReadyNow" in _td
      and "&& !connectedNow && tempA11yRemoved" in _td
      and '"adb_shell_still_connected"' in _td
      and '"adb_shell_still_bound"' in _td
      and '"dirtyReasons"' in _td and '"probe"' in _td
      and '"serverStopped", !connectedNow' in _td
      and not (True and not False and not True and True))
check("helperFreeze đơn lẻ ensure + teardown phần đã bật",
      "helperFreezeInternal(ctx, req, freeze," in NR
      and "teardownEnsured(ctx, ensure, null)" in NR)
check("ensure fail: lỗi đúng package+nguyên nhân, không chạy shell mù",
      '"_failed:" + ensure.optString("error")' in NR)

# ---- CleanOff hoãn dev/a11y, fail vẫn dọn, dirtyReasons ----
check("CleanOff hoãn tắt dev+gỡ Trợ năng khi chưa đóng băng xong",
      "boolean deferDevOff = !freezeClean(app);" in CO
      and "shellReady()" not in CO.split("boolean deferDevOff")[1].split(";")[0])
check("heavy freeze batch canonical với abort stale",
      "NearRootManager.freezePackages(" in CO
      and "() -> stale(gen)" in CO)
check("heavy cuối vẫn tắt dev+gỡ Trợ năng kể cả freeze fail",
      CO.count("setAccessibilityEnabled(app, false)") >= 2
      and "accessibility_still_listed_readback;" in CO)
check("VD probe trước, đã tắt không bind shell release mù",
      "boolean vdOn = " in CO and "if (vdOn)" in CO)
check("cleanVerified chỉ khi err rỗng + probe đủ mục (không giả)",
      "boolean clean = err.length() == 0" in CO
      and "freezeClean(app)" in CO
      and "!NearRootManager.shellReady()" in CO)
check("dirtyReasons đọc thật từng mục + nextActionVi, adb_shell "
      "còn nối là bẩn (không còn shizuku_shell_still_bound)",
      "static JSONArray dirtyReasons(" in CO
      and '"not_frozen:" + pkg' in CO
      and '"adb_shell_still_connected"' in CO
      and '"shizuku_shell_still_bound"' not in CO
      and '"dirtyReasons", reasons' in CO
      and '"nextActionVi"' in CO)

# ---- PrivilegeManager begin/end ----
check("begin needAdbShell ensure ADB đồng bộ rồi mới mở băng Termux "
      "(hết race async, không mở Shizuku/Hail tiền cảnh)",
      PM.count("ensureAdbThenUnfreeze(ctx, err);") == 2
      and "PKG_SHIZUKU" not in PM and "PKG_HAIL" not in PM)
check("end/alreadyInactive freeze batch tự nối ADB khi chưa nối",
      "NearRootManager.freezePackages(ctx," in PM
      and "freezeHelperApps(ctx, err);" in PM)
check("end ngắt ADB đồng bộ khi phiên cần + còn nối, đọc lại "
      "adb_shell_still_connected_readback",
      "stopAdbShell(ctx, null)" in PM
      and "NearRootManager.adbConnected())" in PM
      and '"adb_shell_still_connected_readback;"' in PM)
check("tap helper kiểm package tiền cảnh",
      "HELPER_TAP_WRONG_FOREGROUND" in PM
      and "tapHelperButton(ctx, pkg, labels)" in PM)

# ---- HelperStatus trạng thái thật ----
check("HelperStatus phân biệt chưa cài/probe lỗi/chưa đóng băng",
      '"Chưa cài"' in HS and '"Chưa kiểm chứng"' in HS
      and '"Chưa đóng băng"' in HS
      and "packageFreezeProbe(ctx, pkg)" in HS)
check("ADB chưa nối/chưa ghép + helper chưa đóng băng là lỗi, "
      "không phải Đã tắt",
      '"Chưa bật được để đóng băng"' in HS
      and '"Cần ghép một lần"' in HS
      and '"adb_shell"' in HS
      and "CleanOffState.freezeClean(app)" in HS)
check("status nearRoot nêu điều kiện tự bật còn thiếu + adbPaired",
      '"autoStartPrerequisites"' in NR and '"canAutoStart"' in NR
      and '"adbPaired"' in NR and '"adbConnected"' in NR)

print(f"PASS {len(passed)} checks")
for name in passed:
    print(" -", name)
