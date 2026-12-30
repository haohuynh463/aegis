#!/usr/bin/env bash
set -euo pipefail
adb wait-for-device
adb install -r dist/phone-control-debug.apk
adb shell am start -n vn.hao.phonecontrol/.MainActivity
sleep 5
adb shell pidof vn.hao.phonecontrol
adb exec-out screencap -p > emulator-home.png
adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null
adb pull /sdcard/window_dump.xml emulator-window.xml >/dev/null
grep -q "Aegis" emulator-window.xml
if adb logcat -d | grep -E "FATAL EXCEPTION|Process: vn.hao.phonecontrol" ; then
  echo "fatal crash in logcat" >&2; exit 1
fi
echo "emulator smoke OK"
