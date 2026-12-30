#!/usr/bin/env bash
# Tier A emulator UI (API 34 google_apis, KVM trong Actions):
# cài APK, cấp overlay/Trợ năng, bật AI thật bằng chạm nút Bật AI,
# lấy token qua adb root, POST progress processing -> done giữ ->
# processing hiện lại, mở panel bằng chạm đúp icon thật, chạm thật
# 3 tab Nhật ký/Helper/Danh sách AI, assert statusJson + dump +
# screenshot artifact. Không Robolectric. Mọi chờ có deadline.
set -euo pipefail
PKG="vn.hao.phonecontrol"
APK="${1:-dist/phone-control-debug.apk}"
OUT="${EMULATOR_EVIDENCE_DIR:-emulator-evidence}"
mkdir -p "$OUT"
fail() { echo "EMULATOR-UI FAIL: $*" >&2; timeout 10 adb devices -l > "$OUT/adb-devices.txt" 2>&1 || true; timeout 10 adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true; exit 1; }
adb_t() { timeout 15 adb "$@"; }

adb_t wait-for-device
for i in $(seq 1 60); do
  [ "$(adb_t shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
  sleep 2
done
echo "boot_completed=$(adb_t shell getprop sys.boot_completed 2>/dev/null || true)"
# Tắt animation để tap/assert ổn định.
for k in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb_t shell settings put global "$k" 0 >/dev/null || true
done
timeout 180 adb install -r --no-incremental "$APK" | tee "$OUT/install.log"
grep -q "Success" "$OUT/install.log" || fail "install không Success"
# Cấp overlay + quyền runtime/secure qua adb (emulator, không máy thật).
adb_t shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow || true
adb_t shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
adb_t shell pm grant "$PKG" android.permission.WRITE_SECURE_SETTINGS || true
adb_t shell pm grant "$PKG" android.permission.RECORD_AUDIO || true
adb_t shell am start -n "$PKG/.MainActivity" | tee "$OUT/am-start.log" || true
sleep 3
# Device offline sau mở app = app tắt adb_enabled (PR5) hoặc adbd chết:
# ghi devices/getprop chẩn đoán ngay, không chờ mù wait-for-device.
timeout 10 adb devices -l | tee "$OUT/adb-devices.txt" || true
grep -Eq "[[:space:]]device[[:space:]]" "$OUT/adb-devices.txt" || fail "adb device offline sau mở MainActivity (xem adb-devices.txt)"
adb_t shell getprop ro.kernel.qemu | tee "$OUT/qemu.txt" || true
if ! adb_t shell pidof "$PKG"; then
  adb_t logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
  adb_t shell dumpsys activity processes > "$OUT/processes.txt" 2>/dev/null || true
  adb_t shell am start -W -n "$PKG/.MainActivity" > "$OUT/am-start-w.log" 2>&1 || true
  sleep 3
  adb_t logcat -d >> "$OUT/logcat.txt" 2>/dev/null || true
  grep -iE "fatal|exception|crash|phonecontrol" "$OUT/logcat.txt" | head -n 40 || true
  adb_t shell pidof "$PKG" || fail "process không sống sau mở MainActivity (xem logcat artifact)"
fi
for i in 1 2 3 4 5; do
  adb_t exec-out screencap -p > "$OUT/01-main.png" || true
  [ -s "$OUT/01-main.png" ] && break
  sleep 2
done
echo "01-main.png bytes=$(stat -c%s "$OUT/01-main.png" 2>/dev/null || echo 0)"
for i in 1 2 3 4 5; do
  if adb_t shell uiautomator dump /sdcard/window_dump.xml >"$OUT/dump.log" 2>&1 \
      && adb_t pull /sdcard/window_dump.xml "$OUT/01-main.xml" >>"$OUT/dump.log" 2>&1 \
      && [ -s "$OUT/01-main.xml" ]; then break; fi
  sleep 2
done
[ -s "$OUT/01-main.xml" ] || { cat "$OUT/dump.log" || true; fail "uiautomator dump thất bại"; }
# Pixel Launcher ANR trên emulator lạnh che MainActivity: bấm Wait,
# mở lại Aegis, dump lại (tối đa 3 vòng).
for anr in 1 2 3; do
  grep -q "isn't responding" "$OUT/01-main.xml" || break
  echo "ANR dialog vòng $anr, bấm Wait rồi mở lại Aegis"
  python3 - "$OUT/01-main.xml" <<'PYEOF' > "$OUT/tap-anr.txt" || true
import re, sys
xml = open(sys.argv[1], encoding="utf-8").read()
m = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
PYEOF
  if [ -s "$OUT/tap-anr.txt" ]; then
    read -r AX AY < "$OUT/tap-anr.txt"
    adb_t shell input tap "$AX" "$AY" || true
  fi
  sleep 3
  adb_t shell am start -n "$PKG/.MainActivity" >>"$OUT/am-start.log" 2>&1 || true
  sleep 3
  adb_t shell uiautomator dump /sdcard/window_dump.xml >"$OUT/dump.log" 2>&1 || true
  adb_t pull /sdcard/window_dump.xml "$OUT/01-main.xml" >>"$OUT/dump.log" 2>&1 || true
done
# Trợ năng thật sau khi menu chính đã dump được.
adb_t shell settings put secure enabled_accessibility_services \
  "$PKG/$PKG.ControlAccessibilityService" || true
adb_t shell settings put secure accessibility_enabled 1 || true
sleep 2

# Chạm thật nút Bật AI theo bounds trong dump (không POST thay).
python3 - "$OUT/01-main.xml" <<'PY' > "$OUT/tap-power.txt"
import re, sys
xml = open(sys.argv[1], encoding="utf-8").read()
for m in re.finditer(r'text="Bật AI"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
    break
else:
    sys.exit("không thấy nút Bật AI trong dump")
PY
# Checklist luôn hiện ở menu chính: dòng đầu có thể dưới fold nên
# cuộn xuống dump lại trước khi kết luận thiếu.
if ! grep -q "checklist-accessibility-" "$OUT/01-main.xml"; then
  adb_t shell input swipe 500 1600 500 700 300 || true
  sleep 1
  adb_t shell uiautomator dump /sdcard/window_dump.xml >/dev/null || true
  adb_t pull /sdcard/window_dump.xml "$OUT/01-main.xml" >/dev/null || true
  adb_t shell input swipe 500 700 500 1600 300 || true
  sleep 1
fi
grep -q "checklist-" "$OUT/01-main.xml" || fail "checklist 14 dòng không hiện ở menu chính trước khi bật"
read -r PX PY < "$OUT/tap-power.txt"
adb_t shell input tap "$PX" "$PY"
sleep 5
adb_t shell pidof "$PKG" >/dev/null || fail "process chết sau Bật AI"
adb_t exec-out screencap -p > "$OUT/02-ai-on.png"
# Bật thật chưa: dump tươi (xóa file cũ trước, ghi log dump).
# Dump fail/treo = chưa kết luận, KHÔNG retap nút toggle (retap
# mù đảo Bật/Tắt); kênh độc lập token+/local/status phía dưới
# assert floating.visible mới là cổng thật.
AI_ON=0
for attempt in 1 2 3; do
  adb_t shell pidof "$PKG" >/dev/null || fail "process chết sau Bật AI (xem logcat)"
  adb_t shell rm -f /sdcard/window_dump.xml || true
  rm -f "$OUT/02-ai-on.xml"
  if adb_t shell uiautomator dump /sdcard/window_dump.xml >"$OUT/dump-ai-on.log" 2>&1 \
      && adb_t pull /sdcard/window_dump.xml "$OUT/02-ai-on.xml" >>"$OUT/dump-ai-on.log" 2>&1 \
      && [ -s "$OUT/02-ai-on.xml" ]; then
    if grep -q 'text="Tắt AI"' "$OUT/02-ai-on.xml"; then AI_ON=1; break; fi
    echo "dump tươi chưa thấy Tắt AI lần $attempt, chờ tiếp không retap"
  else
    echo "dump fail lần $attempt, chờ tiếp không retap (xem dump-ai-on.log)"
  fi
  sleep 3
done
echo "AI_ON dump=$AI_ON (0 = dump không kết luận, status phía dưới quyết định)"

# Token qua adb root (google_apis cho root) hoặc run-as;
# không in token ra log, chỉ ghi kết quả root/id chẩn đoán.
adb_t root > "$OUT/adb-root.log" 2>&1 || true
cat "$OUT/adb-root.log" || true
adb_t wait-for-device
for i in $(seq 1 60); do
  [ "$(adb_t shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
  sleep 2
done
echo "boot_completed=$(adb_t shell getprop sys.boot_completed 2>/dev/null || true)"
TOKEN=""
for i in $(seq 1 30); do
  TOKEN="$(adb_t shell cat "/data/data/$PKG/shared_prefs/phone_control.xml" 2>/dev/null | grep -oE '[0-9a-f]{48}' | head -1 || true)"
  [ -n "$TOKEN" ] || TOKEN="$(adb_t shell run-as "$PKG" cat shared_prefs/phone_control.xml 2>/dev/null | grep -oE '[0-9a-f]{48}' | head -1 || true)"
  [ -n "$TOKEN" ] && break
  sleep 2
done
if [ -z "$TOKEN" ]; then
  adb_t shell id > "$OUT/adb-id.txt" 2>&1 || true
  adb_t shell ls "/data/data/$PKG/shared_prefs/" > "$OUT/prefs-ls.txt" 2>&1 || true
  adb_t shell run-as "$PKG" ls shared_prefs/ >> "$OUT/prefs-ls.txt" 2>&1 || true
  cat "$OUT/adb-id.txt" "$OUT/prefs-ls.txt" || true
  fail "không lấy được token qua adb root/run-as (xem adb-root.log/prefs-ls.txt)"
fi
adb_t forward tcp:8765 tcp:8765 >/dev/null

# Toàn bộ assert HTTP/status/tap tab bằng python có deadline riêng.
TOKEN="$TOKEN" OUT="$OUT" timeout 240 python3 - <<'PY'
import json, os, subprocess, time, urllib.request

OUT = os.environ["OUT"]
TOKEN = os.environ["TOKEN"]
BASE = "http://127.0.0.1:8765"
SESSION = f"emu-{int(time.time())}"
seq = 0

def req(method, path, body=None):
    r = urllib.request.Request(BASE + path, method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={"Authorization": "Bearer " + TOKEN,
                 "Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=15) as resp:
        return json.loads(resp.read().decode())

def status(name):
    st = req("GET", "/local/status")
    with open(f"{OUT}/{name}.json", "w", encoding="utf-8") as f:
        json.dump(st, f, ensure_ascii=False, indent=1)
    return st

def floating(st):
    return st.get("floating") or {}

def wait_for(name, pred, deadline_s=60):
    end = time.time() + deadline_s
    last = None
    seen = []
    while time.time() < end:
        t0 = time.time()
        try:
            last = status(name)
            fl = floating(last)
            # Wait-log đủ chẩn đoán frame WM rỗng (FAIL 05-done
            # PR#6 loc[0,0] params[28,170]): paramsW/H,
            # contentHeight, userHidden, intent/generation,
            # selfHeal+repairStage/frozen, attach errors.
            key = (fl.get("state"), fl.get("visible"),
                   fl.get("detailBubbleVisible"),
                   fl.get("bubbleAutoHidden"), fl.get("attachCount"),
                   fl.get("bubbleRootVisibility"),
                   fl.get("bubbleRootWidth"), fl.get("bubbleRootHeight"),
                   fl.get("bubbleGlobalVisible"),
                   fl.get("bubbleRootAlpha"),
                   fl.get("bubbleParamsX"), fl.get("bubbleParamsY"),
                   fl.get("bubbleLocationOnScreen"),
                   fl.get("bubbleGlobalRect"),
                   fl.get("bubbleParamsWidth"),
                   fl.get("bubbleParamsHeight"),
                   fl.get("bubbleContentHeight"),
                   fl.get("bubbleUserHidden"),
                   fl.get("bubbleIntentId"), fl.get("bubbleGeneration"),
                   fl.get("bubbleSelfHealCount"),
                   fl.get("lastBubbleSelfHealAction"),
                   fl.get("bubbleRepairStage"),
                   fl.get("bubbleGeometryFrozen"),
                   fl.get("lastBubbleAttachError"))
            if not seen or seen[-1][1] != key:
                seen.append((round(t0, 3), key,
                             round(time.time() - t0, 3)))
                print(f"wait {name}: state={key[0]} visible={key[1]} "
                      f"bubble={key[2]} autoHidden={key[3]} "
                      f"attach={key[4]} rootVis={key[5]} "
                      f"rootWH={key[6]}x{key[7]} global={key[8]} "
                      f"alpha={key[9]} params={key[10]},{key[11]} "
                      f"loc={key[12]} rect={key[13]} "
                      f"paramsW={key[14]} paramsH={key[15]} "
                      f"contentHeight={key[16]} userHidden={key[17]} "
                      f"intent={key[18]} generation={key[19]} "
                      f"selfHeal={key[20]}:{key[21]} "
                      f"repairStage={key[22]} frozen={key[23]} "
                      f"attachError={key[24]!r} "
                      f"status_s={seen[-1][2]}",
                      flush=True)
            if pred(last):
                return last
        except Exception as e:
            last = {"error": type(e).__name__}
            print(f"wait {name}: status error {type(e).__name__} "
                  f"after {time.time() - t0:.3f}s", flush=True)
        # Poll 0,25s: cửa sổ done chỉ 4,5s, poll 1s + status chậm
        # có thể lỡ hẳn done dù bubble đã hiện đúng.
        time.sleep(0.25)
    fl = (last or {}).get("floating") or {}
    # Timeout: chụp screenshot + dumpsys window vào evidence
    # trước khi FAIL, phân biệt frame WM rỗng/bubble GONE/panel
    # che mà không cần chạy lại (FAIL 05-done PR#6). Lỗi chụp
    # không che lỗi timeout gốc.
    try:
        shot(f"{name}-timeout")
    except Exception as e:
        print(f"timeout screenshot fail {name}: {type(e).__name__}",
              flush=True)
    try:
        with open(f"{OUT}/{name}-timeout-dumpsys-window.txt", "w",
                  encoding="utf-8", errors="ignore") as fh:
            subprocess.run(["adb", "shell", "dumpsys", "window"],
                           stdout=fh, stderr=subprocess.STDOUT,
                           timeout=30, check=False)
    except Exception as e:
        print(f"timeout dumpsys window fail {name}: "
              f"{type(e).__name__}", flush=True)
    keys = ("visible", "rootAttached", "state", "detailBubbleVisible",
            "bubbleRootAttached", "bubbleRootVisibility",
            "bubbleRootAlpha", "bubbleAutoHidden", "bubbleBounds",
            "attachCount", "detachCount", "attachPending",
            "orphanRootAttached", "orphanBubbleAttached",
            "lastEnsureAction", "overlayType",
            "attachOwnerMatchesAccessibility", "expanded",
            "phoneOpActive", "phaseQueueDepth", "detailBubbleText",
            "bubbleParamsX", "bubbleParamsY", "bubbleParamsWidth",
            "bubbleParamsHeight", "bubbleContentHeight",
            "bubbleUserHidden", "bubbleIntentId", "bubbleGeneration",
            "bubbleSelfHealCount", "lastBubbleSelfHealAction",
            "bubbleRepairStage", "bubbleGeometryFrozen",
            "lastBubbleAttachError", "bubbleLocationOnScreen",
            "bubbleGlobalRect", "bubbleGlobalVisible")
    raise SystemExit(f"EMULATOR-UI FAIL: chờ {name} quá {deadline_s}s "
                     f"(screenshot+dumpsys window: {name}-timeout*): "
                     f"{json.dumps({k: fl.get(k) for k in keys}, ensure_ascii=False)[:2000]}")

def progress(state, title, detail, done, nxt, step, completed):
    global seq
    seq += 1
    out = req("POST", "/local/progress", {
        "state": state, "titleVi": title, "detailVi": detail,
        "doneDetailVi": done, "nextDetailVi": nxt,
        "stepCurrent": step, "stepTotal": 2,
        "completedSteps": completed, "subCurrent": completed,
        "subTotal": 2, "agentVi": "Debug-Device",
        "progressSession": SESSION, "progressSeq": seq,
        "timeoutMs": 180000})
    assert out.get("ok"), f"progress {state} bị từ chối: {out}"
    fl = out.get("floating") or {}
    print(f"progress {state}: floating state={fl.get('state')} "
          f"visible={fl.get('visible')} "
          f"bubble={fl.get('detailBubbleVisible')} "
          f"autoHidden={fl.get('bubbleAutoHidden')} "
          f"attach={fl.get('attachCount')} "
          f"rootVis={fl.get('bubbleRootVisibility')} "
          f"rootWH={fl.get('bubbleRootWidth')}x{fl.get('bubbleRootHeight')} "
          f"global={fl.get('bubbleGlobalVisible')} "
          f"alpha={fl.get('bubbleRootAlpha')}", flush=True)
    return out

def shot(name):
    with open(f"{OUT}/{name}.png", "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"],
                       stdout=f, timeout=30, check=True)
    subprocess.run(["adb", "shell", "uiautomator", "dump",
                    "/sdcard/window_dump.xml"],
                   timeout=30, check=False, capture_output=True)
    subprocess.run(["adb", "pull", "/sdcard/window_dump.xml",
                    f"{OUT}/{name}.xml"], timeout=30, check=False,
                   capture_output=True)

def tap(x, y):
    subprocess.run(["adb", "shell", "input", "tap", str(int(x)), str(int(y))],
                   timeout=30, check=True)

# AI bật thật: phiên HTTP sống + icon nổi visible.
st = wait_for("03-status-ai-on",
              lambda s: floating(s).get("visible") is True)
assert floating(st).get("overlayPermission"), "overlay chưa cấp"

# processing -> bubble hiện.
progress("processing", "Debug emulator: bước 1",
         "Kiểm tra bubble processing trên emulator",
         "Chưa xong bước nào", "Phát done giữ 4,5 giây", 1, 0)
st = wait_for("04-processing",
              lambda s: floating(s).get("state") == "processing"
              and floating(s).get("detailBubbleVisible") is True, 30)
shot("04-processing")

# done -> giữ icon+bubble, sau 2 giây vẫn done (chưa auto-idle).
progress("done", "Debug emulator: xong",
         "Đã kiểm tra processing", "Processing hiện bubble thật",
         "Phát processing lại", 2, 2)
st = wait_for("05-done",
              lambda s: floating(s).get("state") == "done"
              and floating(s).get("visible") is True
              and floating(s).get("detailBubbleVisible") is True, 30)
time.sleep(2)
st = status("06-done-held")
shot("05-done")
assert floating(st).get("state") == "done", \
    f"done không giữ đủ: {floating(st).get('state')}"

# processing sau done -> hiện lại (không GONE/mất icon).
progress("processing", "Debug emulator: chạy lại",
         "Kiểm tra processing sau done hiện lại",
         "Done đã giữ đủ", "Mở panel chạm 3 tab", 1, 0)
st = wait_for("07-processing-again",
              lambda s: floating(s).get("state") == "processing"
              and floating(s).get("visible") is True
              and floating(s).get("detailBubbleVisible") is True, 30)
shot("07-processing-again")

# Danh sách AI: đủ 7 Lead+6, mỗi thẻ có active/off rõ.
agents = floating(st).get("agents") or []
names = [a.get("agent") for a in agents]
assert names == ["Lead", "Code-Main", "Code-Sup", "UI-Emulator",
                 "UI-Device", "Debug-Emulator", "Debug-Device"], names
assert all(isinstance(a.get("active"), bool) for a in agents), agents
dbg = [a for a in agents if a["agent"] == "Debug-Device"][0]
assert dbg["active"] is True, f"Debug-Device phải active: {dbg}"

# Mở panel bằng chạm đúp icon thật (bounds từ statusJson).
bounds = floating(st).get("mainIconVisualBounds") or []
assert len(bounds) == 4 and bounds[0] >= 0, f"icon bounds sai: {bounds}"
cx, cy = (bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2
for attempt in range(3):
    subprocess.run(["adb", "shell",
                    f"input tap {cx} {cy}; input tap {cx} {cy}"],
                   timeout=30, check=True)
    try:
        st = wait_for("08-panel-open",
                      lambda s: floating(s).get("expanded") is True
                      and floating(s).get("journalVisible") is True
                      and (floating(s).get("journalTabBounds") or [-1])[0] >= 0
                      and (floating(s).get("helperTabBounds") or [-1])[0] >= 0
                      and (floating(s).get("agentsTabBounds") or [-1])[0] >= 0, 20)
        break
    except SystemExit:
        if attempt == 2:
            raise
        time.sleep(1)
shot("08-panel-open")

# Chạm thật từng tab theo bounds statusJson, assert panelPage.
for page, key, visible_key in (
        ("journal", "journalTabBounds", "journalVisible"),
        ("helper", "helperTabBounds", "helperVisible"),
        ("agents", "agentsTabBounds", "agentsVisible")):
    b = floating(st).get(key) or []
    assert len(b) == 4 and b[0] >= 0, f"{key} sai: {b}"
    tap((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
    st = wait_for(f"09-panel-{page}",
                  lambda s, p=page, v=visible_key:
                  floating(s).get("panelPage") == p
                  and floating(s).get(v) is True, 20)
    shot(f"09-panel-{page}")
    if page == "agents":
        agents = floating(st).get("agents") or []
        assert len(agents) == 7, agents
        assert floating(st).get("panelPage") == "agents"
        assert floating(st).get("agentsVisible") is True



# Thẻ xác nhận pending: chỉ 2 nút lựa chọn, không Hủy yêu cầu thừa,
# font lớn vẫn rõ (dump + screenshot artifact).
b = floating(st).get("journalTabBounds") or []
tap((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
st = wait_for("09b-journal", lambda s: floating(s).get("panelPage") == "journal", 20)
req("POST", "/local/confirm-card", {
    "id": "emu-card-1", "titleVi": "Gửi Messenger cho cục dàng bé bỏng?",
    "detailVi": "Nội dung: anh về tới rồi nha. Chưa gửi khi chưa xác nhận.",
    "choices": ["Xác nhận gửi", "Hủy"]})
st = wait_for("09b-card-pending",
              lambda s: floating(s).get("confirmCardPending") == "emu-card-1"
              and floating(s).get("actionRowVisible") is True
              and floating(s).get("confirmButtonVisible") is True
              and floating(s).get("cancelButtonVisible") is True
              and (floating(s).get("confirmButtonBounds") or [-1])[0] >= 0
              and (floating(s).get("cancelButtonBounds") or [-1])[0] >= 0, 30)
shot("09b-card-pending")
assert st.get("confirmCards", {}).get("pending", {}).get("id") == "emu-card-1"

# Playbook tổng quát có tham số (Code-Sup): dry-run match execute=false
# (không gửi Messenger thật, không chạm Wi-Fi), list_junk thật trên
# cache emulator, delete fail-closed, dọn rác chưa xóa trước xác nhận.
def playbook(text, execute=False):
    return req("POST", "/local/playbook",
               {"op": "trigger", "text": text, "execute": execute})
pb = playbook('Nhắn Messenger cho "Bạn Test" là "xin chào emulator"')
assert pb.get("playbookId") == "messenger-send-generic", pb
assert pb.get("confirmBeforeExecute") is True and pb.get("executed") is False, pb
assert "open_conversation" in (pb.get("stepActions") or []), pb
assert "type_text" in (pb.get("stepActions") or []), pb
pb = playbook("Nhắn Messenger cho Bạn Test: xin chào không ngoặc")
assert pb.get("playbookId") == "messenger-send-generic", pb
pb = playbook('Chạm chữ "Bluetooth" kiểm chứng thấy "Bluetooth"')
assert pb.get("playbookId") == "tap-text-generic", pb
assert (pb.get("stepActions") or [])[0] == "assert_text", pb
pb = playbook("Mở Cài đặt Bluetooth")
assert pb.get("playbookId") == "open-settings-section", pb
pb = playbook("Mở Cài đặt Wi-Fi")
assert pb.get("playbookId") == "settings-blocked-wifi", pb
pb = playbook("Chạm Wi-Fi trong Cài đặt", execute=True)
assert pb.get("playbookId") == "tap-blocked-wifi-settings", pb
assert pb.get("action") == "ask_user", pb
req("POST", "/local/playbook", {"op": "cancel"})
pb = playbook("Bật Play Protect")
assert pb.get("playbookId") == "set-play-protect", pb
pb = playbook("Dọn rác cache")
assert pb.get("playbookId") == "junk-cleanup-generic", pb
assert pb.get("stepActions") == ["list_junk"], pb
# Seed 1 file rác cũ trong cache riêng của app (emulator, adb root).
subprocess.run(["adb", "shell",
    "mkdir -p /data/data/vn.hao.phonecontrol/cache && "
    "printf aegis-junk-test > /data/data/vn.hao.phonecontrol/cache/aegis-junk-test.tmp && "
    "touch -t 202001010000 /data/data/vn.hao.phonecontrol/cache/aegis-junk-test.tmp"],
    timeout=30, check=False, capture_output=True)
lj = req("POST", "/local/do", {"action": "list_junk", "scope": "cache"})
assert lj.get("ok") is True and lj.get("deleted") is False, lj
assert lj.get("listId"), lj
seeded = [i for i in (lj.get("items") or [])
          if i.get("name") == "aegis-junk-test.tmp"]
assert seeded, f"list_junk không thấy file rác đã seed: {lj}"
dj = req("POST", "/local/do", {"action": "delete_confirmed_junk",
         "listId": lj["listId"]})
assert dj.get("ok") is False and dj.get("error") == "junk_delete_not_confirmed", dj
dj = req("POST", "/local/do", {"action": "delete_confirmed_junk",
         "listId": "junk-sai", "confirmed": True})
assert dj.get("ok") is False and dj.get("error") == "junk_list_id_mismatch", dj
# Trigger dọn rác thật: chỉ liệt kê + chờ xác nhận, file còn nguyên.
pb = playbook("Dọn rác cache", execute=True)
assert pb.get("playbookId") == "junk-cleanup-generic", pb
assert pb.get("action") == "ask_user", pb
st = status("09c-junk-await-confirm")
pend = ((st.get("playbooks") or {}).get("pendingConfirm") or {})
assert pend.get("kind") == "junk_delete" and pend.get("listId"), pend
ls = subprocess.run(["adb", "shell", "ls",
    "/data/data/vn.hao.phonecontrol/cache/aegis-junk-test.tmp"],
    timeout=30, capture_output=True, text=True)
assert "aegis-junk-test.tmp" in ls.stdout, \
    "file rác bị xóa trước khi xác nhận danh sách"
req("POST", "/local/playbook", {"op": "cancel"})
print("EMULATOR-UI PASS playbook tổng quát: Messenger/tap/Cài đặt/"
      "Play Protect dry-run, list_junk thật, delete fail-closed, "
      "chưa xóa trước xác nhận")

# P0 regression tắt -> bật -> tắt: process sống, không crash lặp,
# checklist vẫn hiện, nút đổi đúng trạng thái thật.
def dump_xml(name):
    import os as _os
    for _try in range(3):
        try: _os.remove(f"{OUT}/{name}.xml")
        except FileNotFoundError: pass
        r=subprocess.run(["adb","shell","uiautomator","dump","/sdcard/window_dump.xml"],
                       timeout=30, check=False, capture_output=True, text=True)
        subprocess.run(["adb","pull","/sdcard/window_dump.xml",f"{OUT}/{name}.xml"],
                       timeout=30, check=False, capture_output=True)
        try:
            data=open(f"{OUT}/{name}.xml",encoding="utf-8",errors="ignore").read()
            if data.strip(): return data
        except FileNotFoundError:
            pass
        with open(f"{OUT}/dump-retry.log","a",encoding="utf-8") as fh:
            fh.write(f"{name} try={_try} rc={r.returncode} out={r.stdout!r} err={r.stderr!r}\n")
        time.sleep(2)
    return ""
def tap_text(name,label,deadline=60):
    import re as _re
    end=time.time()+deadline
    while time.time()<end:
        xml=dump_xml(name)
        m=_re.search(r'text="'+label+r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',xml)
        if m:
            x1,y1,x2,y2=map(int,m.groups());tap((x1+x2)//2,(y1+y2)//2);return xml
        # nút có thể dưới fold: vuốt lên rồi thử lại
        _sz=subprocess.run(["adb","shell","wm","size"],timeout=30,
                           capture_output=True,text=True).stdout
        _m=_re.search(r"(\d+)x(\d+)",_sz)
        _w,_h=(int(_m.group(1)),int(_m.group(2))) if _m else (1080,2400)
        subprocess.run(["adb","shell","input","swipe",str(_w//2),str(int(_h*0.8)),
                        str(_w//2),str(int(_h*0.35)),"300"],
                       timeout=30,check=False,capture_output=True)
        time.sleep(1)
    raise SystemExit(f"EMULATOR-UI FAIL: không thấy nút {label}")
def assert_alive():
    r=subprocess.run(["adb","shell","pidof","vn.hao.phonecontrol"],
                     timeout=30,capture_output=True,text=True)
    assert r.stdout.strip(), "process chết sau tắt/bật (crash)"
b = floating(st).get("cancelButtonBounds") or []
if len(b) == 4 and b[0] >= 0:
    tap((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
    time.sleep(2)
# Đóng panel nổi trước khi chạm nút nguồn trong MainActivity:
# panel mở che màn hình chính, dump không thấy nút Tắt AI.
req("POST", "/local/floating", {"action": "collapse"})
st = wait_for("09d-collapsed",
              lambda s: floating(s).get("expanded") is False, 20)
def tap_power(name,label):
    # uiautomator dump lỗi "could not get idle state" khi Trợ năng
    # Aegis đang bật: tap thật theo powerButtonBounds từ status JSON,
    # nhãn phải khớp trạng thái thật trước khi chạm.
    st=wait_for(name, lambda s: s.get("powerButtonLabel")==label
                and len(s.get("powerButtonBounds") or [])==4
                and (s.get("powerButtonBounds") or [-1])[0]>=0, 30)
    b=st["powerButtonBounds"]
    tap((b[0]+b[2])//2,(b[1]+b[3])//2)
for cycle in (1,2):
    subprocess.run(["adb","shell","am","start","-n",
                    "vn.hao.phonecontrol/.MainActivity"],
                   timeout=30,check=True,capture_output=True)
    time.sleep(2)
    tap_power(f"10-off-{cycle}","Tắt AI")
    time.sleep(6);assert_alive();shot(f"10-off-{cycle}")
    _sz=subprocess.run(["adb","shell","wm","size"],timeout=30,
                       capture_output=True,text=True).stdout
    import re as _re2
    _m=_re2.search(r"(\d+)x(\d+)",_sz)
    _w,_h=(int(_m.group(1)),int(_m.group(2))) if _m else (1080,2400)
    subprocess.run(["adb","shell","input","swipe",str(_w//2),str(int(_h*0.35)),
                    str(_w//2),str(int(_h*0.8)),"300"],
                   timeout=30,check=False,capture_output=True)
    time.sleep(1)
    # Tắt AI dừng relay/server nên không poll status được; Trợ năng
    # đã gỡ nên uiautomator dump lại dùng được để verify Bật AI.
    xml=""
    for _try in range(15):
        xml=dump_xml(f"10-off-{cycle}")
        if "Bật AI" in xml: break
        time.sleep(2)
    assert "Bật AI" in xml, f"cycle {cycle}: tắt xong không hiện Bật AI"
    assert "checklist-" in xml or "Helper / tác vụ" in xml, "checklist mất sau tắt"
    if cycle==1:
        tap_text("11-on-again","Bật AI");time.sleep(5);assert_alive()
        shot("11-on-again")
        st=wait_for("11-on-again",
                    lambda s: floating(s).get("visible") is True, 30)
        fl=floating(st)
        assert fl.get("attachCount",0)-fl.get("detachCount",0)<=1, \
            f"double attach: attach={fl.get('attachCount')} detach={fl.get('detachCount')}"
print("EMULATOR-UI PASS tắt->bật->tắt không crash, checklist luôn hiện")
print("EMULATOR-UI PASS processing->done giữ->processing, "
      "panel 3 tab tap thật, Danh sách AI đủ 7")
PY

if adb_t logcat -d | grep -E "FATAL EXCEPTION" | grep -q "$PKG"; then
  adb_t logcat -d > "$OUT/logcat.txt" || true
  fail "fatal crash trong logcat"
fi
adb_t logcat -d > "$OUT/logcat.txt" || true
echo "emulator-ui OK, evidence: $OUT"
ls -l "$OUT"
