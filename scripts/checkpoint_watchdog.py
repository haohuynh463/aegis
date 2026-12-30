#!/usr/bin/env python3
"""Watchdog checkpoint 5 phút cho đội Aegis.

Điểm ép máy: agent ghi checkpoint vào file trạng thái JSON
{"agent","title","detail","next","step","total","completed","at"}.
Watchdog kiểm tra tuổi checkpoint; quá 300 giây -> emit stuck qua
aegis_progress.py + ghi incident; quá 600 giây -> exit 2 để Lead
ngắt nhịp. Không chạm máy thật ngoài emit tiến độ.
"""
import json
import pathlib
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
STATE = ROOT / ".aegis-checkpoint.json"
INCIDENT = ROOT / "checkpoint-incidents.log"
STALE_S = 300
ESCALATE_S = 600


def main() -> int:
    if not STATE.exists():
        print("no checkpoint file")
        return 0
    try:
        d = json.loads(STATE.read_text(encoding="utf-8"))
    except Exception as e:
        print(f"bad checkpoint: {e}")
        return 2
    age = time.time() - float(d.get("at", 0))
    print(f"agent={d.get('agent')} age={age:.0f}s step={d.get('step')}/{d.get('total')}")
    if age <= STALE_S:
        return 0
    msg = (f"{time.strftime('%Y-%m-%dT%H:%M:%S')} STALE agent={d.get('agent')} "
           f"age={age:.0f}s title={d.get('title')}\n")
    with INCIDENT.open("a", encoding="utf-8") as f:
        f.write(msg)
    subprocess.run(
        [sys.executable, str(ROOT / "aegis_progress.py"), "emit",
         "--agent", str(d.get("agent") or "Lead"), "--state", "stuck",
         "--title", str(d.get("title") or "Checkpoint quá hạn"),
         "--detail", f"Không checkpoint {age:.0f} giây",
         "--next-detail", "Lead ngắt nhịp, báo đã xong/kẹt/bước tiếp",
         "--step", str(d.get("step") or 1),
         "--total", str(d.get("total") or 100),
         "--completed", str(d.get("completed") or 0),
         "--error", f"checkpoint stale {age:.0f}s"],
        timeout=30, check=False)
    return 2 if age > ESCALATE_S else 1


if __name__ == "__main__":
    raise SystemExit(main())
