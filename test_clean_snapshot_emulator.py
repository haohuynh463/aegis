#!/usr/bin/env python3
"""Regression Actions PR5 run 52669246300 (không chạm máy/mạng).

Root cause: emulator cài Success, mở MainActivity, LocalAgent.init
AI tắt + CleanOffState.isDirty (dev/ADB bật) -> enforce ghi
adb_enabled=0 -> adbd chết -> device offline, pidof/logcat rỗng.
Canonical: snapshot dev/ADB/wifi lúc Bật, CleanOff khôi phục đúng
snapshot; emulator không ghi adb_enabled/dev (harness giữ adbd).
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CO = (ROOT / "app/src/main/java/vn/hao/phonecontrol/CleanOffState.java").read_text(encoding="utf-8")
LA = (ROOT / "app/src/main/java/vn/hao/phonecontrol/LocalAgent.java").read_text(encoding="utf-8")
results = []


def check(name, cond, detail=""):
    results.append(bool(cond))
    print(("PASS" if cond else "FAIL"), name, detail)


check("emulator:detect-qemu-fingerprint",
      "isEmulator()" in CO and "ro.kernel.qemu" in CO
      and "sdk_gphone" in CO)
check("snapshot:keys-canonical",
      'K_DEV_SNAP_HAS = "clean_snapshot_dev_has"' in CO
      and "clean_snapshot_adb_wifi" in CO)
check("snapshot:capture-on-start",
      "snapshotOnStart" in CO and "K_DEV_SNAP_DEV" in CO
      and "if (!devSnapshotHas(ctx))" in CO)
check("clean:restore-snapshot-not-blind-zero",
      CO.count("restoreDevTarget(app, err)") == 2
      and 'putGlobal(app, Settings.Global.ADB_ENABLED, 0)' not in CO
      and 'putGlobal(app, "adb_wifi_enabled", 0)' not in CO)
check("clean:emulator-never-writes-adb",
      "if (isEmulator()) return true;" in CO
      and "device offline" in CO)
check("dirty:target-not-always-zero",
      "return !devAtTarget(ctx)" in CO
      and "development_settings_not_restored" in CO
      and "adb_not_restored" in CO)
check("init:reconcile-path-still-exists",
      'CleanOffState.enforce(ctx, "init_ai_off_reconcile")' in LA)
check("status:emulator-snapshot-exposed",
      '.put("emulator", isEmulator())' in CO
      and '.put("devAtTarget", devAtTarget(ctx))' in CO)

print(f"{sum(results)}/{len(results)} PASS")
sys.exit(0 if all(results) else 1)
