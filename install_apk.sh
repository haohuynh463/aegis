#!/usr/bin/env bash
# Cài APK qua đường progress canonical: tự phát agent=Debug-Device bước/%
# trước-sau, lỗi progress không chặn cài, exit code là của adb thật.
# Chỉ chạy khi Lead là đầu mối chạm máy và UI->Debug đã đạt.
#   ./install_apk.sh [apk] [--terminal]   # --terminal: done toàn luồng
#   ./install_apk.sh --dry-run [apk]      # in lệnh, không cài thật,
#                                         # KHÔNG phát progress (phát
#                                         # processing rồi exit = bubble
#                                         # ghim treo tới timeout 600s)
set -uo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
APK="$ROOT/dist/phone-control-0.9.114.apk"
TERMINAL=0
DRY_RUN=0
for arg in "$@"; do
  case "$arg" in
    --terminal) TERMINAL=1 ;;
    --dry-run) DRY_RUN=1 ;;
    *) APK="$arg" ;;
  esac
done
if [ "$DRY_RUN" = 1 ]; then
  # Dry-run không chạm máy nên không phát progress: phát processing
  # không terminal sẽ ghim bubble treo tới timeout, còn phát done là
  # done giả toàn luồng. Chỉ in lệnh sẽ chạy.
  echo "adb install -r $APK"
  exit 0
fi
SUCCESS_STATE="processing"
SUCCESS_TITLE="Đã cài APK, chờ kiểm chứng trên máy"
if [ "$TERMINAL" = 1 ]; then
  SUCCESS_STATE="done"
  SUCCESS_TITLE="Đã cài APK xong"
fi
python3 "$ROOT/aegis_progress.py" run --agent Debug-Device \
  --title "Đang cài APK lên điện thoại" --detail "adb install -r $APK" \
  --done-detail "UI/Debug đã đạt, APK sẵn sàng" \
  --next-detail "Kiểm chứng trên máy thật + quay video" \
  --step 1 --total 2 --completed 0 --completed-after 2 \
  --success-state "$SUCCESS_STATE" --success-title "$SUCCESS_TITLE" \
  --failure-title "Cài APK bị kẹt" \
  -- adb install -r "$APK"
