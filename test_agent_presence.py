#!/usr/bin/env python3
"""Regression presence agent hệ thống (không chạm máy)."""
import os, sys
os.environ["AEGIS_PROGRESS"] = "0"
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import aegis_progress as ap

assert ap.presence_state("online") == "processing"
assert ap.presence_state("offline") == "idle"
assert ap.presence_state("stuck") == "stuck"
assert ap.presence_state("away") == ""
r = ap.emit(agent="Code-Main", presence="online", title="Code build",
            step=1, total=6, completed=0)
assert r.get("skipped") and r["payload"]["presence"] == "online"
assert r["payload"]["state"] == "processing"
r = ap.emit(agent="Code-Main", presence="offline", title="Xong build",
            step=6, total=6, completed=6)
assert r["payload"]["state"] == "idle"
r = ap.emit(agent="Debug-Emulator", presence="stuck", title="Kẹt test",
            error="test_failed", step=1, total=2, completed=0)
assert r["payload"]["state"] == "stuck"
assert ap.emit(agent="Code-Main", presence="away")["error"].startswith("validation:")
assert ap.emit(agent="Lạ", presence="online")["error"].startswith("validation:")
assert ap.emit(agent="Code-Main", presence="stuck")["error"].startswith("validation:")
fb = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
        "app/src/main/java/vn/hao/phonecontrol/FloatingButton.java"),
        encoding="utf-8").read()
assert "agentsTab" not in fb and "renderAgentCards" not in fb
assert '"AI đang làm: "' in fb and '"Đang làm: " + doing' in fb and '"Sắp làm: "' in fb
assert "GradientDrawable.Orientation.TL_BR" in fb
assert "Math.min(dp(base, 196)" in fb and "dp(base, 360)" in fb
assert "vòng kép khiên" in fb and "Lõi kim cương Aegis" in fb
assert 'input.setHint("Nhập yêu cầu của bạn")' in fb
assert "Ví dụ: Mở Zalo" not in fb
assert "Giữ icon nổi/Trượt thanh này để treo" in fb
assert "settleTo(0f)" in fb and "AFK_ACTIVATE_THRESHOLD" in fb
print("ALL AGENT PRESENCE TESTS PASS (no device touched)")
