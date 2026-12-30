# Bài học Code Aegis (cập nhật mỗi lần sai, đọc trước khi sửa)
- 29/12/2026 Icon lệch sau đóng panel: expand đổi params.y mà collapse không khôi phục;
  sửa lưu savedIconY chưa đủ vì container LinearLayout gravity END/START thiếu TOP nên
  icon bị căn giữa trong chiều cao cửa sổ còn sót (lệch 152px đo thật). Bài học: gravity
  luôn ghi đủ hai trục; đóng panel đặt height cố định 64dp; kiểm chứng bằng bounds trước/
  sau trên máy, không chỉ paramsY.
- Đầu mũi tên retrying: cánh cố định không xoay theo cung = ngược chiều. Cánh phải đối
  xứng quanh ngược tiếp tuyến tại đầu cuối cung.
- Nút Gửi: vòng tròn không bự hơn khung nhập; mũi tên phải, 36dp trong khung 48dp.
- Xác nhận là nút giả nếu chỉ đổi trạng thái: phải có pending thật, claim nguyên tử,
  TTL, bypass theo tham số không cờ toàn cục, nút chỉ hiện khi có pending thật.
- Trạng thái helper: disabled != đóng băng suspended; binder sống nhưng shell chưa nối
  khi đang cần = Chưa bật được; verified=false phải hiện chưa kiểm chứng; chỉ mục đích
  bật, bỏ mục đích tắt; mục đích chỉ gán khi có cờ nhu cầu thật.
- Khung trang panel: hằng số chiều cao bị adjustExpandedForKeyboard ghi đè; sửa cả hai
  chỗ; IME inset overlay không đáng tin (imeBottomPx=0 khi phím hiện) nên khung phải
  vừa cả khi không biết phím, AFK không bị cắt.
- Nhật ký: fullScroll mỗi sự kiện làm mất vị trí xem lịch sử; chỉ tự cuộn khi đang ở cuối.
- Tiến độ: eventIfIdle nuốt sự kiện khi đang có pha chính; sự kiện thật phải vào hộp
  thoại/nhật ký dạng thao tác nhỏ, ghi agent/bước/%/giây/lỗi, không chờ Lead gửi tay.
- Quy trình chốt: Code sửa đúng bug -> UI xem toàn bộ giao diện -> test bug vừa sửa,
  còn lỗi trả Code chạy lại đúng chỗ đó -> hết rà case khác; regression điểm liên quan
  trước khi qua case mới. Một đầu mối chạm máy, vai khác không chạm song song.
- Có dấu hiệu quên (lặp lỗi cũ, không nhớ quy trình/chốt của Hào, báo trạng thái không
  bằng chứng): dừng việc, bắt học lại file prompt của vai mình + lessons.md, tự kiểm tra
  đạt (trả lời đúng quy trình, chốt liên quan, lỗi cũ và cách tránh) mới làm tiếp.
  Lead kiểm tra kết quả học lại trước khi giao việc tiếp.
- Lead phụ trách kiểm tra kiến thức ba vai (Code/UI/Debug) dựa trên ba file prompt
  tương ứng + lessons.md: hỏi đúng quy trình, chốt của Hào, lỗi cũ/cách tránh của vai đó;
  chưa hiểu hết thì bắt học lại và kiểm tra lại, đạt mới giao việc. Kiểm tra khi bắt đầu
  đợt việc, khi đổi vai, và khi có dấu hiệu quên.
- FLAG_LAYOUT_IN_SCREEN: expand/collapse phải giữ cùng cờ cửa sổ như attach/bubble,
  mất cờ là params.y tính lệch status bar (152px) dù savedIconY đúng.
- savedIconY chỉ khôi phục khi thật sự vừa expanded, xóa sau khôi phục/detach; AFK
  collapse khi đang thu gọn không được nhảy về vị trí cũ.
- Panel tổng chiều cao phải tính cả hàng icon 64dp + margin; khung trang 196dp làm AFK
  bị cắt khi bàn phím hiện dù IME inset = 0. Khung 160dp mới vừa vùng trên bàn phím.
- 29/12/2026 VLM xuất tọa độ thang 0-1 (0.15/0.18) dù prompt ghi 0-1000 và JSON
  cắt cụt vì maxTokens mặc định 24: prompt phải nêu số nguyên + ví dụ khác 0,
  parser vẫn quy đổi 0-1->0-1000 và cứu x/y khi JSON thiếu ngoặc, output token
  tối thiểu 64/mặc định 128. Cảnh báo image-min-tokens 1024 chỉ có tác dụng khi
  nâng cả --image-max-tokens và -ub (mtmd-cli chặn theo n_ubatch mặc định 512).
- Refresh dựng lại danh sách (helper 2s, power poll 300ms) bằng removeAllViews
  làm scroll nhảy về đầu: luôn lưu scrollY trước và khôi phục sau khi dựng lại.
- Thẻ helper muốn 3 thẻ vừa khung 160dp phải cố định chiều cao thẻ 44dp +
  margin 2/2 và ép title/detail 1 dòng ellipsis, không để WRAP_CONTENT tự phình.
- Icon chính = pha Lead/hệ thống (Nghiên cứu/Code/UI/Debug/Build/Chờ, chữ cái
  đầu ở tâm vòng + agentVi trong bubble/journal); icon phụ 30dp chỉ hiện khi
  thao tác thật trên điện thoại (remoteBegin/state executing/waiting_app/
  capturing/helper), cửa sổ NOT_TOUCHABLE riêng dưới icon chính, xong tự ẩn,
  có deadline tự ẩn nếu remoteEnd không tới. Việc phía Lead chỉ một icon.
- Đính chính chuẩn icon (thay dòng icon phụ ở trên): bình thường một icon Sẵn
  sàng; chỉ thao tác máy thì chính icon đó hiện thao tác máy, vẫn một icon;
  chỉ khi việc Lead/hệ thống VÀ thao tác máy cùng lúc/chèn nhau mới tách icon
  chính (Lead/hệ thống) + icon phụ (thao tác máy, xong tự ẩn, quay về một icon).
- 29/12/2026 Tiến trình bật/tắt: Hào bỏ màn hình riêng/dialog toàn màn
  hình, làm khung inline ngay dưới nút Bật/Tắt trong MainActivity (không
  phải bảng nổi): 14 dòng theo BootstrapManager.status thật, lỗi/kẹt đỏ,
  chưa kiểm chứng vàng, xong sạch tự gọn thành tóm tắt sau 1,5 giây, có
  dòng cần xem giữ mở nhưng thu tay được bằng tiêu đề, trang vẫn cuộn.
  Chỉ dựng lại dòng khi chữ ký trạng thái đổi (poll 300ms không giật
  scroll); lần dựng đầu không khôi phục scrollY kẻo hủy cuộn đưa khung
  vào tầm nhìn từ nút Dừng khẩn cấp; thanh tiến độ chỉ animate khi tỉ lệ
  đổi. Lượt bật/tắt từ nơi khác tự hiện khung một lần theo
  transitionStartedAtMs, không mở lại sau khi đã thu gọn cùng lượt.
- 29/12/2026 Biên nhận tắt máy + UI/Debug FAIL gộp 0.9.107: trạng thái
  "đã tắt/đã đóng băng" chỉ ghi khi đọc lại thật khớp đích (probe từng mục
  + nguồn + mốc giờ), unknown không suy thành xong, not_needed không khẳng
  định đã đóng băng. Icon phụ phải có cờ phoneOpActive tường minh mọi
  đường helper/smallOp/remote + deadline handler, chỉ tách khi pha Lead
  non-phone + phoneOp, leadProgress phone-op đơn độc một icon, không
  terminal khi remote còn chạy. Status thuần đọc (đối soát ghi dòng tách
  riêng), bind Shizuku không tự xin quyền, callback UserService có token
  chống callback cũ, VLM single-flight + finally dọn process/ảnh/LLM,
  CleanOff có generation chống heavy stale nuốt lượt mới, bank guard ở
  endpoint/bootstrap/TTL (không restore/open trong ngân hàng), release
  helper verify đọc lại mới markOff, lane có deadline terminal. Helper
  card fontScale lớn wrap không cắt + duration cột cố định + bỏ trùng
  purpose; journal detail indent 12dp cả dòng đầu; bubble meta wrap
  không cắt bước/%/giây/lỗi; nút đơn độc toàn hàng; panel
  min(356dp, màn hình-16dp), AFK co khung trang theo phím thật.
  Secret rotation dual-secret chưa làm, checklist riêng, chưa đạt.
- 29/12/2026 UI FAIL 0.9.107 -> 0.9.108: nút Xác nhận disabled phải theo
  pending id in-flight + finally bật lại; phoneOpActive clear khi helper
  xong/auto-idle/pha non-phone, verifying là thao tác máy, helper cap 30s
  không stale 180s; bubble/helper wrap không maxLines/ellipsis, purpose
  giữ thời gian còn lại; panel AFK không trừ actionH trùng (đã trong
  fixedH), IME inset=0 fallback 320dp, confirm dài cuộn cap; not_needed
  không ghi Đã tắt; verdict xấu không tự thu, mở MainActivity sau tắt
  vẫn hiện biên nhận theo seq; journal hiện agentVi + màu stateColor;
  spacing lưới 4/8dp, panel min(356dp, màn hình-16dp) kể cả màn hẹp,
  AFK co chữ/hai dòng không ellipsis.
- 29/12/2026 UI FAIL 0.9.108 -> 0.9.109: mọi đường NearRoot
  bind/helperFreeze/termux/hail/virtualDisplay phải phoneOpFinished()
  trong finally (wrapper + Internal, xong/lỗi/return sớm đều clear);
  helper_on không lane thật (relay nối lại/gắn lại icon) và auto-idle
  trực tiếp clear phoneOp; done/cancelled/stuck trực tiếp trong
  setStateInternal clear systemPhaseActive/State/Title/Agent, không chờ
  leadProgress/auto-idle. AFK sàn chữ 12sp: co một dòng dưới 12sp thì
  hai dòng ở đúng 12sp, không co dưới sàn. Tím journal
  waiting_lead/lead_creating rgb(192,132,252), transferring_playbook
  rgb(167,139,250) (contrast >=4.5:1 trên nền than). Ô nhập đổi chiều
  cao 1->3 dòng phải gọi adjustExpandedForKeyboard (TextWatcher +
  OnLayoutChangeListener); tràn tiếp thì co theo bậc khung trang/
  confirm/tiêu đề/tab/khung 0/AFK 48/padding, cộng lại phần đã co để
  không dao động ẩn-hiện. Mở/xoay MainActivity seed
  powerHelperEnsureSeenAt ở refresh đầu, không tự bung khung 14 dòng
  vì helper activity cũ.
- 29/12/2026 UI FAIL 0.9.109 -> 0.9.110: phoneOpActive là refcount theo
  token sở hữu (phoneOpBegin trả token, phoneOpFinished(token) chỉ gỡ đúng
  chủ, tắt khi chủ cuối cùng xong); NearRoot lồng nhau
  virtualDisplay/helperFreeze->bind/shellExec, termux/hail return sớm,
  Bootstrap lane song song, Privilege/remote đều giữ token riêng;
  event/smallOp chỉ tạo token hiển thị khi chưa có lane thật,
  helper_on/auto-idle/terminal chỉ clear token event, deadline gỡ đúng chủ
  hết hạn, detach/gắn lại không xóa owner. MainActivity phải tiêu thụ
  powerHelperEnsureSeenAt=helperAt khi transitionActive, chỉ helper activity
  mới sau transition mới mở khung 14 dòng, không bung lại sau thu gọn
  tay/tóm tắt sạch.
- 29/12/2026 UI FAIL 0.9.110 -> 0.9.111: trạng thái cuối của lane phải gỡ
  token ở mọi đường (suspended_bank cũng là cuối, thiếu là rò 180s);
  tiêu thụ helperAt theo mốc hoàn tất transition chứ không phụ thuộc
  refresh kịp lúc transition còn active; remote đồng thời phải giữ token
  theo danh tính đưa lại khi end, không stack LIFO peekLast; việc async
  (thread chạm nút, lane release) token tạo đồng bộ trước khi spawn và
  gỡ trong finally của chính việc async; release-helper đánh dấu stopping
  + công bố helperActivityAtMs sau cùng, khung poll ngoài transition tính
  off là terminal, chỉ starting/stopping/waiting giữ poll.
- 29/12/2026 UI FAIL 0.9.111 (sửa cùng version, chưa Debug): remote đồng
  thời là một epoch — provenance hiển thị theo stateEventSeq của chính
  epoch (smallOp không đổi state, event nội bộ seq ngoài epoch giữ
  nguyên, executing do remote còn chạy cũng ghi epoch), kết quả gộp
  fail/cancel cả epoch, remote cuối khép terminal bất kể thứ tự end,
  end trùng/lạ no-op. Timer tự thu khung 14 dòng phải gắn generation/
  mốc lượt + kiểm mọi component starting/stopping/waiting tại lúc bắn;
  resume/mở tay poll tiếp khi chưa terminal kể cả helper ngoài
  transition, chỉ hẹn thu terminal sạch. Lượt ensure/release ngoài
  transition có context/mốc riêng (helperActivityAtMs ->
  helperCompletedAtMs thật ở Bootstrap), tiêu đề "App phụ trợ đã
  xong/có dòng cần xem" + giây helper, không dùng mốc transition cũ,
  verdict cũ không chặn thu lượt helper sạch.
- 29/12/2026 Debug FAIL 0.9.111 (13 ca, sửa cùng version): guard phải
  đọc đúng trường handler/client dùng (on, không enabled); heavy
  clean-off phải bị start bump generation hủy và kiểm stale trước
  từng bước nặng/mark, không chỉ đầu vòng; hash/seq kiểm trước cache
  verdict; finalize biên nhận restart heartbeat nếu đã bật lại;
  helperAt chỉ một đường tiêu thụ (nhận context = tiêu thụ, không
  bung lại đè thu tay); markOff phải recomputeHelperCompleted;
  ensure/release rỗng không publish mốc helper; failure epoch hiện
  smallOp kẹt kể cả restore saved; leadProgress nguyên tử cùng khóa
  remoteEnd; ensure/release cùng component có generation riêng,
  stale không mark/gỡ token; lane hết lượt thử phải terminal
  degraded gỡ token; alreadyActive nhu cầu mới mở thật + gia hạn TTL;
  CleanOff off chỉ theo probe readback (VD/VLM/Shizuku/freeze),
  binderAlive/displayId thiếu/cancel xong không phải bằng chứng off.
- 29/12/2026 Cụm icon: hai icon tách phải xếp dọc chạm mép VISUAL
  icon chính (hình tròn 46dp trong khung 64dp, đặt theo mép khung hở
  ~11dp nhìn rời), gap=0 không đè, cùng trục tâm, sát đáy lật lên
  trên vẫn chạm mép, dock trái/phải/kéo đều clamp trong màn hình;
  bounds/gap/side expose trong status để kiểm máy thật.
- 29/12/2026 UI FAIL 0.9.111 icon đứng im (sửa cùng version): bubble
  pha animated/helper chèn phải GHIM hiện agent/bước/% kiểm chứng/giây
  tăng liên tục, chỉ terminal/idle/chạm xem mới tự ẩn 3,5s; auto-idle
  done/helper chỉ khi hết systemPhase+phoneOp+remote+request (còn
  blocker recheck 1s), không về chấm idle giữa luồng. Helper chèn vào
  pha animated nội bộ (chưa systemPhase) cũng tách icon phụ. Bounds
  status tính tươi từ params (một icon vẫn có bounds, kéo không stale),
  detach/hide reset [-1]/gap-1/side none. Progress phía Lead là đường
  canonical aegis_progress.py: spawn từng vai emit, build.sh/
  run_tests.sh/install_apk.sh tự phát bước/%+heartbeat, lỗi progress
  chỉ log không chặn việc thật; done chỉ cuối toàn luồng, % chỉ từ
  bước kiểm chứng, chưa tổng hiện bước/giây. Spawn subagent ngoài repo
  chưa có hook máy ép thật nên phần spawn vẫn advisory qua prompt,
  không tuyên bố đã ép xong. Bubble dài/font lớn cap+cuộn tới meta;
  panel landscape thấp co thêm divider/margin/icon48/input-margin.
- 29/12/2026 UI FAIL 0.9.111 progress script (sửa cùng version, APK
  không đổi): install_apk.sh --dry-run phát processing rồi exit làm
  bubble ghim treo tới timeout 600s — dry-run không phát progress
  (phát done là done giả). aegis_progress validator từ chối (không
  clamp) step/completed>total khi total>0, bước âm, done thiếu
  completed; CLI thoát 2, bubble giữ trạng thái thật trước. Spawn
  subagent ngoài repo chưa hook máy ép tuyệt đối nên prompt không
  được ghi "máy ép ở script" cho spawn: advisory + incident mở,
  giảm rủi ro bằng watchdog canonical `aegis_progress.py watch`
  Lead khởi một lần tại spawn (heartbeat agent/bước/% <=20s, clamp
  interval), đổi pha watch-set/state file nguyên tử, watch-stop
  terminal đủ completed hoặc thoát im lặng không done giả, state
  hỏng/sai validator/relay chết giữ heartbeat state tốt cuối, hết
  max-s phát stuck rồi thoát, sidecar .watch.json kiểm chứng sống.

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

- Bài học 0% 660s: completed nguyên bước thô (0/4) + heartbeat lặp
  state cũ làm icon đứng 0% dù việc thật tiến; phải bước con +
  emit mỗi mốc, không chờ xong nguyên bước lớn mới tăng %.
- Bài học freeze fail: tắt Shizuku trước freeze + nuốt exception
  thành generic làm cleanVerified=false; freeze/probe trước, lỗi thật.
- Bài học relay lặp: retry sinh cmd id mới + không dedupe phía điện
  thoại làm thao tác lặp khi timeout; một khóa idempotency xuyên suốt.
- Bài học Debug vòng 2 tiếp (0.9.112): khóa dedupe phải gồm MỌI
  trường hiển thị (thiếu waitFor là nuốt đổi pha); evict cache
  chống replay = mở cửa replay (fail-closed thay evict); idem dài/
  session rỗng không được bỏ khóa; tmp ghi state phải duy nhất
  theo thread + fsync thư mục; result lớn phải lưu chunked/tombstone
  chống replay sau restart; visible phải gồm alpha NaN/enabled/
  offscreen và detach null cả hai nút; stuck không phải terminal
  (retry giữ tuổi nhiệm vụ, done lặp không tăng activeSeconds);
  check bank + hành động phải nguyên tử dưới một khóa chung;
  thứ tự khóa duy nhất Bootstrap->GEN_LOCK, CleanOff không giữ
  khóa class; file phụ hỏng quarantine thay vì kẹt cả journal;
  cleanVerified phải probe freeze thật mỗi lần đọc.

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

## P0 0.9.114 (30/12/2026)
- Done phải giữ icon/bubble 4,5s rồi về sẵn sàng; processing sau done khôi phục root VISIBLE, không GONE. Pha thường giữ 1,5s, hàng đợi có trần lag, stuck/confirmation/phone-op chen ngay, smallOp cũ không che terminal.
- Registry chỉ Lead+6: prune legacy ở mọi đường vào/ra + canonicalize alias progress, không để Debug/Build sống qua cài đè.
- Freeze cần ensureShell canonical trước freeze; CleanOff không tắt dev/gỡ Trợ năng trước khi đóng băng xong. HELPER_TAP async sau helper-end có thể bật lại ADB/Gỡ lỗi Wi-Fi: readback sau chờ, không tin snapshot tức thì.
- Không Wi-Fi thì dừng chạm máy, chuẩn bị một APK gộp + checklist; Robolectric không KVM/dependency thì JVM logic/persist test, ghi giới hạn thật.

## 0.9.115 (30/12/2026)
- teardownEnsured ok phải gồm !binderAlive khi ensure tự bật server:
  Stop fail + dev restored + shell unbind vẫn FAIL, kèm dirtyReasons/probe.
- ShutdownReceipt adb_wifi đọc lỗi/thiếu khóa = unknown/-1, không
  default 0 thành off giả.
- Bước con cùng state giữ bubble đủ 1,5s (detailChanged), heartbeat
  trùng áp ngay, stuck/confirmation/phone-op chen ngay; heartbeat
  khôi phục icon cả done/idle nhịp 1s; validator done bắt doneDetail
  (detail không thay); prune legacy registry persist ngay khi pruned>0.
- Emulator Tier A scripts/emulator-ui.sh trong Actions KVM thay smoke:
  bật AI thật, overlay/a11y, token adb root, progress done giữ, panel
  3 tab tap thật theo bounds statusJson, artifact status/dump/screenshot.

## 0.9.115 bổ sung (crash tắt + Tailscale + checklist)
- Crash khi tắt (0.9.113, chưa logcat thật): CrashGuard ghi aegis-crash.json rồi chuyển handler mặc định (không nuốt); từng bước đường tắt cô lập Throwable + audit STOP_STEP_FAIL, bước còn lại vẫn chạy. Emulator regression tắt->bật->tắt, process sống.
- Tailscale ownership canonical duy nhất tailscale_owned_by_aegis + snapshot prev lúc Bật: owned chỉ khi nối thật, tắt ngắt + đọc lại tắt mới xóa ownership, prev-on của Hào giữ/khôi phục, dirtyReasons tailscale_still_on_owned_by_aegis/tailscale_prev_on_not_restored, cleanVerified gồm tailscaleTargetReached.
- Checklist 14 dòng là một phần menu chính, luôn hiện trạng thái thật (reconcileChecklist probe ngoài transition), gọn, lỗi/kẹt đúng dòng, animation stagger/progress; không tự thu, chỉ thu tay.

- Hai icon khi bật: detach removeView lỗi bị nuốt rồi root=null tạo icon thứ hai. Canonical: removeViewImmediate + kiểm isAttached, còn attached giữ orphanRoot, attach mới gỡ mồ côi trước, gỡ không hết thì không tạo icon mới. Bubble 172dp, checklist name padding/singleLine + nhãn ngắn, watchdog stale >15s hiện 'chưa có sự kiện mới' trên bubble.
- Offline relay: bubble hiện 'mất relay Xs, chờ đồng bộ', sự kiện local vẫn hiện, progressPendingSync đếm khi mất relay và xả khi nối lại, seq chống replay giữ nguyên; dữ liệu di động chỉ khi allow_mobile_data=true (mặc định tắt), chưa cho phép thì chờ Wi-Fi.
- Owner mảng (khóa giao diện): FloatingButton=icon/bubble/panel/thẻ lựa chọn; ConfirmCardQueue=hàng đợi thẻ bền; Bootstrap/CleanOff=checklist/Tailscale; RelayClient/AppState=offline relay. Một owner mỗi mảng, sửa chồng phải qua regression fault_device + emulator pending.
- Icon trùng root cause: ensureVisible detach+attach khi a11y owner/type đổi, removeView không hết sinh icon mới. Canonical: root attached thì giữ nguyên (single_icon_keep_attached_root), orphan ẩn hẳn trước attach.
- Bubble nguyên tử: title/detail/agent/%/giây cùng một event; smallOp không trộn meta pha hệ thống, không "Xong thao tác nhỏ", stale 15s tự xóa.
- Thẻ pending: actionRow visibility phải gồm card pending; expand khôi phục thẻ sau cài đè; chỉ nút lựa chọn của thẻ, không Hủy yêu cầu thừa.
- Roster canonical 30/12/2026: Lead + Code-Main (Android/panel/icon), Code-Sup (helper/relay/CleanOff), UI-Emulator (layout máy ảo), UI-Device (UI máy thật), Debug-Emulator (logic/emulator), Debug-Device (máy thật). Alias cũ Code-Android/Code-Helper/UI-Panel/UI-Icon/Debug-Logic tự migration trong canonicalAgentName, registry không mất dữ kiện.
- Checkpoint tối đa 5 phút: mỗi vai báo bước con/đã xong/đang làm/tiếp/lỗi qua aegis_progress (icon/Nhật ký/Danh sách AI); quá 5 phút không checkpoint Lead ngắt nhịp báo kẹt, không chờ mù.
- Bỏ Shizuku (Hào chốt 30/12/2026): shell UID2000 qua ADB không dây nhúng Aegis + Trợ năng + Termux; không ghép Shizuku nữa, checklist dòng ADB shell UID 2000, CleanOff tắt dev/ADB.

- Actions PR5 run 52669246300 root cause (30/12/2026): emulator cài
  Success, mở MainActivity, LocalAgent.init AI tắt + isDirty (dev/ADB
  bật) -> CleanOff enforce ghi adb_enabled=0 -> adbd chết, device
  offline, pidof/logcat rỗng; không phải app crash/runner/GPU/API.
  Canonical: snapshot dev/ADB/wifi lúc Bật, CleanOff khôi phục đúng
  snapshot (trước Bật tắt = 0/0/0 sạch; Hào/Lead bật sẵn = giữ,
  BankMode tự tắt vào ngân hàng); emulator không ghi adb_enabled/dev
  (harness giữ adbd), dirtyReasons *_not_restored khi lệch snapshot.
- 30/12/2026 INCIDENT checkpoint + cắt cụt file: luồng im >5 phút nhiều lần,
  bubble stale Bước1/2 0% hơn 30 phút, Danh sách AI sai agent; sửa
  FloatingButton bằng index StringBuilder không scope xóa 1943 dòng, push
  PR#5 (635a223) làm Actions javac 424 lỗi. Đã khôi phục từ parent 5824391,
  áp lại phẫu thuật scope trong method + assert đoạn xóa. Máy ép:
  scripts/checkpoint_watchdog.py (stale 300s emit stuck+ghi incident,
  600s exit 2 Lead ngắt nhịp), quy tắc diffstat xóa >200 dòng dừng rà,
  grep symbol chính + kích thước file trước push. Kế hoạch tốc độ:
  prompts/speed-optimization.md.

- 30/12/2026 Hai icon lúc Bật (14:21, 0.9.116): ensureVisible thấy root
  vừa addView chưa kịp isAttachedToWindow (attach bất đồng bộ) tưởng rớt
  cửa sổ, null tham chiếu + attach root/bubble thứ hai (FLOATING_ON hai
  lần cách 16ms, attachCount=2/detachCount=1). Canonical: attachPending
  grace 3s + OnAttachStateChangeListener xóa pending đúng root; root rớt
  thật đi qua detach() ẩn/gỡ cả root+bubble, orphan giữ tham chiếu quét
  tiếp (sweepOrphan), không null root/bubble trực tiếp. Bubble che
  checklist do degraded/error lặp emit retrying mỗi ~2s xen helper_on:
  Bootstrap mark dedupe cả degraded/error cùng state+detail.
- 30/12/2026 Danh sách AI tất cả off sai: AGENT_ACTIVE_MS 45s ngắn hơn
  checkpoint 5 phút/bước build dài; nâng 360s (5 phút + grace). Dòng
  "Dữ kiện cũ" phải khung riêng hổ phách tách khối Đang làm, không ghi
  đè chữ trong khung Đang làm.
