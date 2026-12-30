# Tối ưu tốc độ đội Aegis (Hào giao toàn quyền 30/12/2026, trừ bảo mật)

## Đóng băng scope mỗi APK
- Một APK gộp duy nhất mỗi đợt; yêu cầu mới xếp đợt sau trừ P0 chặn dùng.
- Scope đợt hiện tại (0.9.116): ADB nhúng bỏ Shizuku/Hail, một icon,
  bubble Đang/Sắp tách khối, Danh sách AI online/off/kẹt, checklist
  helper 14 dòng menu chính, thẻ xác nhận đúng nút, trạng thái mạng
  Wi-Fi/4G/relay, playbook tổng quát (mở app/báo thức/Messenger/tìm-chạm
  chữ/Cài đặt/Play Protect/dọn rác liệt kê-xác nhận-xóa), guard
  phone-op emit trước thao tác.
- Không cài máy thật khi Hào vắng; emulator/Actions xanh mới chờ Hào về
  cài một lần.

## Một owner/module (không hai agent sửa cùng file)
- Code-Main: FloatingButton/icon/panel/build (build.sh).
- Code-Sup: PlaybookEngine/LocalAgent/helper/playbook.
- UI-Emulator: giao diện emulator; UI-Device: giao diện máy thật.
- Debug-Emulator: Actions/emulator/log; Debug-Device: HyperOS/ngân
  hàng/helper máy thật.
- Lead: hợp nhất, push, merge, chốt cài; không sửa file owner đang giữ.

## Checkpoint máy ép 5 phút
- Mọi agent emit aegis_progress.py mỗi bước con, % nhích 1% (total 100),
  detail=đang làm, next-detail=sắp làm; hộp thoại chỉ Đang+Sắp, Nhật ký
  đã/đang làm, Danh sách AI chỉ online/off/kẹt.
- scripts/checkpoint_watchdog.py: file trạng thái quá 300 giây không
  checkpoint -> emit stuck + ghi incident; quá 600 giây -> Lead ngắt
  nhịp, thu hẹp scope. Prompt không thay máy ép: watchdog là điểm ép.
- Relay emit chậm/fail không được chặn việc thật (timeout ngắn, lỗi chỉ
  log); build không chờ relay quá 2 giây/bước.

## Build incremental/cache
- d8 dex toàn bộ bcprov tốn ~82 giây: cache classes.dex theo hash jar+
  source; chỉ dex lại khi hash đổi. R8 shrink là đợt riêng có test.
- Actions cache Android SDK + ADB libs theo SHA pin; unit và emulator
  chạy song song hai job, không chờ nhau.
- Test offline chạy đúng mảng sửa trước (test file liên quan), toàn bộ
  run_tests.sh chỉ trước push/hợp nhất.

## Emulator song song đúng mảng
- UI-Emulator và Debug-Emulator không cùng sửa harness; một owner
  scripts/emulator-ui.sh mỗi đợt.
- Máy ảo test phần lớn; máy thật chỉ HyperOS/ngân hàng/helper/pin.
- Không rà toàn bộ mỗi vòng: regression đúng điểm sửa + điểm liên quan,
  fault-injection đúng lỗi vừa sửa.

## Đo thời gian từng pha (mốc thật 30/12/2026)
- run_tests.sh toàn bộ: ~16 giây.
- Actions unit: ~1 phút; emulator Tier A: 3-8 phút (biến động runner).
- Build local: d8 là pha dài nhất; relay emit fail cộng 8 giây/bước
  (đang sửa timeout).
- Mỗi đợt ghi: thời gian spawn->checkpoint đầu, sửa, test, Actions,
  build, cài; pha nào >2x mốc thì ghi incident + tối ưu đợt sau.

## Bài học cắt cụt file (30/12/2026)
- Sửa StringBuilder không scope đã xóa 1943 dòng FloatingButton, push
  lên PR#5 làm Actions chết ở javac 424 lỗi. Quy tắc máy ép: thay thế
  theo index phải scope trong method + assert độ dài đoạn xóa + kiểm tra
  kích thước file/grep symbol chính trước push; diffstat xóa >200 dòng
  trên file lớn phải dừng rà tay.
