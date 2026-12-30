#!/usr/bin/env python3
"""Tương thích CLI cũ, đi qua đường canonical aegis_progress.emit.

Ưu tiên dùng aegis_progress.py emit/run hoặc build.sh/run_tests.sh/
install_apk.sh (tự phát, không nhớ gửi tay). File này chỉ giữ giao
diện vị trí cũ cho caller đã có:
lead_progress.py <state> <titleVi> [detailVi] [stepCurrent stepTotal
completedSteps] [errorVi] [agentVi]
Lỗi relay chỉ log, exit 0 (không chặn việc thật).
"""
import json
import sys

import os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from aegis_progress import emit

state = sys.argv[1] if len(sys.argv) > 1 else 'processing'
title = sys.argv[2] if len(sys.argv) > 2 else ''
detail = sys.argv[3] if len(sys.argv) > 3 else ''
cur = int(sys.argv[4]) if len(sys.argv) > 4 else 0
total = int(sys.argv[5]) if len(sys.argv) > 5 else 0
done = int(sys.argv[6]) if len(sys.argv) > 6 else 0
err = sys.argv[7] if len(sys.argv) > 7 else ''
agent = sys.argv[8] if len(sys.argv) > 8 else ''
result = emit(state, title, detail, cur, total, done, err, agent,
              relay_timeout_s=30)
f = result.get('floating', {}) or {}
print(json.dumps({'ok': bool(result.get('ok')),
                  'skipped': bool(result.get('skipped')),
                  'error': result.get('error', ''),
                  'state': f.get('state'), 'label': f.get('labelVi'),
                  'bubble': f.get('detailBubbleVisible'),
                  'percent': f.get('progressPercent')}, ensure_ascii=False))
