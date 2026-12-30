#!/usr/bin/env python3
"""Fault-injection Debug FAIL vòng 3 (0.9.112 rebuild, chưa cài).

1 seq session bền theo agent/máy + seq bền, phone TTL/evict replay
  window không đầy vĩnh viễn; idem raw/hashed prefix không trùng.
2 relay tombstone timeout/disconnect persist qua restart, chunk
  assembled id mismatch reject, wrapper id mismatch reject.
3 beginHelper alreadyActive needAdbShell mở băng Termux qua ADB nhúng
  (needShizuku chỉ còn alias đầu vào; Hail đã bỏ).
4 terminalAt done->idle/cancelled không nhảy/activeSeconds
  (logic thật ở AegisLogicTest JVM, chạy trong run_tests.sh).
Không chạm điện thoại: progress tắt, relay chạy Node harness local.
"""
import hashlib
import json
import os
import pathlib
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
os.environ["AEGIS_PROGRESS"] = "0"

passed = []


def check(name, cond):
    if not cond:
        raise AssertionError(name)
    passed.append(name)


def read(rel):
    return (ROOT / rel).read_text(encoding="utf-8")


FB = read("app/src/main/java/vn/hao/phonecontrol/FloatingButton.java")
HS = read("app/src/main/java/vn/hao/phonecontrol/HttpServer.java")
PM = read("app/src/main/java/vn/hao/phonecontrol/PrivilegeManager.java")
AL = read("app/src/main/java/vn/hao/phonecontrol/AegisLogic.java")
AP = read("aegis_progress.py")
WK = read("relay/worker.js")

# ---- 1a seq session bền theo agent/máy + seq bền qua process ----
emit_code = (
    "import json,sys; sys.path.insert(0, %r);"
    "import aegis_progress as ap;"
    "r=ap.emit('processing','t','d',1,4,0,'',sys.argv[1],"
    "next_detail='n');"
    "print(json.dumps({'session':r['payload']['progressSession'],"
    "'seq':r['payload']['progressSeq']}))"
) % str(ROOT)


def emit_proc(state_file, agent, machine="machine-a"):
    env = dict(os.environ, AEGIS_PROGRESS="0",
               AEGIS_PROGRESS_STATE_FILE=state_file,
               AEGIS_PROGRESS_MACHINE_ID=machine)
    out = subprocess.run([sys.executable, "-c", emit_code, agent],
                         capture_output=True, text=True, env=env,
                         timeout=30)
    if out.returncode != 0:
        raise AssertionError(out.stdout + out.stderr)
    return json.loads(out.stdout.strip().splitlines()[-1])


with tempfile.TemporaryDirectory() as td:
    sf = os.path.join(td, "seq.json")
    a1 = emit_proc(sf, "Code")
    a2 = emit_proc(sf, "Code")          # process mới, cùng agent/máy
    b1 = emit_proc(sf, "Debug")         # agent khác
    c1 = emit_proc(sf, "Code", machine="machine-b")  # máy khác
    check("1 seq bền: cùng agent/máy chung session, seq tăng qua process",
          a1["session"] == a2["session"] and a2["seq"] == a1["seq"] + 1)
    check("1 seq bền: agent khác/máy khác session riêng seq riêng",
          b1["session"] != a1["session"] and b1["seq"] == 1
          and c1["session"] != a1["session"] and c1["seq"] == 1)
    # Concurrent process cùng agent: flock cấp seq không trùng.
    env = dict(os.environ, AEGIS_PROGRESS="0",
               AEGIS_PROGRESS_STATE_FILE=sf,
               AEGIS_PROGRESS_MACHINE_ID="machine-a")
    procs = [subprocess.Popen([sys.executable, "-c", emit_code, "Code"],
                              stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE, text=True, env=env)
             for _ in range(8)]
    seqs = []
    for p in procs:
        out, err = p.communicate(timeout=30)
        if p.returncode != 0:
            raise AssertionError(out + err)
        seqs.append(json.loads(out.strip().splitlines()[-1])["seq"])
    check("1 seq bền: 8 process đồng thời seq không trùng",
          len(set(seqs)) == 8 and min(seqs) == a2["seq"] + 1)
    # State hỏng: sinh session mới, không kẹt progress.
    pathlib.Path(sf).write_text("{hong", encoding="utf-8")
    d1 = emit_proc(sf, "Code")
    d2 = emit_proc(sf, "Code")
    check("1 seq bền: state hỏng tự hồi phục session mới",
          d1["seq"] == 1 and d2["session"] == d1["session"]
          and d2["seq"] == 2)

# ---- 1b phone TTL/evict, không đầy vĩnh viễn ----
check("1 phone seq TTL+evict LRU, không store_full vĩnh viễn",
      "PROGRESS_SEQ_TTL_MS" in FB and "pruneProgressSeqLocked" in FB
      and "evictProgressSeqLocked" in FB
      and "progress_seq_store_full" not in FB
      and '"_v", 2' in FB and '"lastSeenMs"' in FB
      and "progress_replay_seq" in FB)

# ---- 1c idem raw/hashed prefix ----
check("1 idem phone luôn hash route+NUL+idem, không raw/hashed chung ns",
      'sha256Hex(route0 + "\\0" + idem)' in HS
      and 'idem.length() <= 128 ? idem' not in HS)
import client as cm  # noqa: E402
long_idem = "x" * 500
raw_sha = "sha256:" + hashlib.sha256(long_idem.encode()).hexdigest()
check("1 relay cmd id: raw sha256: khác idem dài, khác route khác id",
      cm.relay_cmd_id("POST", "/tap", raw_sha)
      != cm.relay_cmd_id("POST", "/tap", long_idem)
      and cm.relay_cmd_id("POST", "/tap", "k")
      != cm.relay_cmd_id("POST", "/swipe", "k")
      and cm.relay_cmd_id("POST", "/tap", "k")
      == cm.relay_cmd_id("POST", "/tap", "k")
      and len(cm.relay_cmd_id("POST", "/tap", long_idem)) <= 128)

# ---- 3 beginHelper alreadyActive mở băng Termux qua ADB nhúng ----
already = PM[PM.index("HELPER_BEGIN_ALREADY_ACTIVE") - 2000:
             PM.index("HELPER_BEGIN_ALREADY_ACTIVE")]
check("3 alreadyActive needAdbShell mở băng Termux qua ADB nhúng, "
      "Hail đã bỏ (needShizuku chỉ alias đầu vào)",
      "if (needAdbShell) ensureAdbThenUnfreeze(ctx, err);" in already
      and PM.count("ensureAdbThenUnfreeze(ctx, err)") >= 2
      and '|| req.optBoolean("needShizuku", false)' in PM
      and 'new String[]{"com.termux"}' in PM
      and '"com.aistra.hail", "com.termux"' not in PM
      and "helperFreeze(ctx," in PM)

# ---- 4 terminalAt (logic JVM ở AegisLogicTest) ----
check("4 terminalAt qua nextTerminalAtMs, không nhảy final->final",
      "nextTerminalAtMs" in AL and "nextTerminalAtMs(" in (ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text()
      and "!prevState.equals(state)" not in FB
      and "prevTerminalAtMs" in (ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text() and "prevLastSeenMs" in (ROOT/"app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java").read_text())

# ---- 2 relay Node harness thật ----
node = r'''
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
const env = { PHONE_SECRET: "ps", LEAD_SECRET: "ls" };
const lead = { authorization: "Bearer ls",
               "content-type": "application/json" };
function sock(name) {
  return { name, readyState: 1, sent: [],
           send(m) { this.sent.push(JSON.parse(m)); }, close() {} };
}
async function command(relay, id, timeoutMs) {
  const r = await relay.fetch(new Request("https://r/command",
    { method: "POST", headers: lead,
      body: JSON.stringify({ id, method: "POST", path: "/tap",
                             body: {}, timeoutMs }) }));
  return { status: r.status, body: await r.json() };
}
// 2a timeout tombstone persist: restart replay không gửi lại.
let relay = new Relay(state, env);
let phone = sock("p1"); sockets = [phone];
let out = await command(relay, "t1", 1000);
if (out.status !== 504 || out.body.error !== "phone_timeout"
    || phone.sent.length !== 1)
  throw new Error("timeout first " + JSON.stringify(out));
if (!storage.get("result:t1")
    || !storage.get("result:t1").includes("phone_timeout"))
  throw new Error("timeout tombstone not persisted");
let relay2 = new Relay(state, env);       // DO restart
let phone2 = sock("p2"); sockets = [phone2];
out = await command(relay2, "t1", 1000);
if (phone2.sent.length !== 0 || !out.body.deduplicated
    || out.body.error !== "phone_timeout")
  throw new Error("timeout replay resent " + JSON.stringify(out));
// Kết quả thật đến sau timeout ghi đè tombstone, restart trả thật.
await relay2.storeResult({ id: "t1", ok: true, result: { v: 2 } });
let relay3 = new Relay(state, env);
let phone3 = sock("p3"); sockets = [phone3];
out = await command(relay3, "t1", 1000);
if (phone3.sent.length !== 0 || !out.body.result
    || out.body.result.v !== 2)
  throw new Error("real after timeout lost " + JSON.stringify(out));
// 2b disconnect tombstone persist: restart replay không gửi lại.
let relay4 = new Relay(state, env);
let phone4 = sock("p4"); sockets = [phone4];
const pendingCmd = command(relay4, "d1", 60000);
for (let i = 0; i < 100 && phone4.sent.length === 0; i++)
  await new Promise((r) => setTimeout(r, 10));
if (phone4.sent.length !== 1) throw new Error("disconnect not sent");
await relay4.webSocketClose(phone4, 1006, "lost");
out = await pendingCmd;
if (out.body.error !== "phone_disconnected"
    || !storage.get("result:d1")
    || !storage.get("result:d1").includes("phone_disconnected"))
  throw new Error("disconnect tombstone " + JSON.stringify(out));
let relay5 = new Relay(state, env);
let phone5 = sock("p5"); sockets = [phone5];
out = await command(relay5, "d1", 1000);
if (phone5.sent.length !== 0 || !out.body.deduplicated
    || out.body.error !== "phone_disconnected")
  throw new Error("disconnect replay resent " + JSON.stringify(out));
// 2c chunk assembled id mismatch reject; chunk đúng vẫn nhận.
const ws = phone5;
const evil = JSON.stringify({ id: "victim", ok: true, result: { v: 9 } });
const half = Math.ceil(evil.length / 2);
await relay5.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "chx", seq: 0, total: 2, data: evil.slice(0, half) }));
await relay5.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "chx", seq: 1, total: 2, data: evil.slice(half) }));
if (await relay5.storedResult("victim")
    || await relay5.storedResult("chx"))
  throw new Error("chunk id mismatch stored");
const good = JSON.stringify({ id: "chg", ok: true, result: { v: 1 } });
const gh = Math.ceil(good.length / 2);
await relay5.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "chg", seq: 0, total: 2, data: good.slice(0, gh) }));
await relay5.webSocketMessage(ws, JSON.stringify(
  { type: "chunk", id: "chg", seq: 1, total: 2, data: good.slice(gh) }));
const gotGood = await relay5.storedResult("chg");
if (!gotGood || gotGood.result.v !== 1)
  throw new Error("chunk good lost");
// 2d wrapper id mismatch: wrapper thường + manifest + msg ghép.
storage.set("result:w1", JSON.stringify(
  { _storedAt: Date.now(), msg: { id: "other", ok: true } }));
if (await relay5.storedResult("w1") || storage.has("result:w1"))
  throw new Error("wrapper id mismatch returned/kept");
storage.set("result:w2", JSON.stringify(
  { _storedAt: Date.now(), id: "other", chunks: 1, len: 2 }));
storage.set("result:w2#0", "{}");
if (await relay5.storedResult("w2") || storage.has("result:w2"))
  throw new Error("manifest id mismatch returned/kept");
const joinedBad = JSON.stringify({ id: "other", ok: true });
storage.set("result:w3", JSON.stringify(
  { _storedAt: Date.now(), id: "w3", chunks: 1, len: joinedBad.length }));
storage.set("result:w3#0", joinedBad);
if (await relay5.storedResult("w3") || storage.has("result:w3"))
  throw new Error("chunked msg id mismatch returned/kept");
// Wrapper đúng id vẫn trả (regression).
storage.set("result:w4", JSON.stringify(
  { _storedAt: Date.now(), msg: { id: "w4", ok: true, result: { v: 4 } } }));
const gotW4 = await relay5.storedResult("w4");
if (!gotW4 || gotW4.result.v !== 4) throw new Error("wrapper good lost");
console.log("NODE3 OK");
'''
with tempfile.TemporaryDirectory() as td:
    harness = os.path.join(td, "harness3.mjs")
    pathlib.Path(harness).write_text(
        node.replace("__WORKER__", (ROOT / "relay" / "worker.js").as_uri()),
        encoding="utf-8")
    proc = subprocess.run(["node", harness], capture_output=True,
                          text=True, timeout=60)
    check("2 relay tombstone persist/chunk/wrapper id (Node thật)",
          proc.returncode == 0 and "NODE3 OK" in proc.stdout
          or (_ for _ in ()).throw(AssertionError(
              proc.stdout + proc.stderr)))

for name in passed:
    print("PASS", name)
print(f"ALL FAULT ROUND3 TESTS PASS ({len(passed)} checks, no device touched)")
