#!/usr/bin/env python3
"""Đường canonical duy nhất báo tiến độ Lead -> icon/bubble Aegis.

Mọi vai Code/UI/Debug/Build/test/cài PHẢI đi qua đây (trực tiếp hoặc
qua build.sh/run_tests.sh/install_apk.sh), không gửi tay rời rạc và
không tự chế đường khác:

  # Tại spawn vai / từng bước thật (agent + bước kiểm chứng):
  python3 aegis_progress.py emit --agent Code --state processing \\
      --title "Code sửa bubble" --detail "FloatingButton" \\
      --step 1 --total 4 --completed 0

  # Chạy lệnh thật, tự phát trước/sau + heartbeat khi lệnh dài:
  python3 aegis_progress.py run --agent Debug --title "Debug rà lỗi" \\
      --step 3 --total 4 --completed 2 --completed-after 3 -- \\
      python3 test_progress_bubble.py

  # Watchdog heartbeat cho vai chạy ngoài repo (spawn subagent):
  # Lead khởi MỘT lần lúc spawn, watchdog tự phát lại agent/bước/%
  # mỗi <=20s; đổi pha bằng watch-set, kết thúc bằng watch-stop.
  python3 aegis_progress.py watch --state-file /tmp/aegis-watch.json \\
      --agent Code --title "Code sửa bubble" --step 1 --total 4 \\
      --completed 0 &            # nền, một lần cho cả đợt
  python3 aegis_progress.py watch-set --state-file /tmp/aegis-watch.json \\
      --agent UI --title "UI kiểm giao diện" --step 2 --total 4 \\
      --completed 1
  python3 aegis_progress.py watch-stop --state-file /tmp/aegis-watch.json \\
      --agent Lead --title "Xong toàn luồng" --step 4 --total 4 \\
      --completed 4              # phát done rồi watchdog tự thoát
  # watch-stop không --state: watchdog thoát im lặng, không done giả.

Quy tắc:
- % chỉ từ completedSteps đã kiểm chứng / stepTotal; chưa biết tổng
  thì total=0, APK hiện bước + giây, không bịa %.
- Validator từ chối (không phát, không clamp thành 100% giả):
  step/completed âm, total>0 mà step>total hoặc completed>total
  (Bước 5/4), done mà total>0 và completed<total. CLI emit/watch-set
  sai validator thoát mã 2; lỗi relay vẫn không chặn việc thật.
- Spawn subagent nằm ngoài repo, chưa có hook máy ép tuyệt đối:
  watchdog chỉ giảm rủi ro khi Lead nhớ khởi một lần tại spawn;
  quên khởi thì bubble vẫn có thể đứng im (incident mở, advisory).
- done/idle CHỈ khi toàn bộ quy trình kết thúc thật; xong một bước/
  một vai dùng processing với completed tăng, không done giữa luồng.
- Lỗi progress (relay tắt/mất mạng/thiếu config) chỉ ghi log stderr,
  KHÔNG chặn build/test/cài và không đổi exit code của lệnh thật.
- AEGIS_PROGRESS=0 tắt phát (log rõ) — chỉ dùng khi Hào/Lead cấm chạm
  máy trong đợt đó (vd chờ UI->Debug đạt mới cài); mặc định luôn bật.
"""
import argparse
import hashlib
import json
import os
import socket
import subprocess
import sys
import threading
import time
import uuid

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

AGENTS = ("Lead", "Code-Main", "Code-Sup", "UI-Emulator", "UI-Device", "Debug-Emulator", "Debug-Device")
# Tên cũ chỉ là alias đầu vào, canonicalize trước khi phát để
# Danh sách AI không sinh thẻ legacy Debug/Build/Code/UI.
AGENT_ALIASES = {"Nghiên cứu": "Lead", "Chờ": "Lead", "Code": "Code-Main",
                 "Build": "Code-Main", "UI": "UI-Emulator",
                 "Debug": "Debug-Emulator", "Helper": "Code-Sup"}


def canonical_agent(agent):
    if not isinstance(agent, str):
        return agent
    name = agent.strip()
    return AGENT_ALIASES.get(name, name)
STATES = ("processing", "capturing_lead", "waiting_lead", "lead_creating",
          "transferring_playbook", "executing", "waiting_app", "verifying",
          "retrying", "needs_confirmation", "helper_on", "helper_off",
          "done", "stuck", "cancelled", "idle")


def _log(msg):
    print(f"[aegis-progress] {msg}", file=sys.stderr, flush=True)


TERMINAL_STATES = ("done", "idle", "stuck", "cancelled")
WATCH_MAX_INTERVAL_S = 20.0
PROGRESS_STEP_MAX = 10000
PROGRESS_TIMEOUT_MAX_MS = 7200000
# Chống replay progress: mỗi emit một _idem riêng (retry cùng payload
# giữ nguyên khóa, điện thoại dedupe) + seq tăng dần trong session
# BỀN theo agent+máy phát (Debug FAIL vòng 3): bản cũ session mới
# mỗi process CLI nên mỗi emit ăn một ô store seq trên điện thoại,
# 512 emit là store đầy vĩnh viễn và progress bị từ chối mãi.
# Session+seq lưu file cạnh script (flock + ghi nguyên tử) nên mọi
# process CLI/watchdog cùng agent trên cùng máy dùng chung một
# session, seq chỉ tăng; file hỏng/không ghi được thì fallback
# session của process (progress không chặn việc thật) và phía điện
# thoại còn TTL/evict cửa sổ replay làm lưới an toàn thứ hai.
_PROGRESS_SESSION = uuid.uuid4().hex
_progress_seq = 0
_progress_seq_lock = threading.Lock()
_PROGRESS_SEQ_MAX = 9000000000000000


def _next_progress_seq():
    global _progress_seq
    with _progress_seq_lock:
        _progress_seq += 1
        return _progress_seq


def _progress_state_file():
    return os.environ.get("AEGIS_PROGRESS_STATE_FILE") or os.path.join(
        HERE, ".aegis-progress-state.json")


def _progress_machine_id():
    raw = os.environ.get("AEGIS_PROGRESS_MACHINE_ID") or ""
    if not raw:
        try:
            raw = socket.gethostname()
        except Exception:
            raw = "unknown-machine"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:12]


def _alloc_progress_seq(agent):
    """(session, seq) bền theo agent+máy; không bao giờ ném.

    Cấp seq dưới flock nên hai process cùng agent không trùng seq;
    seq cấp trước khi gửi nên payload đến muộn hơn payload seq cao
    hơn bị điện thoại coi là stale/replay (đúng thứ tự cấp phát).
    State hỏng/sai kiểu: sinh session mới cho agent đó thay vì kẹt.
    """
    name = agent.strip() if isinstance(agent, str) and agent.strip() \
        else "_default"
    key = f"{name}@{_progress_machine_id()}"
    state_file = _progress_state_file()
    try:
        import fcntl
        os.makedirs(os.path.dirname(os.path.abspath(state_file)),
                    exist_ok=True)
        with open(state_file + ".lock", "a+", encoding="utf-8") as lock_fh:
            fcntl.flock(lock_fh.fileno(), fcntl.LOCK_EX)
            try:
                try:
                    with open(state_file, encoding="utf-8") as fh:
                        data = json.load(fh)
                    if not isinstance(data, dict):
                        data = {}
                except Exception:
                    data = {}
                entry = data.get(key)
                if not isinstance(entry, dict) \
                        or not isinstance(entry.get("session"), str) \
                        or not entry.get("session") \
                        or type(entry.get("seq")) is not int \
                        or entry.get("seq", 0) < 0 \
                        or entry.get("seq", 0) >= _PROGRESS_SEQ_MAX:
                    entry = {"session": uuid.uuid4().hex, "seq": 0}
                entry["seq"] += 1
                data[key] = entry
                tmp = (f"{state_file}.tmp{os.getpid()}-"
                       f"{threading.get_ident()}-{uuid.uuid4().hex[:8]}")
                with open(tmp, "w", encoding="utf-8") as fh:
                    json.dump(data, fh, ensure_ascii=False)
                    fh.flush()
                    os.fsync(fh.fileno())
                os.replace(tmp, state_file)
                _fsync_dir(os.path.dirname(
                    os.path.abspath(state_file)))
                return entry["session"], entry["seq"]
            finally:
                fcntl.flock(lock_fh.fileno(), fcntl.LOCK_UN)
    except Exception as exc:
        _log(f"progress seq state FAIL {type(exc).__name__}: {exc} "
             "(fallback session process, không chặn)")
        return _PROGRESS_SESSION, _next_progress_seq()


def _strict_int(v):
    # bool là subclass của int, float 1.9 bị int() cắt thành 1, chuỗi
    # "2" bị int() nhận: cả ba đều không phải số bước thật.
    return type(v) is int


def validate_progress(state, step, total, completed, title="",
                      detail="", done_detail="", next_detail="",
                      error="", sub_current=0, sub_total=0,
                      agent="", timeout_ms=None):
    """Trả chuỗi lỗi nếu bước/% không thể thật, None nếu hợp lệ.

    Từ chối thay vì clamp/coerce: bool/float/chuỗi không phải số
    bước, completed>step là % đi trước bước đang làm (100% giả khi
    step=1 completed=4/4), done phải đủ step=completed=total>0.
    total=0 nghĩa chưa biết tổng nên không sinh %, nhưng logic
    completed<=step vẫn giữ.
    """
    agent = canonical_agent(agent)
    if state not in STATES:
        return f"state lạ: {state!r}"
    for name, v in (("step", step), ("total", total),
                    ("completed", completed),
                    ("sub_current", sub_current),
                    ("sub_total", sub_total)):
        if not _strict_int(v):
            return f"{name} không phải số nguyên thật: {v!r}"
    for name, v in (("title", title), ("detail", detail),
                    ("done_detail", done_detail),
                    ("next_detail", next_detail), ("error", error)):
        if v is not None and not isinstance(v, str):
            return f"{name} không phải chuỗi: {type(v).__name__}"
    if step < 0 or total < 0 or completed < 0:
        return f"bước âm: step={step} total={total} completed={completed}"
    if max(step, total, completed, sub_current, sub_total) \
            > PROGRESS_STEP_MAX:
        return (f"bước vượt bounds {PROGRESS_STEP_MAX}: step={step} "
                f"total={total} completed={completed} "
                f"sub={sub_current}/{sub_total}")
    if agent is not None:
        if not isinstance(agent, str):
            return f"agent không phải chuỗi: {type(agent).__name__}"
        if agent.strip() and agent.strip() not in AGENTS + ("Aegis",):
            return f"agent lạ: {agent!r}"
    if timeout_ms is not None:
        if not _strict_int(timeout_ms):
            return f"timeout_ms không phải số nguyên thật: {timeout_ms!r}"
        if timeout_ms < 0 or timeout_ms > PROGRESS_TIMEOUT_MAX_MS:
            return (f"timeout_ms ngoài bounds 0.."
                    f"{PROGRESS_TIMEOUT_MAX_MS}: {timeout_ms}")
    if completed > step:
        return (f"completed {completed} > step {step} "
                "(% đi trước bước đang làm, không thật)")
    if total > 0 and step > total:
        return f"step {step} > total {total} (Bước {step}/{total} không thật)"
    if total > 0 and completed > total:
        return (f"completed {completed} > total {total} "
                f"({round(100 * completed / total)}% giả)")
    if sub_current < 0 or sub_total < 0 or sub_current > sub_total:
        return f"bước con không thật: {sub_current}/{sub_total}"
    if state == "done" and not (total > 0 and step == total
                                 and completed == total):
        return (f"done chưa đủ toàn luồng: step={step} "
                f"completed={completed} total={total}")
    # Tiến độ chi tiết bắt buộc (Hào chốt 29/12): pha đang chạy phải
    # có đang-làm (detail) + bước tiếp (next); thiếu thì từ chối,
    # không bịa chi tiết. Bước con cho % mịn trong bước lớn.
    if state not in TERMINAL_STATES and state != "idle":
        if not (title or "").strip():
            return "thiếu title (nhiệm vụ/pha hiện tại)"
        if not (detail or "").strip():
            return "thiếu detail (đang làm gì cụ thể, không chung chung)"
        if not (next_detail or "").strip():
            return "thiếu next_detail (bước tiếp theo)"
    if state == "stuck" and not (error or "").strip():
        return "stuck thiếu error thật"
    if state == "done" and not (done_detail or "").strip():
        return "done thiếu done_detail đã xong thật (detail không thay được)"
    return None


def progress_enabled():
    return os.environ.get("AEGIS_PROGRESS", "1").strip().lower() not in (
        "0", "off", "no", "false", "")


PRESENCES = ("online", "offline", "stuck")


def presence_state(presence):
    """Presence agent hệ thống -> state registry phía máy."""
    return {"online": "processing", "offline": "idle",
            "stuck": "stuck"}.get(
                presence.strip().lower()
                if isinstance(presence, str) else "", "")


def emit(state="processing", title="", detail="", step=0, total=0,
         completed=0, error="", agent="", timeout_ms=600000,
         relay_timeout_s=8, done_detail="", next_detail="",
         sub_current=0, sub_total=0, presence=""):
    """Phát một sự kiện progress. Trả dict kết quả, không bao giờ ném.

    Sai validator: không phát lên máy, trả error='validation:...'
    (caller CLI thoát 2), bubble giữ trạng thái thật trước đó thay
    vì hiện Bước 5/4 hay 100% giả.
    """
    agent = canonical_agent(agent)
    # Không coerce state lạ thành processing, không int(bool/float):
    # đầu vào sai bị validator từ chối nguyên trạng.
    if presence:
        # Presence làn riêng: agent canonical bắt buộc, stuck
        # cần error/title; state suy từ presence, máy chỉ cập
        # nhật registry+journal, không đổi pha chính.
        if not isinstance(presence, str) or \
                presence.strip().lower() not in PRESENCES:
            return {"ok": False,
                    "error": f"validation: presence lạ: {presence!r}",
                    "payload": {}}
        presence = presence.strip().lower()
        state = presence_state(presence)
        if not detail:
            detail = title
        if presence == "online" and not next_detail:
            next_detail = detail
        if agent not in AGENTS:
            return {"ok": False,
                    "error": "validation: presence cần agent canonical",
                    "payload": {}}
        if presence == "stuck" and not (error or title):
            return {"ok": False,
                    "error": "validation: presence stuck cần error/title",
                    "payload": {}}
    invalid = validate_progress(state, step, total, completed, title,
                                detail, done_detail, next_detail,
                                error, sub_current, sub_total,
                                agent=agent, timeout_ms=timeout_ms)
    relay_timeout_value = 8.0
    if invalid is None:
        # Kiểu chặt: chuỗi "8"/bool/list không phải timeout số thật
        # (float("8") nhận rồi truyền chuỗi xuống relay_request).
        if isinstance(relay_timeout_s, bool) or not isinstance(
                relay_timeout_s, (int, float)):
            invalid = (f"relay_timeout_s không phải số thật: "
                       f"{relay_timeout_s!r}")
        else:
            rt = float(relay_timeout_s)
            if rt != rt or rt in (float("inf"), float("-inf")) \
                    or rt <= 0 or rt > 60:
                invalid = f"relay_timeout_s ngoài bounds (0,60]: {relay_timeout_s!r}"
            else:
                relay_timeout_value = rt
    def _int(v):
        return v if _strict_int(v) else 0
    _session, _seq = _alloc_progress_seq(agent)
    payload = {
        "state": state if isinstance(state, str) else "",
        "titleVi": title if isinstance(title, str) else "",
        "detailVi": detail if isinstance(detail, str) else "",
        "stepCurrent": _int(step),
        "stepTotal": _int(total),
        "completedSteps": _int(completed),
        "errorVi": error if isinstance(error, str) else "",
        "agentVi": agent if isinstance(agent, str) else "",
        "doneDetailVi": done_detail if isinstance(done_detail, str) else "",
        "nextDetailVi": next_detail if isinstance(next_detail, str) else "",
        "subCurrent": _int(sub_current), "subTotal": _int(sub_total),
        "timeoutMs": timeout_ms if _strict_int(timeout_ms) else 600000,
        # Idem/seq chống replay: retry cùng payload giữ nguyên hai
        # khóa này (client không sinh khóa mới cho progress nữa).
        "_idem": uuid.uuid4().hex,
        "progressSession": _session,
        "progressSeq": _seq,
        "presence": presence if isinstance(presence, str) else "",
    }
    if invalid:
        _log(f"REJECT validation agent={agent} state={state} "
             f"step={payload['stepCurrent']}/{payload['stepTotal']} "
             f"completed={payload['completedSteps']} title={title!r}: "
             f"{invalid} (không phát, không clamp)")
        return {"ok": False, "error": f"validation: {invalid}",
                "payload": payload}
    if not progress_enabled():
        _log(f"SKIP AEGIS_PROGRESS=0 agent={agent} state={payload['state']} "
             f"step={payload['stepCurrent']}/{payload['stepTotal']} "
             f"completed={payload['completedSteps']} title={title!r}")
        return {"ok": False, "skipped": True, "payload": payload}
    try:
        from client import load_relay_config, relay_request
        cfg = load_relay_config()
        if not cfg:
            _log(f"FAIL no relay config agent={agent} title={title!r} "
                 "(không chặn việc thật)")
            return {"ok": False, "error": "no_relay_config", "payload": payload}
        _st, _h, body = relay_request(
            cfg, "POST", "/local/progress", payload,
            timeout_s=relay_timeout_value)
        try:
            resp = json.loads(body.decode("utf-8"))
        except Exception:
            resp = {}
        floating = (resp or {}).get("floating", {}) or {}
        ok = bool(resp and resp.get("ok"))
        _log(f"{'OK' if ok else 'FAIL'} agent={agent} state={payload['state']} "
             f"step={payload['stepCurrent']}/{payload['stepTotal']} "
             f"completed={payload['completedSteps']} title={title!r} "
             f"bubble={floating.get('detailBubbleVisible')} "
             f"percent={floating.get('progressPercent')}")
        return {"ok": ok, "floating": floating, "payload": payload}
    except Exception as exc:  # fault-injection: relay chết không chặn build
        _log(f"FAIL {type(exc).__name__}: {exc} agent={agent} "
             f"title={title!r} (không chặn việc thật)")
        return {"ok": False, "error": type(exc).__name__, "payload": payload}


def run_command(cmd, agent="", title="", detail="", step=0, total=0,
                completed=0, completed_after=None, success_state="processing",
                success_title="", failure_title="", heartbeat_s=None,
                done_detail="", next_detail="", sub_current=0,
                sub_total=0):
    """Chạy lệnh thật với progress tự động trước/trong/sau.

    Trả đúng exit code của lệnh; progress lỗi không đổi kết quả.
    """
    if not cmd:
        _log("FAIL run: thiếu lệnh sau --")
        return 2
    if heartbeat_s is None:
        try:
            heartbeat_s = float(os.environ.get(
                "AEGIS_PROGRESS_HEARTBEAT_S", "20"))
        except ValueError:
            heartbeat_s = 20.0
    # Heartbeat bounds: 0 = tắt tường minh; âm/NaN/inf/bool/>20
    # clamp về 20 (không hammer 0,05s, không thưa hơn 20s).
    if isinstance(heartbeat_s, bool):
        heartbeat_s = 20.0
    else:
        try:
            heartbeat_s = float(heartbeat_s)
        except (TypeError, ValueError):
            heartbeat_s = 20.0
        if heartbeat_s != heartbeat_s or heartbeat_s in (
                float("inf"), float("-inf")) or heartbeat_s < 0:
            heartbeat_s = 20.0
        elif heartbeat_s > WATCH_MAX_INTERVAL_S:
            heartbeat_s = WATCH_MAX_INTERVAL_S
        elif 0 < heartbeat_s < 0.1:
            # Sàn heartbeat 0,1s: dương nhưng tí hon (0,0001) là
            # hammer relay; 0 vẫn là tắt tường minh.
            heartbeat_s = 0.1
    def _safe_emit(*a, **kw):
        # Emit ném exception (fault) KHÔNG chặn lệnh thật, không
        # đổi exit code: progress chỉ là hiển thị.
        try:
            return emit(*a, **kw)
        except Exception as exc:
            _log(f"run emit FAIL {type(exc).__name__}: {exc} "
                 "(không chặn lệnh)")
            return {"ok": False, "error": type(exc).__name__}

    _safe_emit("processing", title, detail, step, total, completed,
               "", agent, done_detail=done_detail,
               next_detail=next_detail, sub_current=sub_current,
               sub_total=sub_total)
    stop = threading.Event()
    # Khóa finished: heartbeat đang emit dở thì success phải chờ
    # nó xong; heartbeat thức dậy sau khi lệnh xong không được
    # emit processing đè success (seq mới hơn, điện thoại nhận).
    emit_lock = threading.Lock()
    finished = {"done": False}

    def _heartbeat():
        while not stop.wait(max(0.05, heartbeat_s)):
            with emit_lock:
                if finished["done"] or stop.is_set():
                    return
                _safe_emit("processing", title, detail, step, total,
                     completed, "", agent, done_detail=done_detail,
                     next_detail=next_detail, sub_current=sub_current,
                     sub_total=sub_total)

    thread = None
    if heartbeat_s and heartbeat_s > 0:
        thread = threading.Thread(target=_heartbeat, daemon=True,
                                  name="aegis-progress-heartbeat")
        thread.start()
    try:
        proc = subprocess.run(cmd)
        code = proc.returncode
    except Exception as exc:
        code = 127
        _log(f"FAIL spawn {cmd!r}: {type(exc).__name__}: {exc}")
    finally:
        with emit_lock:
            finished["done"] = True
        stop.set()
        if thread is not None:
            thread.join()
    if code == 0:
        done_steps = completed if completed_after is None else completed_after
        # Không clamp step về total, không ép sub_current=sub_total:
        # completed_after vượt total / done chưa đủ bị validator từ
        # chối thay vì thành 100% giả; sub giữ số thật caller đưa.
        _safe_emit(success_state, success_title or title, detail,
             step if completed_after is None
             else max(step, done_steps) if _strict_int(step)
             and _strict_int(done_steps) else step,
             total, done_steps, "", agent,
             done_detail=done_detail,
             next_detail=next_detail,
             sub_current=sub_current, sub_total=sub_total)
    else:
        _safe_emit("stuck", failure_title or title, detail, step, total,
             completed, f"Lệnh thoát mã {code}: {' '.join(cmd)}", agent,
             done_detail=done_detail, next_detail=next_detail,
             sub_current=sub_current, sub_total=sub_total)
    return code


def clamp_watch_interval(interval_s):
    """Heartbeat không bao giờ thưa hơn 20s (bubble giây/% phải sống)."""
    try:
        if isinstance(interval_s, bool):
            raise TypeError("bool")
        interval_s = float(interval_s)
        if interval_s != interval_s or interval_s in (
                float("inf"), float("-inf")) or interval_s <= 0:
            interval_s = 15.0
    except (TypeError, ValueError):
        interval_s = 15.0
    # Sàn 0,05 cho test/heartbeat nhanh có chủ đích; -inf/âm/0/NaN
    # về mặc định 15 thay vì sàn hammer.
    return min(WATCH_MAX_INTERVAL_S, max(0.05, interval_s))


def _watch_state_dict(agent="", state="", title="", detail="",
                      step=0, total=0, completed=0, error="", stop=False,
                      done_detail="", next_detail="", sub_current=0,
                      sub_total=0):
    # Giữ nguyên kiểu thô: int(bool/float/chuỗi) ở đây sẽ che lỗi
    # trước validator. state="" giữ nguyên: watch-stop không state
    # = thoát im lặng.
    return {"agent": "" if agent is None else canonical_agent(agent),
            "state": "" if state is None else state,
            "title": "" if title is None else title,
            "detail": "" if detail is None else detail,
            "step": step, "total": total, "completed": completed,
            "error": "" if error is None else error,
            "done_detail": "" if done_detail is None else done_detail,
            "next_detail": "" if next_detail is None else next_detail,
            "sub_current": sub_current, "sub_total": sub_total,
            "stop": stop}


def _fsync_dir(dirpath):
    try:
        fd = os.open(dirpath, os.O_RDONLY)
        try:
            os.fsync(fd)
        finally:
            os.close(fd)
    except Exception:
        pass


def write_watch_state(state_file, data):
    """Ghi state file nguyên tử (tmp + fsync + rename): watchdog
    không bao giờ đọc phải JSON viết dở. Trả lỗi validator/ghi hoặc
    None; sai thì không ghi đè state tốt cũ, không ném."""
    if not isinstance(data, dict):
        return "state không phải dict"
    if not isinstance(data.get("stop", False), bool):
        return f"stop không phải bool: {data.get('stop')!r}"
    if not data.get("stop") or data.get("state"):
        invalid = validate_progress(
            data.get("state", "processing"), data.get("step", 0),
            data.get("total", 0), data.get("completed", 0),
            data.get("title", ""), data.get("detail", ""),
            data.get("done_detail", ""), data.get("next_detail", ""),
            data.get("error", ""), data.get("sub_current", 0),
            data.get("sub_total", 0), agent=data.get("agent", ""))
        if invalid:
            return invalid
        if not isinstance(data.get("agent", ""), str):
            return "agent không phải chuỗi"
    # tmp duy nhất theo pid+thread+uuid: nhiều thread cùng process
    # ghi state không truncate/rename tmp của nhau.
    tmp = (f"{state_file}.tmp{os.getpid()}-"
           f"{threading.get_ident()}-{uuid.uuid4().hex[:8]}")
    try:
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(data, fh, ensure_ascii=False)
            fh.flush()
            os.fsync(fh.fileno())
        os.replace(tmp, state_file)
        _fsync_dir(os.path.dirname(os.path.abspath(state_file)))
    except Exception as exc:
        return f"ghi state file lỗi: {type(exc).__name__}: {exc}"
    return None


def _read_watch_state(state_file):
    """(data, lỗi): file thiếu/hỏng/sai kiểu/sai validator đều là
    lỗi đọc, watchdog giữ heartbeat state tốt cuối thay vì chết.
    Mọi trường đều kiểm kiểu chặt (sub/agent/title/stop gồm cả):
    một trường hỏng không được làm sập vòng heartbeat."""
    try:
        with open(state_file, encoding="utf-8") as fh:
            raw = json.load(fh)
    except FileNotFoundError:
        return None, "state file chưa có"
    except Exception as exc:
        return None, f"state file hỏng: {type(exc).__name__}: {exc}"
    if not isinstance(raw, dict):
        return None, "state file không phải JSON object"
    stop = raw.get("stop", False)
    if not isinstance(stop, bool):
        return None, f"stop trong state file không phải bool: {stop!r}"
    data = _watch_state_dict(
        agent=raw.get("agent", ""), state=raw.get("state", ""),
        title=raw.get("title", ""), detail=raw.get("detail", ""),
        step=raw.get("step", 0), total=raw.get("total", 0),
        completed=raw.get("completed", 0), error=raw.get("error", ""),
        stop=stop,
        done_detail=raw.get("done_detail", ""),
        next_detail=raw.get("next_detail", ""),
        sub_current=raw.get("sub_current", 0),
        sub_total=raw.get("sub_total", 0))
    if stop and not data["state"]:
        return data, None  # thoát im lặng, trường khác không quan trọng
    for k in ("agent", "state", "title", "detail", "error",
              "done_detail", "next_detail"):
        if not isinstance(data[k], str):
            return None, f"{k} trong state file không phải chuỗi"
    if data["state"] not in STATES:
        return None, f"state lạ trong state file: {data['state']!r}"
    invalid = validate_progress(
        data["state"], data["step"], data["total"], data["completed"],
        data["title"], data["detail"], data["done_detail"],
        data["next_detail"], data["error"], data["sub_current"],
        data["sub_total"], agent=data["agent"])
    if invalid:
        return None, f"state file sai validator: {invalid}"
    return data, None


def watch_loop(state_file, interval_s=15.0, max_s=7200.0, emit_fn=None):
    """Heartbeat canonical cho vai chạy ngoài repo (spawn subagent).

    Lead khởi một lần tại spawn (nền), đổi pha bằng watch-set, kết
    thúc bằng watch-stop. Phát ngay khi state đổi + heartbeat mỗi
    <=20s; state terminal (done/idle/stuck/cancelled) phát một lần
    rồi thoát; stop không state thoát im lặng (không done giả);
    state file hỏng/sai validator hoặc relay chết chỉ log, giữ
    heartbeat state tốt cuối, không chặn vai thật. Hết max_s: phát
    stuck rồi thoát (lối thoát xác định, không watchdog bất tử).
    Sidecar <state_file>.watch.json ghi pid/số lần phát/lần cuối
    để Lead/test kiểm chứng watchdog còn sống.
    """
    emit_fn = emit_fn or emit
    interval_s = clamp_watch_interval(interval_s)
    try:
        if isinstance(max_s, bool):
            raise TypeError("bool")
        max_s = float(max_s)
        if max_s != max_s or max_s in (float("inf"), float("-inf")):
            max_s = 7200.0
        max_s = min(86400.0, max(0.1, max_s))
    except (TypeError, ValueError):
        max_s = 7200.0
    deadline = time.monotonic() + max(0.1, max_s)
    last_good = None
    last_signature = None
    last_emit_at = 0.0
    emits = 0
    last_error_logged = None
    retry_signature = None
    retry_at = 0.0

    def _emit(data):
        nonlocal emits, last_emit_at, last_signature
        try:
            result = emit_fn(data["state"], data["title"],
                             data["detail"], data["step"],
                             data["total"], data["completed"],
                             data["error"], data["agent"],
                             done_detail=data.get("done_detail", ""),
                             next_detail=data.get("next_detail", ""),
                             sub_current=data.get("sub_current", 0),
                             sub_total=data.get("sub_total", 0))
            if not isinstance(result, dict):
                result = {"ok": False, "error": "emit_bad_result"}
        except Exception as exc:
            # emit_fn ném (fault) không giết watchdog: giữ signature
            # cũ để nhịp heartbeat sau thử lại, không busy-loop.
            _log(f"watch emit FAIL {type(exc).__name__}: {exc} "
                 "(giữ heartbeat, thử lại nhịp sau)")
            last_emit_at = time.monotonic()
            return None
        emits += 1
        last_emit_at = time.monotonic()
        # Chỉ ghi signature khi phát thành công (hoặc skipped do
        # AEGIS_PROGRESS=0): emit fail không được coi là đã phát,
        # terminal fail phải retry chứ không mất khi thoát.
        if result.get("ok") or result.get("skipped"):
            last_signature = json.dumps(data, sort_keys=True,
                                        ensure_ascii=False)
        try:
            sidecar = {"pid": os.getpid(), "emits": emits,
                       "lastEmitEpoch": time.time(),
                       "lastOk": bool(result.get("ok")),
                       "skipped": bool(result.get("skipped")),
                       "agent": data["agent"], "state": data["state"],
                       "step": data["step"], "total": data["total"],
                       "completed": data["completed"],
                       "intervalS": interval_s}
            tmp = (f"{state_file}.watch.json.tmp{os.getpid()}-"
                   f"{threading.get_ident()}-{uuid.uuid4().hex[:8]}")
            with open(tmp, "w", encoding="utf-8") as fh:
                json.dump(sidecar, fh, ensure_ascii=False)
            os.replace(tmp, f"{state_file}.watch.json")
        except Exception as exc:
            _log(f"watch sidecar FAIL {type(exc).__name__}: {exc} "
                 "(không chặn)")
        return result

    _log(f"watch start state_file={state_file} interval={interval_s}s "
         f"max={max_s}s pid={os.getpid()}")
    while True:
        now = time.monotonic()
        if now >= deadline:
            # Terminal đang retry dở: thử lần cuối trước khi thoát,
            # không bỏ terminal chỉ vì chạm deadline.
            if last_good is not None \
                    and last_good["state"] in TERMINAL_STATES \
                    and retry_signature is not None:
                result = _emit(last_good)
                if result is not None and (result.get("ok")
                        or result.get("skipped")):
                    _log(f"watch phát terminal {last_good['state']} "
                         "ở lần thử cuối, thoát")
                    return 0
                _log("watch terminal vẫn fail ở deadline, thoát mã 3 "
                     "(đã retry tới hạn, không mất im lặng)")
                return 3
            if last_good is not None:
                stuck = dict(last_good, state="stuck",
                             title="Watchdog tiến độ hết hạn, kiểm tra vai",
                             error=f"watchdog chạy quá {max_s}s không "
                                   "nhận watch-stop")
                # stuck terminal hết hạn cũng retry có bound:
                # tối đa 3 lần, giãn min(interval,2s).
                for attempt in range(3):
                    result = _emit(stuck)
                    if result is not None and (result.get("ok")
                            or result.get("skipped")):
                        break
                    if attempt < 2:
                        time.sleep(min(interval_s, 2.0))
            _log("watch hết hạn max_s, thoát")
            return 3
        data, read_error = _read_watch_state(state_file)
        if read_error:
            if read_error != last_error_logged:
                _log(f"watch {read_error} (giữ heartbeat state tốt cuối, "
                     "không chặn vai thật)")
                last_error_logged = read_error
            data = last_good
        else:
            last_error_logged = None
            if data["stop"] and not data["state"]:
                _log("watch nhận stop không state, thoát không done giả")
                return 0
            last_good = data
        if data is not None:
            signature = json.dumps(data, sort_keys=True,
                                   ensure_ascii=False)
            changed = signature != last_signature
            heartbeat_due = now - last_emit_at >= interval_s
            # Đang chờ retry cùng signature: không hammer relay
            # mỗi 0,2s; state mới khác signature thì phát ngay.
            waiting_retry = retry_signature == signature \
                and now < retry_at
            if (changed or heartbeat_due) and not waiting_retry:
                emitted = _emit(data)
                ok = emitted is not None and (emitted.get("ok")
                        or emitted.get("skipped"))
                if ok:
                    retry_signature = None
                    retry_at = 0.0
                    if data["state"] in TERMINAL_STATES:
                        _log(f"watch phát terminal {data['state']}, thoát")
                        return 0
                else:
                    # Emit fail (relay chết/exception/bad result):
                    # giữ state, retry sau interval; terminal
                    # tuyệt đối không thoát mất.
                    retry_signature = signature
                    retry_at = time.monotonic() + interval_s
                    _log(f"watch emit fail state={data['state']} "
                         f"terminal={data['state'] in TERMINAL_STATES} "
                         f"(retry sau {interval_s}s, không mất)")
        time.sleep(min(0.2, interval_s,
                       max(0.01, deadline - time.monotonic())))


def _add_common(p):
    p.add_argument("--agent", default="",
                   choices=AGENTS + tuple(AGENT_ALIASES) + ("",))
    p.add_argument("--title", default="")
    p.add_argument("--detail", default="")
    p.add_argument("--step", type=int, default=0)
    p.add_argument("--total", type=int, default=0)
    p.add_argument("--completed", type=int, default=0)
    p.add_argument("--done-detail", default="")
    p.add_argument("--next-detail", default="")
    p.add_argument("--sub-current", type=int, default=0)
    p.add_argument("--sub-total", type=int, default=0)


def main(argv=None):
    argv = list(sys.argv[1:] if argv is None else argv)
    # Tách lệnh thật sau -- trước khi argparse nuốt.
    cmd = []
    if "--" in argv:
        idx = argv.index("--")
        cmd = argv[idx + 1:]
        argv = argv[:idx]
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="mode", required=True)
    p_emit = sub.add_parser("emit", help="phát một sự kiện progress")
    _add_common(p_emit)
    p_emit.add_argument("--state", default="processing", choices=STATES)
    p_emit.add_argument("--error", default="")
    p_emit.add_argument("--strict", action="store_true",
                        help="exit 1 nếu phát thất bại (mặc định không chặn)")
    p_presence = sub.add_parser(
        "presence",
        help="agent hệ thống ONLINE/OFFLINE/STUCK (registry+journal, "
             "không đổi pha chính)")
    _add_common(p_presence)
    p_presence.add_argument("--presence", required=True,
                            choices=PRESENCES)
    p_presence.add_argument("--error", default="")
    p_run = sub.add_parser("run", help="chạy lệnh thật + progress tự động")
    _add_common(p_run)
    p_run.add_argument("--completed-after", type=int, default=None)
    p_run.add_argument("--success-state", default="processing",
                       choices=STATES)
    p_run.add_argument("--success-title", default="")
    p_run.add_argument("--failure-title", default="")
    p_run.add_argument("--heartbeat-s", type=float, default=None)
    p_watch = sub.add_parser(
        "watch", help="watchdog heartbeat <=20s theo state file "
                      "(Lead khởi một lần tại spawn vai)")
    _add_common(p_watch)
    p_watch.add_argument("--state-file", required=True)
    p_watch.add_argument("--state", default="processing", choices=STATES)
    p_watch.add_argument("--error", default="")
    p_watch.add_argument("--interval-s", type=float, default=15.0,
                         help="heartbeat, tự clamp tối đa 20s")
    p_watch.add_argument("--max-s", type=float, default=7200.0,
                         help="hạn watchdog, hết hạn phát stuck rồi thoát")
    p_set = sub.add_parser("watch-set",
                           help="đổi pha watchdog qua state file")
    _add_common(p_set)
    p_set.add_argument("--state-file", required=True)
    p_set.add_argument("--state", default="processing", choices=STATES)
    p_set.add_argument("--error", default="")
    p_stop = sub.add_parser(
        "watch-stop", help="dừng watchdog; --state done/... phát "
                           "terminal rồi thoát, không --state thoát "
                           "im lặng không done giả")
    _add_common(p_stop)
    p_stop.add_argument("--state-file", required=True)
    p_stop.add_argument("--state", default="", choices=STATES + ("",))
    p_stop.add_argument("--error", default="")
    args = parser.parse_args(argv)
    if args.mode == "presence":
        result = emit(title=args.title, detail=args.detail,
                      step=args.step, total=args.total,
                      completed=args.completed, error=args.error,
                      agent=args.agent, presence=args.presence)
        print(json.dumps({"ok": result["ok"],
                          "skipped": bool(result.get("skipped")),
                          "error": result.get("error", "")},
                         ensure_ascii=False))
        if str(result.get("error", "")).startswith("validation:"):
            return 2
        return 0
    if args.mode == "emit":
        result = emit(args.state, args.title, args.detail, args.step,
                      args.total, args.completed, args.error, args.agent,
                      done_detail=args.done_detail,
                      next_detail=args.next_detail,
                      sub_current=args.sub_current,
                      sub_total=args.sub_total)
        print(json.dumps({"ok": result["ok"],
                          "skipped": bool(result.get("skipped")),
                          "error": result.get("error", "")},
                         ensure_ascii=False))
        if str(result.get("error", "")).startswith("validation:"):
            return 2  # đầu vào sai: máy ép từ chối, không phát
        return 1 if (args.strict and not result["ok"]) else 0
    if args.mode in ("watch", "watch-set", "watch-stop"):
        data = _watch_state_dict(
            agent=args.agent, state=args.state, title=args.title,
            detail=args.detail, step=args.step, total=args.total,
            completed=args.completed, error=args.error,
            stop=args.mode == "watch-stop",
            done_detail=args.done_detail,
            next_detail=args.next_detail,
            sub_current=args.sub_current, sub_total=args.sub_total)
        invalid = write_watch_state(args.state_file, data)
        if invalid:
            _log(f"REJECT {args.mode} validation: {invalid} "
                 "(không ghi đè state cũ)")
            print(json.dumps({"ok": False,
                              "error": f"validation: {invalid}"},
                             ensure_ascii=False))
            return 2
        if args.mode != "watch":
            print(json.dumps({"ok": True, "stateFile": args.state_file},
                             ensure_ascii=False))
            return 0
        return watch_loop(args.state_file, interval_s=args.interval_s,
                          max_s=args.max_s)
    return run_command(
        cmd, agent=args.agent, title=args.title, detail=args.detail,
        step=args.step, total=args.total, completed=args.completed,
        completed_after=args.completed_after,
        success_state=args.success_state,
        success_title=args.success_title,
        failure_title=args.failure_title,
        heartbeat_s=args.heartbeat_s, done_detail=args.done_detail,
        next_detail=args.next_detail, sub_current=args.sub_current,
        sub_total=args.sub_total)


if __name__ == "__main__":
    sys.exit(main())
