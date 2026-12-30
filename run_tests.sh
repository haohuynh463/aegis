#!/usr/bin/env bash
# Chạy test Aegis qua đường progress canonical: tự phát agent=Debug-Emulator
# bước/% trước-sau + heartbeat, lỗi progress không chặn test, exit
# code là của test thật. AEGIS_PROGRESS=0 khi cấm chạm máy trong đợt.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"
# Bước 1/2: test bubble/progress/bounds/wrapper; bước 2/2: regression
# shutdown receipt + logic cũ. Xong test chưa phải xong toàn luồng:
# processing 2/2, không done giữa luồng.
python3 "$ROOT/aegis_progress.py" run --agent Debug-Emulator \
  --title "Debug: test bubble/progress/bounds" \
  --detail "Chạy test_progress_bubble.py + fault vòng 2+3 + AegisLogic JVM" \
  --done-detail "Chưa xong bước test nào" \
  --next-detail "Regression test_shutdown_receipt.py" \
  --step 0 --total 0 --completed 0 --completed-after 0 \
  --success-title "Debug: test bubble/progress đạt, chạy regression" \
  --failure-title "Debug: test bubble/progress bị kẹt" \
  -- bash -c 'python3 test_progress_bubble.py && python3 test_fault_round2.py && python3 test_fault_round3.py && python3 test_helper_freeze_canonical.py && python3 test_fault_device_09112.py && python3 test_debug_logic_0112.py && python3 test_icon_bubble_offline.py && python3 test_ui_blocks_offline.py && python3 test_playbook_generic.py && python3 test_clean_snapshot_emulator.py && python3 test_single_icon_attach_pending.py && python3 test_0_9_118_system_hidden_bubble.py && python3 test_agent_presence.py && mkdir -p /tmp/aegis-logic-test && "$(command -v javac || echo $HOME/workspace/tools/android/jdk17/bin/javac)" -encoding UTF-8 -d /tmp/aegis-logic-test app/src/main/java/vn/hao/phonecontrol/AegisLogic.java app/src/main/java/vn/hao/phonecontrol/AgentRegistry.java tests/AegisLogicTest.java tests/AgentRegistryTest.java tests/AgentRegistryLegacyPersistTest.java && "$(command -v java || echo $HOME/workspace/tools/android/jdk17/bin/java)" -cp /tmp/aegis-logic-test vn.hao.phonecontrol.AegisLogicTest && "$(command -v java || echo $HOME/workspace/tools/android/jdk17/bin/java)" -cp /tmp/aegis-logic-test vn.hao.phonecontrol.AgentRegistryTest && "$(command -v java || echo $HOME/workspace/tools/android/jdk17/bin/java)" -cp /tmp/aegis-logic-test vn.hao.phonecontrol.AgentRegistryLegacyPersistTest && bash scripts/fetch-adb-libs.sh && mkdir -p /tmp/aegis-sunsec && unzip -oq libs/adb/sun-security-android-1.1.aar classes.jar -d /tmp/aegis-sunsec && "$(command -v javac || echo $HOME/workspace/tools/android/jdk17/bin/javac)" -encoding UTF-8 -cp /tmp/aegis-sunsec/classes.jar -d /tmp/aegis-logic-test app/src/main/java/vn/hao/phonecontrol/AdbCertificate.java tests/AdbCertificateTest.java && "$(command -v java || echo $HOME/workspace/tools/android/jdk17/bin/java)" -cp /tmp/aegis-logic-test:/tmp/aegis-sunsec/classes.jar vn.hao.phonecontrol.AdbCertificateTest' || exit $?
python3 "$ROOT/aegis_progress.py" run --agent Debug-Emulator \
  --title "Debug: regression logic cũ" \
  --detail "Chạy test_shutdown_receipt.py regression" \
  --done-detail "Test bubble/progress đạt" \
  --next-detail "Báo kết quả, chờ UI/Debug/máy thật" \
  --step 0 --total 0 --completed 0 --completed-after 0 \
  --success-title "Debug: test đạt, chờ bước tiếp theo" \
  --failure-title "Debug: regression bị kẹt" \
  -- python3 test_shutdown_receipt.py
rc=$?
# Agent hệ thống xong test: OFFLINE (presence lane); test fail
# đã emit stuck qua wrapper run ở trên, không ghi đè thành off.
if [ "$rc" -eq 0 ]; then
  python3 "$ROOT/aegis_progress.py" presence --agent Debug-Emulator \
    --presence offline --title "Debug-Emulator xong test" \
    --detail "Chờ bước tiếp theo" --step 0 --total 0 --completed 0 \
    >/dev/null || true
fi
exit "$rc"
