#!/usr/bin/env python3
"""Fault-injection logic test cho biên nhận tắt máy Aegis 0.9.107.

Không chạm điện thoại. Phần 1 mô phỏng đúng luật canonical/hash/seq/
verdict/target của ShutdownReceipt.java trên JSON thật (ghi nguyên tử
tmp->rename trong thư mục tạm). Phần 2 kiểm tra tĩnh các điểm ép trong
source (phoneOpActive, bank guard, bind không tự xin quyền, VLM
single-flight...). Đây là test logic, không thay kiểm chứng trên máy:
probe Android thật + pin riêng Aegis vẫn phải đo trên máy.
"""
import hashlib
import json
import os
import pathlib
import tempfile

ROOT = pathlib.Path(__file__).parent
SRC = ROOT / "app/src/main/java/vn/hao/phonecontrol"

ITEMS = ["termux", "adb_pair", "virtual_display", "vlm", "adb_shell",
         "tailscale_vpn", "adb_wifi", "accessibility", "helper_session",
         "overlay", "relay", "llm", "wifi", "rotation", "battery_temp"]


def canonical(v):
    if v is None:
        return "null"
    if isinstance(v, dict):
        return "{" + ",".join(
            json.dumps(k, ensure_ascii=False) + ":" + canonical(v[k])
            for k in sorted(v)) + "}"
    if isinstance(v, list):
        return "[" + ",".join(canonical(x) for x in v) + "]"
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, (int, float)):
        return str(int(v))
    return json.dumps(str(v), ensure_ascii=False)


def content_hash(receipt):
    copy = {k: v for k, v in receipt.items() if k != "hash"}
    return hashlib.sha256(canonical(copy).encode()).hexdigest()


def write_atomic(path, receipt):
    receipt["hash"] = content_hash(receipt)
    tmp = str(path) + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(json.dumps(receipt, ensure_ascii=False))
        f.flush()
        os.fsync(f.fileno())
    os.rename(tmp, path)
    back = json.loads(pathlib.Path(path).read_text(encoding="utf-8"))
    assert back["hash"] == content_hash(back), "readback hash"
    return back


def probe(item, state, readable=True, **extra):
    d = {"id": item, "labelVi": item, "state": state, "detail": state,
         "source": "test", "readable": readable, "atMs": 1000}
    d.update(extra)
    return d


def target_result(item, before, after):
    if not after or not after.get("readable"):
        return "unknown"
    state = after["state"]
    if item == "termux":
        return "ok" if state in ("frozen", "not_installed") else "error"
    if item == "adb_pair":
        # Ghép một lần giữ nguyên khi tắt (không thu hồi ghép nối):
        # before on/off phải giữ đúng, đổi trạng thái là error.
        return "ok" if before and state == before["state"] else "error"
    if item in ("virtual_display", "vlm", "adb_shell", "adb_wifi",
                "accessibility", "helper_session", "overlay", "relay", "llm"):
        return "ok" if state == "off" else "error"
    if item == "tailscale_vpn":
        if before and before.get("aegisTurnedOn"):
            return "ok" if state == "off" else "error"
        return "ok" if before and state == before["state"] else "error"
    if item == "wifi":
        return "ok" if before and after["radioOn"] == before["radioOn"] else "error"
    if item == "rotation":
        return "ok" if before and after["accelerometer"] == before["accelerometer"] \
            and after["userRotation"] == before["userRotation"] else "error"
    if item == "battery_temp":
        return "ok" if state == "recorded" else "unknown"
    return "unknown"


def clean_before():
    return [
        probe("termux", "on"), probe("adb_pair", "on"),
        probe("virtual_display", "off"), probe("vlm", "off"),
        probe("adb_shell", "on"),
        probe("tailscale_vpn", "on", aegisTurnedOn=True),
        probe("adb_wifi", "on"), probe("accessibility", "on"),
        probe("helper_session", "on"), probe("overlay", "on"),
        probe("relay", "on"), probe("llm", "on"),
        probe("wifi", "on", radioOn=True, connected=True),
        probe("rotation", "locked", accelerometer=0, userRotation=0),
        probe("battery_temp", "recorded", batteryPercent=80,
              temperatureTenthsC=315),
    ]


def clean_after(before):
    states = {"termux": "frozen", "adb_pair": "on", "virtual_display": "off",
              "vlm": "off", "adb_shell": "off", "tailscale_vpn": "off",
              "adb_wifi": "off", "accessibility": "off",
              "helper_session": "off", "overlay": "off", "relay": "off",
              "llm": "off", "wifi": "on", "rotation": "locked",
              "battery_temp": "recorded"}
    out = []
    for b in before:
        extra = {k: b[k] for k in ("radioOn", "connected", "accelerometer",
                                   "userRotation", "batteryPercent",
                                   "temperatureTenthsC", "aegisTurnedOn")
                 if k in b}
        out.append(probe(b["id"], states[b["id"]], **extra))
    return out


def verdict(receipt, prefs_seq, now_states=None):
    if receipt is None:
        return "unverified_no_receipt" if prefs_seq == 0 else "unverified_missing"
    if receipt.get("hash") != content_hash(receipt):
        return "unverified_hash_mismatch"
    if receipt["seq"] < prefs_seq:
        return "unverified_seq_rollback"
    if not receipt.get("complete"):
        return "unverified_incomplete"
    if receipt.get("result") != "clean":
        return "verified_not_clean"
    before = {b["id"]: b for b in receipt["before"]}
    for item in ITEMS:
        if item in ("wifi", "rotation", "battery_temp"):
            continue
        if item == "tailscale_vpn" and not before[item].get("aegisTurnedOn"):
            continue
        if target_result(item, before[item], now_states[item]) != "ok":
            return "incident_on_at_start:" + item
    return "verified_clean"


def main():
    passed = []
    with tempfile.TemporaryDirectory() as td:
        path = pathlib.Path(td) / "aegis-shutdown-receipt.json"
        before = clean_before()
        after = clean_after(before)
        results = [target_result(b["id"], b, a) for b, a in zip(before, after)]
        assert results == ["ok"] * len(ITEMS), results

        # Ca 1: tắt bình thường -> biên nhận đủ, hash khớp, bật lại sạch.
        receipt = {"schema": 1, "seq": 7, "phase": "shutdown", "complete": True,
                   "source": "test", "startedAtMs": 1, "endedAtMs": 2,
                   "result": "clean", "before": before, "after": after,
                   "errorItems": [], "unknownItems": []}
        saved = write_atomic(path, dict(receipt))
        now = {a["id"]: a for a in after}
        assert verdict(saved, 7, now) == "verified_clean"
        passed.append("1 normal shutdown clean + hash + restart verify")

        # Ca 2: giết giữa lúc tắt -> dở dang, không báo sạch.
        partial = dict(receipt, seq=8, phase="shutting_down", complete=False,
                       result="in_progress", after=after[:3])
        saved = write_atomic(path, partial)
        assert verdict(saved, 8, now) == "unverified_incomplete"
        # Heartbeat dở dang cũng vậy.
        hb = dict(partial, phase="on_heartbeat", heartbeatAtMs=5)
        assert verdict(write_atomic(path, hb), 8, now) == "unverified_incomplete"
        passed.append("2 kill mid-shutdown / heartbeat -> unverified")

        # Ca 3: sửa tay một trường -> hash sai, bị từ chối. Seq lùi cũng vậy.
        tampered = json.loads(json.dumps(receipt))
        tampered["result"] = "clean"
        tampered["after"][0]["state"] = "on"  # sửa tay, không tính lại hash
        tampered["hash"] = content_hash(receipt)
        assert verdict(tampered, 7, now) == "unverified_hash_mismatch"
        rollback = write_atomic(path, dict(receipt, seq=3))
        assert verdict(rollback, 7, now) == "unverified_seq_rollback"
        assert verdict(None, 7) == "unverified_missing"
        passed.append("3 tamper hash / seq rollback / missing -> unverified")

        # Ca 4: helper cố tình để bật sau tắt -> incident đúng tên.
        saved = write_atomic(path, dict(receipt))
        now_on = dict(now)
        now_on["termux"] = probe("termux", "on")
        assert verdict(saved, 7, now_on) == "incident_on_at_start:termux"
        # Unknown không thành ok.
        assert target_result("llm", before[11],
                             probe("llm", "unknown", readable=False)) == "unknown"
        passed.append("4 helper left on -> incident; unknown != ok")

        # Ca 5: khóa xoay + Wi-Fi giữ nguyên trước/sau; đổi là error.
        rot_before = before[13]
        assert target_result("rotation", rot_before, after[13]) == "ok"
        changed = probe("rotation", "unlocked", accelerometer=1, userRotation=0)
        assert target_result("rotation", rot_before, changed) == "error"
        wifi_off = probe("wifi", "off", radioOn=False, connected=False)
        assert target_result("wifi", before[12], wifi_off) == "error"
        passed.append("5 rotation/wifi preserved; change -> error")

        # Ghi dở: tmp còn sót, file chính cũ nguyên vẹn (atomic rename).
        pathlib.Path(str(path) + ".tmp").write_text("{partial", encoding="utf-8")
        still = json.loads(path.read_text(encoding="utf-8"))
        assert still["hash"] == content_hash(still)
        passed.append("atomic tmp leftover does not corrupt receipt")

    # Ca 6: pin riêng Aegis cho heartbeat — KHÔNG chạy không máy.
    passed.append("6 battery per-app: MANUAL on-device only (Settings > Pin > "
                  "Aegis), not run here")

    # Kiểm tra tĩnh điểm ép trong source.
    def src(name):
        return (SRC / name).read_text(encoding="utf-8")

    fb = src("FloatingButton.java")
    assert "phoneOpActive" in fb and "phoneOpBegin" in fb and "phoneOpInterleaved()" in fb
    assert "Không terminal khi remote còn chạy" in fb
    assert "LeadingMarginSpan.Standard(indentPx, indentPx)" in fb
    assert "panelWidthPx" in fb and "Math.min(dp(c, 356)" in fb
    boot = src("BootstrapManager.java")
    assert "helperActivityAtMs" in boot and "watchdogLanes" in boot
    assert "verifyRelease" in boot and "Thuần đọc" in boot
    assert "chưa kiểm chứng đóng băng" in boot
    assert "bank_mode_active_helpers_blocked" in boot
    http = src("HttpServer.java")
    assert "bankBlockedRoute" in http and "bank_mode_active_blocked" in http
    priv = src("PrivilegeManager.java")
    assert "HELPER_END_BANK_GUARD" in priv
    near = src("NearRootManager.java")
    assert "adb_pairing_required_needs_user_code" in near
    assert "hail_removed_use_helper_freeze_adb_embedded" in near
    assert "adb_shell_unavailable:" in near and '"uid=2000"' in near
    vlm = src("LocalModel.java")
    assert "vlmInFlight" in vlm and "vlm_busy" in vlm
    clean = src("CleanOffState.java")
    assert "cleanGeneration" in clean and "heavyPendingGeneration" in clean
    assert "markProbedRow" in clean
    main = src("MainActivity.java")
    assert "addReceiptRows" in main and "Đã tắt sạch" in main
    assert "powerManualExpanded" in main and "setMinimumHeight(dp(48))" in main
    rec = src("ShutdownReceipt.java")
    assert "renameTo" in rec and "HEARTBEAT_WRITE_MS = 300000" in rec
    # UI FAIL 0.9.107 -> 0.9.108 guards.
    assert "confirmInFlightId" in fb and "pendingId.equals(confirmInFlightId)" in fb
    assert "phoneOpFinished" in fb and '"verifying".equals(s)' in fb
    assert "Math.min(timeout, 30000L)" in fb
    assert "detailMeta.setMaxLines" not in fb and "detailTitle.setMaxLines" not in fb
    assert "title.setMaxLines(3)" not in fb and "detail.setMaxLines(3)" not in fb
    assert "dp(base,64)" in fb  # duration column fixed
    assert "effectiveImePx" in fb and "availH - fixedH" in fb
    assert "actionH" not in fb.split("adjustExpandedForKeyboard")[1].split("private static void expand")[0]
    assert "confirmScroll" in fb
    assert 'label = "Chờ nhu cầu"' in main
    assert "receiptShownSeq" in main and "verdictProblem" in main
    assert "entryColors.add(journalStateColor" in fb and "agentViForState" in fb
    assert "Math.max(0, screenWidth(c) - dp(c, 16))" in fb
    assert "Trượt thanh này để treo" in fb and 'afkText.substring' not in fb
    boot_src = boot
    assert "FloatingButton.phoneOpFinished(laneToken)" in boot_src
    assert "Đã tắt · chỉ mở khi việc cần" not in boot_src
    passed.append("static source guards (phoneOp/bank/bind/VLM/CleanOff/UI)")
    passed.append("0.9.108 UI guards (confirm/phoneOp/bubble/helper/AFK/receipt/journal)")
    # UI FAIL 0.9.108 -> 0.9.109 guards (5 lỗi chặn).
    assert near.count("finally { FloatingButton.phoneOpFinished(token); }") == 7  # bind/shellExec/ensure/helperFreeze/freezePackages/termux/VD (hail đã bỏ, không wrapper)
    for wrapper in ("bindInternal", "helperFreezeInternal", "termuxInternal",
                    "hail", "virtualDisplayInternal"):
        assert wrapper in near, wrapper
    assert "Relay đã nối lại" in fb and fb.count("phoneOpFinished(token);") >= 2
    assert "Gắn lại lớp phủ Aegis" in fb
    assert 'if ("done".equals(s) || "cancelled".equals(s) || "stuck".equals(s))' in fb
    assert "Auto-idle trực tiếp" in fb and "Terminal trực tiếp" in fb
    assert "float floorSize = 12f * scaledDensity" in fb
    assert "shrunk >= floorSize" in fb and "11f *" not in fb
    assert "paint.setTextSize(floorSize)" in fb
    assert "Color.rgb(192, 132, 252)" in fb and "Color.rgb(167, 139, 250)" in fb
    assert "Color.rgb(168, 85, 247)" not in fb and "Color.rgb(139, 92, 246)" not in fb
    # Contrast tím journal trên nền than CARD rgb(13,19,32) >= 4.5:1.
    def _lum(rgb):
        def ch(c):
            c = c / 255.0
            return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
        r, g, b = (ch(c) for c in rgb)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    bg_lum = _lum((13, 19, 32))
    for rgb in ((192, 132, 252), (167, 139, 250)):
        ratio = (_lum(rgb) + 0.05) / (bg_lum + 0.05)
        assert ratio >= 4.5, (rgb, ratio)
    assert "addOnLayoutChangeListener" in fb and "hideTabs" in fb
    assert "panelTitleNaturalH" in fb and "pageTabsNaturalH" in fb
    assert "powerHelperEnsureSeeded" in main
    assert "Seed mốc helper" in main
    passed.append("0.9.109 UI guards (NearRoot finally/phoneOp/AFK 12sp/"
                  "journal contrast/keyboard shrink/helper seed)")

    # UI FAIL 0.9.109 -> 0.9.110 guards (2 lỗi chặn).
    # (1) phoneOp refcount/token: không còn clear không chủ ở bất kỳ file.
    all_src = "\n".join(src(f.name) for f in SRC.glob("*.java"))
    assert "phoneOpFinished()" not in all_src
    assert "public static synchronized long phoneOpBegin" in fb
    assert "public static synchronized void phoneOpFinished(long token)" in fb
    assert "phoneOpOwners" in fb and "phoneOpOwnerCount" in fb
    assert "schedulePhoneOpDeadline(token" in fb  # deadline gỡ đúng chủ
    assert "phoneOpFinishedEvent()" in fb  # auto-idle/terminal đúng chủ event
    assert "comp.phoneOpToken" in boot  # Bootstrap lane song song riêng token
    assert priv.count("finally { FloatingButton.phoneOpFinished(token); }") == 3  # begin/end + tap async (0.9.111)
    idle_src = src("IdleOverlay.java")
    assert "phoneOpFinishedEvent()" in idle_src
    # Mô hình fault-injection refcount: lồng nhau + return sớm + deadline.
    owners = {}
    def begin(tok, deadline): owners[tok] = deadline
    def finish(tok): owners.pop(tok, None)
    begin("vd", 180); begin("bind", 180); begin("shell", 60)
    finish("bind"); assert set(owners) == {"vd", "shell"}  # inner xong, outer giữ
    finish("shell"); assert set(owners) == {"vd"}
    begin("termux-early", 180); finish("termux-early")  # return sớm
    assert set(owners) == {"vd"}  # không xóa lane khác
    begin("adb-pair-early", 180); finish("adb-pair-early")
    assert set(owners) == {"vd"}
    finish("event")  # auto-idle/terminal token không tồn tại: no-op
    assert set(owners) == {"vd"}
    # Deadline chỉ gỡ chủ hết hạn, chủ còn lại giữ cờ.
    begin("short", 30)
    for tok in [t for t, d in owners.items() if d <= 30]: finish(tok)
    assert set(owners) == {"vd"}
    finish("vd"); assert not owners  # chủ ngoài cùng xong mới tắt
    # (2) MainActivity tiêu thụ helperAt trong transition.
    assert "Tiêu thụ helper activity xảy ra trong transition" in main
    assert "powerHelperEnsureSeenAt = helperAt;" in main
    # Mô hình: helperAt đổi trong transition -> thu gọn tay/tóm tắt sạch
    # không bung lại; helperAt mới sau transition mới mở khung.
    seen, seeded, opens = 0, False, 0
    def refresh(helper_at, transition_active):
        nonlocal seen, seeded, opens
        if not seeded:
            seeded, seen = True, helper_at
        elif transition_active:
            seen = helper_at  # tiêu thụ trong transition
        if helper_at > 0 and helper_at != seen and not transition_active:
            seen, opens = helper_at, opens + 1
    refresh(100, True)    # seed trong transition
    refresh(200, True)    # helper activity trong transition: tiêu thụ
    refresh(200, False)   # transition xong + thu gọn/tóm tắt: không bung
    assert opens == 0 and seen == 200
    refresh(300, False)   # helper mới sau transition: mở đúng một lần
    refresh(300, False)
    assert opens == 1 and seen == 300
    passed.append("0.9.110 UI guards (phoneOp token refcount nested/early/"
                  "deadline + helperAt consumed in transition)")

    # UI FAIL 0.9.110 -> 0.9.111 guards (5 lỗi chặn).
    # (1) suspended_bank là trạng thái cuối: gỡ token lane, không rò 180s.
    assert '"suspended_bank".equals(state)) {' in boot
    # (2) helperAt trong transition, refresh đầu tiên sau khi transition
    # xong vẫn tiêu thụ theo mốc hoàn tất; helper mới sau đó mới mở.
    assert "helperAt <= transitionCompleted" in main
    seen, seeded, opens = 0, True, 0
    def refresh2(helper_at, transition_active, completed):
        nonlocal seen, opens
        if transition_active or (completed > 0 and 0 < helper_at <= completed):
            seen = helper_at
        if helper_at > 0 and helper_at != seen and not transition_active:
            seen, opens = helper_at, opens + 1
    refresh2(100, False, 0)      # seed cũ trước transition
    assert opens == 1 and seen == 100
    opens = 0
    # helperAt=200 đổi trong transition, không refresh nào tới khi xong
    # (completed=250) rồi thu gọn/tóm tắt: refresh đầu tiên sau đó
    # không bung lại.
    refresh2(200, False, 250)
    assert opens == 0 and seen == 200
    refresh2(300, False, 250)    # helper mới sau transition: mở 1 lần
    refresh2(300, False, 250)
    assert opens == 1 and seen == 300
    # (3) Remote đồng thời kết thúc ngược thứ tự gỡ đúng chủ theo token.
    assert "remoteEnd(Context ctx, boolean ok," in fb and "long token)" in fb
    assert "remotePhoneOpTokens.remove(token)" in fb
    # peekLast chỉ dedupe journal heartbeat, không gỡ token remote.
    assert "remotePhoneOpTokens.peekLast" not in fb
    assert "journalDuplicate" in fb
    assert "remoteToken" in http and http.count("remoteToken)") == 3
    remotes = {}
    def rbegin(tok, seq): remotes[tok] = seq
    def rend(tok): return remotes.pop(tok, None)
    rbegin("A", 1); rbegin("B", 2)
    assert rend("A") == 1 and set(remotes) == {"B"}  # A xong trước, B giữ
    assert rend("A") is None and set(remotes) == {"B"}  # end trùng: no-op
    assert rend("B") == 2 and not remotes
    # (4) Async Privilege tap + release-helper token bao trọn tới finally.
    tap = priv.split("void tapHelperButton")[1]
    assert "phoneOpBegin" in tap and "finally { FloatingButton.phoneOpFinished(token); }" in tap
    assert "releaseLane" in boot
    lane = boot.split("private static void releaseLane")[1].split("releaseHelper")[0]
    assert '"stopping"' in lane and "phoneOpBegin" in lane
    assert "finally { FloatingButton.phoneOpFinished(token); }" in lane
    rel = boot.split("releaseHelper(Context")[1].split("Đọc lại tối đa")[0]
    # Mốc helper công bố sau khi đã đánh dấu stopping mọi lane.
    assert rel.index("releaseLane") < rel.index("helperActivityAtMs")
    assert 'mark("vlm", "stopping"' in rel
    # (5) Khung release-helper: stopping giữ poll, off là terminal ngoài
    # transition (không dừng sớm, không poll vô hạn, không stale).
    assert "anyStopping" in main and ": !inProgress;" in main
    def poll_done(states, active):
        return (not active) and all(
            st not in ("starting", "stopping", "waiting") for st in states)
    assert not poll_done(["ready", "stopping"], False)  # đang release: poll tiếp
    assert poll_done(["ready", "off"], False)           # off cuối: dừng poll
    assert poll_done(["off", "not_needed", "degraded"], False)
    assert not poll_done(["ready", "starting"], False)  # ensure: poll tiếp
    # Wi-Fi còn bật sau tắt Aegis không phải lỗi; biên nhận ghi trạng
    # thái thật, test tắt Wi-Fi không nằm trong checklist chặn.
    assert target_result("wifi", before[12], after[12]) == "ok"
    passed.append("0.9.111 UI guards (suspended_bank token/helperAt after "
                  "transition/remote token order/async finally/release "
                  "stopping+off terminal/wifi-on ok)")


    # UI FAIL 0.9.111 (chưa Debug) -> sửa cùng 0.9.111, 3 lỗi chặn.
    # (1) Remote kết thúc ngược thứ tự: mô hình epoch provenance
    # stateEventSeq + kết quả gộp, mirror FloatingButton.remoteBegin/End.
    assert "internalEventChanged && remoteSavedState.isEmpty()" not in fb
    for needle in ("remoteEpochDisplaySeqs", "stateEventSeq",
                   "remoteOwnsDisplay", "epochOk", "remoteForcedExecuting",
                   "remoteEpochFailureLabel", "remoteEpochCancelled"):
        assert needle in fb, needle

    class RemoteEpoch:
        def __init__(self, state="idle", system=False):
            self.state, self.system = state, system
            self.event_seq = self.state_seq = 0
            self.active, self.epoch_seqs = {}, set()
            self.saved, self.cancelled, self.failure = "", False, ""
            self.label = ""
        def begin(self, tok, target="executing"):
            if not self.active:
                self.epoch_seqs, self.cancelled, self.failure = set(), False, ""
            if self.system:
                self.event_seq += 1  # smallOp, state chính không đổi
                self.active[tok] = self.state_seq
                return
            if self.state in ("waiting_lead", "lead_creating",
                              "transferring_playbook", "needs_confirmation",
                              "stuck"):
                self.saved = self.state
            self.state, self.label = target, tok
            self.event_seq += 1
            self.state_seq = self.event_seq
            self.epoch_seqs.add(self.state_seq)
            self.active[tok] = self.state_seq
        def small_op(self):
            self.event_seq += 1  # seq đổi, stateEventSeq giữ nguyên
        def internal(self, state, remote_forced=False):
            self.state = state
            self.event_seq += 1
            self.state_seq = self.event_seq
            if remote_forced:
                self.epoch_seqs.add(self.state_seq)
        def end(self, tok, ok=True, cancelled=False, label=""):
            if tok not in self.active:
                return "noop"
            del self.active[tok]
            if cancelled:
                self.cancelled = True
            elif not ok and not self.failure:
                self.failure = label or "Thao tác từ xa bị kẹt"
            if self.active:
                return "running"
            epoch_cancelled, epoch_failure = self.cancelled, self.failure
            epoch_ok = not epoch_failure and not epoch_cancelled
            owns = self.state_seq in self.epoch_seqs and self.state in (
                "executing", "capturing_lead", "waiting_app", "verifying")
            self.epoch_seqs, self.cancelled, self.failure = set(), False, ""
            if self.system:
                return "smallop_done" if epoch_ok else \
                    "keep" if epoch_cancelled else "smallop_stuck:" + epoch_failure
            if not owns:
                self.saved = ""
                return "preserve:" + self.state
            if self.saved:
                prev, self.saved = self.saved, ""
                self.state = "cancelled" if epoch_cancelled else prev
                return self.state
            self.state = "cancelled" if epoch_cancelled else \
                "idle" if epoch_ok else "stuck"
            return self.state if epoch_ok or epoch_cancelled else \
                "stuck:" + epoch_failure

    # A mở, B mở, B end trước, A end sau: không kẹt executing nhãn B.
    r = RemoteEpoch(); r.begin("A"); r.begin("B")
    assert r.label == "B" and r.end("B") == "running"
    assert r.end("A") == "idle" and r.state == "idle"
    # Thứ tự thuận cũng idle.
    r = RemoteEpoch(); r.begin("A"); r.begin("B")
    assert r.end("A") == "running" and r.end("B") == "idle"
    # Kết quả gộp không phụ thuộc thứ tự end: fail/cancel không bị nuốt.
    for first, second in (("A", "B"), ("B", "A")):
        r = RemoteEpoch(); r.begin("A"); r.begin("B")
        assert r.end(first, ok=False, label="lỗi " + first) == "running"
        assert r.end(second) == "stuck:lỗi " + first, (first, second)
        r = RemoteEpoch(); r.begin("A"); r.begin("B")
        assert r.end(first, cancelled=True) == "running"
        assert r.end(second) == "cancelled", (first, second)
    # End trùng/lạ là no-op, không trừ remote khác, không đổi terminal.
    r = RemoteEpoch(); r.begin("A"); r.begin("B")
    assert r.end("X") == "noop" and set(r.active) == {"A", "B"}
    assert r.end("B") == "running" and r.end("B") == "noop"
    assert set(r.active) == {"A"} and r.end("A") == "idle"
    assert r.end("A") == "noop" and r.state == "idle"
    # smallOp chen giữa (eventSeq đổi) không chặn terminal.
    r = RemoteEpoch(); r.begin("A"); r.begin("B"); r.small_op()
    assert r.end("B") == "running"; r.small_op()
    assert r.end("A") == "idle"
    # Event nội bộ chi tiết hơn / waiting thật: giữ nguyên, không ghi đè.
    r = RemoteEpoch(); r.begin("A"); r.begin("B")
    r.internal("executing")  # playbook nội bộ, seq ngoài epoch
    assert r.end("B") == "running" and r.end("A") == "preserve:executing"
    r = RemoteEpoch(); r.begin("A"); r.internal("waiting_lead")
    assert r.end("A") == "preserve:waiting_lead"
    # Saved waiting: cả hai thứ tự restore; cancelled gộp thắng saved.
    for order in (("A", "B"), ("B", "A")):
        r = RemoteEpoch(state="waiting_lead"); r.begin("A"); r.begin("B")
        assert r.end(order[0]) == "running"
        assert r.end(order[1]) == "waiting_lead", order
    r = RemoteEpoch(state="waiting_lead"); r.begin("A"); r.begin("B")
    assert r.end("B", cancelled=True) == "running"
    assert r.end("A") == "cancelled"
    # Pha hệ thống: chỉ smallOp theo kết quả gộp, không terminal chính.
    r = RemoteEpoch(state="processing", system=True); r.begin("A"); r.begin("B")
    assert r.end("B", ok=False, label="lỗi B") == "running"
    assert r.end("A") == "smallop_stuck:lỗi B" and r.state == "processing"
    r = RemoteEpoch(state="processing", system=True); r.begin("A"); r.begin("B")
    assert r.end("B") == "running" and r.end("A") == "smallop_done"
    # Pha Lead xong khi remote còn chạy -> executing do remote tạo,
    # remote cuối khép idle. Epoch sau không rò failure cũ.
    r = RemoteEpoch(state="processing", system=True); r.begin("A")
    r.system = False; r.internal("executing", remote_forced=True)
    assert r.end("A") == "idle"
    r = RemoteEpoch(); r.begin("A")
    assert r.end("A", ok=False, label="lỗi") == "stuck:lỗi"
    r.internal("idle")  # stuck được guard saved/restore, về idle mới epoch mới
    r.begin("C"); assert r.end("C") == "idle"
    passed.append("0.9.111-fix1 remote epoch reverse/aggregate/dup-foreign/"
                  "smallOp/internal-preserve/saved/system/forced-executing")

    # (2)+(3) Khung 14 dòng: compact timer generation + kiểm component
    # lúc bắn, resume/mở tay poll, context/mốc helper riêng.
    for needle in ("powerHelperContext", "powerHelperStartedAtMs",
                   "powerHelperCompletedAtMs", "powerCompactGeneration",
                   "generation != powerCompactGeneration",
                   "App phụ trợ đã xong", "App phụ trợ xong, có dòng cần xem",
                   "boolean terminal = refreshPowerProgress();",
                   "if (expand && !refreshPowerProgress()) startPowerPolling();"):
        assert needle in main, needle
    sched = main.split("private void schedulePowerCompact()")[1] \
        .split("private void resumePowerPanel()")[0]
    for st in ('"starting".equals(state)', '"stopping".equals(state)',
               '"waiting".equals(state)'):
        assert st in sched, st  # kiểm component ngay trong timer
    assert "helperCompletedAtMs" in boot and "recomputeHelperCompleted" in boot
    assert '.put("helperCompletedAtMs", helperCompletedAtMs)' in boot

    def compact_fire(gen=1, cur_gen=1, manual=False, expanded=True,
                     active=False, for_helper=False, for_helper_started=0,
                     helper_context=False, helper_started=0, helper_at=0,
                     seen=0, for_trans_start=0, trans_start=0,
                     trans_completed=0, trans_problem=False,
                     verdict_problem=False, receipt_bad=False,
                     components=("ready",) * 14, has_problem=False):
        if gen != cur_gen or manual or not expanded or active:
            return False
        if for_helper:
            if not helper_context or helper_started != for_helper_started \
                    or helper_at != for_helper_started:
                return False
        else:
            if helper_context or trans_start != for_trans_start:
                return False
            if helper_at > trans_completed and helper_at != seen:
                return False
            if trans_problem or verdict_problem or receipt_bad:
                return False
        if any(st in ("starting", "stopping", "waiting", "blocked",
                      "error", "degraded") for st in components):
            return False
        return not has_problem

    clean14 = ("ready",) * 13 + ("off",)
    # Transition sạch, không chen: thu. Helper chen trong 1500ms: không thu
    # (generation mới, helperAt chưa tiêu thụ, component stopping).
    assert compact_fire(components=clean14, for_trans_start=10, trans_start=10)
    assert not compact_fire(gen=1, cur_gen=2, components=clean14)
    assert not compact_fire(components=clean14, helper_at=500,
                            trans_completed=100, seen=0)
    assert not compact_fire(components=("ready",) * 13 + ("stopping",),
                            helper_at=500, trans_completed=100, seen=500)
    assert not compact_fire(components=("ready",) * 13 + ("starting",))
    assert not compact_fire(components=("ready",) * 13 + ("waiting",))
    # Helper timer: lượt mới chen -> không thu; cùng lượt terminal sạch
    # -> thu kể cả verdict transition cũ xấu; dòng cần xem/manual -> giữ.
    assert not compact_fire(for_helper=True, for_helper_started=500,
                            helper_context=True, helper_started=900,
                            helper_at=900, components=clean14)
    assert compact_fire(for_helper=True, for_helper_started=500,
                        helper_context=True, helper_started=500,
                        helper_at=500, components=clean14,
                        verdict_problem=True)
    assert not compact_fire(for_helper=True, for_helper_started=500,
                            helper_context=True, helper_started=500,
                            helper_at=500,
                            components=("ready",) * 13 + ("degraded",),
                            has_problem=True)
    assert not compact_fire(manual=True, components=clean14)
    assert not compact_fire(verdict_problem=True, components=clean14)
    assert not compact_fire(active=True, components=clean14)

    def resume_action(terminal, expanded=True, problem=False):
        if not terminal:
            return "poll"  # helper/transition in-progress đều poll tiếp
        return "schedule_compact" if expanded and not problem else "keep"
    assert resume_action(False) == "poll"       # helper stopping ngoài transition
    assert resume_action(True) == "schedule_compact"
    assert resume_action(True, problem=True) == "keep"
    assert resume_action(True, expanded=False) == "keep"

    def panel_title(active, in_progress, stopping, helper_ctx, problem,
                    turning_on=True, receipt_clean=False):
        if active:
            return "Đang bật Aegis" if turning_on else "Đang tắt Aegis"
        if in_progress:
            return "Đang tắt app phụ trợ" if stopping else "Đang bật app phụ trợ"
        if helper_ctx:
            return "App phụ trợ xong, có dòng cần xem" if problem \
                else "App phụ trợ đã xong"
        if problem:
            return "Bật xong, có dòng cần xem" if turning_on \
                else "Tắt xong, có dòng cần xem"
        return "Đã bật Aegis" if turning_on else \
            "Đã tắt sạch" if receipt_clean else "Đã tắt Aegis"

    def panel_secs(helper_ctx, active, helper_started, helper_completed,
                   in_progress, now, trans_started, trans_completed):
        if helper_ctx and not active and helper_started > 0:
            end = now if in_progress else \
                helper_completed if helper_completed >= helper_started > 0 \
                else now
            return max(0, (end - helper_started) // 1000)
        end = trans_completed if not active and \
            trans_completed > trans_started else now
        return max(0, (end - trans_started) // 1000) if trans_started else 0

    # Bật 8 giây mười phút trước, release-helper 3 giây: tiêu đề/giây
    # helper, không phải "Đã bật Aegis · 8 giây".
    assert panel_title(False, False, False, True, False) == "App phụ trợ đã xong"
    assert panel_secs(True, False, 600000, 603000, False, 603000,
                      1000, 9000) == 3
    assert panel_title(False, False, False, True, True) == \
        "App phụ trợ xong, có dòng cần xem"
    # Pause dài rồi resume sau khi helper đã xong: giây không phình.
    assert panel_secs(True, False, 600000, 603000, False, 900000,
                      1000, 9000) == 3
    # Context transition giữ nguyên tiêu đề/giây transition.
    assert panel_title(False, False, False, False, False) == "Đã bật Aegis"
    assert panel_secs(False, False, 600000, 603000, False, 603000,
                      1000, 9000) == 8
    assert panel_title(False, True, True, True, False) == "Đang tắt app phụ trợ"
    assert panel_secs(True, False, 600000, 0, True, 602000, 1000, 9000) == 2

    def helper_completed(active, helper_at, existing, trans_completed,
                         components, now):
        if active or helper_at <= 0 or existing >= helper_at \
                or helper_at <= trans_completed:
            return existing
        if any(st in ("starting", "stopping", "waiting")
               for st in components):
            return existing
        return now
    assert helper_completed(False, 500, 0, 100, clean14, 3500) == 3500
    assert helper_completed(False, 500, 0, 100,
                            ("ready",) * 13 + ("stopping",), 3500) == 0
    assert helper_completed(True, 500, 0, 0, clean14, 3500) == 0
    assert helper_completed(False, 50, 0, 100, clean14, 3500) == 0
    assert helper_completed(False, 500, 3500, 100, clean14, 9000) == 3500
    passed.append("0.9.111-fix2/3 compact generation+components/resume-"
                  "manual poll/helper context title+secs/completed mốc")

    # ===== Debug FAIL 0.9.111 (SHA 149fd671) -> sửa cùng 0.9.111, 13 ca
    # + cụm icon dọc (Hào bổ sung). Fault-injection từng ca + guard tĩnh
    # thứ tự/điểm ép trong source thật.
    local_agent = src("LocalAgent.java")

    # P0-1 bank guard đọc đúng {"on":...} như handler/client.
    def bank_blocked_enable(payload):
        if payload is None:
            return False
        return payload["on"] if "on" in payload else payload.get("enabled", False)
    assert bank_blocked_enable({"on": True}) is True        # bật trong bank: chặn
    assert bank_blocked_enable({"on": False}) is False      # tắt: cho qua
    assert bank_blocked_enable({"enabled": True}) is True   # alias cũ
    assert bank_blocked_enable({"enabled": False}) is False
    assert bank_blocked_enable({"on": False, "enabled": True}) is False
    assert bank_blocked_enable({"on": True, "enabled": False}) is True
    assert bank_blocked_enable({}) is False
    assert bank_blocked_enable(None) is False
    guard = http.split("private static boolean bankBlockedRoute")[1].split("shouldTrackRemote")[0]
    assert 'json.has("on")' in guard and 'optBoolean("on", false)' in guard
    assert 'boolean on = json.optBoolean("on", false);' in http  # handler
    passed.append("debug P0-1 bank guard on/enabled both")

    # P0-2 CleanOff heavy: start bump generation, stale dừng trước
    # từng bước nặng/mark (tiêm start tại mọi điểm cắt).
    class CleanHeavy:
        def __init__(self):
            self.gen = 1; self.enabled = False; self.shutting = True
            self.actions = []; self.marks = []
        def stale(self, gen):
            return gen != self.gen or (self.enabled and not self.shutting)
        def start(self):
            self.gen += 1; self.enabled = True; self.shutting = False
        def run(self, gen, inject_at=None):
            steps = ["freeze_termux", "adb_pair", "vd", "vlm",
                     "adb_shell", "vpn", "clean_verified"]
            for i, step in enumerate(steps):
                if inject_at == i:
                    self.start()  # Tắt->Bật nhanh chen đúng trước bước
                if self.stale(gen):
                    return "stale_abort"
                self.actions.append(step); self.marks.append(step + ":off")
            return "done"
    for cut in range(7):
        h = CleanHeavy()
        assert h.run(1, inject_at=cut) == "stale_abort"
        assert len(h.actions) == cut and len(h.marks) == cut, (cut, h.actions)
    h = CleanHeavy(); assert h.run(1) == "done" and len(h.actions) == 7
    # Đang tắt thật (enabled còn true + shutdownInProgress): không abort oan.
    h = CleanHeavy(); h.enabled = True
    assert h.run(1) == "done"
    assert "cancelHeavyOnStart" in clean and "AtomicInteger" in clean
    boot_start = boot.split("public static synchronized JSONObject start")[1] \
        .split("ensureHelper")[0]
    assert boot_start.index("cancelHeavyOnStart") < \
        boot_start.index("verifyPrevious")  # hủy trước mọi probe/lane
    assert "cancelHeavyOnStart" in local_agent
    assert clean.count("stale(gen)") >= 12, clean.count("stale(gen)")
    assert "pending == cleanGeneration.get()" in clean
    passed.append("debug P0-2 cleanoff heavy stale every step/start bump")

    # P1-3 cache verdict sau hash+seq: sửa tay cùng seq không qua cache.
    verify_prev = rec.split("public static synchronized JSONObject verifyPrevious")[1].split("onEnabledProcessStart")[0]
    assert verify_prev.index("hashMatches(f)") < \
        verify_prev.index("return lastVerdict")
    assert verify_prev.index("seq < prefsSeq") < \
        verify_prev.index("return lastVerdict")
    def verify_with_cache(file_hash_ok, seq, prefs_seq, cached_seq):
        if not file_hash_ok:
            return "unverified_hash_mismatch"
        if seq < prefs_seq:
            return "unverified_seq_rollback"
        if cached_seq == seq:
            return "cached_clean"
        return "reverify"
    assert verify_with_cache(False, 7, 7, 7) == "unverified_hash_mismatch"
    assert verify_with_cache(True, 3, 7, 3) == "unverified_seq_rollback"
    assert verify_with_cache(True, 7, 7, 7) == "cached_clean"
    passed.append("debug P1-3 receipt hash/seq before cache")

    # P1-4 heartbeat tắt->bật nhanh: finalize restart nếu enabled.
    class Heartbeat:
        def __init__(self):
            self.running = True; self.shutdown = False
            self.enabled = True; self.gen = 1
        def begin_shutdown(self):
            self.shutdown = True; self.running = False; self.gen += 1
        def start_hb(self):
            if self.running or self.shutdown:
                return False
            self.running = True; self.gen += 1; return True
        def finalize(self):
            self.shutdown = False
            if self.enabled:
                self.start_hb()
    hb = Heartbeat(); hb.begin_shutdown(); hb.enabled = False
    hb.enabled = True
    assert hb.start_hb() is False and not hb.running  # bị shutdown chặn
    hb.finalize(); assert hb.running                  # finalize tự restart
    hb2 = Heartbeat(); hb2.begin_shutdown(); hb2.enabled = False
    hb2.finalize(); assert not hb2.running            # tắt thật: không restart
    fin = rec.split("private static void verifyAfterInOrder")[1].split("// ---------- Heartbeat")[0]
    assert "if (LocalAgent.enabled) startHeartbeat(app);" in fin
    assert "heartbeatGeneration" in rec
    passed.append("debug P1-4 heartbeat finalize restart")

    # P1-5 helperAt một đường tiêu thụ duy nhất.
    assert main.count("powerHelperEnsureSeenAt = helperAt;") == 1
    assert main.count("consumeHelperActivity(helperAt);") == 4
    adopt = main.split("powerHelperContext = true;")[1].split("else if")[0]
    assert "consumeHelperActivity(helperAt);" in adopt
    class Panel:
        def __init__(self):
            self.seen = 0; self.expanded = True; self.context = False
        def consume(self, at):
            self.seen = at
        def refresh_progress_adopt(self, helper_at):
            self.context = True; self.consume(helper_at)
        def refresh(self, helper_at):
            if helper_at and helper_at != self.seen:
                self.consume(helper_at); self.expanded = True  # bung khung
    panel = Panel(); panel.refresh_progress_adopt(500)
    panel.expanded = False  # Hào thu tay / compact tự thu
    panel.refresh(500)
    assert panel.expanded is False  # không bung lại đè thu tay
    panel.refresh(900)
    assert panel.expanded is True   # lượt helper mới vẫn mở
    passed.append("debug P1-5 helperAt single consume/no re-expand")

    # P1-6 markOff recomputeHelperCompleted: giây helper không phình.
    mark_off = boot.split("private static void markOff(")[1] \
        .split("// ---------- Các làn nền")[0]
    assert "recomputeHelperCompleted();" in mark_off
    def helper_secs(started, completed, now):
        end = completed if completed >= started > 0 else now
        return max(0, (end - started) // 1000)
    assert helper_secs(1000, 4000, 999000) == 3
    passed.append("debug P1-6 markOff helperCompleted")

    # P1-7 ensure/release rỗng không publish helperActivityAtMs.
    def publish_helper(lanes, old_at, now):
        return now if lanes > 0 else old_at
    assert publish_helper(0, 12345, 99999) == 12345  # rỗng: giữ mốc cũ
    assert publish_helper(1, 12345, 99999) == 99999
    assert boot.count("if (lanes > 0) {") == 2       # ensure + release
    assert '"lanes", lanes' in boot and '"lanes",lanes' in boot
    passed.append("debug P1-7 empty ensure/release no helper frame")

    # P1-8 saved restore + failure: hiện smallOp kẹt kể cả restore.
    def remote_end_saved(saved, cancelled, failure):
        if cancelled:
            return ("cancelled", None)
        return (saved, "smallop_stuck:" + failure if failure else None)
    assert remote_end_saved("waiting_lead", False, "lỗi X") == \
        ("waiting_lead", "smallop_stuck:lỗi X")
    assert remote_end_saved("waiting_lead", False, "") == ("waiting_lead", None)
    assert remote_end_saved("waiting_lead", True, "lỗi") == ("cancelled", None)
    saved_seg = fb.split("if (!remoteSavedState.isEmpty())")[1] \
        .split("else if (epochOk)")[0]
    assert "Thao tác nhỏ bị kẹt" in saved_seg and "epochFailure" in saved_seg
    passed.append("debug P1-8 epoch failure smallOp on restore")

    # P1-9 leadProgress nguyên tử cùng khóa remoteEnd.
    assert "public static synchronized void leadProgress" in fb
    assert "synchronized (FloatingButton.class)" not in fb.split(
        "public static synchronized void leadProgress")[1].split("simulateForTest")[0]
    class AtomicLead:
        # Mô hình khóa: remoteEnd chen giữa event và add-seq là không thể
        # vì cả khối giữ khóa; executing do remote tạo luôn vào epoch.
        def __init__(self):
            self.epoch = set(); self.state = "processing"; self.seq = 0
        def lead_done_remote_running(self):
            self.seq += 1; self.state = "executing"
            self.epoch.add(self.seq)  # cùng khối nguyên tử
        def remote_end(self):
            return "idle" if self.seq in self.epoch else "stuck_executing"
    al = AtomicLead(); al.lead_done_remote_running()
    assert al.remote_end() == "idle"
    passed.append("debug P1-9 leadProgress atomic epoch seq")

    # P1-10 generation component ensure/release cùng component.
    class Comp:
        def __init__(self):
            self.gen = 0; self.state = "off"; self.token = 0
        def bump(self):
            self.gen += 1; return self.gen
        def mark_gen(self, gen, state, token=None):
            if gen != self.gen:
                return False
            self.state = state
            if token is not None:
                self.token = token
            return True
        def mark_off_gen(self, gen):
            if gen != self.gen:
                return False
            self.state = "off"; self.token = 0; return True
    comp = Comp()
    rel_gen = comp.bump(); comp.state = "stopping"; comp.token = 111
    ens_gen = comp.bump()
    assert comp.mark_gen(ens_gen, "starting", token=222)
    assert comp.mark_off_gen(rel_gen) is False       # verify cũ không đè/gỡ
    assert comp.state == "starting" and comp.token == 222
    assert comp.mark_gen(ens_gen, "ready", token=0)
    rel2 = comp.bump(); comp.state = "stopping"
    assert comp.mark_gen(ens_gen, "ready", token=333) is False  # lane cũ
    assert comp.state == "stopping"
    assert comp.mark_off_gen(rel2) and comp.state == "off"
    for needle in ("bumpCompGen", "markGen", "markOffGen", "comp.gen++",
                   "cg == compGen(id)", "cg != compGen(rowId)"):
        assert needle in boot, needle
    passed.append("debug P1-10 component generation ensure/release")

    # P1-11 laneAdbShell terminal degraded/not_needed + laneRelay
    # 4 lần terminal degraded (không kẹt starting).
    def lane_terminal(attempts, max_attempts, ok_at=None):
        token = 999; state = "starting"
        for attempt in range(1, max_attempts + 1):
            if ok_at == attempt:
                return ("ready", 0)
            state = "starting" if attempt < max_attempts else "degraded"
            if state == "degraded":
                token = 0
        return (state, token)
    assert lane_terminal(1, 1) == ("degraded", 0)   # adb required fail
    assert lane_terminal(4, 4) == ("degraded", 0)   # relay 4 lần
    assert lane_terminal(1, 1, ok_at=1) == ("ready", 0)
    assert "laneAdbShell" in boot
    assert "Nối ADB shell chưa đạt: " in boot
    assert 'required ? "degraded" : "not_needed"' in boot
    assert "Relay/phiên chưa nối sau 4 lần thử" in boot
    passed.append("debug P1-11 adb_shell/relay lane terminal degraded")

    # P1-12 beginHelper alreadyActive: nhu cầu mới mở thật + gia hạn TTL.
    def begin_already(old, req, expires, now, ttl):
        opened = [k for k in req if req[k] and not old.get(k)]
        return opened, max(expires, now + ttl)
    opened, exp = begin_already(
        {"tailscale": True, "adb_shell": False, "adb": True},
        {"tailscale": True, "adb_shell": True, "adb": True},
        expires=100000, now=90000, ttl=60000)
    assert opened == ["adb_shell"] and exp == 150000   # mở mới + gia hạn
    opened, exp = begin_already(
        {"tailscale": True}, {"tailscale": True},
        expires=200000, now=90000, ttl=60000)
    assert opened == [] and exp == 200000            # không mở lại/rút TTL
    already = priv.split("K_HELPER_ACTIVE, false)) {")[1] \
        .split("int prevDev")[0]
    for needle in ("openAdbWifi(ctx, err)", "openHelperApp(ctx, PKG_TAILSCALE",
                   "ensureAdbThenUnfreeze(ctx, err)", "K_HELPER_EXPIRES, expires",
                   "startMonitor(ctx)"):
        assert needle in already, needle
    passed.append("debug P1-12 alreadyActive opens new need + TTL")

    # P1-13 CleanOff off chỉ theo probe readback, không off giả.
    def probed_row(probe_state, want):
        ok = probe_state == want or \
            (want == "frozen" and probe_state == "not_installed")
        return "off" if ok else "degraded"
    # VD release thiếu displayId + probe còn display: degraded.
    assert probed_row("on", "off") == "degraded"
    assert probed_row("off", "off") == "off"
    # VLM cancel xong mà process còn chạy: degraded.
    assert probed_row("on", "off") == "degraded"
    # ADB đã ghép (adb_pair on) nhưng shellReady/adbConnected=false:
    # adb_shell off thật; còn nối: degraded (ghép nối không quyết định).
    assert probed_row("off", "off") == "off"
    assert probed_row("on", "off") == "degraded"
    assert probed_row("frozen", "frozen") == "off"
    assert probed_row("unknown", "frozen") == "degraded"
    assert "vdOff" not in clean and "displayId\", -1) < 0" not in clean
    for probe_id in ('"virtual_display"', '"vlm"', '"adb_shell"'):
        assert probe_id in clean
    assert "adb_shell_disconnect_unverified" in clean
    assert '"shizuku_bind"' not in clean
    assert clean.count("probeRowWait(app, gen,") >= 4  # freeze/vd/vlm/adb_shell
    passed.append("debug P1-13 cleanoff probe readback no fake off")

    # Một icon chính (Hào bỏ icon phụ): không cửa sổ phụ/bounds cụm,
    # phoneOp chỉ token nội bộ + glyph vector tâm icon chính.
    for needle in ("mainIconVisualBounds", "secondaryIconRemoved",
                   "phoneOpInterleaved", "drawPhoneOpGlyph",
                   '.put("panelTabs", new org.json.JSONArray().put("Nhật ký").put("Helper"))'):
        assert needle in fb, needle
    for gone in ("phoneOpView", "phoneOpBounds", "phoneOpClusterGapPx",
                 "bubblePinned()", '"Aa"'):
        assert gone not in fb, gone
    passed.append("single main icon no secondary window/cluster bounds")

    for line in passed:
        print("PASS", line)
    print("ALL LOGIC TESTS PASS (battery case manual on-device)")


if __name__ == "__main__":
    main()
