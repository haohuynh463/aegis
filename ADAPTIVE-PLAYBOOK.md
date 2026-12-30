# Aegis tự thích nghi playbook (khung an toàn 0.9.118)

## Luồng
1. Việc lạ không có playbook: escalate Lead như cũ, đồng thời đếm
   lặp theo trigger đã fold (`playbook_repeat_counts_v1`).
2. Lặp >= 3 lần (`AegisLogic.DRAFT_REPEAT_THRESHOLD`): tạo nháp
   `draft -> pending_approval` trong `playbook_drafts_v1`, audit
   `PLAYBOOK_DRAFT_PENDING_APPROVAL`, thẻ xác nhận cho Hào, nháp
   hiện trong status `playbooks.playbookDrafts` để Lead đọc qua relay.
3. Nháp KHÔNG nằm trong `books()` nên trigger không bao giờ tự
   chạy playbook chưa duyệt (fail-closed).
4. Lead duyệt: `POST /local/playbook` với
   `{"op":"draft_approve","id":"draft-...","playbook":{...}}`.
   Chỉ `pending_approval -> approved`; playbook phải qua
   `validate()` mới lưu vào books, audit `PLAYBOOK_DRAFT_APPROVED`.
   Từ chối: `{"op":"draft_reject","id":"..."}` -> `rejected`.
5. Sau approved, playbook chạy như playbook thường (kèm
   confirmBeforeExecute nếu Lead đặt).

## Chưa trọn vòng (NOT VERIFIED)
- Aegis chưa tự soạn steps hoàn chỉnh từ quan sát màn hình; nháp
  hiện chỉ mang trigger + số lần lặp, Lead soạn steps khi duyệt.
- Thẻ xác nhận của Hào ghi lựa chọn nhưng chưa tự chuyển trạng
  thái nháp; cổng duyệt thật là draft_approve của Lead.
- Chưa test máy thật trọn vòng lặp 3 lần -> duyệt -> tự chạy.
