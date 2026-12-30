package vn.hao.phonecontrol;

/**
 * Logic thuần (không Android) cho bubble/confirm/priority/agent:
 * test được trên JVM thường, không cần emulator/Robolectric.
 * FloatingButton dùng đúng các hàm này, test không chép lại logic.
 */
final class AegisLogic {
    private AegisLogic() {}

    static final long BUBBLE_SHOW_MS = 3500L;
    static final long BUBBLE_FADE_MS = 600L;
    /** Giữ pha hiển thị tối thiểu đủ đọc (P0 sau 0.9.113): pha
     *  thường 1,5 giây, done 4,5 giây (icon + bubble cùng giữ),
     *  idle là trạng thái nghỉ nên không giữ (processing sau
     *  done/idle hiện ngay khi hết giữ done, không cộng thêm).
     *  Chỉ hiển thị icon/bubble xếp hàng; journal/registry ghi
     *  sự kiện thật ngay, không nuốt sự kiện nào. */
    static final long PHASE_MIN_HOLD_MS = 1500L;
    static final long DONE_MIN_HOLD_MS = 4500L;
    static final long DONE_BUBBLE_SHOW_MS = DONE_MIN_HOLD_MS;
    /** UI 0.9.112 sửa FAIL: journal processing phải đủ contrast trên
     *  nền panel tối (rgb 96,165,250), không dùng xanh đậm của arc. */
    static final int JOURNAL_PROCESSING_COLOR = 0xFF60A5FA;
    /** waiting_lead: nền trắng, arc tím đậm, chữ tối (contrast thật
     *  ở giây 12s, không chữ trắng trên tím nhạt). UI FAIL vòng 2:
     *  alpha arc tối thiểu 226, nhưng 226 trên nền icon thật
     *  rgb(248,250,252) chỉ contrast 4,32 < 4,5 nên sàn thật là
     *  240 (contrast 4,71), thở 240..255. */
    static final int ICON_BG_COLOR = 0xFFF8FAFC; // rgb(248,250,252)
    static final int WAITING_LEAD_ARC_COLOR = 0xFF9333EA;
    static final int WAITING_LEAD_TEXT_COLOR = 0xFF4C1D95;
    static final int WAITING_LEAD_ARC_ALPHA_MIN = 240;
    static final int WAITING_LEAD_ARC_ALPHA_MAX = 255;
    /** verifying: glyph ✓ + arc cùng teal đậm rgb(15,118,110),
     *  contrast 5,23 trên nền icon (bản 13,148,136 chỉ 3,58). */
    static final int VERIFYING_GLYPH_COLOR = 0xFF0F766E;
    static final int HELPER_ON_GLYPH_COLOR = 0xFF4F46E5;
    static final int HELPER_OFF_GLYPH_COLOR = 0xFF64748B;
    /** Vòng visual 57dp trong ô chạm 64dp; chữ chính %/giây >=12sp.
     *  Icon co compact 48dp (landscape/keyboard) chữ có sàn cứng
     *  12sp, không co tỉ lệ xuống 9-10,5sp như bản FAIL. */
    static final int ICON_TOUCH_DP = 64;
    static final int ICON_VISUAL_DP = 57;
    static final float ICON_PRIMARY_TEXT_SP = 14f;
    static final float ICON_SECONDARY_TEXT_SP = 12f;
    static final float ICON_TEXT_MIN_SP = 12f;
    static final int PANEL_TITLE_MIN_HEIGHT_DP = 48;

    static int iconVisualDp(int touchDp) {
        return Math.max(0, Math.round(touchDp
                * (float) ICON_VISUAL_DP / ICON_TOUCH_DP));
    }

    /** Alpha arc waiting theo nhịp thở 0..1, sàn cứng 240. */
    static int waitingArcAlpha(float breath) {
        float b = Math.max(0f, Math.min(1f, breath));
        return WAITING_LEAD_ARC_ALPHA_MIN + Math.round(
                (WAITING_LEAD_ARC_ALPHA_MAX
                        - WAITING_LEAD_ARC_ALPHA_MIN) * b);
    }

    /** Cỡ chữ icon (sp) theo bề ngang icon dp: co tỉ lệ khi icon
     *  nhỏ hơn 64dp nhưng không bao giờ dưới sàn cứng 12sp, kể cả
     *  compact 48dp / status 44dp. Icon 64dp giữ nguyên cỡ gốc. */
    static float iconTextSp(float valueSp, float viewDp) {
        float scale = Math.max(.68f, Math.min(1f,
                viewDp / ICON_TOUCH_DP));
        return Math.max(ICON_TEXT_MIN_SP, valueSp * scale);
    }

    /** Trộn màu ARGB lên nền đục (alpha thật khi vẽ arc thở). */
    static int blendOver(int fgArgb, int bgArgb) {
        int a = (fgArgb >>> 24) & 0xFF;
        int r = (a * ((fgArgb >> 16) & 0xFF)
                + (255 - a) * ((bgArgb >> 16) & 0xFF)) / 255;
        int g = (a * ((fgArgb >> 8) & 0xFF)
                + (255 - a) * ((bgArgb >> 8) & 0xFF)) / 255;
        int b = (a * (fgArgb & 0xFF)
                + (255 - a) * (bgArgb & 0xFF)) / 255;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Contrast WCAG giữa hai màu đục (đã blend nếu có alpha). */
    static double contrastRatio(int fgArgb, int bgArgb) {
        double lf = relativeLuminance(fgArgb);
        double lb = relativeLuminance(bgArgb);
        return (Math.max(lf, lb) + 0.05) / (Math.min(lf, lb) + 0.05);
    }

    private static double relativeLuminance(int argb) {
        double r = linearChannel((argb >> 16) & 0xFF);
        double g = linearChannel((argb >> 8) & 0xFF);
        double b = linearChannel(argb & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double linearChannel(int c) {
        double s = c / 255.0;
        return s <= 0.03928 ? s / 12.92
                : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(Math.max(min, max), value));
    }
    /** Agent còn "hoạt động" nếu heartbeat progress trong ngưỡng
     *  này. Checkpoint máy ép tối đa 5 phút + grace 1 phút: ngưỡng
     *  cũ 45s làm Danh sách AI tất cả off sai giữa hai checkpoint/
     *  bước build dài (d8 >45s) dù đội vẫn đang làm (30/12/2026). */
    static final long AGENT_ACTIVE_MS = 360000L;
    /** Ngưỡng stale riêng cho reset startedAt nhiệm vụ mới: giữ
     *  45s, không đổi theo cửa sổ hiển thị Danh sách AI. */
    static final long AGENT_STALE_RESET_MS = 45000L;

    /** Bubble không ghim: hiện từ shownAt, bắt đầu fade sau 3,5s
     *  (done: 4,5s giữ rõ kết quả), ẩn hẳn sau fade. Panel mở/
     *  kéo/ẩn chụp màn hình thì ẩn ngay. */
    static long bubbleShowMsForState(String state) {
        return "done".equals(state) ? DONE_BUBBLE_SHOW_MS
                : BUBBLE_SHOW_MS;
    }

    static boolean bubbleVisibleAt(long shownAtMs, long nowMs,
            boolean expanded, boolean dragging, boolean hiddenForCommand) {
        return bubbleVisibleAt(shownAtMs, nowMs, expanded, dragging,
                hiddenForCommand, BUBBLE_SHOW_MS);
    }

    static boolean bubbleVisibleAt(long shownAtMs, long nowMs,
            boolean expanded, boolean dragging, boolean hiddenForCommand,
            long showMs) {
        if (expanded || dragging || hiddenForCommand || shownAtMs <= 0)
            return false;
        return nowMs - shownAtMs
                < Math.max(0L, showMs) + BUBBLE_FADE_MS;
    }

    static boolean bubbleFadingAt(long shownAtMs, long nowMs) {
        return bubbleFadingAt(shownAtMs, nowMs, BUBBLE_SHOW_MS);
    }

    static boolean bubbleFadingAt(long shownAtMs, long nowMs,
            long showMs) {
        long age = nowMs - shownAtMs;
        long show = Math.max(0L, showMs);
        return shownAtMs > 0 && age >= show
                && age < show + BUBBLE_FADE_MS;
    }

    /** Thời gian giữ tối thiểu của pha ĐANG hiển thị trước khi
     *  pha kế tiếp được thay lên icon/bubble. */
    static long phaseMinHoldMs(String displayedState) {
        if ("done".equals(displayedState)) return DONE_MIN_HOLD_MS;
        if (displayedState == null || displayedState.isEmpty()
                || "idle".equals(displayedState)) return 0L;
        return PHASE_MIN_HOLD_MS;
    }

    /** Pha ưu tiên chen ngay, không chờ giữ pha trước: kẹt/cần
     *  Hào xác nhận và thao tác máy thật (đang chạm/mở app/kiểm
     *  chứng/chụp gửi Lead) phải thấy ngay, kể cả đang giữ done.
     *  helper_on/off là thông báo transient (relay nối lại/gắn
     *  lại icon) KHÔNG chen: xếp hàng như pha thường để không
     *  xóa mất done đang giữ. */
    static boolean phasePreemptsHold(String incomingState) {
        return "stuck".equals(incomingState)
                || "needs_confirmation".equals(incomingState)
                || "executing".equals(incomingState)
                || "waiting_app".equals(incomingState)
                || "verifying".equals(incomingState)
                || "capturing_lead".equals(incomingState);
    }

    /** Chờ bao lâu nữa pha mới được hiển thị (hàng đợi đang
     *  rỗng): 0 nếu pha ưu tiên, cùng pha đang hiện (cập nhật
     *  bước/%/chi tiết tại chỗ), hoặc pha đang hiện đã đủ giữ.
     *  Đồng hồ giữ tính từ lúc pha hiện tại LÊN icon, cập nhật
     *  cùng pha không kéo dài giữ. */
    static long phaseQueueDelayMs(String displayedState,
            long displayedSinceMs, long nowMs, String incomingState) {
        return phaseQueueDelayMs(displayedState, displayedSinceMs,
                nowMs, incomingState, false);
    }

    /** 0.9.115: bước con cùng state (detail/sub/title đổi) cũng
     *  giữ pha/bước đang hiện đủ 1,5 giây để đọc, không chớp
     *  bubble <1,5s. Heartbeat trùng hệt (detailChanged=false)
     *  áp ngay tại chỗ. stuck/confirmation/phone-op
     *  (phasePreemptsHold) chen ngay bất kể giữ. */
    static long phaseQueueDelayMs(String displayedState,
            long displayedSinceMs, long nowMs, String incomingState,
            boolean detailChanged) {
        if (phasePreemptsHold(incomingState)) return 0L;
        if (safe(incomingState).equals(safe(displayedState))
                && !detailChanged)
            return 0L;
        long hold = phaseMinHoldMs(displayedState);
        if (hold <= 0L || displayedSinceMs <= 0L) return 0L;
        return Math.max(0L, displayedSinceMs + hold - nowMs);
    }

    /** Gộp hiển thị ở đuôi hàng đợi: cùng pha (bước con/% mới
     *  nhất thắng, journal vẫn ghi từng sự kiện) hoặc idle chưa
     *  kịp hiện đã bị pha mới thay (không nháy idle 0ms giữa
     *  done và processing). Pha khác nhau giữ FIFO đủ thứ tự. */
    static boolean phaseCoalescesWithTail(String tailState,
            String incomingState) {
        if (safe(tailState).equals(safe(incomingState))) return true;
        return "idle".equals(tailState)
                && !"idle".equals(incomingState);
    }

    /** UI-Icon FAIL 0.9.114 (1): smallOp cũ che bubble done/stuck.
     *  Terminal hiển thị (done/stuck/cancelled) xóa smallOp không
     *  mới hơn lúc pha terminal lên icon; bubble chỉ hiện smallOp/
     *  phone-op MỚI HƠN pha đang hiển thị (displayPhaseSinceMs),
     *  cũ hơn thì tiêu đề là pha hiện tại. Journal/dedupe key của
     *  smallOp cũ giữ nguyên nên heartbeat trùng không hồi sinh. */
    static final long SMALL_OP_RECENT_MS = 6000L;
    static final int BUBBLE_TITLE_PHASE = 0;
    static final int BUBBLE_TITLE_SMALL_OP = 1;
    static final int BUBBLE_TITLE_PHONE_OP = 2;

    static boolean isTerminalDisplayState(String s) {
        return "done".equals(s) || "stuck".equals(s)
                || "cancelled".equals(s);
    }

    static boolean smallOpClearsOnTerminal(String displayedState,
            long smallOpAtMs, long appliedAtMs) {
        return isTerminalDisplayState(displayedState)
                && smallOpAtMs > 0 && smallOpAtMs <= appliedAtMs;
    }

    /** Nguồn tiêu đề bubble: smallOp tươi (đang lane hoặc <6 giây)
     *  và mới hơn pha hiện; không có thì nhãn phone-op đang chạy
     *  mới hơn pha hiện (phoneOpBegin lúc done/idle); còn lại pha
     *  hiện. smallOp/phone-op cũ hơn pha hiện không bao giờ che
     *  done/stuck/cancelled hay pha mới hơn. */
    static int bubbleTitleSource(String displayedState,
            long displayedSinceMs, long smallOpAtMs,
            boolean phoneOpActive, long phoneOpLabelAtMs,
            boolean hasPhoneOpLabel, long nowMs) {
        boolean smallFresh = smallOpAtMs > displayedSinceMs
                && (phoneOpActive
                        || nowMs - smallOpAtMs < SMALL_OP_RECENT_MS);
        boolean phoneFresh = phoneOpActive && hasPhoneOpLabel
                && phoneOpLabelAtMs > displayedSinceMs;
        if (smallFresh && (!phoneFresh
                || smallOpAtMs >= phoneOpLabelAtMs))
            return BUBBLE_TITLE_SMALL_OP;
        if (phoneFresh) return BUBBLE_TITLE_PHONE_OP;
        return BUBBLE_TITLE_PHASE;
    }

    /** UI-Icon FAIL 0.9.114 (2): phone-op chen icon kể cả khi pha
     *  chính done/idle/stuck (không animated): glyph + %/giây vẽ
     *  trước biểu tượng terminal, heartbeat chạy theo phoneOpActive
     *  chứ không chỉ pha animated/interleaved. Giây ở terminal/idle
     *  tính từ lúc lane bắt đầu, không từ pha terminal cũ. */
    static boolean phoneOpShowsOnIcon(boolean phoneOpActive) {
        return phoneOpActive;
    }

    static long phoneOpIconSeconds(String displayedState,
            long phaseResetMs, long phoneOpSinceMs, long nowMs) {
        long base = (isTerminalDisplayState(displayedState)
                || "idle".equals(displayedState))
                && phoneOpSinceMs > 0 ? phoneOpSinceMs : phaseResetMs;
        return base > 0 ? Math.max(0L, (nowMs - base) / 1000L) : 0L;
    }

    /** phoneOpBegin lane đầu tiên (inactive -> active) hiện bubble
     *  ngắn khi panel đóng, kể cả bubble vừa auto-hide ở done/idle;
     *  lane lồng nhau/panel mở/kéo/ẩn chụp không hiện lại. */
    static boolean phoneOpBeginShowsBubble(boolean wasActive,
            boolean expanded, boolean dragging,
            boolean hiddenForCommand) {
        return !wasActive && !expanded && !dragging
                && !hiddenForCommand;
    }

    static boolean heartbeatRuns(boolean animated,
            boolean phoneOpActive) {
        return animated || phoneOpActive;
    }

    /** 0.9.115: heartbeat khôi phục icon cả ở done/idle (root
     *  GONE/rớt cửa sổ trong lúc giữ done 4,5s hoặc nghỉ idle
     *  không chờ sự kiện kế tiếp). FloatingButton chạy nhịp
     *  chậm 1 giây ở done/idle không phone-op, không 50ms. */
    static boolean heartbeatRuns(boolean animated,
            boolean phoneOpActive, String state) {
        return animated || phoneOpActive
                || "done".equals(state) || "idle".equals(state);
    }

    static long heartbeatIntervalMs(boolean animated,
            boolean phoneOpActive, String state) {
        return (animated || phoneOpActive) ? 50L : 1000L;
    }

    /** Heartbeat giữa pha dài tự khôi phục icon nếu root mất/GONE/
     *  rớt cửa sổ/alpha 0 (ensureVisible tự chặn bank/AFK/tắt). */
    static boolean heartbeatShouldRestoreIcon(boolean rootPresent,
            boolean rootVisible, boolean rootAttached,
            boolean rootAlphaVisible) {
        return !rootPresent || !rootVisible || !rootAttached
                || !rootAlphaVisible;
    }

    /** Trần lag hàng đợi hiển thị (UI-Icon FAIL 0.9.114): pha xếp
     *  hàng không được trễ quá ~4,5 giây so với sự kiện thật, và
     *  depth >= 3 là gộp pha trung gian non-terminal (journal đã
     *  ghi ngay, chỉ hiển thị gộp). done/cancelled nhảy qua backlog
     *  non-terminal stale, chỉ chờ giữ pha đang hiển thị. */
    static final long PHASE_QUEUE_MAX_LAG_MS = 4500L;
    static final int PHASE_QUEUE_MAX_DEPTH = 3;

    static boolean phaseJumpsBacklog(String incomingState) {
        return "done".equals(incomingState)
                || "cancelled".equals(incomingState);
    }

    /** Giữ pha prev bao lâu trước khi pha next được lên icon. */
    static long phaseHoldBeforeNextMs(String prevState,
            String nextState) {
        return phaseHoldBeforeNextMs(prevState, nextState, false);
    }

    static long phaseHoldBeforeNextMs(String prevState,
            String nextState, boolean nextDetailChanged) {
        if (phasePreemptsHold(nextState)) return 0L;
        if (safe(prevState).equals(safe(nextState))
                && !nextDetailChanged)
            return 0L;
        return phaseMinHoldMs(prevState);
    }

    /** Lag dự kiến của pha incoming nếu xếp FIFO sau hàng đợi hiện
     *  tại: chờ giữ pha đang hiện + giữ từng pha xếp trước nó. */
    static long phaseQueueProjectedLagMs(String displayedState,
            long displayedSinceMs, long nowMs,
            String[] queuedStates, String incomingState) {
        if (queuedStates == null || queuedStates.length == 0)
            return phaseQueueDelayMs(displayedState,
                    displayedSinceMs, nowMs, incomingState);
        long offset = phaseQueueDelayMs(displayedState,
                displayedSinceMs, nowMs, queuedStates[0]);
        String prev = queuedStates[0];
        for (int i = 1; i < queuedStates.length; i++) {
            offset += phaseHoldBeforeNextMs(prev, queuedStates[i]);
            prev = queuedStates[i];
        }
        return offset + phaseHoldBeforeNextMs(prev, incomingState);
    }

    static boolean phaseQueueCompactionNeeded(int depthAfterAppend,
            long projectedLagMs, long oldestEnqueuedAtMs, long nowMs) {
        return depthAfterAppend >= PHASE_QUEUE_MAX_DEPTH
                || projectedLagMs > PHASE_QUEUE_MAX_LAG_MS
                || (oldestEnqueuedAtMs > 0
                        && nowMs - oldestEnqueuedAtMs
                                >= PHASE_QUEUE_MAX_LAG_MS);
    }

    /** Mask giữ khi gộp hàng đợi (states gồm incoming ở cuối):
     *  giữ mọi terminal, chỉ giữ non-terminal mới nhất nằm sau
     *  terminal cuối cùng; non-terminal trung gian/trước terminal
     *  là stale, bỏ khỏi hiển thị. done/cancelled incoming vì thế
     *  nhảy thẳng sau giữ pha hiện tại, không chờ backlog. */
    static boolean[] phaseQueueKeepMask(String[] states,
            String incomingState) {
        boolean[] keep = new boolean[states == null ? 0 : states.length];
        if (states == null) return keep;
        int lastTerminal = -1;
        for (int i = 0; i < states.length; i++) {
            if (isTerminalDisplayState(states[i])) {
                keep[i] = true;
                lastTerminal = i;
            }
        }
        for (int i = states.length - 1; i > lastTerminal; i--) {
            if (!isTerminalDisplayState(states[i])) {
                keep[i] = true;
                break;
            }
        }
        return keep;
    }

    /** Đầu hàng đợi non-terminal đã chờ quá trần lag mà còn pha
     *  mới hơn phía sau: bỏ qua, áp pha mới hơn. Pha duy nhất còn
     *  lại vẫn áp dù stale (là trạng thái mới nhất đã biết). */
    static boolean phaseQueueHeadStale(String headState,
            long headEnqueuedAtMs, long nowMs, int depth) {
        return depth > 1 && !isTerminalDisplayState(headState)
                && headEnqueuedAtMs > 0
                && nowMs - headEnqueuedAtMs > PHASE_QUEUE_MAX_LAG_MS;
    }

    /** Về idle tự động sau terminal/transient: done giữ đủ
     *  4,5 giây như giữ pha, cancelled/helper giữ 4 giây như cũ,
     *  pha khác không tự về idle. */
    static long autoIdleDelayMs(String state) {
        if ("done".equals(state)) return DONE_MIN_HOLD_MS;
        if ("cancelled".equals(state) || "helper_on".equals(state)
                || "helper_off".equals(state)) return 4000L;
        return 0L;
    }

    /** Icon chính phải hiện khi AI bật, trừ ngân hàng/AFK idle/
     *  tắt thật/đang ẩn để chụp màn hình. State idle (Sẵn sàng)
     *  vẫn hiện icon nghỉ; root GONE/mất cửa sổ trong các trường
     *  hợp còn lại là lỗi phải tự khôi phục VISIBLE/reattach. */
    static boolean iconShouldRestore(boolean aiEnabled,
            boolean bankActive, boolean afkIdle,
            boolean hiddenForCapture) {
        return aiEnabled && !bankActive && !afkIdle
                && !hiddenForCapture;
    }

    /** Layout Xác nhận/Hủy: một nút trọn hàng (width MATCH_PARENT,
     *  weight 0, margin 0); hai nút 50/50 (width 0, weight 1 mỗi nút,
     *  margin giữa 4+4dp). Không dựa weightSum/GONE như bản cũ. */
    static final class ConfirmLayout {
        final boolean confirmFull, cancelFull;
        final float confirmWeight, cancelWeight;
        final int confirmRightMarginDp, cancelLeftMarginDp;
        ConfirmLayout(boolean cf, boolean xf, float cw, float xw,
                int cm, int xm) {
            confirmFull = cf; cancelFull = xf;
            confirmWeight = cw; cancelWeight = xw;
            confirmRightMarginDp = cm; cancelLeftMarginDp = xm;
        }
    }

    static ConfirmLayout confirmLayout(boolean confirmVisible,
            boolean cancelVisible) {
        if (confirmVisible && cancelVisible)
            return new ConfirmLayout(false, false, 1f, 1f, 4, 4);
        if (confirmVisible)
            return new ConfirmLayout(true, false, 0f, 1f, 0, 0);
        if (cancelVisible)
            return new ConfirmLayout(false, true, 1f, 0f, 0, 0);
        return new ConfirmLayout(false, false, 1f, 1f, 4, 4);
    }

    /** Ưu tiên pha chính trên icon/bubble: việc cần Hào/kẹt cao nhất,
     *  pha Lead/subagent đang chạy cao hơn Build/cài đặt, helper thấp.
     *  Progress thấp hơn không đè pha cao hơn đang tươi (install
     *  Build 1/2 không đè Debug 4/4). */
    static int progressPriority(String agent, String state) {
        if ("needs_confirmation".equals(state) || "stuck".equals(state))
            return 100;
        if ("done".equals(state) || "idle".equals(state)
                || "cancelled".equals(state)) return 90;
        if ("Build".equals(canonicalAgentName(agent))) return 30;
        if ("Helper".equals(canonicalAgentName(agent))
                || "helper_on".equals(state)
                || "helper_off".equals(state)) return 20;
        // Lead + 6 subagent canonical, vai cũ Code/UI/Debug,
        // Nghiên cứu/Chờ/Aegis: cùng ưu tiên 60, heartbeat vai
        // khác không lật pha chính (acceptMainPhase quyết).
        return 60;
    }

    /**
     * Nhận progress vào pha chính icon/bubble hay chỉ ghi registry?
     * Không nhận khi pha hiện tại đang tươi, chưa xong hết bước,
     * và progress mới ưu tiên thấp hơn (vd Build đè Debug).
     * Pha hiện tại đã completed==total hoặc stale >180s thì nhận.
     */
    static boolean acceptMainPhase(boolean currentActive,
            String currentAgent, String currentState,
            int currentCompleted, int currentTotal, long currentAgeMs,
            String newAgent, String newState) {
        if (!currentActive) return true;
        if ("stuck".equals(newState)
                || "needs_confirmation".equals(newState)) return true;
        if (currentAgeMs > 180000L) return true;
        // completed==total chưa phải hết luồng: pha cuối đang tươi
        // (Debug 9/9 chờ kết luận) không bị vai ưu tiên thấp hơn
        // (Build heartbeat cũ) đè ngược %/vai. Chỉ terminal, chính
        // vai, hoặc vai ưu tiên >= mới chuyển pha khi đã đủ bước.
        if (currentTotal > 0 && currentCompleted >= currentTotal) {
            if (safe(newAgent).equals(safe(currentAgent))) return true;
            if ("done".equals(newState) || "idle".equals(newState)
                    || "cancelled".equals(newState)) return true;
            return progressPriority(newAgent, newState)
                    >= progressPriority(currentAgent, currentState);
        }
        // Heartbeat của vai khác không lật pha chính đang tươi:
        // Code/Debug/UI cùng ưu tiên 60, nhận >= làm icon nhảy vai
        // theo nhịp heartbeat. Chỉ chính vai hiện tại, hoặc vai ưu
        // tiên CAO HƠN HẲN (không phải terminal), mới đè được.
        // done/idle/cancelled của vai khác không giết pha đang chạy.
        if (safe(newAgent).equals(safe(currentAgent))) return true;
        if ("done".equals(newState) || "idle".equals(newState)
                || "cancelled".equals(newState)) return false;
        return progressPriority(newAgent, newState)
                > progressPriority(currentAgent, currentState);
    }

    /** Như trên + chuyển vai hợp lệ: vai mới tiến bước/completed
     *  vượt pha hiện tại (Code 2/8 -> UI 3/8) là đổi pha thật, nhận;
     *  heartbeat vai khác cùng/thấp bước hơn thì không lật vai. */
    static boolean acceptMainPhase(boolean currentActive,
            String currentAgent, String currentState,
            int currentStep, int currentCompleted, int currentTotal,
            long currentAgeMs, String newAgent, String newState,
            int newStep, int newCompleted, int newTotal) {
        if (!currentActive) return true;
        if ("stuck".equals(newState)
                || "needs_confirmation".equals(newState)) return true;
        if (currentAgeMs > 180000L) return true;
        if (currentTotal > 0 && currentCompleted >= currentTotal) {
            if (safe(newAgent).equals(safe(currentAgent))) return true;
            if ("done".equals(newState) || "idle".equals(newState)
                    || "cancelled".equals(newState)) return true;
            return progressPriority(newAgent, newState)
                    >= progressPriority(currentAgent, currentState);
        }
        if (safe(newAgent).equals(safe(currentAgent))) return true;
        if ("done".equals(newState) || "idle".equals(newState)
                || "cancelled".equals(newState)) return false;
        if (progressPriority(newAgent, newState)
                > progressPriority(currentAgent, currentState))
            return true;
        if (progressPriority(newAgent, newState)
                < progressPriority(currentAgent, currentState))
            return false;
        // Cùng ưu tiên, khác vai: chỉ nhận khi tiến thật và cùng
        // tổng bước của toàn luồng (không phải luồng riêng khác).
        return newTotal == currentTotal && currentTotal > 0
                && (newStep > currentStep
                        || newCompleted > currentCompleted);
    }

    /** Bounds bước/timeout thật: bước khổng lồ/timeout âm/tràn
     *  không phải tiến độ thật (khớp aegis_progress.py). */
    static final int PROGRESS_STEP_MAX = 10000;
    static final long PROGRESS_TIMEOUT_MAX_MS = 7200000L;

    /** Danh sách AI canonical (Hào chốt 30/12/2026): Lead + đủ 6
     *  subagent, đúng thứ tự hiện ở tab Danh sách AI. Đây là nguồn
     *  duy nhất: validator progress, AgentRegistry.snapshot và
     *  FloatingButton.agentsJson đều lấy từ đây, không chép tay
     *  danh sách 4 AI cũ (Lead/Code/UI/Debug) ở nơi khác nữa. */
    // Roster 30/12/2026: Code-Main (Android/panel/icon chính),
    // Code-Sup (helper/relay/CleanOff), UI-Emulator (layout máy
    // ảo), UI-Device (giao diện máy thật), Debug-Emulator
    // (logic/emulator), Debug-Device (máy thật). Một owner/mảng.
    private static final String[] CANONICAL_AGENTS = {
            "Lead", "Code-Main", "Code-Sup",
            "UI-Emulator", "UI-Device", "Debug-Emulator", "Debug-Device"};

    /** Bản sao danh sách canonical (Lead + 6 subagent). */
    static String[] canonicalAgents() {
        return CANONICAL_AGENTS.clone();
    }

    static boolean isCanonicalAgent(String agent) {
        String a = safe(agent).trim();
        for (String c : CANONICAL_AGENTS)
            if (c.equals(a)) return true;
        return false;
    }

    /** Chuẩn hoá tên agent từ progress event (agent là chuỗi tự do
     *  phía người gửi, giữ tương thích): "code android",
     *  "UI_Panel", "debug-device" -> tên canonical; tên vai cũ
     *  Code/UI/Debug/Build/Helper/Aegis/Chờ/Nghiên cứu giữ nguyên
     *  dạng chuẩn (KHÔNG đoán Code cũ là Code-Android hay
     *  Code-Helper); chuỗi lạ trả nguyên bản đã trim để registry
     *  hiện hàng phụ, validator vẫn từ chối ở đường progress. */
    static String canonicalAgentName(String agent) {
        String a = safe(agent).trim();
        if (a.isEmpty()) return "";
        String folded = a.replaceAll("[\\s_]+", "-");
        for (String c : CANONICAL_AGENTS)
            if (c.equalsIgnoreCase(folded)) return c;
        // Migration alias cũ -> roster mới (registry bền cũ đọc lên
        // tự chuyển thẻ, không mất dữ kiện/lỗi/startedAt).
        if ("Code-Android".equalsIgnoreCase(folded)) return "Code-Main";
        if ("Code-Helper".equalsIgnoreCase(folded)) return "Code-Sup";
        if ("UI-Panel".equalsIgnoreCase(folded)) return "UI-Emulator";
        if ("UI-Icon".equalsIgnoreCase(folded)) return "UI-Device";
        if ("Debug-Logic".equalsIgnoreCase(folded)) return "Debug-Emulator";
        for (String legacy : new String[]{"Code", "UI", "Debug",
                "Build", "Helper", "Aegis", "Chờ", "Nghiên cứu"})
            if (legacy.equalsIgnoreCase(a)) return legacy;
        return a;
    }

    static boolean progressAgentAllowed(String agent) {
        String a = canonicalAgentName(agent);
        return a.isEmpty() || isCanonicalAgent(a)
                || "Nghiên cứu".equals(a) || "Code".equals(a)
                || "UI".equals(a) || "Debug".equals(a)
                || "Build".equals(a) || "Chờ".equals(a)
                || "Helper".equals(a) || "Aegis".equals(a);
    }

    /** Nhãn trạng thái Danh sách AI dùng chung registry/panel:
     *  chưa có dữ kiện -> Tắt; đang tươi -> Đang hoạt động; kẹt/xong
     *  ghi đúng; animated mà mất heartbeat -> Tắt (mất tín hiệu),
     *  không bịa đang chạy. */
    /** Presence Danh sách AI: CHỈ ONLINE/OFFLINE/STUCK (Hào
     *  chốt 30/12/2026), gồm agent phía hệ thống Lead
     *  (code/build/test/research) lẫn agent thao tác máy.
     *  Kẹt giữ STUCK kể cả hết tươi; đang hoạt động tươi là
     *  ONLINE; còn lại (xong/tắt/mất tín hiệu/chưa dữ kiện)
     *  OFFLINE. */
    static String agentPresence(String state, boolean active,
            boolean hasData) {
        if (hasData && "stuck".equals(state)) return "STUCK";
        return active ? "ONLINE" : "OFFLINE";
    }
    /** Presence emit -> state registry: online=processing,
     *  offline=idle, stuck=stuck; lạ/rỗng trả "". Presence là
     *  làn riêng: chỉ registry + journal, không đổi pha chính
     *  icon/bubble (agent hệ thống xong không tắt pha máy). */
    static String presenceState(String presence) {
        String p = safe(presence).trim().toLowerCase(
                java.util.Locale.ROOT);
        if ("online".equals(p)) return "processing";
        if ("offline".equals(p)) return "idle";
        if ("stuck".equals(p)) return "stuck";
        return "";
    }

    static String agentStateVi(String state, boolean active,
            boolean hasData) {
        if (!hasData) return "Tắt";
        if (active) return "Đang hoạt động";
        if ("stuck".equals(state)) return "Kẹt";
        if ("done".equals(state)) return "Đã xong";
        return isAnimatedState(state) ? "Tắt (mất tín hiệu)" : "Tắt";
    }

    /** Validator progress phía điện thoại (khớp aegis_progress.py):
     *  completed<=step, step/completed<=total, sub hợp lệ, done đủ
     *  step=completed=total>0. Trả null nếu hợp lệ. */
    static String progressValidationError(String state, int step,
            int total, int completed, int subCurrent, int subTotal) {
        if (step < 0 || total < 0 || completed < 0
                || subCurrent < 0 || subTotal < 0)
            return "negative_step";
        if (step > PROGRESS_STEP_MAX || total > PROGRESS_STEP_MAX
                || completed > PROGRESS_STEP_MAX
                || subCurrent > PROGRESS_STEP_MAX
                || subTotal > PROGRESS_STEP_MAX)
            return "step_out_of_bounds";
        if (completed > step) return "completed_gt_step";
        if (total > 0 && step > total) return "step_gt_total";
        if (total > 0 && completed > total) return "completed_gt_total";
        if (subCurrent > subTotal) return "sub_gt_subtotal";
        if ("done".equals(state)
                && !(total > 0 && step == total && completed == total))
            return "done_incomplete";
        return null;
    }

    /** Validator đầy đủ phía điện thoại: agent trong danh sách,
     *  timeout trong bounds, pha đang chạy phải có title/detail/
     *  next thật, stuck phải có error, done phải có done/detail.
     *  Đường canonical Python đã ép; điện thoại tự ép để gửi tay/
     *  replay không lách được. */
    static String progressValidationError(String state, int step,
            int total, int completed, int subCurrent, int subTotal,
            String agent, String title, String detail,
            String doneDetail, String nextDetail, String error,
            long timeoutMs) {
        String base = progressValidationError(state, step, total,
                completed, subCurrent, subTotal);
        if (base != null) return base;
        if (!progressAgentAllowed(agent)) return "unknown_agent";
        if (timeoutMs < 0 || timeoutMs > PROGRESS_TIMEOUT_MAX_MS)
            return "timeout_out_of_bounds";
        boolean terminal = "done".equals(state) || "idle".equals(state)
                || "stuck".equals(state) || "cancelled".equals(state);
        if (!terminal) {
            if (safe(title).trim().isEmpty()) return "missing_title";
            if (safe(detail).trim().isEmpty()) return "missing_detail";
            if (safe(nextDetail).trim().isEmpty())
                return "missing_next_detail";
        }
        if ("stuck".equals(state) && safe(error).trim().isEmpty())
            return "missing_error";
        // 0.9.115: done bắt doneDetail thật, detail đang-làm
        // không thay được đã-xong.
        if ("done".equals(state)
                && safe(doneDetail).trim().isEmpty())
            return "missing_done_detail";
        return null;
    }

    /** Confirm text/nút chỉ hiện trong panel đã mở: panel thu gọn
     *  thì không showText/showConfirm (bounds cũng phải [-1]). */
    static boolean confirmTextShows(boolean expanded,
            boolean needsConfirmation) {
        return expanded && needsConfirmation;
    }
    static boolean confirmButtonShows(boolean expanded,
            boolean needsConfirmation, boolean hasPending) {
        return expanded && needsConfirmation && hasPending;
    }

    /** Bounds thật chỉ khi chính view VÀ mọi cha đều VISIBLE +
     *  panel expanded (đối với view trong panel): cha GONE mà con
     *  VISIBLE vẫn là bounds stale, phải trả [-1,-1,-1,-1]. */
    static boolean boundsReallyVisible(boolean expanded,
            boolean ownVisible, boolean ancestorsVisible,
            boolean attached, int widthPx) {
        return boundsReallyVisible(expanded, ownVisible,
                ancestorsVisible, attached, widthPx, 1, true, false);
    }

    /** Bounds/visible khớp nhau: thêm height>0, alpha chuỗi view
     *  >0 (fade/ẩn bằng alpha vẫn là không thấy), không bị ẩn cho
     *  lệnh chụp (hiddenForCommand đặt trước khi root kịp GONE),
     *  attached thật. Status *Visible dùng đúng predicate này
     *  nên visible=true <=> bounds != [-1,-1,-1,-1]. */
    static boolean boundsReallyVisible(boolean expanded,
            boolean ownVisible, boolean ancestorsVisible,
            boolean attached, int widthPx, int heightPx,
            boolean alphaVisible, boolean hiddenForCommand) {
        return boundsReallyVisible(expanded, ownVisible,
                ancestorsVisible, attached, widthPx, heightPx,
                alphaVisible, hiddenForCommand, true, true);
    }

    /** Như trên + enabled + onScreen (global visible rect giao màn
     *  hình thật): nút disabled/ngoài màn hình/clip hết không được
     *  báo visible+bounds chạm được (confirm alpha/offscreen/
     *  enabled FAIL vòng 2). */
    static boolean boundsReallyVisible(boolean expanded,
            boolean ownVisible, boolean ancestorsVisible,
            boolean attached, int widthPx, int heightPx,
            boolean alphaVisible, boolean hiddenForCommand,
            boolean enabled, boolean onScreen) {
        return expanded && ownVisible && ancestorsVisible
                && attached && widthPx > 0 && heightPx > 0
                && alphaVisible && !hiddenForCommand
                && enabled && onScreen;
    }

    /** Tuổi nhiệm vụ Danh sách AI: startedAt chỉ reset khi agent
     *  mới xuất hiện hoặc đã tắt/mất tín hiệu rồi hoạt động lại.
     *  Đổi title (bước con mới) KHÔNG reset tuổi nhiệm vụ. */
    static boolean agentStartedAtResets(boolean hadRecord,
            boolean wasActive) {
        return !hadRecord || !wasActive;
    }

    private static boolean terminalAgentState(String s) {
        return "done".equals(s) || "idle".equals(s)
                || "cancelled".equals(s) || "stuck".equals(s)
                || "off".equals(s);
    }

    private static boolean finalAgentState(String s) {
        return "done".equals(s) || "idle".equals(s)
                || "cancelled".equals(s) || "off".equals(s);
    }

    /** Mốc kết thúc nhiệm vụ (terminalAtMs) cho Danh sách AI.
     *  Final -> final (done -> idle/cancelled, cancelled -> idle,
     *  done lặp) KHÔNG nhảy mốc: activeSeconds đứng yên ở thời
     *  lượng thật tới lần kết thúc đầu tiên (Debug FAIL vòng 3:
     *  bản cũ đổi state terminal là đẩy terminalAt tới now).
     *  Stuck chưa phải kết thúc thật nên stuck -> final lấy now;
     *  stuck lặp giữ mốc stuck đầu. Chạy lại (non-terminal) xóa
     *  mốc. Record cũ thiếu terminalAt: lấy lastSeen cũ làm mốc
     *  kết thúc thay vì now của heartbeat terminal sau. */
    static long nextTerminalAtMs(boolean fresh, String prevState,
            long prevTerminalAtMs, long prevLastSeenMs,
            String newState, long nowMs) {
        if (!terminalAgentState(newState)) return 0;
        if (fresh || prevState == null || prevState.isEmpty())
            return nowMs;
        if (finalAgentState(prevState)) {
            if (prevTerminalAtMs > 0) return prevTerminalAtMs;
            return prevLastSeenMs > 0 ? prevLastSeenMs : nowMs;
        }
        if ("stuck".equals(prevState) && "stuck".equals(newState)) {
            if (prevTerminalAtMs > 0) return prevTerminalAtMs;
            return prevLastSeenMs > 0 ? prevLastSeenMs : nowMs;
        }
        return nowMs;
    }

    /** startedAt Danh sách AI: done lặp không reset tuổi; stuck ->
     *  retrying/processing cùng nhiệm vụ KHÔNG reset (stuck không
     *  phải terminal kết thúc nhiệm vụ); heartbeat thưa >45s cùng
     *  nhiệm vụ (cùng tổng >0, bước/completed không lùi) không
     *  reset; total=0 không chứng minh được cùng nhiệm vụ nên sau
     *  stale là nhiệm vụ mới -> reset; terminal thật (done/idle/
     *  cancelled/off) -> chạy lại mới reset. */
    static boolean agentStartedAtResets(boolean hadRecord,
            String prevState, int prevStep, int prevTotal,
            int prevCompleted, long prevLastSeenMs,
            String newState, int newStep, int newTotal,
            int newCompleted, long nowMs) {
        return agentStartedAtResets(hadRecord, prevState, prevStep,
                prevTotal, prevCompleted, prevLastSeenMs, newState,
                newStep, newTotal, newCompleted, nowMs, "", "");
    }

    static boolean agentStartedAtResets(boolean hadRecord,
            String prevState, int prevStep, int prevTotal,
            int prevCompleted, long prevLastSeenMs,
            String newState, int newStep, int newTotal,
            int newCompleted, long nowMs,
            String prevTitle, String newTitle) {
        if (!hadRecord) return true;
        boolean prevTerminal = terminalAgentState(prevState)
                && !"stuck".equals(prevState);
        boolean newTerminal = terminalAgentState(newState);
        if (prevTerminal && newTerminal) return false; // done lặp
        if (prevTerminal && !newTerminal) return true; // chạy lại
        // Nhiệm vụ mới total=0 ngay khi chưa stale: completed quay
        // về 0 + bước lùi về đầu + title đổi (nếu có title) là
        // nhiệm vụ mới thật, không phải heartbeat cùng nhiệm vụ.
        boolean titleChanged = !safe(prevTitle).isEmpty()
                && !safe(newTitle).isEmpty()
                && !safe(prevTitle).equals(safe(newTitle));
        if (!newTerminal && prevCompleted > 0 && newCompleted == 0
                && newStep <= 1 && prevStep > 1
                && (titleChanged || prevTotal == 0 || newTotal == 0
                        || newTotal != prevTotal))
            return true;
        boolean stale = prevLastSeenMs <= 0
                || nowMs - prevLastSeenMs > AGENT_STALE_RESET_MS;
        if ("stuck".equals(prevState) && !newTerminal) {
            // Retry sau stuck: cùng nhiệm vụ nếu tổng khớp (hoặc
            // total=0 cả hai mà bước không quay về đầu) và tiến độ
            // không lùi quá một bước retry.
            boolean sameTask = (newTotal == prevTotal
                    && newStep >= prevStep - 1
                    && newCompleted >= prevCompleted - 1)
                    && !(prevCompleted > 0 && newCompleted == 0
                            && newStep <= 1);
            return !sameTask;
        }
        if (!stale) return false;
        // Mất tín hiệu >45s: cùng nhiệm vụ chỉ khi tổng >0 giữ
        // nguyên và tiến độ không lùi; total=0/lùi bước/đổi tổng
        // là nhiệm vụ mới thật.
        boolean sameTask = prevTotal > 0 && newTotal == prevTotal
                && newStep >= prevStep
                && newCompleted >= prevCompleted;
        return !sameTask;
    }

    /** Đích freeze/unfreeze theo probe thật: freeze = chưa cài
     *  hoặc suspended (disabled chưa suspended CHƯA đóng băng);
     *  unfreeze = đã cài + không suspended + không disabled.
     *  Probe không verified thì không đạt đích nào. */
    static boolean freezeTargetReached(boolean verified,
            boolean installed, boolean suspended, boolean disabled,
            boolean freeze) {
        if (!verified) return false;
        if (freeze) return !installed || suspended;
        return installed && !suspended && !disabled;
    }

    static boolean isAnimatedState(String s) {
        return "processing".equals(s) || "waiting_lead".equals(s)
                || "lead_creating".equals(s) || "capturing_lead".equals(s)
                || "transferring_playbook".equals(s)
                || "executing".equals(s) || "waiting_app".equals(s)
                || "verifying".equals(s) || "retrying".equals(s)
                || "needs_confirmation".equals(s)
                || "helper_on".equals(s) || "helper_off".equals(s)
                || "working".equals(s);
    }

    /** Agent hoạt động = state animated + heartbeat còn tươi.
     *  Terminal/stuck/cancelled hoặc mất tín hiệu >45s = tắt. */
    static boolean agentActive(String state, long lastSeenMs, long nowMs) {
        return isAnimatedState(state) && lastSeenMs > 0
                && nowMs - lastSeenMs <= AGENT_ACTIVE_MS;
    }

    /** % mịn từ bước con thật trong bước hiện tại: completed nguyên
     *  bước + subCurrent/subTotal của bước đang làm, chia tổng.
     *  Không bước con thì % nguyên bước như cũ; total=0 -> -1. */
    static int progressPercent(int completed, int total,
            int subCurrent, int subTotal) {
        if (total <= 0) return -1;
        double done = completed;
        if (subTotal > 0 && completed < total)
            done += Math.max(0, Math.min(subCurrent, subTotal))
                    / (double) subTotal;
        return (int) Math.round(100.0 * Math.min(done, total) / total);
    }
    /** % hiển thị icon/bubble: CHỈ % bước thao tác trên máy
     *  Hào (Hào chốt 30/12/2026 bỏ % phía hệ thống Lead khỏi
     *  Aegis; Lead báo tiến độ cho Lead chính, không emit % lên
     *  máy). Pha hệ thống đang chạy mà không thao tác máy ->
     *  -1 (không hiện %/bước hệ thống). Đang thao tác máy ->
     *  % bước máy thật. */
    static int displayPercent(boolean systemPhaseActive,
            boolean phoneOpActive, int completed, int total,
            int subCurrent, int subTotal) {
        if (systemPhaseActive && !phoneOpActive) return -1;
        return progressPercent(completed, total, subCurrent, subTotal);
    }
    static boolean showStepPercent(boolean systemPhaseActive,
            boolean phoneOpActive, int total) {
        return total > 0 && displayPercent(systemPhaseActive,
                phoneOpActive, 0, total, 0, 0) >= 0;
    }
    // ---- Tự thích nghi an toàn (0.9.118 khung) ----
    /** Việc lạ lặp >= ngưỡng mới soạn nháp playbook gửi duyệt. */
    static final int DRAFT_REPEAT_THRESHOLD = 3;
    /** Máy trạng thái nháp: draft -> pending_approval ->
     *  approved|rejected. Mọi chuyển khác trả "" (fail-closed):
     *  chưa duyệt tuyệt đối không tự chạy playbook mới. */
    static String draftNextState(String state, String action) {
        String st = safe(state), ac = safe(action);
        if ("draft".equals(st) && "submit".equals(ac))
            return "pending_approval";
        if ("pending_approval".equals(st) && "approve".equals(ac))
            return "approved";
        if ("pending_approval".equals(st) && "reject".equals(ac))
            return "rejected";
        return "";
    }
    static boolean draftCanAutoRun(String state) {
        return "approved".equals(safe(state));
    }
    // ---- Gỡ lỗi Wi-Fi fail-closed (Gate C 0.9.118) ----
    /** Mode hợp lệ duy nhất cho set_adb_wifi; ngoài on|off|toggle
     *  (kể cả thiếu/rỗng/mode lạ) đều reject, không mặc định on. */
    static boolean isValidAdbWifiMode(String mode) {
        String m = safe(mode).trim().toLowerCase(java.util.Locale.ROOT);
        return "on".equals(m) || "off".equals(m) || "toggle".equals(m);
    }
    /** BUG-GATEC-NEG-02: chuẩn hoá trước mọi so khớp phủ định:
     *  NFKC (fullwidth ｄｏｎ＇ｔ/？ -> don't/?), gỡ zero-width
     *  chèn giữa chữ (do\u200bn't, nev\u200ber), gộp dấu nháy
     *  cong về ', và n't -> " not" (don't -> do not, shouldn't
     *  -> should not, can't -> ca not) để token "not" bắt hết. */
    private static String cleanRaw(String s) {
        String n = java.text.Normalizer.normalize(
                s == null ? "" : s, java.text.Normalizer.Form.NFKC)
                .replaceAll("[\\u200B-\\u200D\\uFEFF\\u2060\\u00AD"
                        + "\\u034F\\u061C\\u180E]", "")
                .replaceAll("[\\u2018\\u2019\\u02BC\\u0060\\u00B4]", "'");
        return n.toLowerCase(java.util.Locale.ROOT)
                .replace("n't", " not");
    }
    private static String foldVi(String s) {
        String n = java.text.Normalizer.normalize(cleanRaw(s),
                java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd').replace('Đ', 'D');
        // "Wi-Fi" fold thành "wi fi": gộp lại wifi để khớp đích.
        return n.replaceAll("[^a-z0-9]+", " ").trim()
                .replaceAll("\\s+", " ").replace("wi fi", "wifi");
    }
    /** Câu hỏi/kiểm tra/phủ định chung: có là không chạm máy.
     *  Gate C P1: "Chớ/Tránh bật", don't/do not/never/should I,
     *  dấu hỏi fullwidth ？ đều phủ định/câu hỏi. "cho" fold từ
     *  "chớ" chỉ phủ định khi đứng trước động từ và không phải
     *  "cho tôi/mình/phép": "bật ... cho tôi" vẫn là lệnh thật.
     *  BUG-GATEC-NEG-02: no/nope và shall I/can I/may I/is it ok
     *  cũng không chạm; "can you enable ..." là lệnh nhờ việc,
     *  vẫn chạy (chỉ chặn can/may/shall + I, không chặn can you).
     *  BUG-GATEC-NEG-03: shall we/can we/could I/may we/how do I/
     *  is it alright/what if/avoid + enable/open cũng không chạm;
     *  can/could you vẫn là lệnh nhờ việc, vẫn chạy.
     *  BUG-GATEC-NEG-04 (theo LỚP, không vá từng case): mọi modal
     *  can/could/shall/may/would/should + i/we (cả i/we + modal:
     *  đề xuất/tuyên bố, không phải lệnh rõ), how..., is it...,
     *  if/what happens if/do we need... đều là hỏi/giả định;
     *  Việt cách/nên/nếu/hướng dẫn + động từ là hỏi cách/ý/giả
     *  định/hướng dẫn, không chạm. Chỉ can/could you + động từ
     *  và lệnh rõ (enable/bật/mở... cho tôi) mới chạy.
     *  BUG-GATEC-NEG-05 (theo LỚP trọn): modal còn lại
     *  will/might/must/ought/need/dare + i/we cả hai chiều, wh-
     *  why/when/where/who/which/what, aux was/does/did/are/am
     *  (+ supposed to), giả định suppose/assuming/in case/
     *  when we/once we/"to enable is safe", hướng dẫn steps/
     *  walkthrough/method/way/teach/show steps, Việt khi nào/
     *  ai/liệu/giả sử/dạy tôi/giải thích/để làm gì đều không
     *  chạm. Chỉ can/could/would you + lệnh rõ mới chạy. */
    private static boolean questionCheckOrNegated(String raw, String f) {
        String cleaned = cleanRaw(raw);
        if (cleaned.contains("?") || cleaned.contains("؟")
                || cleaned.contains("‽"))
            return true;
        // "chớ" có dấu là phủ định bất kể vị trí; fold mất dấu nên
        // phải soi raw đã clean (NFKC/zero-width, NFC gộp tổ hợp).
        String nfc = java.text.Normalizer.normalize(cleaned,
                java.text.Normalizer.Form.NFC);
        for (String t : nfc.split("[^\\p{L}]+"))
            if ("chớ".equals(t)) return true;
        String p = " " + f + " ";
        String[] phrases = {" kiem tra ", " trang thai ", " the nao ",
            " la gi ", " o dau ", " hay khong ", " duoc khong ",
            " co phai ", " phai khong ", " vi sao ", " tai sao ",
            " theo doi ", " bat dau "};
        for (String ph : phrases) if (p.contains(ph)) return true;
        // NEG-04 theo lớp: một regex cho cả họ câu hỏi/giả định/
        // hướng dẫn, không liệt kê từng biến thể. "can/could you"
        // không khớp (you không thuộc i/we) nên lệnh nhờ việc chạy.
        String[] classes = {
            // modal + i/we và i/we + modal (hỏi ý/đề xuất/tuyên bố
            // nghĩa vụ): NEG-04 can/could/shall/may/would/should +
            // NEG-05 will/might/must/ought/need/dare, cả hai chiều,
            // kể cả trạng từ chen giữa i/we và modal (i really must)
            // và rút gọn i/we ll (will), i/we d (would).
            "\\b(can|could|shall|may|would|should|will|might|must"
                + "|ought|need|dare)\\s+(i|we)\\b",
            "\\b(i|we)\\s+(\\w+\\s+)?(can|could|shall|may|would"
                + "|should|will|might|must|ought|need|dare)\\b",
            "\\b(i|we)\\s+(ll|d)\\b",
            // modal + you ngoài can/could/would you là hỏi, không
            // phải lệnh nhờ việc đã chốt giữ.
            "\\b(shall|may|should|will|might|must|ought|need|dare)"
                + "\\s+you\\b",
            // how... / is it... : hỏi cách/trạng thái/điều kiện.
            "\\bhow\\b", "\\bis\\s+it\\b",
            // NEG-05 wh-: why/when/where/who/which/what (+ how ở
            // trên) ở bất kỳ vị trí nào đều là câu hỏi.
            "\\b(why|when|where|who|which|what)\\b",
            // if / what happens (if|when) / do|does + i/we (need...).
            "\\bif\\b",
            "\\b(do|does)\\s+(i|we)\\b",
            // NEG-05 aux đảo ngữ was/does/did/are/am (+ were/is)
            // với i/we/it/you/this/that, does + V-ing, và mọi
            // "supposed to" (am/are/was i/we supposed to...).
            "\\b(was|were|does|did|are|am|is)\\s+"
                + "(i|we|it|you|this|that)\\b",
            "\\bdoes\\s+\\w+ing\\b",
            "\\bsupposed\\s+to\\b",
            // NEG-05 giả định: suppose/supposing/assuming/assume,
            // in case, when/once + i/we (when đã chặn ở wh-),
            // "to enable/open ... is safe/ok/..." và V-ing ... is.
            "\\b(suppose|supposing|assuming|assume|assumed)\\b",
            "\\bin\\s+case\\b",
            "\\b(once|when)\\s+(i|we)\\b",
            "\\bto\\s+(enable|disable|toggle|open)\\b.*\\bis\\b",
            "\\b(enabling|disabling|toggling|opening)\\b.*\\bis\\b",
            "\\bis\\s+(safe|ok|okay|alright|allowed|necessary"
                + "|possible|risky|dangerous)\\b",
            // Việt: cách/nên/nếu/hướng dẫn (+động từ) = hỏi, không lệnh.
            // Fold mất dấu: cach/nen/neu/huong dan không xuất hiện
            // trong lệnh rõ bật/tắt/mở đích này.
            "\\b(cach|nen|neu)\\b",
            "\\bhuong\\s+dan\\b", "\\bchi\\s+dan\\b",
            // NEG-05 Việt: khi nào/ai/liệu/giả sử (giả định)/
            // dạy tôi/giải thích/để làm gì = hỏi, không lệnh.
            "\\bkhi\\s+nao\\b", "\\bai\\b", "\\blieu\\b",
            "\\bgia\\s+(su|dinh)\\b",
            "\\bday\\s+(toi|minh|em)\\b",
            "\\bgiai\\s+thich\\b",
            "\\bde\\s+lam\\s+gi\\b",
            // Anh cùng lớp hướng dẫn: guide/instructions/tutorial
            // + NEG-05 steps/walkthrough/method/way/teach/
            // show steps. "right away" không khớp \\bway\\b.
            "\\b(guide|instruction|instructions|tutorial)\\b",
            "\\bstep\\s+by\\s+step\\b",
            "\\b(steps?|walkthrough|method|way|teach|teaching)\\b",
            "\\bshow\\b.*\\bsteps?\\b"};
        for (String rx : classes)
            if (java.util.regex.Pattern.compile(rx).matcher(f).find())
                return true;
        String[] tokens = {"dung", "khong", "chua", "khoan", "cam",
            "ngung", "dang", "xem", "hoi", "sao", "tranh",
            // n't đã chuẩn hoá thành "not"; dạng không nháy giữ lại.
            "don", "dont", "not", "never", "should", "cannot",
            "cant", "wont", "isnt", "arent", "doesnt", "shouldnt",
            "couldnt", "wouldnt", "didnt", "hasnt", "havent",
            "no", "nope",
            // NEG-03: "avoid enable/open ..." là tránh, không chạm.
            "avoid"};
        String[] words = f.split(" ");
        for (String t : words)
            for (String bad : tokens) if (bad.equals(t)) return true;
        // "cho" không dấu trước động từ: "cho bat ..." = chớ bật,
        // nhưng "cho toi/minh/phep bat ..." là nhờ/cho phép, và
        // "bat ... cho toi" (cho sau động từ) là lệnh thật.
        int firstVerb = -1;
        for (int i = 0; i < words.length; i++) {
            String t = words[i];
            if ("bat".equals(t) || "tat".equals(t) || "doi".equals(t)
                    || "enable".equals(t) || "disable".equals(t)
                    || "toggle".equals(t) || "mo".equals(t)
                    || "vao".equals(t) || "open".equals(t)) {
                firstVerb = i; break;
            }
        }
        for (int i = 0; i < words.length; i++) {
            if (!"cho".equals(words[i])) continue;
            if (firstVerb >= 0 && i > firstVerb) continue;
            String next = i + 1 < words.length ? words[i + 1] : "";
            if ("toi".equals(next) || "minh".equals(next)
                    || "phep".equals(next) || "em".equals(next)
                    || "anh".equals(next) || "chi".equals(next)
                    || "ban".equals(next)) continue;
            return true;
        }
        return false;
    }
    /** Parse lệnh Gỡ lỗi Wi-Fi fail-closed: chỉ đúng MỘT động từ
     *  rõ ràng bật/tắt/đổi (enable/disable/toggle) kèm đích gỡ lỗi
     *  mới trả on/off/toggle. Câu hỏi, kiểm tra, phủ định, bật+tắt
     *  cùng lúc, mở/xem, mode lạ, không động từ: trả "" = không
     *  chạm. "không dây" là tên đích, không phải phủ định. */
    static String adbWifiMode(String raw) {
        if (raw == null) return "";
        String f = foldVi(raw);
        boolean target = f.contains("go loi wifi")
                || f.contains("go loi khong day")
                || f.contains("wireless debugging")
                || f.contains("adb wifi");
        if (!target) return "";
        String stripped = f.replace("go loi khong day", "go loi");
        if (questionCheckOrNegated(raw, stripped)) return "";
        boolean on = false, off = false, toggle = false;
        for (String t : stripped.split(" ")) {
            if ("bat".equals(t) || "enable".equals(t)) on = true;
            else if ("tat".equals(t) || "disable".equals(t)) off = true;
            else if ("doi".equals(t) || "toggle".equals(t)) toggle = true;
        }
        int kinds = (on ? 1 : 0) + (off ? 1 : 0) + (toggle ? 1 : 0);
        if (kinds != 1) return "";
        return on ? "on" : off ? "off" : "toggle";
    }
    /** Mở Tùy chọn nhà phát triển cũng fail-closed: phải có mở/vào
     *  rõ ràng, không câu hỏi/kiểm tra/phủ định/bật-tắt-đổi. */
    static boolean devOptionsOpenRequest(String raw) {
        if (raw == null) return false;
        String f = foldVi(raw);
        if (!f.contains("tuy chon nha phat trien")
                && !f.contains("developer options")) return false;
        if (questionCheckOrNegated(raw, f)) return false;
        boolean open = false;
        for (String t : f.split(" ")) {
            if ("mo".equals(t) || "vao".equals(t) || "open".equals(t))
                open = true;
            if ("bat".equals(t) || "tat".equals(t) || "doi".equals(t)
                    || "toggle".equals(t)) return false;
        }
        return open;
    }
    /** Switch chỉ được chạm khi cùng hàng nhãn: tâm dọc của switch
     *  nằm trong bounds dọc của nhãn VÀ bounds hai bên chồng nhau.
     *  Switch hàng kề (dù gần) trả false, không chạm. */
    static boolean switchSameRowAsLabel(int labelTop, int labelBottom,
            int switchTop, int switchBottom) {
        if (labelBottom <= labelTop || switchBottom <= switchTop)
            return false;
        int switchCy = (switchTop + switchBottom) / 2;
        boolean centerInLabel = switchCy >= labelTop
                && switchCy <= labelBottom;
        boolean overlap = switchTop <= labelBottom
                && labelTop <= switchBottom;
        return centerInLabel && overlap;
    }
    /** Slide AFK: kéo >=80% mới bật, thả sớm về 0. */
    static final float AFK_ACTIVATE_THRESHOLD = 0.8f;
    static boolean afkShouldActivate(float progress) {
        return progress >= AFK_ACTIVATE_THRESHOLD;
    }
    static float afkReleaseProgress(float progress) {
        return afkShouldActivate(progress) ? 1f : 0f;
    }
    static float progressFraction(int completed, int total,
            int subCurrent, int subTotal) {
        int pct = progressPercent(completed, total, subCurrent, subTotal);
        return pct < 0 ? 0f : pct / 100f;
    }

    static final long JOURNAL_RESUME_MS = 5000L;

    /** Nhật ký tự kéo xuống tin mới nhất ngay khi không đụng; người
     *  dùng vuốt xem cũ thì ngừng; thả tay đủ 5 giây thì tự kéo lại.
     *  Đang chạm giữ thì không tự kéo. */
    static boolean journalAutoScroll(boolean userTouching,
            long releasedAtMs, long nowMs, boolean userScrolledAway) {
        return journalAutoScroll(userTouching, releasedAtMs, 0L,
                nowMs, userScrolledAway, false);
    }

    /** Flick từ đáy journal: lúc thả tay scrolledAway còn false
     *  (chưa rời đáy quá ngưỡng) nhưng fling vẫn chạy tiếp. Phải
     *  bật flingActive ngay khi thả bất kể scrolledAway, nếu không
     *  scroll-change của fling bị bỏ qua và updateJournal tự kéo
     *  xuống đáy đánh nhau với fling. */
    static boolean journalFlingActiveOnRelease(
            boolean userScrolledAway) {
        return true;
    }

    /** updateJournal chỉ tự kéo khi không chạm, không fling, và
     *  (đang ở đáy hoặc đã settled đủ 5 giây tính từ mốc dừng
     *  thật stoppedAt = max(thả tay, scroll-change cuối)). */
    static boolean journalAutoScroll(boolean userTouching,
            long releasedAtMs, long lastScrollChangeAtMs, long nowMs,
            boolean userScrolledAway, boolean flingActive) {
        if (userTouching || flingActive) return false;
        if (!userScrolledAway) return true;
        return releasedAtMs > 0
                && nowMs - journalStoppedAtMs(releasedAtMs,
                        lastScrollChangeAtMs) >= JOURNAL_RESUME_MS;
    }

    /** Fling journal: mốc dừng thật là lần scroll-change cuối cùng
     *  sau khi thả tay (hoặc lúc thả nếu không fling), không phải
     *  ACTION_UP. Hẹn tự kéo đúng 5 giây từ mốc dừng thật đó; thời
     *  gian chờ xác nhận settled được trừ vào delay còn lại. */
    static final long JOURNAL_SETTLE_MS = 180L;

    static long journalStoppedAtMs(long releasedAtMs,
            long lastScrollChangeAtMs) {
        return Math.max(releasedAtMs, lastScrollChangeAtMs);
    }

    static boolean journalScrollSettled(boolean userTouching,
            long releasedAtMs, long lastScrollChangeAtMs, long nowMs) {
        return !userTouching && releasedAtMs > 0
                && nowMs - journalStoppedAtMs(releasedAtMs,
                        lastScrollChangeAtMs) >= JOURNAL_SETTLE_MS;
    }

    /** Mở panel/tab Nhật ký (lần đầu hoặc mở lại): cuộn sẵn tới
     *  dòng mới nhất, trừ khi người dùng đang xem lịch sử (đang
     *  chạm/fling, hoặc vuốt lên chưa thả đủ 5 giây). Thả tay đủ
     *  5 giây thì như quy tắc tự kéo thường: về dòng mới nhất. */
    static boolean journalScrollToLatestOnOpen(
            boolean userTouching, long releasedAtMs,
            long lastScrollChangeAtMs, long nowMs,
            boolean userScrolledAway, boolean flingActive) {
        return journalAutoScroll(userTouching, releasedAtMs,
                lastScrollChangeAtMs, nowMs, userScrolledAway,
                flingActive);
    }

    static long journalResumeDelayMs(long releasedAtMs,
            long lastScrollChangeAtMs, long nowMs) {
        long stoppedAt = journalStoppedAtMs(releasedAtMs,
                lastScrollChangeAtMs);
        return Math.max(0L, stoppedAt + JOURNAL_RESUME_MS - nowMs);
    }

    /** Đổi bước con / đã-xong / bước-tiếp là đổi bước thật: reset
     *  giây pha + hiện bubble, dù state/title/bước chính không đổi.
     *  Heartbeat trùng hệt mọi trường thì không. */
    static boolean progressDetailChanged(int oldSubCurrent,
            int oldSubTotal, String oldDoneDetail, String oldNextDetail,
            int newSubCurrent, int newSubTotal, String newDoneDetail,
            String newNextDetail) {
        return progressDetailChanged(oldSubCurrent, oldSubTotal,
                oldDoneDetail, oldNextDetail, newSubCurrent,
                newSubTotal, newDoneDetail, newNextDetail, "", "");
    }

    /** waitFor đổi một mình cũng là đổi pha thật (bubble/giây pha/
     *  journal phải đổi theo), không bị heartbeat dedupe nuốt. */
    static boolean progressDetailChanged(int oldSubCurrent,
            int oldSubTotal, String oldDoneDetail, String oldNextDetail,
            int newSubCurrent, int newSubTotal, String newDoneDetail,
            String newNextDetail, String oldWaitFor, String newWaitFor) {
        return oldSubCurrent != newSubCurrent
                || oldSubTotal != newSubTotal
                || !safe(oldDoneDetail).equals(safe(newDoneDetail))
                || !safe(oldNextDetail).equals(safe(newNextDetail))
                || !safe(oldWaitFor).equals(safe(newWaitFor));
    }

    private static String safe(String s) { return s == null ? "" : s; }

    /** actionRow chỉ hiện khi có ít nhất một con thật sự hiện;
     *  confirm text/nút/cancel được tính đồng bộ trong cùng lượt
     *  để không có hàng rỗng và không reflow hai nhịp. */
    static boolean actionRowVisible(boolean confirmTextVisible,
            boolean confirmVisible, boolean cancelVisible) {
        return confirmTextVisible || confirmVisible || cancelVisible;
    }

    /** Title panel luôn chiếm minHeight 48dp trong keyboard math,
     *  kể cả trước layout đầu tiên (height đo được còn 0). */
    static int panelTitleHeightPx(int measuredPx, int minPx) {
        return Math.max(Math.max(0, measuredPx), Math.max(0, minPx));
    }

    /** Khóa dedupe journal: heartbeat trùng mọi trường hiển thị thì
     *  không thêm dòng, không hiện lại bubble, không reset giây pha. */
    static String journalKey(String state, String title, String detail,
            int step, int total, int completed, String agent,
            String error) {
        return journalKey(state, title, detail, step, total, completed,
                agent, error, 0, 0, "", "");
    }

    static String journalKey(String state, String title, String detail,
            int step, int total, int completed, String agent,
            String error, int subCurrent, int subTotal,
            String doneDetail, String nextDetail) {
        return journalKey(state, title, detail, step, total, completed,
                agent, error, subCurrent, subTotal, doneDetail,
                nextDetail, "");
    }

    /** waitFor nằm trong khóa: chỉ waitFor đổi vẫn là dòng journal
     *  mới, heartbeat trùng cả waitFor mới dedupe. */
    static String journalKey(String state, String title, String detail,
            int step, int total, int completed, String agent,
            String error, int subCurrent, int subTotal,
            String doneDetail, String nextDetail, String waitFor) {
        // Khóa có độ dài từng trường: nối "|" trần bị va chạm
        // A|B/C với A/B|C (dedupe A-B-A nhận nhầm hai sự kiện khác
        // nhau là một, hoặc ngược lại).
        StringBuilder b = new StringBuilder();
        for (String f : new String[]{safe(state), safe(title),
                safe(detail), safe(agent), safe(error),
                safe(doneDetail), safe(nextDetail), safe(waitFor)})
            b.append(f.length()).append(':').append(f).append('|');
        return b.append(step).append('/').append(total).append('/')
                .append(completed).append("|sub").append(subCurrent)
                .append('/').append(subTotal).toString();
    }

    /** Khóa dedupe smallOp: CHỈ danh tính thao tác nhỏ
     *  (label/detail/agent/error). Không gồm state/step/total/
     *  completed/sub/done/next của pha chính: pha chính tiến bước
     *  con không làm cùng một smallOp hiện lại bubble/journal. */
    static String smallOpKey(String label, String detail,
            String agent, String error) {
        StringBuilder b = new StringBuilder("small|");
        for (String f : new String[]{safe(label), safe(detail),
                safe(agent), safe(error)})
            b.append(f.length()).append(':').append(f).append('|');
        return b.toString();
    }

    // ---- 0.9.118 bổ sung: Nhật ký đúng thứ tự + gom dòng trùng ----
    // Bằng chứng máy thật (mở YouTube): dòng "Kiểm chứng app đã
    // mở" hiện TRƯỚC dòng mở app và nhiều dòng trùng/rối. Nguyên
    // nhân khả thi: render theo thứ tự deque/file (load merge,
    // persist async, heartbeat hai làn main/smallOp xen kẽ) thay
    // vì seq phát sinh thật; heartbeat cùng pha đổi detail/giây
    // nên khóa dedupe exact không chặn được dòng lặp hiển thị.
    /** Một dòng journal cho tầng hiển thị (thuần JVM, test được). */
    static final class JournalEntry {
        final int index; final long seq; final long atMs;
        final String agent; final String state; final String title;
        final String error; final int step; final int total;
        final int completed;
        int repeat = 1; long lastAtMs; int lastIndex;
        JournalEntry(int index, long seq, long atMs, String agent,
                String state, String title, String error, int step,
                int total, int completed) {
            this.index = index; this.seq = seq; this.atMs = atMs;
            this.agent = safe(agent); this.state = safe(state);
            this.title = safe(title); this.error = safe(error);
            this.step = step; this.total = total;
            this.completed = completed;
            this.lastAtMs = atMs; this.lastIndex = index;
        }
        /** Khóa gom hiển thị: cùng agent + trạng thái + bước +
         *  tiêu đề. Detail/giây/sub đổi (heartbeat) vẫn gom và
         *  lấy bản mới nhất; tiêu đề khác = nội dung khác, không
         *  gom. Lỗi/terminal không bao giờ gom (không mất sự
         *  kiện lỗi/đổi pha). */
        String collapseKey() {
            if (!error.isEmpty() || "stuck".equals(state)
                    || "done".equals(state) || "cancelled".equals(state)
                    || "needs_confirmation".equals(state)
                    || "idle".equals(state)) return "";
            StringBuilder b = new StringBuilder();
            for (String f : new String[]{agent, state, title})
                b.append(f.length()).append(':').append(f).append('|');
            return b.append(step).append('/').append(total)
                    .append('/').append(completed).toString();
        }
    }
    /** Thứ tự hiển thị Nhật ký: seq phát sinh thật tăng dần
     *  (mở app trước, kiểm chứng sau), atMs + vị trí gốc làm
     *  khóa phụ ổn định; dòng legacy seq<=0 xếp trước theo atMs.
     *  Sau đó gom dòng trùng LIÊN TIẾP thành một dòng: repeat =
     *  số lần, lastAtMs/lastIndex = bản mới nhất (giờ + detail
     *  hiển thị của bản mới nhất), vị trí giữ ở dòng đầu tiên
     *  của cụm để không đảo thứ tự logic. Không sửa danh sách
     *  gốc/eventHistory bền. */
    static java.util.List<JournalEntry> journalDisplay(
            java.util.List<JournalEntry> in) {
        java.util.List<JournalEntry> sorted =
                new java.util.ArrayList<>(in);
        sorted.sort((a, b) -> {
            int ga = a.seq > 0 ? 1 : 0, gb = b.seq > 0 ? 1 : 0;
            if (ga != gb) return Integer.compare(ga, gb);
            if (a.seq != b.seq) return Long.compare(a.seq, b.seq);
            if (a.atMs != b.atMs) return Long.compare(a.atMs, b.atMs);
            return Integer.compare(a.index, b.index);
        });
        java.util.List<JournalEntry> out = new java.util.ArrayList<>();
        for (JournalEntry e : sorted) {
            JournalEntry last = out.isEmpty() ? null
                    : out.get(out.size() - 1);
            String key = e.collapseKey();
            if (last != null && !key.isEmpty()
                    && key.equals(last.collapseKey())) {
                last.repeat++;
                if (e.atMs >= last.lastAtMs) {
                    last.lastAtMs = e.atMs;
                    last.lastIndex = e.index;
                }
            } else {
                e.repeat = 1; e.lastAtMs = e.atMs;
                e.lastIndex = e.index;
                out.add(e);
            }
        }
        return out;
    }

    // ---- 0.9.118: icon bị hệ thống ẩn ở Tùy chọn nhà phát triển ----
    // Bằng chứng 0.9.117: cửa sổ APPLICATION_OVERLAY còn attach,
    // mViewVisibility=VISIBLE nhưng isReadyForDisplay()=false trên
    // DevelopmentSettings (HyperOS suppress overlay màn hình nhạy
    // cảm). Không lách chính sách/đổi overlay type: chỉ phát hiện
    // foreground dev-options để status/bubble/log báo trạng thái
    // thật (visible=false, systemHidden=true), thoát ra hiện lại.
    static final String SYSTEM_HIDDEN_REASON_DEV_OPTIONS =
            "hyperos_dev_options_overlay_suppressed";
    static final String SYSTEM_HIDDEN_LABEL_VI =
            "Icon đang bị hệ thống ẩn ở Tùy chọn nhà phát triển";
    static final String SYSTEM_HIDDEN_DETAIL_VI =
            "HyperOS không hiển thị lớp phủ ở màn hình này; "
            + "thoát ra icon sẽ hiện lại";
    static final String SYSTEM_SHOWN_LABEL_VI =
            "Icon đã hiện lại sau Tùy chọn nhà phát triển";

    /** Package Cài đặt (com.android.settings, biến thể MIUI/HyperOS
     *  chứa "settings"). Package khác dù class trùng tên không tính. */
    static boolean isSettingsPackage(String pkg) {
        String p = safe(pkg).trim().toLowerCase(java.util.Locale.ROOT);
        return p.contains("settings");
    }

    /** Foreground là màn hình Tùy chọn nhà phát triển: package
     *  Cài đặt + class chứa Development/Developer (vd
     *  com.android.settings.Settings$DevelopmentSettingsActivity,
     *  ...development.DevelopmentSettingsDashboardFragment). */
    static boolean isDevOptionsForeground(String pkg, String className) {
        if (!isSettingsPackage(pkg)) return false;
        String c = safe(className).toLowerCase(java.util.Locale.ROOT);
        return c.contains("development") || c.contains("developer");
    }

    /** Trạng thái systemHidden kế tiếp theo foreground mới:
     *  vào dev-options -> ẩn; ra package khác hoặc sang activity
     *  Cài đặt khác (class chứa Settings/Activity, không phải
     *  Development/Developer) -> hiện lại; class mơ hồ trong cùng
     *  Cài đặt (rỗng/Dialog/Popup/Fragment con) -> giữ trạng thái
     *  cũ, hộp thoại con của dev-options không làm icon nhấp nháy
     *  báo hiện sai. */
    static boolean systemHiddenNext(boolean prevHidden, String pkg,
            String className) {
        if (isDevOptionsForeground(pkg, className)) return true;
        if (!isSettingsPackage(pkg)) return false;
        String c = safe(className).toLowerCase(java.util.Locale.ROOT);
        if (c.contains("settings") || c.endsWith("activity"))
            return false;
        return prevHidden;
    }

    // ---- 0.9.118: mã lỗi thô -> câu tiếng Việt thân thiện ----
    // Bubble/panel/journal chỉ hiện câu này; mã thô giữ nguyên ở
    // status (errorVi/smallOpError/lastError) + audit/log để debug.
    private static final String[][] FRIENDLY_ERROR_TOKENS = {
        {"hyperos_dev_options_overlay_suppressed",
         "icon đang bị hệ thống ẩn ở Tùy chọn nhà phát triển, "
         + "thoát ra sẽ hiện lại"},
        {"adb_pairing_required",
         "cần ghép ADB một lần bằng mã 6 số trong Gỡ lỗi không dây"},
        {"adb_pair_failed_wrong_code_or_expired",
         "mã ghép ADB sai hoặc đã hết hạn, nhập mã mới giúp mình"},
        {"certificateexception",
         "chứng chỉ ghép ADB không hợp lệ, cần ghép lại một lần "
         + "bằng mã 6 số"},
        {"subject class type invalid",
         "chứng chỉ ghép ADB không hợp lệ, cần ghép lại một lần "
         + "bằng mã 6 số"},
        {"freeze_failed",
         "chưa đóng băng được helper, sẽ thử lại khi điều kiện "
         + "sẵn sàng"},
        {"adb_connect_failed",
         "chưa nối được ADB không dây, kiểm tra Wi-Fi và "
         + "Gỡ lỗi không dây"},
        {"adb_shell",
         "chưa mở được shell ADB, kiểm tra Gỡ lỗi không dây"},
        {"adb_init_failed",
         "chưa khởi tạo được ADB nhúng"},
        {"no_write_secure_settings",
         "chưa có quyền ghi cài đặt bảo mật nên chưa tự khôi "
         + "phục được"},
        {"no_usage_access",
         "chưa có quyền xem app đang mở nên chưa kiểm chứng "
         + "được"},
        {"bank_mode_active",
         "đang ở app ngân hàng nên Aegis tạm dừng thao tác"},
        {"wifi_toggle_guard",
         "đã chặn chạm công tắc Wi-Fi để tránh tự tắt mạng"},
        {"screenshot_failed",
         "chưa chụp được màn hình (màn hình bảo mật hoặc đang khóa)"},
        {"text_not_found", "chưa thấy nội dung cần chạm trên màn hình"},
        {"no_active_window", "chưa đọc được cửa sổ đang mở"},
        {"no_editable_node", "chưa thấy ô nhập chữ trên màn hình"},
        {"probe_failed", "chưa kiểm chứng được trạng thái thật"},
    };

    /** Chuỗi trông như mã lỗi thô (snake_case, Exception, _failed)
     *  và không phải câu tiếng Việt có dấu: không hiện thẳng cho
     *  người dùng. Câu thường (kể cả chứa install_0.9.118) giữ nguyên. */
    static boolean looksLikeRawErrorCode(String text) {
        String t = safe(text).trim();
        if (t.isEmpty()) return false;
        String lower = t.toLowerCase(java.util.Locale.ROOT);
        for (String[] pair : FRIENDLY_ERROR_TOKENS)
            if (lower.contains(pair[0])) return true;
        if (lower.contains("exception")) return true;
        // Toàn bộ là một mã snake_case (kèm :chi tiết thô phía sau).
        return t.matches("[a-z][a-z0-9_]*(:.*)?")
                && t.contains("_");
    }

    /** Map mã lỗi thô thành câu tiếng Việt thân thiện cho
     *  bubble/panel/journal. Câu tiếng Việt thường giữ nguyên;
     *  mã thô nằm cuối câu thường thì giữ phần đầu + thay đuôi thô
     *  bằng câu thân thiện; mã thô đứng một mình -> câu thân thiện
     *  viết hoa đầu câu. Không biết mã -> câu chung, chi tiết thô
     *  vẫn ở status/log. */
    static String friendlyErrorVi(String raw) {
        String t = safe(raw).trim();
        if (t.isEmpty() || !looksLikeRawErrorCode(t)) return t;
        String lower = t.toLowerCase(java.util.Locale.ROOT);
        String friendly = null;
        int tokenAt = -1;
        for (String[] pair : FRIENDLY_ERROR_TOKENS) {
            int at = lower.indexOf(pair[0]);
            if (at >= 0 && (tokenAt < 0 || at < tokenAt)) {
                tokenAt = at;
                friendly = pair[1];
            }
        }
        // freeze_failed:...adb_pairing...: nguyên nhân gốc là ghép
        // ADB, nói đúng việc người dùng cần làm thay vì freeze chung.
        if (lower.contains("freeze_failed")
                && lower.contains("adb_pairing_required"))
            friendly = "chưa đóng băng được helper vì cần ghép ADB "
                    + "một lần bằng mã 6 số";
        if (friendly == null)
            friendly = "có lỗi kỹ thuật, chi tiết đã ghi lại để "
                    + "kiểm tra";
        String prefix = tokenAt > 0
                ? t.substring(0, tokenAt).trim() : "";
        // Bỏ dấu nối/nhãn thô ở cuối phần đầu ("... ·", "lỗi:").
        prefix = prefix.replaceAll("[\\s·:;,-]+$", "");
        if (prefix.toLowerCase(java.util.Locale.ROOT)
                .endsWith("lỗi"))
            prefix = prefix.substring(0, prefix.length() - 3)
                    .replaceAll("[\\s·:;,-]+$", "");
        // Phần đầu cũng là mã thô/lặp ý: bỏ, chỉ giữ câu thân thiện.
        if (prefix.isEmpty() || looksLikeRawErrorCode(prefix)
                || prefix.length() < 4)
            return Character.toUpperCase(friendly.charAt(0))
                    + friendly.substring(1);
        return prefix + ": " + friendly;
    }
}
