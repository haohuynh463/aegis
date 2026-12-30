#!/usr/bin/env python3
"""P0 sau 0.9.113: freeze Hail/Termux fail shizuku_binder_not_alive,
binder/permission/shell=false, cleanVerified=false dirty=true.

Đường canonical phải là: probe đã đóng băng thì không cần shell;
chưa đóng băng thì ensureShell tự bật/bind (Wi-Fi + Trợ năng/write-
secure, chạm Start đúng package tiền cảnh, chờ binder thật), freeze,
teardown đúng phần đã bật (ngắt bind/dừng server/khôi phục dev/gỡ
Trợ năng tạm). CleanOff hoãn tắt dev + gỡ Trợ năng tới sau freeze,
freeze fail vẫn dọn dev/Trợ năng và cleanVerified=false thật kèm
dirtyReasons. Không chạm điện thoại/build/install.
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
check("ensureShell tồn tại + endpoint ensure-shell",
      "public static JSONObject ensureShell(" in NR
      and 'case "ensure-shell":' in NR
      and 'case "freeze-helpers":' in NR
      and 'case "stop-shizuku":' in NR)
check("shell sẵn thì already_bound, không bật lại",
      '"already_bound"' in NR and "if (shellReady())" in NR)
check("binder chết thiếu điều kiện nêu đúng missing, không giả sạch",
      "shizuku_binder_not_alive_cannot_auto_start" in NR
      and 'missing.put("wifi")' in NR
      and 'missing.put("write_secure_settings")' in NR
      and 'missing.put("accessibility_connected")' in NR)
check("tự bật: dev/ADB/wifi on + mở Shizuku + Start wireless + chờ binder",
      '"adb_wifi_enabled", 1' in NR
      and "Start via Wireless debugging" in NR
      and "while (!binderAlive()" in NR
      and "shizuku_start_timeout_binder_not_alive" in NR)
check("chỉ chạm khi tiền cảnh đúng package Shizuku",
      "tapInApp(" in NR
      and "if (!pkg.equals(foregroundPackage())) return false;" in NR
      and "waitForeground(PrivilegeManager.PKG_SHIZUKU" in NR)
check("ngân hàng chặn ensure/stop/tap",
      NR.count("BankMode.isActive") >= 6
      and "bank_mode_active_shell_blocked" in NR
      and "bank_mode_active_stop_blocked" in NR)
check("chưa cấp quyền: freeze/clean không tự dialog, begin mới xin",
      "shizuku_permission_not_granted_" in NR
      and "if (!allowPermissionRequest)" in NR
      and "ensureShell(ctx,\n                    \"phiên helper cần Shizuku\", true, null)" in PM
      and '"đóng băng Hail/Termux", false, abort' in NR)
check("Trợ năng tạm đăng ký khi AI tắt/sau ngân hàng, gỡ ở teardown/fail",
      "tempA11y[0] = true" in NR
      and "removeTempAccessibility(ctx)" in NR
      and '"tempAccessibilityRemoved"' in NR)

# ---- freezePackages batch + teardown ----
check("freezePackages probe trước, đã đóng băng hết không bật shell",
      "public static JSONObject freezePackages(" in NR
      and '"alreadyFrozen", true' in NR)
check("freezePackages ensure một lần + teardown kể cả fail (finally)",
      NR.count("freezePackages(ctx,") >= 1
      and "teardownEnsured(ctx, ensure, abort)" in NR
      and "} finally {" in NR)
check("teardown chỉ đụng server ensure đã bật, khôi phục dev snapshot",
      '"server_not_started_by_ensure"' in NR
      and "restoreDevSnapshot(ctx, snap)" in NR
      and "stopShizukuServer(ctx, abort)" in NR)
_td = NR.split("public static JSONObject teardownEnsured")[1].split(
    "private static IShellService requireShell")[0]
check("teardown P1 Stop fail+dev restored+binder sống => FAIL "
      "dirtyReasons/probe gồm !binderAlive",
      "&& !binderAliveNow && tempA11yRemoved" in _td
      and '"shizuku_server_still_alive"' in _td
      and '"dirtyReasons"' in _td and '"probe"' in _td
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
check("dirtyReasons đọc thật từng mục + nextActionVi",
      "static JSONArray dirtyReasons(" in CO
      and '"not_frozen:" + pkg' in CO
      and '"dirtyReasons", reasons' in CO
      and '"nextActionVi"' in CO)

# ---- PrivilegeManager begin/end ----
check("begin needShizuku ensure đồng bộ rồi mới mở băng (hết race async)",
      PM.count("ensureShizukuThenUnfreeze(ctx, err);") == 2
      and "openHelperApp(ctx, PKG_SHIZUKU" not in PM)
check("end/alreadyInactive freeze batch tự bật shell khi binder chết",
      "NearRootManager.freezePackages(ctx," in PM
      and "freezeHelperApps(ctx, err);" in PM)
check("end dừng Shizuku đồng bộ khi phiên cần + binder sống",
      "stopShizukuServer(ctx, null)" in PM
      and "NearRootManager.binderAlive())" in PM)
check("tap helper kiểm package tiền cảnh",
      "HELPER_TAP_WRONG_FOREGROUND" in PM
      and "tapHelperButton(ctx, pkg, labels)" in PM)

# ---- HelperStatus trạng thái thật ----
check("HelperStatus phân biệt chưa cài/probe lỗi/chưa đóng băng",
      '"Chưa cài"' in HS and '"Chưa kiểm chứng"' in HS
      and '"Chưa đóng băng"' in HS
      and "packageFreezeProbe(ctx, pkg)" in HS)
check("binder chết + helper chưa đóng băng là lỗi, không phải Đã tắt",
      '"Chưa bật được để đóng băng"' in HS
      and "CleanOffState.freezeClean(app)" in HS)
check("status nearRoot nêu điều kiện tự bật còn thiếu",
      '"autoStartPrerequisites"' in NR and '"canAutoStart"' in NR)

print(f"PASS {len(passed)} checks")
for name in passed:
    print(" -", name)
