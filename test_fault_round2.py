#!/usr/bin/env python3
"""Fault harness Debug FAIL vòng 2 (0.9.112): từng ca 1-7.

Chạy thật logic Python (aegis_progress) + relay worker.js (Node
mock DO) + static guards điểm ép Android (không chạm điện thoại).
Logic thuần Java nằm ở tests/AegisLogicTest.java (run_tests chạy).
"""
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import threading
import time

ROOT = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
os.environ["AEGIS_PROGRESS"] = "0"
import aegis_progress as ap  # noqa: E402

passed = []


def check(name, cond):
    assert cond, name
    passed.append(name)


def read(rel):
    return (ROOT / rel).read_text(encoding="utf-8")


FB = read("app/src/main/java/vn/hao/phonecontrol/FloatingButton.java")
AL = read("app/src/main/java/vn/hao/phonecontrol/AegisLogic.java")
PM = read("app/src/main/java/vn/hao/phonecontrol/PrivilegeManager.java")
NR = read("app/src/main/java/vn/hao/phonecontrol/NearRootManager.java")
CO = read("app/src/main/java/vn/hao/phonecontrol/CleanOffState.java")
WK = read("relay/worker.js")

# ---- 1 dedupe smallOp/journal bền restart/A-B-A, key bỏ sub ----
check("1 smallOpKey không gồm sub/step pha chính",
      "static String smallOpKey(String label, String detail," in AL
      and "AegisLogic.smallOpKey(labelNorm, detailNorm," in FB
      and "executionSubCurrent,\n                executionSubTotal, systemPhaseDoneDetail"
      not in FB.split("smallOpKey(labelNorm")[1][:200])
check("1 dedupe khôi phục theo làn khi load journal",
      "lastSmallOpKey = journalEntryKey(e)" in FB
      and "lastMainJournalKey = journalEntryKey(e)" in FB
      and '"dedupeKey", key' in FB
      and 'e.put("dedupeKey", mainKey)' in FB)
check("1 journalDuplicate theo làn A-B-A",
      "journalDuplicate(key, true)" in FB
      and "journalDuplicate(mainKey, false)" in FB
      and "descendingIterator" in FB)

# ---- 2 watch terminal/validator/run heartbeat ----
# Validator: agent/timeout/step bounds/detail-next.
for name, kw in [
        ("agent lạ", dict(agent="Hacker")),
        ("timeout âm", dict(timeout_ms=-1)),
        ("timeout tràn", dict(timeout_ms=7200001)),
        ("timeout bool", dict(timeout_ms=True)),
        ("relay timeout nan", dict(relay_timeout_s=float("nan"))),
        ("relay timeout 0", dict(relay_timeout_s=0))]:
    r = ap.emit("processing", "t", "d", 1, 4, 0, "",
                kw.pop("agent", "Code"), next_detail="n", **kw)
    check(f"2 validator {name} từ chối",
          not r["ok"] and str(r.get("error", "")).startswith("validation:"))
check("2 validator step bounds",
      ap.validate_progress("processing", 10001, 10001, 0, "t", "d",
                           "", "n", "", 0, 0, agent="Code") is not None)
check("2 validator detail/next bắt buộc",
      ap.validate_progress("processing", 1, 4, 0, "t", "", "", "n") is not None
      and ap.validate_progress("processing", 1, 4, 0, "t", "d", "", "") is not None
      and ap.validate_progress("processing", 1, 4, 0, "t", "d", "", "n",
                               agent="Code", timeout_ms=1000) is None)
check("2 validator điện thoại khớp (agent/timeout/detail-next)",
      "progressAgentAllowed" in AL and "missing_next_detail" in AL
      and "timeout_out_of_bounds" in AL and "step_out_of_bounds" in AL
      and "progressValidationError(s,\n                stepCurrent, stepTotal, completed, subCurrent, subTotal,\n                agentVi, title, detail, doneDetail, nextDetail, error,"
      in FB)

# Watch terminal emit fail (ok=False) rồi ok: không mất, retry.
with tempfile.TemporaryDirectory() as td:
    sf = os.path.join(td, "w.json")
    assert ap.write_watch_state(sf, ap._watch_state_dict(
        agent="Lead", state="done", title="Xong", detail="d",
        done_detail="xong thật", step=4, total=4, completed=4,
        stop=True)) is None
    calls = []

    def flaky(*a, **kw):
        calls.append(a[0])
        if len(calls) < 3:
            return {"ok": False, "error": "relay_down"}
        return {"ok": True}

    rc = ap.watch_loop(sf, interval_s=0.05, max_s=5, emit_fn=flaky)
    check("2 watch terminal fail 2 lần rồi ok không mất",
          rc == 0 and calls == ["done", "done", "done"])
    # Terminal emit ném exception rồi ok.
    calls2 = []

    def flaky_exc(*a, **kw):
        calls2.append(a[0])
        if len(calls2) < 2:
            raise RuntimeError("relay exploded")
        return {"ok": True}

    rc = ap.watch_loop(sf, interval_s=0.05, max_s=5, emit_fn=flaky_exc)
    check("2 watch terminal exception rồi ok không mất",
          rc == 0 and calls2 == ["done", "done"])

# Run heartbeat không ghi đè success: heartbeat emit chậm, lệnh
# xong giữa chừng; sau success không còn processing nào.
events = []
orig_emit = ap.emit


def slow_emit(state, title, detail, step, total, completed, error="",
              agent="", **kw):
    if state == "processing" and completed == 0 and events:
        time.sleep(0.35)  # heartbeat đang emit dở khi lệnh xong
    events.append((state, completed))
    return {"ok": True}


ap.emit = slow_emit
try:
    code = ap.run_command(
        [sys.executable, "-c", "import time; time.sleep(0.25)"],
        agent="Code", title="t", detail="d", step=1, total=2,
        completed=0, completed_after=1, success_title="xong bước",
        heartbeat_s=0.1, done_detail="chưa", next_detail="n")
finally:
    ap.emit = orig_emit
check("2 run heartbeat không đè success",
      code == 0 and events[-1] == ("processing", 1)
      and all(c == 0 for _s, c in events[:-1]))
# Heartbeat bounds: 999/âm/nan clamp 20 -> lệnh ngắn chỉ initial+success.
for hb in (999, -5, float("nan"), float("inf")):
    ev = []
    ap.emit = lambda *a, **kw: (ev.append(a[0]), {"ok": True})[1]
    try:
        ap.run_command([sys.executable, "-c", "pass"], agent="Code",
                       title="t", detail="d", step=1, total=2,
                       completed=0, completed_after=1, heartbeat_s=hb,
                       done_detail="x", next_detail="n")
    finally:
        ap.emit = orig_emit
    check(f"2 run heartbeat bounds {hb} không hammer", len(ev) == 2)

# ---- 3 relay stale/replay/secret/health/priority/seq ----
node_harness = r'''
import { Relay } from "__WORKER__";
const storage = new Map();
let sockets = [];
const state = {
  getWebSockets: () => sockets,
  acceptWebSocket: (ws) => { sockets.push(ws); },
  waitUntil: (p) => { p.catch(() => {}); },
  storage: {
    get: async (k) => storage.get(k),
    put: async (k, v) => { storage.set(k, v); },
    delete: async (k) => { storage.delete(k); },
  },
};
const env = { PHONE_SECRET: "phone-s", LEAD_SECRET: "lead-s" };
function sock(name, readyState = 1) {
  return { name, readyState, sent: [],
           send(m) { this.sent.push(JSON.parse(m)); }, close() {} };
}
const cmdReq = (id, secret = "lead-s") => new Request(
  "https://r/command", { method: "POST",
    headers: { authorization: "Bearer " + secret,
               "content-type": "application/json" },
    body: JSON.stringify({ id, method: "POST", path: "/tap",
                           body: { _idem: id }, timeoutMs: 5000 }) });

// Stale socket (closed) -> phoneSocket null, command 503 không gửi.
let relay = new Relay(state, env);
const stale = sock("stale", 3);
sockets = [stale];
if (relay.phoneSocket() !== null) throw new Error("stale not null");
let resp = await relay.fetch(cmdReq("c-stale"));
if (resp.status !== 503 || stale.sent.length !== 0)
  throw new Error("stale command sent/status " + resp.status);

// Secret rỗng fail-closed mọi endpoint + health auth.
const emptyRelay = new Relay(state, { PHONE_SECRET: "", LEAD_SECRET: "" });
sockets = [sock("p")];
for (const [path, method] of [["/health", "GET"], ["/command", "POST"],
                              ["/lead-pending", "GET"], ["/result?id=x", "GET"]]) {
  resp = await emptyRelay.fetch(new Request("https://r" + path,
    { method, headers: { authorization: "Bearer " } }));
  if (resp.status !== 401)
    throw new Error("empty secret open " + path + " " + resp.status);
}
resp = await relay.fetch(new Request("https://r/health"));
if (resp.status !== 401) throw new Error("health no auth");
resp = await relay.fetch(new Request("https://r/health",
  { headers: { authorization: "Bearer phone-s" } }));
if (resp.status !== 200) throw new Error("health phone auth");

// Command xong -> replay cùng id trả kết quả lưu, không gửi lại.
relay = new Relay(state, env);
const phone = sock("phone");
sockets = [phone];
const first = relay.fetch(cmdReq("c1"));
await new Promise((r) => setTimeout(r, 20));
if (phone.sent.length !== 1) throw new Error("first not sent");
await relay.storeResult({ id: "c1", ok: true, result: { ok: true, n: 1 } });
resp = await first;
let body = await resp.json();
if (!body.ok || body.result.n !== 1) throw new Error("first result");
resp = await relay.fetch(cmdReq("c1"));
body = await resp.json();
if (!body.deduplicated || body.result.n !== 1 || phone.sent.length !== 1)
  throw new Error("replay resent or wrong " + JSON.stringify(body));
// Replay sau DO restart: instance mới, storage còn kết quả.
await new Promise((r) => setTimeout(r, 30));
const relay2 = new Relay(state, env);
const phone2 = sock("phone2");
sockets = [phone2];
resp = await relay2.fetch(cmdReq("c1"));
body = await resp.json();
if (!body.deduplicated || body.result.n !== 1 || phone2.sent.length !== 0)
  throw new Error("restart replay resent " + JSON.stringify(body));
// Poll /result không xóa: replay sau poll vẫn không gửi lại.
resp = await relay2.fetch(new Request("https://r/result?id=c1",
  { headers: { authorization: "Bearer lead-s" } }));
if (resp.status !== 200) throw new Error("poll result");
resp = await relay2.fetch(cmdReq("c1"));
body = await resp.json();
if (!body.deduplicated || phone2.sent.length !== 0)
  throw new Error("replay after poll resent");
// Hai replay đồng thời command mới: chỉ gửi một lần.
const p1 = relay2.fetch(cmdReq("c2"));
const p2 = relay2.fetch(cmdReq("c2"));
await new Promise((r) => setTimeout(r, 20));
if (phone2.sent.length !== 1)
  throw new Error("concurrent sent " + phone2.sent.length);
await relay2.storeResult({ id: "c2", ok: true, result: { ok: true } });
await Promise.all([p1, p2]);
// Socket stale gửi message khi không còn socket open: bị bỏ.
sockets = [sock("dead", 3)];
await relay2.webSocketMessage(sockets[0], JSON.stringify(
  { type: "lead_request", id: "zz" }));
if (storage.has("leadPending")) throw new Error("dead socket wrote");
console.log("RELAY ROUND2 PASS");
'''
out = subprocess.run(
    ["node", "--input-type=module", "-e",
     node_harness.replace("__WORKER__", str(ROOT / "relay/worker.js"))],
    capture_output=True, text=True, cwd=str(ROOT))
check("3 relay stale/replay/restart/secret/health/concurrent",
      out.returncode == 0 and "RELAY ROUND2 PASS" in out.stdout)
if out.returncode != 0:
    print(out.stdout, out.stderr)
check("3 priority completed=total + rejected seq + restart seq",
      "currentCompleted >= currentTotal" in AL
      and ">= progressPriority(currentAgent, currentState)" in AL
      and "Không recordProgressSeq: seq chưa bị ăn" in FB
      and "recordProgressSeq(ctx, seqKey, progressSeq)" in FB
      and "aegis-progress-seq.json" in FB
      and "persistProgressSeq(ctx)" in FB)

# ---- 4 confirm bounds height/alpha/hidden/attached khớp ----
check("4 confirm visible=bounds cùng predicate",
      '"confirmButtonVisible", viewReallyVisible(confirmButton, true)' in FB
      and '"cancelButtonVisible", viewReallyVisible(cancelButton, true)' in FB
      and "if (!viewReallyVisible(v, requireExpanded))" in FB
      and "alphaChainVisible" in FB
      and "v.getHeight(), alphaChainVisible(v),\n                hiddenForCommand" in FB
      and "heightPx > 0" in AL and "alphaVisible && !hiddenForCommand" in AL)

# ---- 5 Danh sách AI startedAt ----
check("5 startedAt done lặp/heartbeat>45 logic thuần + caller",
      "agentStartedAtResets(" in (ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text()
      and "prevTerminal && newTerminal) return false" in AL
      and "nowMs - prevLastSeenMs > AGENT_STALE_RESET_MS" in AL)

# ---- 6 endHelper bank giữa chừng + freeze probe ----
end = PM.split("private static synchronized JSONObject endHelperInternal")[1].split("private static JSONObject bankGuardEnd")[0]
check("6 endHelper check bank trước openApp/restore dev",
      end.count("return bankGuardEnd") >= 3
      and end.index("return bankGuardEnd") < end.index("openApp(ctx, PKG_TAILSCALE)")
      and "synchronized (BankMode.GATE)" in end
      and end.index("synchronized (BankMode.GATE)")
          < end.index('putGlobal(ctx, "adb_wifi_enabled"'))
check("6 freeze NameNotFound/disabled/force-stop probe",
      "MATCH_DISABLED_COMPONENTS" in NR
      and '"frozen", suspended)' in NR
      and "freezeTargetReached" in NR
      and NR.index('"op", "force-stop"') < NR.index('"op", freeze ? "suspend"')
      and "forceStopError" in NR
      and "MATCH_DISABLED_COMPONENTS" in PM)

# ---- 7 CleanOff/journal ----
check("7 CleanOff ok không heavyPending",
      "boolean heavyPendingNow = heavyQueuedNow || heavyInFlight" in CO
      and "&& !heavyPendingNow)" in CO
      and '"heavyPending", heavyPending' in CO)
check("7 getGlobal exception unknown -1 không sạch giả",
      CO.count("return -1;") >= 1 and "không 0 giả sạch" in CO
      and "return -1;" in PM and "return -1;" in read(
          "app/src/main/java/vn/hao/phonecontrol/BankMode.java"))
check("7 TOCTOU generation khóa mark/ghi/cancel",
      "GEN_LOCK" in CO and "markIfCurrent" in CO
      and "public static void cancelHeavyOnStart" in CO
      and "synchronized (GEN_LOCK)" in CO)
check("7 journal load retry/persistent thật/compaction nguyên tử",
      "journalLoaded = false;\n            journalPersistent = false;" in FB
      and '"journalPersistent", journalPersistent)' in FB
      and '"journalPersistent", true)' not in FB
      and "writeFileAtomic" in FB
      and "journalCompactionPending = true" in FB
      and "Files.copy(tmp.toPath(), f.toPath()" not in FB
      and "Files.copy(tmp.toPath(),\n                        agentsFile(ctx).toPath()" not in FB)


# ---- Debug FAIL vòng 2 (bản sửa tiếp) 1-7 ----
HS = read("app/src/main/java/vn/hao/phonecontrol/HttpServer.java")
BM = read("app/src/main/java/vn/hao/phonecontrol/BankMode.java")
SR = read("app/src/main/java/vn/hao/phonecontrol/ShutdownReceipt.java")
AP = read("aegis_progress.py")

# 1 journalKey/heartbeat waitFor, seq evict/session rỗng/idem dài
check("1b journalKey+heartbeat gồm waitFor",
      "nextDetail, String waitFor" in AL
      and 'e.optString("waitForVi")' in FB
      and "waitNorm.equals(waitForLabel)" in FB
      and "oldWaitFor, String newWaitFor" in AL)
# Vòng 3 thay spec 1b: store seq TTL/evict LRU (không đầy vĩnh
# viễn) thay fail-closed đầy store; idem luôn hash route+idem
# thay raw ngắn/hashed dài chung namespace.
check("1b seq TTL/evict không đầy vĩnh viễn, session rỗng từ chối",
      "progress_seq_store_full" not in FB
      and "pruneProgressSeqLocked" in FB
      and "evictProgressSeqLocked" in FB
      and "validation:missing_progress_session" in FB
      and "validation:missing_progress_seq" in FB)
check("1b idem luôn hash route+idem, sai kiểu 400, không evict in-flight",
      'sha256Hex(route0 + "\\0" + idem)' in HS
      and "validation:bad_idem_type" in HS
      and "idem.length() > 128" not in HS
      and "idem_cache_full_in_flight" in HS
      and "en.getValue().completedAtMs > 0" in HS)

# 2 watch interval -inf/nan, run heartbeat sàn, emit exception,
# write state tmp unique thread, relay_timeout type
check("2b watch interval -inf/nan/âm/0 về 15",
      ap.clamp_watch_interval(float("-inf")) == 15.0
      and ap.clamp_watch_interval(float("nan")) == 15.0
      and ap.clamp_watch_interval(float("inf")) == 15.0
      and ap.clamp_watch_interval(-5) == 15.0
      and ap.clamp_watch_interval(0) == 15.0
      and ap.clamp_watch_interval(999) == 20.0)
for bad_rt in ("8", True, [8], None, float("nan"), float("-inf")):
    r = ap.emit("processing", "t", "d", 1, 4, 0, "", "Code",
                next_detail="n", relay_timeout_s=bad_rt)
    check(f"2b relay_timeout type {bad_rt!r} từ chối",
          not r["ok"] and "relay_timeout_s" in str(r.get("error", "")))
r = ap.emit("processing", "t", "d", 1, 4, 0, "", "Code",
            next_detail="n", relay_timeout_s=8)
check("2b relay_timeout int hợp lệ (skipped do tắt progress)",
      bool(r.get("skipped")))
# Emit exception không chặn lệnh (initial + success đều ném).
orig_emit2 = ap.emit
ap.emit = lambda *a, **kw: (_ for _ in ()).throw(RuntimeError("boom"))
try:
    code = ap.run_command([sys.executable, "-c", "pass"], agent="Code",
                          title="t", detail="d", step=1, total=2,
                          completed=0, completed_after=1,
                          heartbeat_s=0.0001, done_detail="x",
                          next_detail="n")
finally:
    ap.emit = orig_emit2
check("2b emit exception không chặn lệnh/exit code", code == 0)
# Heartbeat sàn 0,1: lệnh 0,7s heartbeat tí hon không hammer.
ev_hb = []
ap.emit = lambda *a, **kw: (ev_hb.append(a[0]), {"ok": True})[1]
try:
    ap.run_command([sys.executable, "-c",
                    "import time; time.sleep(0.7)"],
                   agent="Code", title="t", detail="d", step=1, total=2,
                   completed=0, completed_after=1, heartbeat_s=0.0001,
                   done_detail="x", next_detail="n")
finally:
    ap.emit = orig_emit2
# initial + heartbeat sàn 0,1s trong ~0,8s (gồm startup) + success
# ~10; hammer thật (0,0001 không sàn) sẽ là hàng nghìn.
check("2b run heartbeat sàn không hammer", 2 <= len(ev_hb) <= 12)
# Write state nhiều thread cùng file: tmp unique, file cuối hợp lệ.
with tempfile.TemporaryDirectory() as td:
    sf = os.path.join(td, "w.json")
    errs = []

    def writer(n):
        for i in range(30):
            e = ap.write_watch_state(sf, ap._watch_state_dict(
                agent="Code", state="processing", title=f"t{n}",
                detail="d", step=1, total=4, completed=0,
                done_detail="x", next_detail="n"))
            if e:
                errs.append(e)

    threads = [threading.Thread(target=writer, args=(n,))
               for n in range(6)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    data, read_err = ap._read_watch_state(sf)
    check("2b write state tmp unique thread không hỏng",
          not errs and read_err is None and data["title"].startswith("t")
          and "threading.get_ident()" in AP and "_fsync_dir" in AP)

# 3 relay timeoutMs/result lớn/body 4xx/chunk/lead_request (Node thật)
node2 = r'''
import { Relay } from "__WORKER__";
const storage = new Map();
let sockets = [];
const state = {
  getWebSockets: () => sockets,
  acceptWebSocket: (ws) => { sockets.push(ws); },
  waitUntil: (p) => { p.catch(() => {}); },
  storage: {
    get: async (k) => storage.get(k),
    put: async (k, v) => { storage.set(k, v); },
    delete: async (k) => { storage.delete(k); },
  },
};
const env = { PHONE_SECRET: "phone-s", LEAD_SECRET: "lead-s" };
function sock(name) {
  return { name, readyState: 1, sent: [],
           send(m) { this.sent.push(JSON.parse(m)); }, close() {} };
}
const lead = { authorization: "Bearer lead-s",
               "content-type": "application/json" };
const phoneH = { authorization: "Bearer phone-s",
                 "content-type": "application/json" };
let relay = new Relay(state, env);
const phone = sock("p"); sockets = [phone];
// timeoutMs validate: chuỗi/bool/âm/tràn/float -> 400, không gửi.
for (const bad of ["5000", true, -1, 999999, 1.5, null, {}]) {
  const r = await relay.fetch(new Request("https://r/command",
    { method: "POST", headers: lead,
      body: JSON.stringify({ id: "c-bad", method: "POST",
        path: "/tap", body: {}, timeoutMs: bad }) }));
  if (r.status !== 400) throw new Error("timeoutMs " + bad + " -> " + r.status);
}
if (phone.sent.length !== 0) throw new Error("bad timeout sent");
// /result body 4xx: null/array/chuỗi/thiếu id/_diag sai kiểu.
for (const bad of ["null", "[]", '"x"', "123", "{}",
                   JSON.stringify({ id: 5 }),
                   JSON.stringify({ id: "x", _diag: "y" })]) {
  const r = await relay.fetch(new Request("https://r/result",
    { method: "POST", headers: phoneH, body: bad }));
  if (r.status !== 400) throw new Error("result body " + bad + " -> " + r.status);
}
let r = await relay.fetch(new Request("https://r/result?id=",
  { headers: lead }));
if (r.status !== 400) throw new Error("result get empty id " + r.status);
// Result lớn >120k: lưu chunked, Relay mới (restart) replay
// /command cùng id trả kết quả lưu, KHÔNG gửi lại xuống phone.
const big = "x".repeat(250000);
await relay.storeResult({ id: "big1", ok: true, result: { data: big } });
await new Promise((res) => setTimeout(res, 50));
const relay2 = new Relay(state, env);
const phone2 = sock("p2"); sockets = [phone2];
r = await relay2.fetch(new Request("https://r/command",
  { method: "POST", headers: lead,
    body: JSON.stringify({ id: "big1", method: "POST", path: "/tap",
                           body: {}, timeoutMs: 5000 }) }));
const bigOut = await r.json();
if (r.status !== 200 || phone2.sent.length !== 0
    || !bigOut.deduplicated || bigOut.result.data.length !== 250000)
  throw new Error("big replay resent/lost " + r.status + " sent="
                  + phone2.sent.length);
// Chunk trùng khác nội dung giữ phần đầu; type lạ không giả kết quả;
// chunk hết hạn không ghép phần stale.
const ws = phone2;
const payload = JSON.stringify({ id: "ch1", ok: true, result: { v: 1 } });
const half = Math.ceil(payload.length / 2);
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "ch1", seq: 0, total: 2, data: payload.slice(0, half) }));
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "ch1", seq: 0, total: 2, data: "GARBAGE!!" }));
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "ch1", seq: 1, total: 2, data: payload.slice(half) }));
let stored = await relay2.storedResult("ch1");
if (!stored || stored.result.v !== 1)
  throw new Error("chunk duplicate overwrote");
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "evil", id: "evil1", ok: true, result: { v: 9 } }));
await relay2.webSocketMessage(ws, "null");
await relay2.webSocketMessage(ws, "[1,2]");
if (await relay2.storedResult("evil1"))
  throw new Error("unknown type stored as result");
// Chunk hết hạn: acc cũ firstAt lùi 121s bị dọn, phần mới một mình
// không hoàn thành kết quả ghép stale.
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "ch2", seq: 0, total: 2, data: payload.slice(0, half) }));
relay2.chunks.get("ch2").firstAt = Date.now() - 121000;
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "ch2", seq: 1, total: 2, data: payload.slice(half) }));
if (await relay2.storedResult("ch2"))
  throw new Error("expired chunk assembled");
// lead_request không ghi đè request chưa ack.
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "lead_request", id: "lr1", reason: "a" }));
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "lead_request", id: "lr2", reason: "b" }));
let pend = JSON.parse(storage.get("leadPending"));
if (pend.id !== "lr1") throw new Error("lead_request overwrote " + pend.id);
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "lead_resolved", id: "lr1" }));
await relay2.webSocketMessage(ws, JSON.stringify(
  { type: "lead_request", id: "lr2", reason: "b" }));
pend = JSON.parse(storage.get("leadPending"));
if (pend.id !== "lr2") throw new Error("lead_request after resolve lost");
console.log("NODE2 OK");
'''
with tempfile.TemporaryDirectory() as td:
    harness = os.path.join(td, "harness2.mjs")
    worker_url = (ROOT / "relay" / "worker.js").as_uri()
    pathlib.Path(harness).write_text(
        node2.replace("__WORKER__", worker_url), encoding="utf-8")
    proc = subprocess.run(["node", harness], capture_output=True,
                          text=True, timeout=60)
    check("3b relay timeout/result lớn/body/chunk/type/lead_request",
          proc.returncode == 0 and "NODE2 OK" in proc.stdout
          or (_ for _ in ()).throw(AssertionError(
              proc.stdout + proc.stderr)))

# 4 confirm alpha/offscreen/enabled/detach null cả hai
check("4b confirm alpha NaN/offscreen/enabled predicate",
      "!(v.getAlpha() > 0f)" in FB and "globalVisibleRect" in FB
      and "v.isEnabled()" in FB
      and "boolean enabled, boolean onScreen" in AL
      and '"confirmButtonEnabled"' in FB
      and '"cancelButtonEnabled"' in FB)
check("4b detach null cả hai confirm/cancel cả hai đường",
      FB.count("confirmButton = null") >= 2
      and FB.count("cancelButton = null") >= 2)

# 5 Danh sách AI stuck->retry/total0/done activeSeconds
check("5b terminalAt done lặp không tăng activeSeconds",
      '"terminalAtMs"' in FB and "r.terminalAtMs > 0 ? r.terminalAtMs" in (ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text()
      and '"stuck".equals(prevState)' in AL)

# 6 khóa chung bank + freeze/helperFreeze check bank giữa
check("6b BankMode.GATE enter/exit/restore + openApp/restore nguyên tử",
      "public static final Object GATE" in BM
      and BM.count("synchronized (GATE)") >= 3
      and "synchronized (BankMode.GATE)" in PM
      and PM.count("synchronized (BankMode.GATE)") >= 3)
check("6b helperFreeze check bank + hail đã bỏ",
      NR.count("bank_mode_active_unfreeze_blocked") >= 3
      and "bank_mode_active_freeze_blocked" in NR
      and "hail_removed_use_helper_freeze_adb_embedded" in NR)

# 7 đảo khóa/journal phụ quarantine/fsync thư mục/cleanVerified freeze
check("7b phá đảo khóa CleanOff-Bootstrap thứ tự Bootstrap->GEN",
      "public static void cancelHeavyOnStart" in CO
      and "public static JSONObject enforce" in CO
      and "private static void queueHeavy" in CO
      and CO.index("synchronized (BootstrapManager.class)")
          < CO.index("synchronized (GEN_LOCK) {\n                if (stale(gen)) return false;"))
check("7b journal phụ hỏng quarantine/retry load tiếp",
      "quarantineCorrupt(af, \"agents\")" in FB
      and "quarantineCorrupt(sf, \"progress_seq\")" in FB
      and "quarantineCorrupt(f, \"journal\")" in FB
      and "_quarantined:" in FB)
check("7b fsync thư mục journal/receipt/watch state",
      "fsyncDir(dst.getParentFile())" in FB
      and "fsyncDir(f.getParentFile())" in FB
      and "FloatingButton.fsyncDir(target.getParentFile())" in SR
      and "_fsync_dir(os.path.dirname" in AP)
check("7b cleanVerified kiểm freeze thật",
      "static boolean freezeClean" in CO
      and "|| !freezeClean(ctx)" in CO
      and "&& freezeClean(app)" in CO
      and '"freezeClean", freezeClean(ctx)' in CO)


LA = read("app/src/main/java/vn/hao/phonecontrol/LocalAgent.java")
check("7c không đảo GATE-Privilege/LocalAgent-Bootstrap qua enforce",
      "public static JSONObject cleanOffHelperState" in PM
      and "enforceAfter = setEnabledLocked" in LA
      and LA.index("enforceAfter = setEnabledLocked")
          < LA.index('CleanOffState.enforce(ctx, "local_ai_off")'))

for name in passed:
    print("PASS", name)
print(f"ALL FAULT ROUND2 TESTS PASS ({len(passed)} checks, no device touched)")
