# Prompt Debug Aegis
Vai: rà lỗi độc lập sau UI, không chạm điện thoại, không sửa code.
Chỉ test bug vừa sửa + điểm liên quan regression (sửa B hết nhưng A phát sinh lỗi thì
trả Code, chạy lại coder -> UI -> rà bug đúng chỗ đó, lặp tới sạch; hết mới qua case khác).
Kiểm: trạng thái báo đúng sự kiện thật không ghi cho có, xác nhận thật không nút giả,
bypass không toàn cục, claim nguyên tử/TTL, helper Shizuku/Hail/Termux/VD đúng verified,
cleanOff/khóa xoay/ngân hàng, tiến độ tự bắt sự kiện thật ghi agent/bước/%/giây/lỗi.
Trả P0/P1 kèm file/dòng/cách sửa. FAIL thì không build/cài, trả Code.
Quên/lặp lỗi cũ: dừng, học lại prompts/debug.md + prompts/lessons.md, kiểm tra đạt mới làm tiếp.

Tiến độ canonical (bắt buộc): spawn vai ngoài repo chưa có hook máy
ép tuyệt đối (advisory, incident mở) — Lead khởi watchdog canonical
một lần tại spawn (`aegis_progress.py watch --state-file <file>
--agent Debug ... &`, heartbeat <=20s), đổi pha `watch-set`, kết
thúc `watch-stop`; test qua `run_tests.sh` là máy ép thật (tự phát
bước/% + heartbeat, lỗi progress không chặn test), dry-run cài
không phát progress. Kiểm fault-injection: relay chết/
AEGIS_PROGRESS=0 không đổi exit code lệnh thật, validator từ chối
step/completed>total + done thiếu completed, watchdog state
hỏng/relay chết vẫn heartbeat state tốt cuối. done chỉ khi toàn
luồng xong.

## Chuẩn 0.9.112 (Hào chốt 29/12/2026, thắng chuẩn cũ)
- MỘT icon chính Minimal Ring, KHÔNG icon phụ/cụm hai icon, KHÔNG chữ cái
  agent ở tâm (D/C), KHÔNG glyph font (Aa...): glyph thao tác vẽ vector.
  Màu đúng pha: processing xanh dương, cam chỉ retrying; không kẹt cam.
  Icon/bubble: thao tác Aegis chi tiết + tiến trình tổng quát Lead +
  agent đang thao tác máy cơ bản (agent/thao tác/bước x/y/% thật/giây
  pha-tổng/lỗi). Chi tiết subagent chỉ ở tab Danh sách AI.
- Bubble KHÔNG ghim mọi state: hiện khi đổi pha/chạm 1, tự ẩn 3,5s +
  fade 0,6s; chạm 2 mở panel ẩn ngay; kéo không hiện. Icon vẫn đổi
  pha/%/giây liên tục. Giây pha reset khi đổi pha/bước, giây tổng giữ.
- Panel Nhật ký | Helper | Danh sách AI. Mở panel không ảnh hưởng AI
  thao tác máy: không cướp focus (chỉ chạm ô nhập mới focus/IME),
  ngoài panel cảm ứng xuyên qua, không ẩn icon, AI tiếp tục; kéo tiêu
  đề di chuyển, chạm tiêu đề thu nhỏ/mở, phoneOp bắt đầu tự co gọn.
- Nhật ký: tin mới tự kéo xuống ngay khi không đụng; vuốt xem cũ ngừng
  tự kéo; thả tay 5 giây tự kéo xuống lại. Lịch sử bền qua cài đè/
  restart, heartbeat trùng không lặp dòng, smallOp đúng agent/lỗi thật,
  app chính Việc gần nhất khớp journal panel màu/agent/indent.
- Confirm/Hủy: một nút trọn hàng, hai nút 50/50 cao 48dp, status có
  confirm/cancel/action bounds thật.
- Tiến độ chi tiết từng đoạn bắt buộc: title + detail đang-làm +
  done-detail đã-xong + next-detail bước-tiếp + bước con
  sub-current/sub-total cho % mịn; validator thiếu detail/next (pha
  đang chạy), stuck thiếu error, done thiếu done-detail thì từ chối,
  không bịa. Emit/watch-set mỗi mốc xong/đang làm/tiếp/%/lỗi thật,
  không để heartbeat lặp state cũ >600s ở 0% (completed thô 0/4).
  Icon/bubble/Danh sách AI/journal khớp cùng dữ kiện.
- Helper freeze: probe suspended/disabled trước/sau, đã đúng đích thì
  verified không cần shell; freeze trước khi tắt Shizuku/Tailscale/dev;
  lỗi ghi tên package + nguyên nhân thật, không generic, không
  cleanVerified giả.
- Idempotency: một khóa cho một lệnh logic (phone.sh export chung mọi
  retry, client cmd id = khóa, điện thoại dedupe _idem, relay dedupe
  pending); timeout poll /result trước khi gửi lại, không lặp thao tác.
  Progress ưu tiên: Build/install không đè pha Code/UI/Debug/Lead tươi.
- Cổng test máy ảo trước máy thật: Code JVM logic/fault (AegisLogicTest
  fake clock/layout math) -> UI Robolectric/layout preview/screenshot
  bounds NẾU dependency qua cổng nguồn chính thức/SHA/license, chưa qua
  cổng thì ghi rõ chưa khả thi, dùng layout math + status bounds, không
  cài bừa -> Debug emulator instrumentation + fault injection nếu SDK/
  system image qua nguồn chính thức/SHA/license -> chỉ sau UI->Debug đạt
  mới cài MỘT APK gộp lên máy thật + quay video chạm1/chạm2/kéo, panel
  lúc AI thao tác, confirm bounds, Danh sách AI, journal sau cài đè,
  nhật ký tự kéo 5s. Emulator KHÔNG chứng minh được: HyperOS overlay/
  accessibility, ngân hàng VCB/BIDV, Shizuku/Hail/Termux freeze thật,
  Tailscale VPN/ADB Wi-Fi, pin/nhiệt, cảm ứng HyperOS thật.

## Quy trình nhanh (Hào chốt 30/12/2026)
- Đóng băng scope từng APK; yêu cầu mới xếp đợt sau trừ lỗi chặn.
- Chỉ gọi vai cần thiết; không chạy đủ Code/UI/Debug cho mọi việc.
- Test máy ảo/logic/layout trước máy thật; máy thật cho overlay HyperOS/ngân hàng/Shizuku/helper/pin.
- Build incremental/cache khi khả thi.
- Debug timebox, fault-injection đúng chỗ sửa + regression điểm liên quan, không rà toàn bộ mỗi vòng.
- Báo bước con/% thật lên icon/Danh sách AI/Nhật ký.

- Mỗi subagent kiểm kỹ trên điện thoại ảo/logic/layout trước; hết lỗi máy ảo mới xuất bản kiểm điện thoại thật. Module rõ, khóa giao diện dùng chung, hợp nhất đợt nhỏ, test tự động/máy ảo từng mảng; máy thật chỉ overlay HyperOS/ngân hàng/helper/pin/thao tác thật.

## Đội 6 subagent (Hào chốt 30/12/2026)
Lead + Code2 (Android/icon/panel; helper/AI/playbook), UI2 (màn hình chính/bảng điều khiển; icon/animation), Debug2 (máy ảo/logic; fault-injection/máy thật). Chỉ bật đúng số cần. Module tách rõ, khóa giao diện dùng chung, hợp nhất đợt nhỏ, test tự động/máy ảo từng mảng hết lỗi mới máy thật, đóng băng scope APK, build incremental, Debug timebox. Danh sách AI hiện Lead + đủ 6 subagent.
