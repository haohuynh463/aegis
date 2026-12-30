#!/usr/bin/env python3
"""Fault-injection Debug-Device 0.9.112 (logic/static, KHÔNG chạm máy).

Phạm vi đúng chỗ lỗi máy thật trong evidence-0.9.112/REPORT.md,
chuẩn 0.9.116 (Shizuku/Hail đã bỏ, ADB nhúng + hail_removed):
freeze Termux (command_denied:su), ADB shell bind/probe uid fail,
cleanVerified không giả, biên nhận hash/thiếu/tắt dở, CleanOff tắt
hẳn + bật lại, kéo icon (terminal UP/CANCEL/dock/clamp/bubble),
panel Danh sách AI cập nhật ngay khi emit + registry bền qua cài đè.

Cách chạy an toàn pha không chạm điện thoại:
    AEGIS_PROGRESS=0 python3 test_fault_device_09112.py
Thu mọi FAIL trong một lượt (không dừng ca đầu), exit 1 nếu có FAIL.
Đây là cổng logic trước máy thật: PASS ở đây KHÔNG chứng minh được
HyperOS overlay/ADB nhúng freeze thật/ngân hàng/pin — các mục đó
chỉ chứng minh bằng kế hoạch máy thật một đầu mối sau khi cổng đạt.
"""
import os
import pathlib
import re
import sys

os.environ["AEGIS_PROGRESS"] = "0"
ROOT = pathlib.Path(__file__).resolve().parent
SRC = ROOT / "app/src/main/java/vn/hao/phonecontrol"
sys.path.insert(0, str(ROOT))

passed, failed = [], []


def check(name, cond, detail=""):
    if cond:
        passed.append(name)
        print("PASS", name)
    else:
        failed.append(name + (f" :: {detail}" if detail else ""))
        print("FAIL", name, (":: " + detail) if detail else "")


def read(name):
    return (SRC / name).read_text(encoding="utf-8")


def sl(text, start, end=None):
    i = text.index(start)
    j = text.index(end, i) if end else len(text)
    return text[i:j]


def order(text, *needles):
    idx = [text.find(n) for n in needles]
    return all(i >= 0 for i in idx) and idx == sorted(idx)


NR = read("NearRootManager.java")
CO = read("CleanOffState.java")
SR = read("ShutdownReceipt.java")
PM = read("PrivilegeManager.java")
BM = read("BootstrapManager.java")
LA = read("LocalAgent.java")
FB = read("FloatingButton.java")
AL = read("AegisLogic.java")

# ---------- 1-2. Freeze: guardCommand không tự chặn lệnh nội bộ ----------
# Mô phỏng đúng guard hiện tại: denied trích từ source, padded contains.
# Nếu Code đổi guard sang token/regex, mô phỏng substring này hết đúng:
# khi đó test phải được cập nhật cùng bản sửa, không nới để qua giả.
guard = sl(NR, "private static void guardCommand", "public static JSONObject exec")
denied = re.findall(r'"([^"]+)"', sl(guard, "String[] denied", "};"))


def java_pattern(name):
    m = re.search(name + r"\s*=\s*Pattern\.compile\((.*?)\);", NR, re.S)
    if not m:
        return None
    parts = re.findall(r'"((?:[^"\\]|\\.)*)"', m.group(1))
    return "".join(bytes(x, "utf-8").decode("unicode_escape") for x in parts)


SU_TOKEN = java_pattern("SU_TOKEN")
DENIED_WORD = java_pattern("DENIED_WORD")
check("1 guard: trích được denylist+SU_TOKEN+DENIED_WORD từ source",
      len(denied) >= 8 and SU_TOKEN and DENIED_WORD,
      f"denied={denied} su={SU_TOKEN} word={DENIED_WORD}")


def guard_denies(command):
    lower = command.strip().lower()
    hits = [d for d in denied if d in lower]
    if SU_TOKEN and re.search(SU_TOKEN, lower):
        hits.append("su")
    if DENIED_WORD:
        m = re.search(DENIED_WORD, lower)
        if m:
            hits.append(m.group(1))
    return hits


internal = []
for pkg in ("com.termux",):
    internal += [
        f"am force-stop {pkg}",
        f"pm suspend --user 0 {pkg}",
        f"pm unsuspend --user 0 {pkg}",
        f"pm enable --user 0 {pkg}",
        f"pm disable-user --user 0 {pkg}",
    ]
# Template phải còn thật trong op() để danh sách trên không bịa.
templates = ("am force-stop ", "pm suspend --user 0 ",
             "pm unsuspend --user 0 ", "pm enable --user 0 ",
             "pm disable-user --user 0 ")
bad = {c: guard_denies(c) for c in internal if guard_denies(c)}
# Hail/Shizuku đã bỏ + protected: lệnh chạm hai package đó phải bị
# guard chặn, endpoint hail trả hail_removed thay vì freeze Hail.
removed_cmds = [f"pm suspend --user 0 {pkg}" for pkg in
                ("com.aistra.hail", "moe.shizuku.privileged.api")]
check("1 freeze Termux qua ADB nhúng: lệnh nội bộ không bị guard tự "
      "chặn; Hail/Shizuku bị chặn + hail_removed",
      all(t in NR for t in templates) and not bad
      and all(guard_denies(c) for c in removed_cmds)
      and "hail_removed_use_helper_freeze_adb_embedded" in NR,
      f"bị chặn {bad} (REPORT 0.9.112: freeze_*.failed:"
      "IllegalArgumentException:command_denied:su)")

raw_bad = ["su", "su -c id", "id; su", "id;su -c id", "magisk --version",
           "pm clear com.termux", "reboot", "pm suspend --user 0 com.termux; su"]
allowed = ["pm unsuspend --user 0 com.termux", "echo com.format.app",
           "dumpsys package com.termux | grep suspended="]
check("2 guard: raw su/magisk/pm clear/reboot vẫn bị chặn (kể cả sau ;), "
      "unsuspend/package chứa su/format không chặn oan",
      all(guard_denies(c) for c in raw_bad)
      and not any(guard_denies(c) for c in allowed),
      str({c: guard_denies(c) for c in raw_bad if not guard_denies(c)})
      + str({c: guard_denies(c) for c in allowed if guard_denies(c)}))

# ---------- 3-5. Freeze: đích verified + thứ tự ----------
def freeze_target(verified, installed, suspended, disabled, freeze):
    if not verified:
        return False
    return (not installed or suspended) if freeze else (
        installed and not suspended and not disabled)


table = [
    # verified, installed, suspended, disabled, freeze -> expected
    (False, True, True, False, True, False),    # probe lỗi != frozen
    (False, False, False, False, True, False),  # probe lỗi != not_installed
    (True, True, True, False, True, True),
    (True, True, False, True, True, False),     # disabled chưa suspended
    (True, False, False, False, True, True),    # chưa cài
    (True, True, False, False, False, True),
    (True, True, True, False, False, False),
    (True, True, False, True, False, False),
    (True, False, False, False, False, False),  # mở băng app chưa cài != ok
]
check("3 freezeTargetReached: bảng chân trị verified/suspended/disabled",
      all(freeze_target(*row[:5]) == row[5] for row in table)
      and "if (!verified) return false;" in AL
      and "return !installed || suspended;" in AL)

hf = sl(NR, "private static JSONObject helperFreezeInternal",
        "private static String shellQuote")
check("4 helperFreeze: probe trước, đã đúng đích không cần shell, "
      "force-stop trước suspend, probe sau quyết ok, lỗi tên pkg+nguyên nhân",
      order(hf, "packageFreezeProbe(ctx, pkg)", "if (already)",
            '"force-stop"', '"suspend"')
      and hf.count("packageFreezeProbe(ctx, pkg)") >= 2
      and '"freeze_"' in hf and '"_failed:"' in hf
      and '"_unverified:"' in hf and "pkg" in hf
      and "bank_mode_active_unfreeze_blocked" in hf
      and "bank_mode_active_freeze_blocked" in hf)

end = sl(PM, "private static synchronized JSONObject endHelperInternal",
         "private static JSONObject bankGuardEnd")
heavy = sl(CO, "private static void queueHeavy", "public static JSONObject status")
freeze_apps = sl(PM, "private static void freezeHelperApps",
                 "private static synchronized JSONObject endHelper")
# Canonical 0.9.116: endHelper freeze batch (freezeHelperApps ->
# freezePackages ensure/teardown ADB nhúng) TRƯỚC unbind/stopAdbShell
# và restore dev; heavy freeze -> unbind -> tắt dev/a11y -> ngắt VPN.
check("5 thứ tự tắt helper: freeze Termux trước ngắt ADB/dev "
      "(endHelper) và trước unbind (CleanOff heavy)",
      "NearRootManager.freezePackages(ctx," in freeze_apps
      and 'new String[]{"com.termux"}' in freeze_apps
      and order(end, "freezeHelperApps(ctx, err);",
                "NearRootManager.unbind(ctx)",
                "stopAdbShell(ctx, null)", "adb_wifi_enabled")
      and order(heavy, "NearRootManager.freezePackages(", "NearRootManager.unbind(app)",
                "restoreDevTarget(app, err)", "DISCONNECT_VPN"))

# ---------- 6-9. ADB nhúng bind/probe fail ----------
bind = sl(NR, "private static synchronized JSONObject bindInternal",
          "private static synchronized JSONObject shellExec")
check("6 bind chưa ghép: lỗi adb_pairing_required có tên, không tự "
      "ghép/dialog nền trong bind",
      "adb_pairing_required_needs_user_code" in bind
      and "AdbPairingRequiredException" in bind
      and "requestPermission(ctx)" not in bind
      and "Shizuku.requestPermission" not in NR)
check("7 bind probe uid fail: exec id + uid=2000 mới ready, fail thì "
      "disconnect + lỗi có tên (không ready giả)",
      'AdbShellManager.exec("id", 10000)' in bind
      and '"uid=2000"' in bind
      and "adb_shell_uid_probe_failed:" in bind
      and "AdbShellManager.disconnect();" in bind
      and '"alreadyBound", true' in bind)
unbind = sl(NR, "public static synchronized void unbind",
            "// ---------- Đường canonical")
status_nr = sl(NR, "public static JSONObject status", "public static JSONArray helperCatalog")
check("8 ngắt ADB: unbind disconnect thật, status shellReady/"
      "adbConnected/adbPaired đọc từ AdbShellManager (không true giả)",
      "AdbShellManager.disconnect();" in unbind
      and 'put("shellReady", shellReady())' in status_nr
      and 'put("adbConnected", adbConnected())' in status_nr
      and "public static boolean shellReady()" in NR
      and "return AdbShellManager.isConnected();" in NR)
shell_exec = sl(NR, "private static synchronized JSONObject shellExec",
                "private static synchronized JSONObject vdBridge")
check("9 shellExec chưa nối: bind lại, fail lỗi adb_shell_unavailable "
      "có nguyên nhân; stream chết disconnect, không fallback su/"
      "không tự chạy lại lệnh",
      "adb_shell_unavailable:" in shell_exec
      and "JSONObject bound = bind(ctx);" in shell_exec
      and "adb_shell_exec_failed:" in shell_exec
      and "AdbShellManager.disconnect();" in shell_exec
      and not re.search(r'new String\[\]\{"su"|ProcessBuilder\("su"|"su -c', NR))

# ---------- 10-11. cleanVerified không giả ----------
def dirty(dev=0, adb=0, wifi=0, a11y=False, helper=False, tailscale_flag=False,
          freeze_clean=True, stored=True):
    return (dev != 0 or adb != 0 or wifi != 0 or a11y or helper
            or tailscale_flag or not freeze_clean or not stored)


def clean_verified(stored=True, heavy=False, **kw):
    return stored and not heavy and not dirty(stored=stored, **kw)


check("10 cleanVerified mô phỏng: heavy/freeze thaw/dev=1/dev=-1/a11y/"
      "helper đều false, chỉ sạch thật mới true",
      clean_verified()
      and not clean_verified(heavy=True)
      and not clean_verified(freeze_clean=False)
      and not clean_verified(dev=1) and not clean_verified(dev=-1)
      and not clean_verified(a11y=True) and not clean_verified(helper=True)
      and not clean_verified(stored=False))
status_co = sl(CO, "public static JSONObject status")
# Canonical 0.9.114+: status cleanVerified = stored && !heavy &&
# dirtyReasons rỗng (dirtyReasons đọc thật thay isDirty boolean).
check("11 cleanVerified source: status=stored&&!heavy&&dirtyReasons rỗng, "
      "snapshot Bật xóa stored, heavy clean gồm freezeClean+err rỗng, "
      "enforce ok chỉ khi verifiedNow&&!heavyPending",
      "boolean cleanVerified = p.getBoolean(K_CLEAN_VERIFIED, false)"
      in status_co
      and "&& !heavyPending && reasons.length() == 0" in status_co
      and 'reasons.put(devTarget(ctx, 2) == 0 ? "adb_wifi_on"' in CO
      and "devAtTarget(app)" in heavy
      and 'reasons.put("adb_shell_still_connected")' in CO
      and 'reasons.put("shizuku_shell_still_bound")' not in CO
      and ".putBoolean(K_CLEAN_VERIFIED, false)" in sl(
          CO, "public static void snapshotOnStart", "private static int getGlobal")
      and "err.length() == 0" in heavy and "freezeClean(app)" in heavy
      and "boolean verifiedNow = !heavyPendingNow" in CO)

# ---------- 12-14. Biên nhận hash/thiếu/tắt dở ----------
import test_shutdown_receipt as receipt_model  # noqa: E402

before = receipt_model.clean_before()
after = receipt_model.clean_after(before)
now = {a["id"]: a for a in after}
base = {"schema": 1, "seq": 7, "phase": "shutdown", "complete": True,
        "source": "test", "startedAtMs": 1, "endedAtMs": 2,
        "result": "clean", "before": before, "after": after,
        "errorItems": [], "unknownItems": []}
import copy  # noqa: E402
import tempfile  # noqa: E402

with tempfile.TemporaryDirectory() as td:
    path = pathlib.Path(td) / "receipt.json"
    saved = receipt_model.write_atomic(path, copy.deepcopy(base))
    tampered = copy.deepcopy(saved)
    tampered["after"][0]["state"] = "on"
    partial = receipt_model.write_atomic(
        path, dict(base, seq=8, phase="shutting_down", complete=False,
                   result="in_progress"))
    hb = receipt_model.write_atomic(
        path, dict(base, seq=9, phase="on_heartbeat", complete=False,
                   result="in_progress"))
    not_clean = receipt_model.write_atomic(
        path, dict(base, seq=10, result="not_clean"))
    rollback = receipt_model.write_atomic(path, dict(base, seq=3))
    now_on = dict(now, termux=receipt_model.probe("termux", "on"))
    check("12 biên nhận mô phỏng: clean/hash sửa tay/thiếu/seq lùi/dở dang/"
          "heartbeat/not_clean/helper còn bật",
          receipt_model.verdict(saved, 7, now) == "verified_clean"
          and receipt_model.verdict(tampered, 7, now)
          == "unverified_hash_mismatch"
          and receipt_model.verdict(None, 7) == "unverified_missing"
          and receipt_model.verdict(None, 0) == "unverified_no_receipt"
          and receipt_model.verdict(rollback, 7, now)
          == "unverified_seq_rollback"
          and receipt_model.verdict(partial, 8, now)
          == "unverified_incomplete"
          and receipt_model.verdict(hb, 9, now) == "unverified_incomplete"
          and receipt_model.verdict(not_clean, 10, now)
          == "verified_not_clean"
          and receipt_model.verdict(saved, 7, now_on)
          == "incident_on_at_start:termux")

verify = sl(SR, "public static synchronized JSONObject verifyPrevious",
            "public static void onEnabledProcessStart")
cache_at = verify.find("return lastVerdict;")
complete_at = verify.find('if (!f.optBoolean("complete", false))')
check("13 biên nhận: cache verdict không che bản complete cùng seq "
      "(tắt dở -> bật -> tắt xong cùng seq -> bật lại)",
      0 <= complete_at < cache_at or "complete" in verify[max(0, cache_at - 300):cache_at],
      "cache return trước kiểm complete: verdict unverified_incomplete "
      "của seq đang tắt dở bị giữ cả khi file cùng seq đã finalize clean")
check("14 biên nhận ghi bền: tmp duy nhất+fsync+rename+fsyncDir+readback "
      "hash/seq+prefs commit; ghi dở dang trước sequencer; ghi fail=not_clean",
      all(n in SR for n in ("Thread.currentThread().getId()",
                            "out.getFD().sync()", "tmp.renameTo(target)",
                            "fsyncDir(target.getParentFile())",
                            "readback_hash_mismatch", "K_LAST_SEQ"))
      and order(sl(SR, "public static JSONObject beginShutdown",
                   "private static void verifyAfterInOrder"),
                '"complete", false', "writeAtomic(app, receipt)",
                "verifyAfterInOrder(app, receipt)")
      and 'receipt.put("result", "not_clean")' in SR)

# ---------- 15-16, 20. CleanOff tắt hẳn + bật lại ----------
stop = sl(BM, "public static synchronized JSONObject stop",
          "private static void watchdogLanes")
start = sl(BM, "public static synchronized JSONObject start",
           "public static synchronized JSONObject ensureHelper")
check("15 CleanOff thứ tự: stop=beginShutdown->enforce->ACTION_OFF; "
      "start=cancelHeavy->verifyPrevious->snapshot->setEnabled(true)",
      order(stop, "ShutdownReceipt.beginShutdown", "CleanOffState.enforce",
            "ControlService.ACTION_OFF")
      and order(start, "CleanOffState.cancelHeavyOnStart",
                "ShutdownReceipt.verifyPrevious",
                "CleanOffState.snapshotOnStart",
                "LocalAgent.setEnabled(app, true)"))
check("16 heavy stale: cancel bump generation cả Bootstrap.start lẫn "
      "LocalAgent bật trực tiếp, stale kiểm từng bước, pending chỉ gen hiện tại",
      "CleanOffState.cancelHeavyOnStart()" in start
      and "CleanOffState.cancelHeavyOnStart()" in LA
      and heavy.count("stale(gen)") >= 10
      and "pending == cleanGeneration.get()" in heavy
      and "LocalAgent.enabled && !ShutdownReceipt.shutdownInProgress()"
      in CO)
items = sl(SR, "private static final String[][] ITEMS", "private static final Object LOCK")
check("20 sequencer biên nhận: freeze termux/adb_pair trước "
      "adb_shell readback, không còn hail/shizuku_bind, deadline "
      "từng mục + tổng, unknown không thành ok",
      order(items, '"termux"', '"adb_pair"', '"adb_shell"', '"relay"')
      and '"hail"' not in items and '"shizuku_bind"' not in items
      and "ITEM_DEADLINE_MS = 15000" in SR
      and "TOTAL_DEADLINE_MS = 120000" in SR
      and 'if (after == null || !after.optBoolean("readable", false)) '
          'return "unknown";' in SR)
# 0.9.115 P1 -> 0.9.116: teardown disconnect fail + dev restored
# vẫn FAIL vì ADB còn nối (adb_shell readback).
_td = sl(NR, "public static JSONObject teardownEnsured",
         "private static final Pattern SU_TOKEN")
def _teardown_ok(dev_restored, shell_ready, adb_connected, temp_removed):
    return dev_restored and not shell_ready and not adb_connected and temp_removed
check("28 teardown P1: disconnect fail+dev restored+adb còn nối => "
      "FAIL, dirtyReasons/probe, ok gồm !connectedNow",
      not _teardown_ok(True, False, True, True)
      and _teardown_ok(True, False, False, True)
      and "boolean ok = devRestored && !shellReadyNow" in _td
      and "&& !connectedNow && tempA11yRemoved" in _td
      and '"adb_shell_still_connected"' in _td
      and '"adb_shell_still_bound"' in _td
      and '"dirtyReasons"' in _td and '"probe"' in _td
      and '"serverStopped", !connectedNow' in _td)
# 0.9.115 P2: adb_wifi đọc lỗi unknown/-1, không default 0 off giả.
_adb = sl(SR, 'case "adb_wifi":', 'case "accessibility":')
check("29 biên nhận adb_wifi đọc lỗi => unknown/-1 không off giả",
      '"unknown"' in _adb and "int dev = -1, adb = -1, wifi = -1" in _adb
      and '"adb_wifi_enabled", 0' not in _adb
      and "DEVELOPMENT_SETTINGS_ENABLED, 0" not in _adb
      and "ADB_ENABLED, 0" not in _adb
      and ".put(\"adbWifi\", wifi)" in _adb)
check("30 prune legacy persist ngay khi restore pruned>0",
      "prunedLegacyAgents = rr.pruned" in FB
      and "migratedAgents || prunedLegacyAgents > 0" in FB)

# ---------- 17-19. Kéo icon ----------
def clamp(v, lo, hi):
    return max(lo, min(hi, v))


drag = sl(FB, "circle.setOnTouchListener", "root = container;")
check("17 kéo icon mô phỏng+source: clamp trong màn, thả nửa nào dock "
      "nửa đó, persist iconY+dockSide, kéo/thả không hiện bubble",
      clamp(-50, 0, 900) == 0 and clamp(1200, 0, 900) == 900
      and ("Math.abs(dx) > 12" in drag or "getScaledTouchSlop()" in drag)
      and "params.x = Math.max(0, Math.min(maxX" in drag
      and "params.y = Math.max(0, Math.min(maxY" in drag
      and 'dockSide = e.getRawX() < screenWidth(base) / 2f' in drag
      and 'putInt("iconY", params.y)' in drag
      and 'putString("dockSide", dockSide)' in FB
      and drag.count("hideDetailBubbleNow()") >= 2)
cancel = sl(drag, "case MotionEvent.ACTION_CANCEL:", "default:")
shared_terminal = "case MotionEvent.ACTION_CANCEL:\n                case MotionEvent.ACTION_UP:" in drag
check("18 kéo icon ACTION_CANCEL: terminal như UP (dock+persist+ẩn bubble, "
      "không updateDetailBubble hiện lại)",
      (shared_terminal or ("layoutDockSide" in cancel
                           and 'putInt("iconY"' in cancel
                           and "hideDetailBubbleNow()" in cancel
                           and "updateDetailBubble()" not in cancel))
      and "layoutDockSide" in cancel and 'putInt("iconY"' in cancel
      and "hideDetailBubbleNow()" in cancel,
      "CANCEL hiện chỉ iconDragging=false+updateDetailBubble(): icon "
      "kẹt giữa màn, dockSide/iconY không lưu, bubble có thể hiện lại "
      "trái policy drag_never_shows")
check("19 giữ icon: long-press idle 600ms chỉ khi chưa kéo, MOVE quá "
      "ngưỡng hủy long-press+pending tap (kế hoạch máy thật: không giữ yên)",
      "main.postDelayed(longPressTask[0], 600)" in drag
      and "if (!dragged[0])" in drag
      and drag.count("main.removeCallbacks(longPressTask[0])") >= 2
      and "activateIdle(base)" in drag)


# ---------- 21-27. Panel Danh sách AI mở + emit + registry cài đè ----------
# Ca máy thật (coordinator giao đầu mối sau cổng logic): quay video
# panel Danh sách AI ĐANG MỞ, emit chuỗi agent/bước/%/lỗi, đối chiếu
# icon + Nhật ký theo mốc giây, không đóng/mở panel; cài đè xong
# registry còn nguyên. Logic dưới đây ép các điểm máy quay được.
note = sl(FB, "static synchronized void noteAgentProgress(Context ctx, String agent,\n            String state",
          "private static boolean persistAgents")
lead = sl(FB, "public static synchronized String leadProgressChecked",
          "public static void simulateForTest")
render = sl(FB, "private static void renderAgentCards()",
            "private static void refreshHelperPanel")
check("21 Danh sách AI cập nhật ngay: noteAgentProgress post render khi "
      "panel agents đang mở + refresh 2s tick giây + giữ scrollY",
      'if (expanded && "agents".equals(panelPage))' in note
      and "main.post(() -> renderAgentCards())" in note
      and 'else if ("agents".equals(panelPage)) renderAgentCards();' in FB
      and ("main.postDelayed(this, 2000)" in FB
           or "main.postDelayed(this, 1000)" in FB)
      and "keepScrollY" in render and "scrollTo(0, keepScrollY)" in render)


def accept_main(cur_agent, cur_step, cur_completed, total, age_ms,
                new_agent, new_state, new_step, new_completed):
    # Mô phỏng AegisLogic.acceptMainPhase (cùng ưu tiên 60, chưa đủ bước).
    if new_state in ("stuck", "needs_confirmation"):
        return True
    if age_ms > 180000:
        return True
    if new_agent == cur_agent:
        return True
    if new_state in ("done", "idle", "cancelled"):
        return False
    return total > 0 and (new_step > cur_step
                          or new_completed > cur_completed)


seq = [("Code-Main", "processing", 1, 0), ("UI-Emulator", "processing", 2, 1),
       ("Debug-Device", "processing", 3, 2), ("Debug-Device", "stuck", 3, 2)]
accepted = [True] + [accept_main(seq[i-1][0], seq[i-1][2], seq[i-1][3], 4, 1000,
                                 seq[i][0], seq[i][1], seq[i][2], seq[i][3])
                     for i in range(1, len(seq))]
check("22 chuỗi emit video: cùng tổng, bước tăng qua agent + stuck đều "
      "nhận pha chính; heartbeat agent khác cùng bước chỉ vào registry",
      all(accepted)
      and not accept_main("Debug-Device", 3, 2, 4, 1000,
                          "Code-Main", "processing", 3, 2)
      and lead.index("noteAgentProgress(ctx, agentName")
          < lead.index('return "priority_rejected"'),
      "emit agent khác không tăng bước bị priority_rejected: thẻ đổi "
      "ngay nhưng icon/Nhật ký giữ pha chính (đúng thiết kế, video "
      "phải tăng bước mới đối chiếu được cả ba)")
check("23 đối chiếu mốc giây: Nhật ký HH:mm:ss+agent+bước/%/lỗi, thẻ "
      "pha/tổng giây+bước/%/lỗi, icon %/giây pha cùng dữ kiện emit",
      '"HH:mm:ss"' in FB and '.put("atMs", now)' in FB
      and '" · bước "' in FB and '" · lỗi: "' in FB
      and "pha " in (ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text() and "s/tổng " in (ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text()
      and ("Bước " in render or "Bước " in (ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text())
      and '"phaseSeconds"' in FB and '"activeSeconds"' in FB)
terminal_clear = lead.find('systemPhaseAgent = "";')
event_call = lead.rfind("event(ctx, s,")
check("24 emit stuck/done: Nhật ký ghi đúng agent phát, không rơi về Aegis",
      not (0 <= terminal_clear < event_call)
      or "agentVi" in lead[terminal_clear:event_call],
      "leadProgress xóa systemPhaseAgent trước event(): agentVi(state) "
      "rơi về Aegis/Lead, thẻ ghi Debug-Device Kẹt+lỗi nhưng dòng "
      "Nhật ký cùng mốc giây ghi Aegis -> đối chiếu agent lệch")
note_phase = sl((ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text(), "boolean phaseChanged", "r.doneDetail = done")
check("25 giây pha thẻ/icon khớp khi chỉ đổi lỗi hoặc done/next",
      "err.equals(r.error)" in note_phase and "done.equals(r.doneDetail)" in note_phase
      and "next.equals(r.nextDetail)" in note_phase,
      "noteAgentProgress phaseChanged thiếu error/doneDetail/nextDetail "
      "trong khi icon reset giây pha khi các trường này đổi -> thẻ "
      "pha Xs lệch icon Ys trong video")

# Registry bền qua cài đè: mô phỏng ghi/đọc file + điểm ép source.
import json as _json
with tempfile.TemporaryDirectory() as td:
    reg_file = pathlib.Path(td) / "aegis-agents.json"
    records = [{"agent": "Lead", "state": "processing", "percent": 50,
                "startedAtMs": 1000, "lastSeenMs": 5000},
               {"agent": "Debug-Device", "state": "stuck", "percent": 75,
                "error": "freeze_fail", "startedAtMs": 2000,
                "lastSeenMs": 6000}]
    reg_file.write_text(_json.dumps(records), encoding="utf-8")
    restored = {r["agent"]: r for r in _json.loads(
        reg_file.read_text(encoding="utf-8"))}
    check("26 registry mô phỏng cài đè: record/startedAt/lỗi còn nguyên, "
          "không về Chưa có dữ kiện",
          restored["Debug-Device"]["startedAtMs"] == 2000
          and restored["Debug-Device"]["error"] == "freeze_fail"
          and restored["Lead"]["percent"] == 50)
uses_new_registry = "AgentRegistry" in FB
check("27 registry source: persist nguyên tử filesDir mỗi update, load "
      "trước khi ghi đè, roster Lead+6, đổi format phải migration file cũ",
      '"aegis-agents.json"' in FB and "persistAgents(ctx);" in note
      and note.index("ensureJournalLoaded(ctx)")
          < note.index("persistAgents(ctx);")
      and "writeFileAtomic(" in sl(FB, "private static boolean persistAgents",
                                   "private static boolean persistProgressSeq")
      and "quarantineCorrupt(" in FB
      and all(n in FB+(ROOT/'app/src/main/java/vn/hao/phonecontrol/AegisLogic.java').read_text() for n in ('"Lead"', '"Code-Main"', '"Code-Sup"',
                                '"UI-Emulator"', '"UI-Device"', '"Debug-Emulator"',
                                '"Debug-Device"'))
      and (not uses_new_registry or "importLegacy" in FB),
      "nếu nối AgentRegistry v2 (aegis-agents-v2.txt) mà không "
      "importLegacy từ aegis-agents.json thì cài đè reset registry "
      "như REPORT 0.9.112")


# 0.9.115 P0 crash tắt + Tailscale ownership + checklist luôn hiện.
import pathlib as _pl
_src=lambda n:(ROOT/'app/src/main/java/vn/hao/phonecontrol'/n).read_text()
_crash=_src('CrashGuard.java');_app=_src('AegisApp.java')
_man=(ROOT/'app/src/main/AndroidManifest.xml').read_text()
_boot=_src('BootstrapManager.java');_clean=_src('CleanOffState.java')
_main=_src('MainActivity.java');_priv=_src('PrivilegeManager.java')
_rec=_src('ShutdownReceipt.java')
check("31 crash tắt: CrashGuard ghi bằng chứng không nuốt crash, "
      "AegisApp manifest, bước tắt cô lập Throwable",
      'setDefaultUncaughtExceptionHandler' in _crash
      and 'aegis-crash.json' in _crash and 'previous.uncaughtException' in _crash
      and 'CrashGuard.install' in _app and 'android:name=".AegisApp"' in _man
      and _boot.count('STOP_STEP_FAIL')>=4
      and 'catch (Throwable e) { toast("Lỗi bật/tắt' in _main
      and '"crash", CrashGuard.statusJson' in _boot)
check("32 Tailscale ownership canonical: snapshot prev lúc bật, owned "
      "chỉ khi nối thật, tắt ngắt+đọc lại, prev-on khôi phục, dirty rõ",
      'tailscale_owned_by_aegis' in _clean
      and 'tailscale_prev_vpn_snapshot' in _clean
      and 'markTailscaleOwned' in _boot and 'markTailscaleOwned' in _priv
      and 'tailscale_still_on_owned_by_aegis' in _clean
      and 'tailscale_prev_on_not_restored' in _clean
      and 'DISCONNECT_VPN' in _clean and 'CONNECT_VPN' in _clean
      and 'tailscaleTargetReached(app)' in _clean
      and 'CleanOffState.tailscaleOwned(app)' in _rec
      and 'K_BOOT_TAILSCALE_ON, false' in _boot)
check("33 checklist 14 dòng luôn hiện menu chính, đối soát probe thật, "
      "không tự thu, lỗi/kẹt đúng dòng",
      'powerPanel.setVisibility(View.VISIBLE);\n        powerExpanded = true;' in _main
      and 'if (true) return;' in _main
      and 'reconcileChecklist' in _boot and 'reconcileChecklist(this)' in _main
      and 'checklist-' in _main and 'problemRow' in _main
      and _boot.count('COMPONENTS.put(')==14)

check("34 một icon duy nhất: orphan guard chống double attach, bubble "
      "hẹp không che, checklist chữ không dính, watchdog stale 15s",
      'single_icon_keep_attached_root' in _src('FloatingButton.java')
      and 'removeViewImmediate(root)' in _src('FloatingButton.java')
      and 'chưa có sự kiện mới' in _src('FloatingButton.java')
      and 'dp(base,172)' in _src('FloatingButton.java')
      and 'name.setPadding(0, 0, dp(8), 0)' in _main
      and 'label = "Chờ nhu cầu"' in _main
      and 'START_STEP_FAIL' in _src('LocalAgent.java'))

check("35 offline relay: mất kết nối+giây stale+chờ đồng bộ, local vẫn "
      "hiện, hàng đợi sync nối lại, chống replay seq, 4G chỉ khi cho phép",
      'mất relay ' in _src('FloatingButton.java')
      and 'relayStaleSec' in _src('AppState.java')
      and 'progressPendingSync++' in _src('FloatingButton.java')
      and 'progressPendingSync = 0' in _src('AppState.java')
      and 'progressSeq <= seen.seq' in _src('FloatingButton.java')
      and 'allow_mobile_data' in _src('RelayClient.java')
      and 'chờ Wi-Fi (chưa cho phép dữ liệu di động)' in _src('RelayClient.java'))

check("36 thẻ xác nhận dọn APK: hàng đợi bền, 3 lựa chọn, chờ Hào, "
      "chọn xong mới làm, chống replay/trùng",
      'aegis-confirm-queue.json' in _src('ConfirmCardQueue.java')
      and 'already_chosen' in _src('ConfirmCardQueue.java')
      and 'choice_not_in_card' in _src('ConfirmCardQueue.java')
      and '/local/confirm-card' in _src('HttpServer.java')
      and 'choiceRow' in _src('FloatingButton.java')
      and 'needs_confirmation' in _src('ConfirmCardQueue.java'))

check("37 bubble nguyên tử: title/detail/agent/%/giây một event, "
      "không Xong thao tác nhỏ, smallOp stale 15s tự xóa",
      'Xong thao tác nhỏ' not in _src('FloatingButton.java')
      and 'Nguyên tử một event' in _src('FloatingButton.java')
      and 'smallOpAtMs > 15000' in _src('FloatingButton.java'))

print(f"\n{'ALL' if not failed else 'SOME'} FAULT DEVICE 0.9.112: "
      f"{len(passed)} PASS, {len(failed)} FAIL (no device touched)")
for f in failed:
    print("FAIL-LIST", f)
sys.exit(1 if failed else 0)
