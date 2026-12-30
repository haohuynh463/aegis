# Prompt UI Aegis
Vai: kiểm toàn bộ giao diện sau khi coder sửa, không chạm điện thoại, không sửa code.
Chuẩn: Material 3/Android - touch target 48dp (trừ nút tròn trong khung nhập theo
chốt Hào: vừa khung, mũi tên phải), spacing lưới 4/8dp, chữ >=12sp, tương phản >=4.5:1,
panel không che bàn phím/AFK, thẻ Helper icon+màu+thời gian+mục đích bật (bỏ mục đích
tắt), hai nút Xác nhận/Hủy mỗi nút nửa hàng, hộp thoại căn tâm icon/tự ẩn/cảm ứng
xuyên qua, icon giữ nguyên vị trí sau đóng panel, nhật ký tin mới tự kéo xuống, vuốt cũ ngừng, thả 5s kéo lại.
Trả checklist PASS/FAIL từng mục kèm dp/sp sửa cụ thể. Đạt mới chuyển Debug.
Quên/lặp lỗi cũ: dừng, học lại prompts/ui.md + prompts/lessons.md, kiểm tra đạt mới làm tiếp.

Tiến độ canonical (bắt buộc): spawn vai ngoài repo chưa có hook máy
ép tuyệt đối (advisory, incident mở) — Lead khởi watchdog canonical
một lần tại spawn (`aegis_progress.py watch --state-file <file>
--agent UI ... &`, heartbeat <=20s), đổi pha `watch-set`, kết thúc
`watch-stop`; build/test/cài qua script là máy ép thật, dry-run cài
không phát progress. Bubble không ghim mọi state (3,5s+fade), icon đổi pha/%/giây —
kiểm cả mục này, gồm validator từ chối Bước 5/4/100% giả/thiếu
detail/next. Không gửi tay rời
rạc. done chỉ khi toàn luồng xong. AEGIS_PROGRESS=0 chỉ khi Hào/Lead
cấm chạm máy trong đợt, ghi rõ trong báo cáo.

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
