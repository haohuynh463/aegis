package vn.hao.phonecontrol;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.widget.ScrollView;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** Nút tròn nổi nhập yêu cầu (Hào chốt 29/12/2026): hiện trên app khác khi
 *  AI bật, kéo được, bấm sổ khung nhập text, gửi xong thu lại, trạng thái
 *  đang làm/xong/kẹt hiện trên nút. Lớp phủ Trợ năng, không cần quyền riêng. */
public final class FloatingButton {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static View root;
    private static FrameLayout circle;
    private static AfkSlideView idleButton;
    private static Button cancelButton;
    private static Button confirmButton;
    private static LinearLayout choiceRow;
    private static String choiceCardId = "";
    private static LinearLayout actionRow;
    private static TextView bubbleArrow;
    private static Context appContext;
    private static volatile boolean cancelDesiredVisible = false;
    private static volatile long cancelVisibilityGeneration = 0;
    private static final long CANCEL_VISIBILITY_DEBOUNCE_MS = 0;
    private static TextView badge;
    private static LinearLayout panel;
    private static LinearLayout detailBubble;
    private static ScrollView bubbleScroll;
    private static LinearLayout bubbleRoot;
    private static volatile boolean iconDragging = false;
    private static LinearLayout topRowView;
    private static View panelDivider;
    private static FrameLayout inputRowView;
    private static WindowManager.LayoutParams bubbleParams;
    private static volatile String dockSide = "right";
    private static volatile int savedIconY = -1;
    private static volatile boolean bubbleAutoHidden = false;
    private static volatile long bubbleShownAtMs = 0;
    private static volatile long bubbleHideAtMs = 0;
    private static volatile long bubbleGeneration = 0;
    private static final long BUBBLE_SHOW_MS = 3500;
    private static final long BUBBLE_FADE_MS = 600;
    // Thời gian hiện bubble của lần hiện hiện tại: done 4,5s giữ
    // rõ kết quả, pha thường 3,5s (AegisLogic.bubbleShowMsForState).
    private static volatile long bubbleShowMs = BUBBLE_SHOW_MS;
    private static final long SINGLE_TAP_DELAY_MS = 320;
    private static Runnable pendingSingleTap;
    private static TextView detailTitle;
    private static TextView detailText;
    private static TextView detailMeta;
    private static EditText input;
    private static TextView status;
    private static LinearLayout statusCard;
    private static TextView journalView;
    private static ScrollView journalScroll;
    private static TextView helperView;
    private static LinearLayout helperList;
    private static ScrollView helperScroll;
    private static TextView confirmText;
    private static ScrollView confirmScroll;
    private static TextView panelTitle;
    private static LinearLayout pageTabs;
    private static int panelTitleNaturalH = 0;
    private static int pageTabsNaturalH = 0;
    private static volatile String confirmInFlightId = "";
    private static FrameLayout panelPageFrame;
    private static Button journalTab;
    private static Button helperTab;
    private static Button agentsTab;
    private static LinearLayout agentsList;
    private static ScrollView agentsScroll;
    private static volatile String panelPage = "journal"; // journal|helper|agents
    // Panel xem lúc AI thao tác: co gọn tự động khi phoneOp, kéo tiêu
    // đề di chuyển, chạm tiêu đề thu nhỏ/mở; ngoài panel cảm ứng
    // xuyên qua (cửa sổ chỉ bằng panel + NOT_TOUCH_MODAL), mở panel
    // không cướp focus/bàn phím trừ khi chạm ô nhập.
    private static volatile boolean panelCompact = false;
    private static volatile boolean panelAutoCompact = false;
    private static volatile boolean panelInputFocused = false;
    // Vị trí panel người dùng đã kéo: compact/expand chỉ clamp vào
    // màn hình, không snap về dock làm mất chỗ đã kéo.
    private static volatile boolean panelUserPositioned = false;
    private static volatile int panelUserX = 0;
    private static volatile int panelUserY = 0;
    // Nhật ký tự kéo: không đụng -> tin mới kéo xuống ngay; vuốt xem
    // cũ -> ngừng; thả tay 5 giây -> tự kéo xuống lại.
    private static volatile boolean journalUserTouching = false;
    private static volatile boolean journalScrolledAway = false;
    private static volatile long journalReleasedAtMs = 0;
    private static volatile long journalLastScrollChangeAtMs = 0;
    private static volatile boolean journalFlingActive = false;
    private static final Runnable journalResumeScroll = () -> {
        long now = System.currentTimeMillis();
        if (journalScroll != null && AegisLogic.journalAutoScroll(
                journalUserTouching, journalReleasedAtMs,
                journalLastScrollChangeAtMs, now,
                journalScrolledAway, journalFlingActive)) {
            journalScrolledAway = false;
            journalFlingActive = false;
            journalReleasedAtMs = 0;
            journalScroll.fullScroll(View.FOCUS_DOWN);
        } else if (journalScrolledAway && !journalUserTouching
                && !journalFlingActive && journalReleasedAtMs > 0) {
            // Chưa đủ 5 giây từ mốc dừng thật: hẹn lại phần còn lại,
            // không tự kéo sớm.
            scheduleJournalResume(Math.max(1L,
                    AegisLogic.journalResumeDelayMs(
                            journalReleasedAtMs,
                            journalLastScrollChangeAtMs, now)));
        }
    };
    /** Fling dừng thật (không scroll-change nữa) mới bắt đầu đếm
     *  5 giây tự kéo; delay còn lại trừ thời gian chờ settled.
     *  Flick từ đáy: settled vẫn phải chạy kể cả khi chưa rời đáy
     *  để tắt flingActive, không kẹt chặn tự kéo mãi. */
    private static final Runnable journalScrollSettled = () -> {
        long now = System.currentTimeMillis();
        if (journalUserTouching) return;
        if (!AegisLogic.journalScrollSettled(journalUserTouching,
                journalReleasedAtMs, journalLastScrollChangeAtMs, now)) {
            scheduleJournalSettledCheck();
            return;
        }
        journalFlingActive = false;
        main.removeCallbacks(journalResumeScroll);
        if (journalScrolledAway) {
            journalReleasedAtMs = AegisLogic.journalStoppedAtMs(
                    journalReleasedAtMs, journalLastScrollChangeAtMs);
            main.postDelayed(journalResumeScroll,
                    AegisLogic.journalResumeDelayMs(journalReleasedAtMs,
                            journalLastScrollChangeAtMs, now));
        } else {
            // Dừng ở đáy (tap/flick quay về đáy): mở lại tự kéo ngay.
            journalReleasedAtMs = 0;
            journalLastScrollChangeAtMs = 0;
        }
    };
    private static volatile String helperPanelText = "";
    private static volatile org.json.JSONArray helperPanelRows = new org.json.JSONArray();
    private static volatile long helperPanelUpdatedAtMs = 0;
    private static final Runnable helperPanelRefresh = new Runnable() {
        @Override public void run() {
            if (!expanded) return;
            if ("helper".equals(panelPage)) refreshHelperPanel();
            main.postDelayed(this, 2000);
        }
    };
    // Tick 1 giây CHỈ khi panel mở + đang xem tab Danh sách AI:
    // giây pha/tổng chạy thật, agent mất tín hiệu tự chuyển mục
    // Đang off không cần đóng/mở panel; đóng panel/đổi tab dừng
    // tick (tiết kiệm pin). Event progress render ngay qua
    // noteAgentProgress, không chờ tick.
    private static final Runnable agentsTick = new Runnable() {
        @Override public void run() {
            if (!expanded || !"agents".equals(panelPage)) return;
            renderAgentCards();
            main.postDelayed(this, 1000);
        }
    };
    private static void restartAgentsTick() {
        main.removeCallbacks(agentsTick);
        if (expanded && "agents".equals(panelPage))
            main.postDelayed(agentsTick, 1000);
    }
    private static volatile int imeBottomPx = 0;
    private static TextView statusIcon;
    private static TextView statusElapsed;
    private static WindowManager.LayoutParams params;
    private static volatile int overlayType = 0;
    private static volatile boolean overlayPermission = false;
    private static volatile String lastAttachError = "";
    private static volatile int attachCount = 0;
    // Root cũ gỡ không hết (WindowManager owner đổi): giữ tham chiếu
    // mồ côi, attach mới phải gỡ xong mới được tạo icon thứ hai.
    private static View orphanRoot = null;
    private static volatile int detachCount = 0;
    private static volatile int hideForCommandCount = 0;
    private static volatile int captureHideDepth = 0;
    private static volatile long hiddenSinceMs = 0;
    private static volatile int watchdogRecoveries = 0;
    // Tách pha hệ thống (icon) khỏi thao tác nhỏ (hộp thoại/nhật ký):
    // leadProgress đặt pha lớn; lệnh từ xa nhỏ chỉ ghi smallOp, không đổi
    // pha icon, không phát done giữa quy trình (Hào chốt 29/12/2026).
    private static volatile boolean systemPhaseActive = false;
    private static volatile String systemPhaseState = "";
    private static volatile String systemPhaseTitle = "";
    private static volatile String systemPhaseDoneDetail = "";
    private static volatile String systemPhaseNextDetail = "";
    private static volatile int executionSubCurrent = 0;
    private static volatile int executionSubTotal = 0;
    // Đổi sub/done/next trong leadProgress: ép setStateInternal coi
    // là đổi bước (reset giây pha + hiện bubble) dù title/step giữ.
    private static volatile boolean pendingProgressDetailChanged = false;
    // Pha Lead/hệ thống trên icon chính: Nghiên cứu/Code/UI/Debug/Build/Chờ.
    private static volatile String systemPhaseAgent = "";
    // Hào chốt 29/12/2026 BỎ icon phụ: chỉ MỘT icon chính thể hiện
    // thao tác Aegis chi tiết + tiến trình tổng quát Lead. Token
    // phoneOp dưới đây chỉ là refcount nội bộ an toàn (auto-idle/
    // bubble), không còn cửa sổ phụ/bounds cụm.
    private static volatile String phoneOpLabel = "";
    private static volatile long phoneOpDeadlineMs = 0;
    // Mốc lane phone-op bắt đầu (inactive -> active) + mốc nhãn
    // phone-op đổi gần nhất: giây icon ở done/idle tính từ lane,
    // bubble chỉ hiện nhãn phone-op mới hơn pha đang hiển thị.
    private static volatile long phoneOpSinceMs = 0;
    private static volatile long phoneOpLabelAtMs = 0;
    // Cờ tường minh: thao tác thật trên điện thoại đang chạy (helper/
    // smallOp/remote/event thao tác máy đều phải đặt cờ này, không suy
    // từ state). Icon chính duy nhất đổi glyph theo cờ này.
    private static volatile boolean phoneOpActive = false;
    private static volatile long phoneOpGeneration = 0;
    private static volatile int phoneOpOwnerCount = 0;
    // Refcount theo token sở hữu (0.9.110): mỗi lane thao tác máy thật
    // (NearRoot lồng nhau, Bootstrap, Privilege, remote) giữ một token;
    // phoneOpActive chỉ tắt khi chủ ngoài cùng/cuối cùng kết thúc hoặc
    // deadline của chính chủ đó hết. Inner/return sớm không xóa lane khác.
    private static final class PhoneOpOwner {
        String label; long deadlineMs;
        PhoneOpOwner(String label, long deadlineMs) {
            this.label = label; this.deadlineMs = deadlineMs;
        }
    }
    private static final java.util.LinkedHashMap<Long, PhoneOpOwner>
            phoneOpOwners = new java.util.LinkedHashMap<>();
    private static long phoneOpNextToken = 0;
    private static long eventPhoneOpToken = 0;
    private static long smallOpPhoneOpToken = 0;
    // Token remote -> stateEventSeq của chính remote đó. Kết thúc ngược
    // thứ tự (remote mở trước xong trước) vẫn gỡ đúng chủ theo token,
    // không gỡ token của remote mở sau còn đang chạy.
    private static final java.util.LinkedHashMap<Long, Long>
            remotePhoneOpTokens = new java.util.LinkedHashMap<>();
    // Epoch remote đồng thời: seq hiển thị do chính các remote trong
    // epoch tạo (smallOp không đổi state nên không tính) + kết quả gộp.
    // Remote cuối kết thúc khép terminal theo kết quả thật của cả epoch,
    // event của remote đồng thời không chặn; event nội bộ chi tiết hơn
    // (seq ngoài epoch) thì giữ nguyên, không ghi đè.
    private static final java.util.HashSet<Long> remoteEpochDisplaySeqs =
            new java.util.HashSet<>();
    private static boolean remoteEpochCancelled = false;
    private static String remoteEpochFailureLabel = "";
    private static volatile String smallOpLabel = "";
    private static volatile String smallOpDetail = "";
    private static volatile String smallOpAgent = "Aegis";
    private static volatile String smallOpError = "";
    private static volatile long smallOpAtMs = 0;
    // Số lần smallOp cũ bị xóa khi terminal lên icon (bằng chứng
    // status: bubble done/stuck không còn bị smallOp cũ che).
    private static volatile int smallOpClearedOnTerminalCount = 0;
    // Dedupe theo làn: smallOp trùng hệt lần smallOp trước (kể cả
    // main event chen giữa A-B-A) không hiện lại bubble/journal;
    // terminal/main trùng hệt lần main trước cũng vậy.
    private static String lastSmallOpKey = "";
    private static String lastMainJournalKey = "";
    // Mốc progress pha chính được NHẬN gần nhất: progress bị từ
    // chối/smallOp không refresh mốc này (stale của pha chính thật).
    private static volatile long systemPhaseProgressMs = 0;
    // Seq progress theo agent|session chống replay payload cũ.
    // Cửa sổ replay có TTL + evict LRU khi đầy (Debug FAIL vòng 3):
    // bản cũ không evict nên 512 session ephemeral là store đầy
    // VĨNH VIỄN, mọi progress mới bị từ chối mãi. Nay entry quá TTL
    // bị dọn, đầy thì evict entry lâu không thấy nhất; replay chỉ
    // được bảo vệ trong cửa sổ đó, đổi lại progress không kẹt mãi.
    private static final class ProgressSeqEntry {
        long seq;
        long lastSeenMs;
        ProgressSeqEntry(long seq, long lastSeenMs) {
            this.seq = seq;
            this.lastSeenMs = lastSeenMs;
        }
    }
    private static final int PROGRESS_SEQ_MAX = 512;
    private static final long PROGRESS_SEQ_TTL_MS = 2592000000L; // 30 ngày
    private static final java.util.LinkedHashMap<String, ProgressSeqEntry>
            progressSeqSeen = new java.util.LinkedHashMap<>();
    /** Dọn entry hết TTL; gọi trong synchronized(progressSeqSeen). */
    private static void pruneProgressSeqLocked(long now) {
        progressSeqSeen.entrySet().removeIf(en ->
                en.getValue().lastSeenMs > 0
                        && now - en.getValue().lastSeenMs
                                > PROGRESS_SEQ_TTL_MS);
    }
    /** Evict LRU (đầu map = lâu không thấy nhất) tới khi còn chỗ
     *  cho session mới; gọi trong synchronized(progressSeqSeen). */
    private static void evictProgressSeqLocked() {
        while (progressSeqSeen.size() >= PROGRESS_SEQ_MAX) {
            java.util.Iterator<String> it =
                    progressSeqSeen.keySet().iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }
    }
    private static volatile String lastEnsureAction = "";
    private static volatile Object attachOwner = null;
    private static volatile long lastWindowProbeMs = 0;
    private static boolean expanded = false;
    private static boolean hiddenForCommand = false;
    // state/label/bước dưới đây là pha ĐANG HIỂN THỊ trên icon/
    // bubble. Sự kiện thật ghi journal/seq ngay khi tới; chỉ việc
    // LÊN icon xếp hàng giữ tối thiểu đủ đọc (pha thường 1,5s,
    // done 4,5s; stuck/confirmation/phone-op chen ngay) để pha
    // không chớp qua không đọc kịp và done không bị processing/
    // idle/helper xóa mất ngay (P0 sau 0.9.113).
    private static String state = "idle";
    private static volatile long displayPhaseSinceMs =
            System.currentTimeMillis();
    private static final class QueuedPhase {
        Context ctx;
        String state, msg, detail, waitFor, error, journalAgent;
        String doneDetail, nextDetail;
        int step, total, completed, subCurrent, subTotal;
        long timeoutMs, gen, enqueuedAtMs;
        boolean detailChanged;
    }
    private static final java.util.ArrayDeque<QueuedPhase> phaseQueue =
            new java.util.ArrayDeque<>();
    private static volatile int phaseQueueDepth = 0;
    private static volatile long phaseQueueOldestEnqueuedAtMs = 0;
    private static volatile int phaseQueueCoalescedCount = 0;
    private static Runnable phaseQueueTimer;
    private static long phaseQueueGeneration = 0;
    // Snapshot sub/done/next của pha đang hiển thị: leadProgress
    // ghi đè các global này trước event(), pha còn xếp hàng thì
    // trả global về snapshot đang hiện, tới lượt mới áp snapshot
    // của chính nó (bubble/meta không rò pha chưa lên icon).
    private static int displayedSubCurrent = 0;
    private static int displayedSubTotal = 0;
    private static String displayedDoneDetail = "";
    private static String displayedNextDetail = "";
    private static String stateLabel = "Sẵn sàng";
    private static String detailLabel = "";
    private static String waitForLabel = "";
    private static String errorLabel = "";
    private static int completedSteps = 0;
    private static long eventSeq = 0;
    // Seq của event đổi state gần nhất; smallOp tăng eventSeq nhưng
    // không đổi state/hiển thị chính nên không cập nhật mốc này.
    private static long stateEventSeq = 0;
    private static long requestStartedMs = 0;
    private static long phaseResetMs = System.currentTimeMillis();
    private static long relayReconnectedMs = 0;
    private static final java.util.ArrayDeque<org.json.JSONObject> eventHistory = new java.util.ArrayDeque<>();
    // Journal + registry AI bền qua cài đè/restart process: filesDir
    // (cài đè giữ nguyên), không chỉ RAM như bản cũ mất lịch sử.
    private static volatile boolean journalLoaded = false;
    private static volatile boolean journalPersistent = false;
    private static volatile boolean journalCompactionPending = false;
    private static volatile String journalLoadError = "";
    private static volatile long journalLoadAttemptMs = 0;
    private static volatile int journalPersistedCount = 0;
    private static final int JOURNAL_KEEP = 200;
    // Danh sách AI: AgentRegistry (Code-Main) là chủ duy nhất
    // record/mốc thời gian, bền qua cài đè bằng aegis-agents-v2.txt
    // trong filesDir + migration aegis-agents.json cũ. Lead + đủ 6
    // subagent canonical luôn có hàng kể cả chưa có dữ kiện.
    private static final AgentRegistry agentsRegistry =
            new AgentRegistry();
    static final String[] AGENT_ROSTER = AegisLogic.canonicalAgents();
    private static long stateSinceMs = System.currentTimeMillis();
    private static long lastProgressMs = stateSinceMs;
    private static long stateTimeoutMs = 0;
    private static int heartbeatTick = 0;
    private static long lastHeartbeatRestoreMs = 0;
    private static volatile boolean inputClearedOnSend = false;
    private static volatile boolean inputRestoredOnFailure = false;
    private static volatile int inputTextLength = 0;
    private static ImageView iconView;
    private static OrbView orbView;
    private static OrbView statusOrb;
    private static volatile int animationStyle = 3; // Bản 3 Minimal Ring căn tâm (Hào chốt)
    private static volatile float animationPhase = 0f;
    private static volatile int activeRemoteOps = 0;
    private static volatile String stateBeforeCapture = "";
    private static volatile String remoteSavedState = "";
    private static volatile String remoteSavedLabel = "";
    private static volatile String remoteSavedDetail = "";
    private static volatile String remoteSavedWaitFor = "";
    private static volatile int executionStepCurrent = 0;
    private static volatile int executionStepTotal = 0;
    private static volatile long stateGeneration = 0;
    private static final long PROCESSING_TIMEOUT_MS = 45000;
    private static final long EXECUTING_TIMEOUT_MS = 45000;
    private static final long WAITING_LEAD_TIMEOUT_MS = 180000;
    private static final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            // Icon chính cập nhật pha/%/giây liên tục; bubble không
            // ghim, chỉ cập nhật chữ khi đang hiện trong 3,5s.
            // Phone-op ở done/idle/stuck cũng chạy heartbeat: glyph
            // + giây lane phải tăng, không đứng yên ở terminal.
            if (!AegisLogic.heartbeatRuns(isAnimatedState(state),
                    phoneOpActive, state)) return;
            heartbeatTick++;
            long now = System.currentTimeMillis();
            if (!isAnimatedState(state) && !phoneOpActive) {
                // done/idle: chỉ khôi phục icon nhịp 1 giây, không
                // animation/50ms hao pin, không đổi pha/giây.
                if (now - lastHeartbeatRestoreMs >= 1000
                        && AegisLogic.heartbeatShouldRestoreIcon(
                                root != null,
                                root != null && root.getVisibility()
                                        == View.VISIBLE,
                                root != null
                                        && root.isAttachedToWindow(),
                                root != null && root.getAlpha() > 0f)) {
                    lastHeartbeatRestoreMs = now;
                    restoreIconVisibility(appContext);
                }
                main.postDelayed(this, AegisLogic
                        .heartbeatIntervalMs(false, false, state));
                return;
            }
            // Giữa pha dài root bị GONE/rớt cửa sổ: tự khôi phục
            // tối đa 1 lần/giây, không chờ sự kiện pha kế tiếp.
            if (heartbeatTick % 20 == 0
                    && now - lastHeartbeatRestoreMs >= 1000
                    && AegisLogic.heartbeatShouldRestoreIcon(
                            root != null,
                            root != null
                                    && root.getVisibility() == View.VISIBLE,
                            root != null && root.isAttachedToWindow(),
                            root != null && root.getAlpha() > 0f)) {
                lastHeartbeatRestoreMs = now;
                restoreIconVisibility(appContext);
            }
            long elapsed = now - stateSinceMs;
            if (isAnimatedState(state) && stateTimeoutMs > 0
                    && now - lastProgressMs > stateTimeoutMs) {
                String old = state;
                setStateInternal(null, "stuck",
                    "waiting_lead".equals(old) || "lead_creating".equals(old)
                        ? "Chờ Lead quá lâu, yêu cầu vẫn được giữ. Mở khung để thử lại."
                        : "Không có tiến triển quá lâu, đã dừng chờ và báo kẹt.", 0);
                return;
            }
            long cycleMs = "processing".equals(state) ? 900L
                    : "waiting_lead".equals(state) ? 2400L
                    : "lead_creating".equals(state) ? 700L
                    : "capturing_lead".equals(state) ? 900L
                    : "transferring_playbook".equals(state) ? 900L
                    : "waiting_app".equals(state) ? 1800L
                    : "verifying".equals(state) ? 1000L
                    : "retrying".equals(state) ? 900L
                    : "needs_confirmation".equals(state) ? 1800L
                    : "helper_on".equals(state) || "helper_off".equals(state) ? 1100L
                    : "executing".equals(state) ? 1400L : 1600L;
            animationPhase = (elapsed % cycleMs) / (float) cycleMs;
            if (orbView != null) orbView.invalidate();
            if (statusOrb != null) statusOrb.invalidate();
            if (heartbeatTick % 10 == 0) { updateStatusCard(elapsed); updateDetailBubble(); refreshSingleIcon(); }
            main.postDelayed(this, 50);
        }
    };
    private FloatingButton() {}

    public static void start(Context ctx) {
        appContext = ctx.getApplicationContext();
        main.post(() -> attach(ctx.getApplicationContext()));
    }
    public static void stop(Context ctx) {
        main.post(FloatingButton::detach);
    }
    public static boolean isVisible() {
        return root != null && root.getVisibility() == View.VISIBLE
                && root.isAttachedToWindow() && !hiddenForCommand;
    }
    /** Mọi sự kiện pha/thao tác nhỏ/lane máy/áp pha lên icon đều
     *  tự khôi phục root VISIBLE/reattach khi AI bật: done->idle
     *  rồi root GONE, processing sau done không hiện lại là lỗi
     *  P0. Chỉ không khôi phục khi ngân hàng/AFK idle/tắt thật
     *  (ensureVisible tự chặn) hoặc đang ẩn để chụp màn hình
     *  (captureHideDepth>0 chưa quá 5 giây; quá hạn watchdog
     *  trong ensureVisible tự hiện lại). */
    private static void restoreIconVisibility(Context ctx) {
        Context c = ctx != null ? ctx : appContext;
        if (c == null) return;
        boolean bank = false;
        try { bank = BankMode.isActive(c); } catch (Exception ignored) {}
        if (!AegisLogic.iconShouldRestore(LocalAgent.enabled, bank,
                AppState.idleActive,
                hiddenForCommand && captureHideDepth > 0
                        && hiddenSinceMs > 0
                        && System.currentTimeMillis() - hiddenSinceMs
                                < 5000)) {
            // Ngân hàng/AFK/tắt: không hiện. Riêng ẩn chụp vẫn qua
            // ensureVisible: còn chụp thật (<5s) nó tự giữ ẩn, kẹt
            // quá 5 giây watchdog của nó tự gỡ cờ + hiện lại.
            boolean captureHide = hiddenForCommand
                    && captureHideDepth > 0 && LocalAgent.enabled
                    && !bank && !AppState.idleActive;
            if (!captureHide) return;
        }
        ensureVisible(c);
    }
    /** Tự sửa lớp phủ nếu root còn nhưng bị GONE/rớt khỏi WindowManager. */
    public static void ensureVisible(Context ctx) {
        appContext = ctx.getApplicationContext();
        main.post(() -> {
            if (!LocalAgent.enabled || BankMode.isActive(appContext)
                    || AppState.idleActive) return;
            if (hiddenForCommand) {
                // Watchdog: captureHideDepth về 0 mà cờ ẩn còn kẹt (screenshot/
                // relay đứt giữa chừng, đo thật trong trang Pin) hoặc ẩn quá
                // 5 giây thì tự khôi phục, không chờ reattach tay.
                long hiddenFor = hiddenSinceMs > 0
                        ? System.currentTimeMillis() - hiddenSinceMs : 0;
                if (captureHideDepth > 0 && hiddenFor < 5000) return;
                captureHideDepth = 0;
                hiddenForCommand = false;
                hiddenSinceMs = 0;
                watchdogRecoveries++;
                lastEnsureAction = "watchdog_unhide_stuck_capture";
                if (root != null && root.getVisibility() != View.VISIBLE) {
                    root.setVisibility(View.VISIBLE); root.setAlpha(1f);
                }
                updateDetailBubble();
                return;
            }
            if (root == null) { attach(appContext); return; }
            // MỘT icon duy nhất: root còn attached thì giữ nguyên
            // bất kể owner/type đổi; detach+attach lại là đường sinh
            // icon trùng khi removeView không hết (đo thật 09:34
            // ba icon). Chỉ attach lại khi root thật sự rớt cửa sổ.
            if (root.isAttachedToWindow()) {
                if (root.getVisibility() != View.VISIBLE) {
                    root.setVisibility(View.VISIBLE);
                    root.setAlpha(1f);
                }
                lastEnsureAction = "single_icon_keep_attached_root";
                return;
            }
            if (AppState.accessibility != null && attachOwner != AppState.accessibility) {
                // AccessibilityService instance đổi sau cài đè/rebind: cửa sổ
                // cũ bị WindowManager gỡ nhưng root vẫn báo attached (đo thật
                // 29/12/2026: status visible, dumpsys không có cửa sổ, icon
                // mất ở Hail/home/Termux). Gắn lại bằng service hiện tại.
                lastEnsureAction = "reattach_accessibility_owner_changed";
                detach();
                attach(appContext);
                return;
            }
            if (AppState.accessibility != null
                    && overlayType != WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
                // Sau cài đè, attach có thể chạy trước khi Trợ năng nối lại
                // và rơi vào application overlay (HyperOS ẩn trong Cài đặt).
                // Watchdog đổi lại sang accessibility overlay ngay khi nối.
                lastEnsureAction = "switch_to_accessibility_overlay";
                detach();
                attach(appContext);
                return;
            }
            if (!root.isAttachedToWindow()) {
                // Root cũ không còn gắn cửa sổ: bỏ tham chiếu và gắn lại sạch.
                root = null; circle = null; panel = null; params = null; bubbleRoot = null; bubbleParams = null; 
                attach(appContext);
                return;
            }
            if (root.getVisibility() != View.VISIBLE) {
                root.setVisibility(View.VISIBLE);
                root.setAlpha(1f);
                lastEnsureAction = "set_visible";
            } else {
                // Probe cửa sổ thật tối đa 1 lần/10 giây bằng updateViewLayout
                // cùng params: nếu WindowManager đã gỡ cửa sổ (session chết)
                // nó ném IllegalArgumentException, lúc đó gắn lại sạch. Không
                // probe mỗi poll để tránh chớp nháy.
                long now = System.currentTimeMillis();
                if (now - lastWindowProbeMs >= 10000 && params != null) {
                    lastWindowProbeMs = now;
                    try {
                        WindowManager wm = (WindowManager) root.getContext()
                                .getSystemService(Context.WINDOW_SERVICE);
                        if (wm != null) wm.updateViewLayout(root, params);
                        lastEnsureAction = "stable_probe_ok";
                    } catch (Exception e) {
                        lastEnsureAction = "reattach_window_gone_" + e.getClass().getSimpleName();
                        detach();
                        attach(appContext);
                        return;
                    }
                } else {
                    lastEnsureAction = "stable_noop";
                }
            }
        });
    }
    public static String state() { return state; }
    public static boolean isExpanded() { return expanded; }
    /** Bounds icon chính tính tươi từ params mỗi lần đọc status: một
     *  icon (không tách) vẫn có bounds thật, kéo xong không stale.
     *  Detach/hide/root mất -> [-1,-1,-1,-1]. */
    private static int[] mainVisualBoundsNow() {
        if (root == null || params == null || circle == null
                || hiddenForCommand || appContext == null
                || root.getVisibility() != View.VISIBLE
                || !root.isAttachedToWindow() || root.getAlpha() <= 0f
                || circle.getWidth() <= 0 || circle.getHeight() <= 0)
            return new int[]{-1, -1, -1, -1};
        Context base = root.getContext();
        // Vị trí thật của icon trên màn hình, không suy từ params.x/y
        // (lệch 48px khi expanded vì params tính từ gốc cửa sổ).
        int[] loc = new int[2];
        circle.getLocationOnScreen(loc);
        int touchSize = circle.getWidth();
        int visualSize = dp(base, AegisLogic.iconVisualDp(
                AegisLogic.ICON_TOUCH_DP));
        if (visualSize > touchSize) visualSize = touchSize;
        int visualX = loc[0] + (touchSize - visualSize) / 2;
        int visualY = loc[1] + (circle.getHeight() - visualSize) / 2;
        return new int[]{visualX, visualY,
                visualX + visualSize, visualY + visualSize};
    }
    private static boolean ancestorsVisible(View v) {
        android.view.ViewParent parent = v == null ? null : v.getParent();
        while (parent instanceof View) {
            if (((View) parent).getVisibility() != View.VISIBLE)
                return false;
            parent = ((View) parent).getParent();
        }
        return true;
    }
    /** Alpha chuỗi view >0: chính view hoặc cha fade/alpha=0 thì
     *  mắt không thấy dù visibility VISIBLE (bounds stale). */
    private static boolean alphaChainVisible(View v) {
        // !(alpha > 0) bắt cả alpha=0 lẫn NaN (NaN <= 0 là false,
        // bản cũ báo visible cho view alpha NaN không thấy được).
        if (v == null || !(v.getAlpha() > 0f)) return false;
        android.view.ViewParent parent = v.getParent();
        while (parent instanceof View) {
            if (!(((View) parent).getAlpha() > 0f)) return false;
            parent = ((View) parent).getParent();
        }
        return root == null || root.getAlpha() > 0f;
    }
    /** Rect thật còn thấy trên màn hình (clip bởi cha + giao màn
     *  hình): offscreen/clip hết -> rect rỗng. */
    private static android.graphics.Rect globalVisibleRect(View v) {
        android.graphics.Rect r = new android.graphics.Rect();
        if (v == null || !v.getGlobalVisibleRect(r)) return null;
        return r.width() > 0 && r.height() > 0 ? r : null;
    }
    /** Predicate duy nhất cho *Visible + bounds: hai trường status
     *  không bao giờ lệch nhau (visible=true <=> bounds thật). */
    private static boolean viewReallyVisible(View v,
            boolean requireExpanded) {
        return v != null && AegisLogic.boundsReallyVisible(
                !requireExpanded || expanded,
                v.getVisibility() == View.VISIBLE,
                ancestorsVisible(v), v.isAttachedToWindow(),
                v.getWidth(), v.getHeight(), alphaChainVisible(v),
                hiddenForCommand, v.isEnabled(),
                globalVisibleRect(v) != null);
    }
    private static org.json.JSONArray viewBoundsJson(View v) {
        return viewBoundsJson(v, false);
    }
    /** Bounds trong cửa sổ windowRoot (root panel/bubbleRoot):
     *  cửa sổ chứa view chưa gắn thì không có tọa độ màn hình thật.
     *  Dịch tọa độ do viewBoundsJson(v, requireExpanded) làm bằng
     *  getLocationOnScreen - getLocationInWindow của chính view. */
    private static org.json.JSONArray viewBoundsJson(View v,
            boolean requireExpanded, View windowRoot) {
        if (windowRoot == null || !windowRoot.isAttachedToWindow()) {
            org.json.JSONArray a = new org.json.JSONArray();
            return a.put(-1).put(-1).put(-1).put(-1);
        }
        int[] loc = new int[2];
        windowRoot.getLocationOnScreen(loc);
        return viewBoundsJson(v, requireExpanded);
    }
    /** requireExpanded=true cho view trong panel (confirm/cancel/
     *  actionRow/panel): panel thu gọn/cha GONE thì bounds [-1],
     *  không trả tọa độ stale của lần mở trước. */
    private static org.json.JSONArray viewBoundsJson(View v,
            boolean requireExpanded) {
        org.json.JSONArray a = new org.json.JSONArray();
        if (!viewReallyVisible(v, requireExpanded)) {
            return a.put(-1).put(-1).put(-1).put(-1);
        }
        // Bounds = phần thật còn thấy (visible rect), không phải
        // khung đầy đủ khi bị clip/một phần ngoài màn hình.
        // getGlobalVisibleRect trả tọa độ trong cửa sổ overlay
        // (đo thật 0.9.112: panelBounds x=0 khi paramsX=97,
        // bubbleBounds=[0,0,708,525]) nên dịch sang màn hình bằng
        // getLocationOnScreen - getLocationInWindow của chính view.
        android.graphics.Rect r = globalVisibleRect(v);
        if (r == null) return a.put(-1).put(-1).put(-1).put(-1);
        int[] onScreen = new int[2];
        int[] inWindow = new int[2];
        v.getLocationOnScreen(onScreen);
        v.getLocationInWindow(inWindow);
        int dx = onScreen[0] - inWindow[0];
        int dy = onScreen[1] - inWindow[1];
        return a.put(r.left + dx).put(r.top + dy)
                .put(r.right + dx).put(r.bottom + dy);
    }
    public static JSONObject statusJson() throws Exception {
        long now = System.currentTimeMillis();
        int[] loc = new int[2];
        if (root != null) root.getLocationOnScreen(loc);
        int[] mainBounds = mainVisualBoundsNow();
        ensureJournalLoaded(appContext);
        return new JSONObject().put("visible", isVisible())
            .put("rootAttached", root != null && root.isAttachedToWindow())
            .put("rootVisibility", root == null ? "null"
                    : root.getVisibility() == View.VISIBLE ? "VISIBLE"
                    : root.getVisibility() == View.INVISIBLE ? "INVISIBLE" : "GONE")
            .put("overlayType", overlayType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    ? "TYPE_APPLICATION_OVERLAY"
                    : overlayType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    ? "TYPE_ACCESSIBILITY_OVERLAY" : String.valueOf(overlayType))
            .put("overlayPermission", overlayPermission)
            .put("bounds", new org.json.JSONArray().put(loc[0]).put(loc[1])
                    .put(loc[0] + (root == null ? 0 : root.getWidth()))
                    .put(loc[1] + (root == null ? 0 : root.getHeight())))
            .put("paramsX", params == null ? -1 : params.x)
            .put("paramsY", params == null ? -1 : params.y)
            .put("savedIconY", savedIconY)
            .put("foregroundPackage", appContext == null ? LocalAgent.lastPackage : BankMode.lastForeground(appContext))
            .put("lastAttachError", lastAttachError)
            .put("attachCount", attachCount)
            .put("detachCount", detachCount)
            .put("hideForCommandCount", hideForCommandCount)
            .put("captureHideDepth", captureHideDepth)
            .put("hiddenForCommand", hiddenForCommand)
            .put("watchdogRecoveries", watchdogRecoveries)
            .put("systemPhaseActive", systemPhaseActive)
            .put("systemPhaseState", systemPhaseState)
            .put("systemPhaseTitle", systemPhaseTitle)
            .put("systemPhaseAgent", systemPhaseAgent)
            .put("phoneOpIconVisible", false)
            .put("secondaryIconRemoved", true)
            .put("mainIconVisualBounds", new org.json.JSONArray()
                    .put(mainBounds[0]).put(mainBounds[1])
                    .put(mainBounds[2]).put(mainBounds[3]))
            .put("phoneOpActive", phoneOpActive)
            .put("phoneOpOwnerCount", phoneOpOwnerCount)
            .put("phoneOpGeneration", phoneOpGeneration)
            .put("phoneOpDeadlineMs", phoneOpDeadlineMs)
            .put("phoneOpInterleaved", phoneOpInterleaved())
            .put("phoneOpLabel", phoneOpLabel)
            .put("phoneOpSinceMs", phoneOpSinceMs)
            .put("phoneOpLabelAtMs", phoneOpLabelAtMs)
            .put("phoneOpIconPolicy", "single_main_icon_only_aegis_phone_op_detail_plus_phase_agent_progress_no_secondary_icon")
            .put("agents", agentsJson(now))
            .put("journalPersistedCount", journalPersistedCount)
            .put("journalPersistent", journalPersistent)
            .put("journalLoaded", journalLoaded)
            .put("journalLoadError", journalLoadError)
            .put("journalCompactionPending", journalCompactionPending)
            .put("smallOpLabel", smallOpLabel)
            .put("smallOpDetail", smallOpDetail)
            .put("smallOpAgent", smallOpAgent)
            .put("smallOpError", smallOpError)
            .put("smallOpAtMs", smallOpAtMs)
            .put("smallOpClearedOnTerminalCount",
                    smallOpClearedOnTerminalCount)
            .put("iconPolicy", "single_minimal_ring_visual_57dp_in_64dp_primary_percent_seconds_min_12sp_no_agent_letter_aegis_detail_plus_phase_agent_subagent_detail_only_agents_tab")
            .put("iconVisualDp", AegisLogic.ICON_VISUAL_DP)
            .put("iconTouchDp", AegisLogic.ICON_TOUCH_DP)
            .put("iconPrimaryTextSp", AegisLogic.ICON_PRIMARY_TEXT_SP)
            .put("iconTextMinSp", AegisLogic.ICON_TEXT_MIN_SP)
            .put("iconTextCompact48Sp", AegisLogic.iconTextSp(
                    AegisLogic.ICON_SECONDARY_TEXT_SP, 48f))
            .put("journalProcessingColor", "rgb(96,165,250)")
            .put("waitingLeadPolicy", "white_bg_purple_arc_alpha_min_240_contrast_ge_4_5_dark_seconds_text")
            .put("waitingArcAlphaMin", AegisLogic.WAITING_LEAD_ARC_ALPHA_MIN)
            .put("glyphPolicy", "verifying_check_and_arc_teal_rgb_15_118_110_helper_on_sun_gear_indigo_helper_off_power_gray")
            .put("lastEnsureAction", lastEnsureAction)
            .put("attachOwnerMatchesAccessibility", attachOwner != null && attachOwner == AppState.accessibility)
            .put("stableOverlayPolicy", "no_poll_bring_to_front_no_remove_add_unless_detached_or_wrong_type")
            .put("expanded", expanded).put("state", state)
            .put("labelVi", stateLabel)
            .put("animated", isAnimatedState(state))
            .put("elapsedMs", now - stateSinceMs)
            .put("confirmCardPending", appContext == null ? ""
                    : ConfirmCardQueue.pending(appContext) == null ? ""
                    : ConfirmCardQueue.pending(appContext).optString("id"))
            .put("relayConnected", AppState.relayConnected)
            .put("relayStaleSec", AppState.relayStaleSec())
            .put("network", NetworkState.json())
            .put("progressPendingSync", AppState.progressPendingSync)
            .put("heartbeatAgeMs", now - lastProgressMs)
            .put("timeoutMs", stateTimeoutMs)
            .put("heartbeatTick", heartbeatTick)
            .put("animationStyle", animationStyle)
            .put("activeRemoteOps", activeRemoteOps)
            .put("executionStepCurrent", executionStepCurrent)
            .put("executionStepTotal", executionStepTotal)
            .put("completedSteps", completedSteps)
            .put("progressPercent", AegisLogic.progressPercent(completedSteps, executionStepTotal, executionSubCurrent, executionSubTotal))
            .put("detailVi", detailLabel).put("waitForVi", waitForLabel)
            .put("errorVi", errorLabel).put("eventSeq", eventSeq)
            .put("requestElapsedMs", requestStartedMs > 0 ? now - requestStartedMs : 0)
            .put("phaseElapsedMs", now - phaseResetMs)
            .put("relayReconnectedMs", relayReconnectedMs)
            .put("detailBubbleVisible", viewReallyVisible(bubbleRoot, false))
            .put("detailBubbleRemoved", false)
            .put("detailBubbleText", detailTitle == null ? "" : String.valueOf(detailTitle.getText()) + " | " + String.valueOf(detailText.getText()) + " | " + String.valueOf(detailMeta.getText()))
            .put("detailInExpandedPanel", true)
            .put("dockSide", dockSide)
            .put("bubbleSide", "right".equals(dockSide) ? "left_of_icon" : "right_of_icon")
            .put("bubbleArrowDirection", "right".equals(dockSide) ? "right" : "left")
            .put("bubbleAutoHidden", bubbleAutoHidden)
            .put("bubblePinnedAnimated", false)
            .put("bubbleBounds", viewBoundsJson(bubbleRoot, false, bubbleRoot))
            .put("bubbleParamsX", bubbleParams == null ? -1 : bubbleParams.x)
            .put("bubbleParamsY", bubbleParams == null ? -1 : bubbleParams.y)
            .put("bubbleAutoHidePolicy", "never_pinned_show_on_phase_change_or_single_tap_auto_hide_3500ms_done_4500ms_fade_600ms_double_tap_panel_hides_immediately_drag_never_shows")
            .put("bubbleScrollsToMeta", true)
            .put("autoIdleBlockedByPhaseOrPhoneOp",
                    systemPhaseActive || phoneOpActive || activeRemoteOps > 0)
            .put("phaseMinHoldMs", AegisLogic.PHASE_MIN_HOLD_MS)
            .put("doneMinHoldMs", AegisLogic.DONE_MIN_HOLD_MS)
            .put("phaseQueueDepth", phaseQueueDepth)
            .put("phaseQueueOldestAgeMs",
                    phaseQueueOldestEnqueuedAtMs > 0
                            ? Math.max(0, now
                                    - phaseQueueOldestEnqueuedAtMs) : 0)
            .put("phaseQueueCoalescedCount", phaseQueueCoalescedCount)
            .put("phaseQueueMaxLagMs", AegisLogic.PHASE_QUEUE_MAX_LAG_MS)
            .put("phaseQueueMaxDepth", AegisLogic.PHASE_QUEUE_MAX_DEPTH)
            .put("displayPhaseSinceMs", displayPhaseSinceMs)
            .put("phaseQueuePolicy", "fifo_display_min_hold_1500_done_4500_stuck_confirmation_phone_op_preempt_lag_cap_4500_depth_3_coalesce_intermediate_non_terminal_done_jumps_stale_backlog_after_current_hold_journal_recorded_immediately")
            .put("iconRestorePolicy", "event_smallop_phoneop_apply_ensure_visible_unless_bank_afk_off_capture_hide")
            .put("bubbleAutoHideMs", bubbleShowMs)
            .put("bubbleFadeMs", BUBBLE_FADE_MS)
            .put("bubbleShownAtMs", bubbleShownAtMs)
            .put("bubbleHideAtMs", bubbleHideAtMs)
            .put("bubbleTouchThrough", true)
            .put("bubbleWindowFlags", "FLAG_NOT_TOUCHABLE|FLAG_NOT_FOCUSABLE|FLAG_NOT_TOUCH_MODAL")
            .put("circleTapActionSingle", "show_detail_bubble_then_auto_hide")
            .put("circleTapActionDouble", "open_control_panel")
            .put("circleLongPressAction", "activate_afk_idle")
            .put("eventHistory", eventHistoryJson())
            .put("stateMachine", "real_events_only_no_terminal_or_idle_mid_request")
            .put("minimalRingVariant", "detailed-real-event-icon-with-detail-bubble")
            .put("terminalAutoReturnMs", AegisLogic.DONE_MIN_HOLD_MS)
            .put("stuckPersistent", true)
            .put("idleButtonVisible", false)
            .put("idleButtonStyle", "afk_slide_hold_icon_or_slide_to_hang")
            .put("afkNoteVi", "Giữ icon nổi/Trượt thanh này để treo")
            .put("afkProgress", idleButton == null ? 0 : idleButton.progressForStatus())
            .put("idleButtonLabel", "AFK")
            .put("idlePillVisible", false)
            .put("idleInPanelVisible", expanded && idleButton != null
                && idleButton.getVisibility() == View.VISIBLE)
            .put("idleGesture", "long_press_circle_or_panel_button")
            .put("statusCardVisible", false)
            .put("statusCardRemoved", true)
            .put("actionRowVisible", viewReallyVisible(actionRow, true))
            .put("statusCardAnimated", isAnimatedState(state))
            .put("journalVisible", "journal".equals(panelPage) && viewReallyVisible(journalView, true))
            .put("panelPage", panelPage)
            .put("helperVisible", "helper".equals(panelPage) && viewReallyVisible(helperScroll, true))
            .put("agentsVisible", "agents".equals(panelPage) && viewReallyVisible(agentsList, true))
            .put("panelBounds", viewBoundsJson(panel, true, root))
            .put("panelCompact", panelCompact)
            .put("panelWindowWidthPx", params == null ? -1 : params.width)
            .put("panelChildWidthPx", panel == null
                    || panel.getLayoutParams() == null ? -1
                    : panel.getLayoutParams().width)
            .put("agentRoster", new org.json.JSONArray(
                    java.util.Arrays.asList(AGENT_ROSTER)))
            .put("panelAutoCompact", panelAutoCompact)
            .put("panelInputFocused", panelInputFocused)
            .put("panelPolicy", "view_while_ai_operates_no_focus_steal_outside_touch_through_auto_compact_on_phone_op_drag_title_move_clamp_only_no_dock_snap_compact_expand_tap_title_minimize_icon_stays_visible")
            .put("panelTitleMinHeightDp", AegisLogic.PANEL_TITLE_MIN_HEIGHT_DP)
            .put("panelUserPositioned", panelUserPositioned)
            .put("panelUserX", panelUserX).put("panelUserY", panelUserY)
            .put("journalFlingPolicy", "fling_active_on_release_regardless_scrolled_away_no_auto_while_fling_or_before_settled_5000ms_from_stopped")
            .put("journalFlingActive", journalFlingActive)
            .put("panelTabs", new org.json.JSONArray().put("Nhật ký").put("Helper").put("Danh sách AI"))
            .put("journalTabBounds", viewBoundsJson(journalTab, true, root))
            .put("helperTabBounds", viewBoundsJson(helperTab, true, root))
            .put("agentsTabBounds", viewBoundsJson(agentsTab, true, root))
            .put("helperPanelText", helperPanelText)
            .put("helperPanelRows", helperPanelRows)
            .put("helperPanelUpdatedAtMs", helperPanelUpdatedAtMs)
            .put("imeBottomPx", imeBottomPx)
            .put("journalScrollHeightPx", panelPageFrame == null || panelPageFrame.getLayoutParams() == null ? 0 : panelPageFrame.getLayoutParams().height)
            .put("journalText", journalView == null ? "" : String.valueOf(journalView.getText()))
            .put("collapseButtonVisible", false)
            .put("circleTapAction", expanded ? "single_collapse_double_collapse" : "single_bubble_double_expand")
            .put("inputTextLength", inputTextLength)
            .put("inputClearedOnSend", inputClearedOnSend)
            .put("inputRestoredOnFailure", inputRestoredOnFailure)
            .put("confirmButtonVisible", viewReallyVisible(confirmButton, true) || viewReallyVisible(choiceButton(0), true))
            .put("cancelButtonVisible", viewReallyVisible(cancelButton, true) || viewReallyVisible(choiceButton(1), true))
            .put("confirmBoundsPolicy", "visible_iff_bounds_height_alpha_nan_hidden_attached_ancestors_expanded_enabled_onscreen_visible_rect")
            .put("confirmButtonEnabled", (confirmButton != null && confirmButton.isEnabled()) || (choiceButton(0) != null && choiceButton(0).isEnabled()))
            .put("cancelButtonEnabled", (cancelButton != null && cancelButton.isEnabled()) || (choiceButton(1) != null && choiceButton(1).isEnabled()))
            .put("confirmButtonBounds", viewReallyVisible(choiceButton(0), true) ? viewBoundsJson(choiceButton(0), true, root) : viewBoundsJson(confirmButton, true, root))
            .put("cancelButtonBounds", viewReallyVisible(choiceButton(1), true) ? viewBoundsJson(choiceButton(1), true, root) : viewBoundsJson(cancelButton, true, root))
            .put("actionRowBounds", viewBoundsJson(actionRow, true, root))
            .put("confirmLayoutPolicy", "synchronous_visibility_no_reflow_no_empty_action_row_single_button_full_row_two_buttons_50_50_height_48dp")
            .put("cancelPillVisible", false)
            .put("cancelPillRemoved", true)
            .put("cancelInPanelOnly", true)
            .put("cancelDesiredVisible", cancelDesiredVisible)
            .put("cancelVisibilityDebounceMs", CANCEL_VISIBILITY_DEBOUNCE_MS);
    }
    private static boolean isAnimatedState(String s) {
        return AegisLogic.isAnimatedState(s);
    }
    private static org.json.JSONArray eventHistoryJson() {
        org.json.JSONArray a = new org.json.JSONArray();
        synchronized (eventHistory) { for (org.json.JSONObject e : eventHistory) a.put(e); }
        return a;
    }

    // ---- Journal bền + Danh sách AI (dữ kiện thật, filesDir) ----
    private static java.io.File journalFile(Context ctx) {
        return new java.io.File(ctx.getFilesDir(), "aegis-journal.jsonl");
    }
    private static java.io.File agentsFile(Context ctx) {
        return new java.io.File(ctx.getFilesDir(), "aegis-agents.json");
    }
    private static java.io.File progressSeqFile(Context ctx) {
        return new java.io.File(ctx.getFilesDir(),
                "aegis-progress-seq.json");
    }
    /** Ghi nguyên tử tmp+fsync+rename; rename fail thì KHÔNG copy
     *  đè (copy truncate file đích, mất dữ liệu cũ nếu chết giữa
     *  chừng): giữ file cũ + tmp, trả false để retry lần sau. */
    /** fsync thư mục chứa file: rename/ tạo file mới chỉ bền qua
     *  mất điện khi thư mục cũng được fsync, không chỉ nội dung. */
    static void fsyncDir(java.io.File dir) {
        if (dir == null) return;
        try (java.nio.channels.FileChannel ch =
                java.nio.channels.FileChannel.open(dir.toPath(),
                        java.nio.file.StandardOpenOption.READ)) {
            ch.force(true);
        } catch (Exception ignored) {}
    }
    private static boolean writeFileAtomic(java.io.File tmp,
            java.io.File dst, byte[] bytes) {
        // tmp duy nhất theo thread+lần ghi: hai thread ghi cùng
        // đích không truncate/rename tmp của nhau.
        java.io.File uniq = new java.io.File(dst.getParentFile(),
                dst.getName() + ".tmp" + Thread.currentThread().getId()
                        + "-" + System.nanoTime());
        try {
            try (java.io.FileOutputStream fos =
                    new java.io.FileOutputStream(uniq)) {
                fos.write(bytes);
                fos.flush();
                fos.getFD().sync();
            }
            if (!uniq.renameTo(dst)) {
                try { uniq.delete(); } catch (Exception ignored) {}
                return false;
            }
            fsyncDir(dst.getParentFile());
            return true;
        } catch (Exception e) {
            try { uniq.delete(); } catch (Exception ignored) {}
            return false;
        }
    }
    /** File phụ hỏng: cách ly (đổi tên .corrupt-<ts>, giữ bằng
     *  chứng) rồi load tiếp phần còn lại; không kẹt retry vô hạn
     *  làm mất cả journal chính vì một file phụ hỏng. */
    private static void quarantineCorrupt(java.io.File f, String what) {
        try {
            java.io.File q = new java.io.File(f.getParentFile(),
                    f.getName() + ".corrupt-"
                            + System.currentTimeMillis());
            if (f.renameTo(q)) fsyncDir(f.getParentFile());
            journalLoadError = what + "_quarantined:" + q.getName();
        } catch (Exception ignored) {}
    }
    /** Khóa dedupe của một dòng journal theo làn của nó. */
    private static String journalEntryKey(org.json.JSONObject e) {
        String stored = e.optString("dedupeKey");
        if (!stored.isEmpty()) return stored;
        if (e.optBoolean("smallOp"))
            return AegisLogic.smallOpKey(e.optString("titleVi"),
                    e.optString("detailVi"), e.optString("agentVi"),
                    e.optString("errorVi"));
        return AegisLogic.journalKey(
                e.optString("state"), e.optString("titleVi"),
                e.optString("detailVi"), e.optInt("stepCurrent"),
                e.optInt("stepTotal"), e.optInt("completedSteps"),
                e.optString("agentVi"), e.optString("errorVi"),
                e.optInt("subCurrent"), e.optInt("subTotal"),
                e.optString("doneDetailVi"),
                e.optString("nextDetailVi"),
                e.optString("waitForVi"));
    }
    /** Load journal/registry/seq bền. Lỗi đọc KHÔNG đánh dấu đã
     *  load (bản cũ journalLoaded=true trước try nên lỗi một lần
     *  là mất lịch sử cả process): giữ journalLoaded=false,
     *  journalPersistent=false, retry ở lần gọi sau (throttle 1s
     *  chống hammer khi file hỏng thật). Khôi phục khóa dedupe
     *  theo làn (smallOp/main riêng) + smallOp cuối + seq chống
     *  replay: restart/A-B-A không hiện lại, payload cũ không
     *  hồi sinh pha. */
    static synchronized void ensureJournalLoaded(Context ctx) {
        if (journalLoaded || ctx == null) return;
        long nowMs = System.currentTimeMillis();
        if (journalLoadAttemptMs > 0
                && nowMs - journalLoadAttemptMs < 1000
                && !journalLoadError.isEmpty()) return;
        journalLoadAttemptMs = nowMs;
        try {
            java.io.File f = journalFile(ctx);
            java.util.ArrayDeque<org.json.JSONObject> loaded =
                    new java.util.ArrayDeque<>();
            long maxSeq = eventSeq;
            int lineCount = 0;
            if (f.isFile()) {
              try {
                java.util.List<String> lines = java.nio.file.Files
                        .readAllLines(f.toPath(),
                                java.nio.charset.StandardCharsets.UTF_8);
                for (String line : lines) {
                    if (line.trim().isEmpty()) continue;
                    lineCount++;
                    try {
                        org.json.JSONObject e =
                                new org.json.JSONObject(line);
                        loaded.addLast(e);
                        maxSeq = Math.max(maxSeq, e.optLong("seq"));
                    } catch (Exception ignored) {}
                }
                while (loaded.size() > JOURNAL_KEEP)
                    loaded.removeFirst();
              } catch (Exception corrupt) {
                // Journal hỏng mức file (UTF-8/IO): cách ly giữ
                // bằng chứng, load tiếp file phụ, không kẹt cả
                // process retry vô hạn.
                loaded.clear(); lineCount = 0;
                quarantineCorrupt(f, "journal");
              }
            }
            java.util.LinkedHashMap<String, org.json.JSONObject>
                    loadedAgents = new java.util.LinkedHashMap<>();
            java.io.File af = agentsFile(ctx);
            if (af.isFile()) {
              try {
                org.json.JSONArray arr = new org.json.JSONArray(
                        new String(java.nio.file.Files.readAllBytes(
                                af.toPath()),
                                java.nio.charset.StandardCharsets.UTF_8));
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject r = arr.optJSONObject(i);
                    if (r != null && !r.optString("agent").isEmpty())
                        loadedAgents.put(r.optString("agent"), r);
                }
              } catch (Exception corrupt) {
                // File phụ agents hỏng: cách ly + load journal/seq
                // bình thường, registry dựng lại từ progress mới.
                loadedAgents.clear();
                quarantineCorrupt(af, "agents");
              }
            }
            java.util.LinkedHashMap<String, ProgressSeqEntry> loadedSeq =
                    new java.util.LinkedHashMap<>();
            java.io.File sf = progressSeqFile(ctx);
            if (sf.isFile()) {
              try {
                org.json.JSONObject obj = new org.json.JSONObject(
                        new String(java.nio.file.Files.readAllBytes(
                                sf.toPath()),
                                java.nio.charset.StandardCharsets.UTF_8));
                // Format v2 {_v:2,entries:{key:{seq,lastSeenMs}}};
                // v1 phẳng {key:seq} (bản cũ) vẫn đọc được, tuổi
                // không biết nên tính cửa sổ replay từ lúc nâng cấp
                // thay vì evict ngay mở cửa replay payload cũ.
                org.json.JSONObject entries = obj.optJSONObject("entries");
                if (entries == null) entries = obj;
                java.util.Iterator<String> keys = entries.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    if ("_v".equals(k) || "entries".equals(k)) continue;
                    org.json.JSONObject e = entries.optJSONObject(k);
                    if (e != null) {
                        long v = e.optLong("seq");
                        long seenAt = e.optLong("lastSeenMs");
                        if (v > 0) loadedSeq.put(k, new ProgressSeqEntry(
                                v, seenAt > 0 ? seenAt : nowMs));
                    } else {
                        long v = entries.optLong(k);
                        if (v > 0) loadedSeq.put(k, new ProgressSeqEntry(
                                v, nowMs));
                    }
                }
              } catch (Exception corrupt) {
                loadedSeq.clear();
                quarantineCorrupt(sf, "progress_seq");
              }
            }
            // Chỉ commit vào RAM khi đọc hết thành công: lỗi giữa
            // chừng không để lại lịch sử nửa vời rồi đánh dấu loaded.
            synchronized (eventHistory) {
                // Dòng đã phát trong process này trước khi load
                // xong (seq lớn hơn) giữ nguyên ở cuối.
                java.util.ArrayDeque<org.json.JSONObject> live =
                        new java.util.ArrayDeque<>(eventHistory);
                eventHistory.clear();
                eventHistory.addAll(loaded);
                for (org.json.JSONObject e : live) {
                    if (e.optLong("seq") > maxSeq
                            || loaded.isEmpty())
                        eventHistory.addLast(e);
                }
                while (eventHistory.size() > JOURNAL_KEEP)
                    eventHistory.removeFirst();
                journalPersistedCount = lineCount;
                // Khóa dedupe theo làn từ dòng cuối của từng làn.
                lastSmallOpKey = "";
                lastMainJournalKey = "";
                for (org.json.JSONObject e : eventHistory) {
                    if (e.optBoolean("smallOp")) {
                        lastSmallOpKey = journalEntryKey(e);
                        smallOpLabel = e.optString("titleVi");
                        smallOpDetail = e.optString("detailVi");
                        smallOpAgent = e.optString("agentVi", "Aegis");
                        smallOpError = e.optString("errorVi");
                        smallOpAtMs = e.optLong("atMs");
                    } else {
                        lastMainJournalKey = journalEntryKey(e);
                    }
                }
            }
            eventSeq = Math.max(eventSeq, maxSeq);
            stateEventSeq = Math.max(stateEventSeq, eventSeq);
            // Registry v2: restore file bền; file vắng/rỗng thì
            // migration một lần từ aegis-agents.json cũ (giữ nguyên
            // mốc thời gian), file v2 hỏng cách ly như file phụ.
            java.io.File v2 = new java.io.File(ctx.getFilesDir(),
                    AgentRegistry.PERSIST_FILE);
            boolean migratedAgents = false;
            int prunedLegacyAgents = 0;
            if (v2.isFile()) {
                try {
                    String content = new String(
                            java.nio.file.Files.readAllBytes(v2.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8);
                    AgentRegistry.RestoreResult rr =
                            agentsRegistry.restore(content);
                    prunedLegacyAgents = rr.pruned;
                    if (!rr.error.isEmpty())
                        quarantineCorrupt(v2, "agents_v2");
                } catch (Exception corrupt) {
                    quarantineCorrupt(v2, "agents_v2");
                }
            }
            if (!v2.isFile()) {
                for (org.json.JSONObject r : loadedAgents.values()) {
                    if (agentsRegistry.importLegacy(
                            r.optString("agent"), r.optString("state"),
                            r.optString("title"), r.optString("detail"),
                            r.optString("doneDetail"),
                            r.optString("nextDetail"),
                            r.optInt("stepCurrent"), r.optInt("stepTotal"),
                            r.optInt("completedSteps"),
                            r.optInt("subCurrent"), r.optInt("subTotal"),
                            r.optString("error"), r.optLong("startedAtMs"),
                            r.optLong("lastSeenMs"),
                            r.optLong("terminalAtMs"),
                            r.optLong("detailSinceMs")))
                        migratedAgents = true;
                }
            }
            // Prune legacy persist NGAY: file v2 còn thẻ legacy mà
            // chỉ prune trong bộ nhớ thì cài đè/restart sau vẫn
            // phải prune lại và file bẩn sống mãi.
            if (migratedAgents || prunedLegacyAgents > 0)
                persistAgents(ctx);
            synchronized (progressSeqSeen) {
                for (java.util.Map.Entry<String, ProgressSeqEntry> en
                        : loadedSeq.entrySet()) {
                    ProgressSeqEntry cur = progressSeqSeen.get(en.getKey());
                    if (cur == null || en.getValue().seq > cur.seq)
                        progressSeqSeen.put(en.getKey(), en.getValue());
                }
                // File cũ có thể đã đầy 512: dọn TTL + evict LRU
                // ngay khi load, không mang trạng thái đầy vĩnh
                // viễn sang bản mới.
                pruneProgressSeqLocked(nowMs);
                while (progressSeqSeen.size() > PROGRESS_SEQ_MAX) {
                    java.util.Iterator<String> it =
                            progressSeqSeen.keySet().iterator();
                    it.next();
                    it.remove();
                }
            }
            journalLoaded = true;
            journalPersistent = true;
            // Giữ ghi chú quarantine (nếu có) để status thấy file
            // phụ từng hỏng; không xóa thành sạch giả.
            if (!journalLoadError.contains("_quarantined:"))
                journalLoadError = "";
        } catch (Exception e) {
            journalLoaded = false;
            journalPersistent = false;
            journalLoadError = e.getClass().getSimpleName() + ":"
                    + e.getMessage();
        }
    }
    /** Ghi một dòng journal bền; quá JOURNAL_KEEP thì compaction
     *  nguyên tử (tmp+fsync+rename). Rename fail: giữ journal cũ
     *  nguyên vẹn, compactionPending=true, retry dòng sau; không
     *  copy đè, không báo persistent giả. */
    private static boolean persistJournalEntry(Context ctx,
            org.json.JSONObject e) {
        if (ctx == null) {
            journalPersistent = false;
            return false;
        }
        ensureJournalLoaded(ctx);
        try {
            java.io.File f = journalFile(ctx);
            boolean journalExisted = f.isFile();
            try (java.io.FileOutputStream fos =
                    new java.io.FileOutputStream(f, true)) {
                fos.write((e.toString() + "\n").getBytes(
                        java.nio.charset.StandardCharsets.UTF_8));
                fos.flush();
                fos.getFD().sync();
            }
            if (!journalExisted) fsyncDir(f.getParentFile());
            journalPersistedCount++;
            journalPersistent = true;
            if (journalPersistedCount > JOURNAL_KEEP + 40) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = dp(base, 4); lp.rightMargin = dp(base, 4);
                lp.topMargin = dp(base, 2); lp.bottomMargin = dp(base, 2);
                agentsList.addView(card, lp);
            }
            if (!offHeaderAdded)
                addAgentSectionHeader(base, "Đang off (0)");
        } catch (Exception e) {
            TextView err = new TextView(base);
            err.setText("Chưa đọc được Danh sách AI: "
                    + e.getClass().getSimpleName());
            err.setTextColor(Color.rgb(248, 113, 113));
            err.setTextSize(12);
            agentsList.addView(err);
        }
        if (agentsScroll != null)
            { final android.widget.ScrollView sc = agentsScroll; if (sc != null) sc.post(() -> { if (agentsScroll == sc) sc.scrollTo(0, keepScrollY); }); }
    }
    /** Tiêu đề mục Danh sách AI: Đang hoạt động / Đang off. */
    private static void addAgentSectionHeader(Context base, String text) {
        TextView h = new TextView(base);
        h.setText(text);
        h.setTextColor(Color.rgb(148, 163, 184));
        h.setTextSize(12);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(dp(base, 8), dp(base, 8), dp(base, 8), dp(base, 2));
        h.setEllipsize(null);
        agentsList.addView(h, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }
    private static void refreshHelperPanel() {
        Context ctx = appContext;
        if (ctx == null || helperView == null) return;
        new Thread(() -> {
            try {
                org.json.JSONArray rows = HelperStatus.snapshot(ctx);
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < rows.length(); i++) {
                    org.json.JSONObject r = rows.getJSONObject(i);
                    if (i > 0) b.append("\n");
                    b.append("● ").append(r.optString("labelVi"))
                     .append(" — ").append(r.optString("stateVi"))
                     .append("\n    ").append(r.optString("detailVi"));
                }
                helperPanelRows = rows;
                helperPanelText = b.toString();
                helperPanelUpdatedAtMs = System.currentTimeMillis();
            } catch (Exception e) {
                helperPanelText = "Chưa đọc được trạng thái helper: "
                        + e.getClass().getSimpleName();
                helperPanelUpdatedAtMs = System.currentTimeMillis();
            }
            main.post(() -> {
                if (helperView != null) helperView.setText(helperPanelText);
                renderHelperCards();
            });
        }, "helper-panel-status").start();
    }
    private static int helperStateColor(String state) {
        if ("on".equals(state)) return Color.rgb(34,197,94);
        if ("frozen".equals(state)) return Color.rgb(125,211,252);
        if ("waiting".equals(state)) return Color.rgb(245,158,11);
        if ("error".equals(state)) return Color.rgb(248,113,113);
        if ("unknown".equals(state)) return Color.rgb(192,132,252);
        return Color.rgb(148,163,184);
    }
    private static String helperIcon(String id) {
        if ("helper".equals(id)) return "⚙";
        if ("adb_shell".equals(id)) return "◆";
        if ("adb_pair".equals(id)) return "❄";
        if ("termux".equals(id)) return ">_";
        if ("tailscale".equals(id)) return "◎";
        if ("adb".equals(id)) return "⌁";
        if ("virtual_display".equals(id)) return "▣";
        if ("vlm".equals(id)) return "◉";
        return "●";
    }
    private static void renderHelperCards() {
        if (helperList == null || appContext == null) return;
        Context base = helperList.getContext();
        // Refresh 2 giây/lần không được nhảy scroll về đầu (UI FAIL 0.9.104).
        final int keepScrollY = helperScroll == null ? 0 : helperScroll.getScrollY();
        helperList.removeAllViews();
        org.json.JSONArray rows = helperPanelRows;
        if (rows.length() == 0) {
            TextView empty = new TextView(base);
            empty.setText("Đang đọc trạng thái helper thật…");
            empty.setTextColor(Color.rgb(203,213,225));
            empty.setTextSize(12);
            empty.setPadding(dp(base,12), dp(base,8), dp(base,12), dp(base,8));
            helperList.addView(empty);
            { final android.widget.ScrollView sc = helperScroll; if (sc != null) sc.post(() -> { if (helperScroll == sc) sc.scrollTo(0, keepScrollY); }); }
            return;
        }
        for (int i = 0; i < rows.length(); i++) {
            org.json.JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            String state = r.optString("state");
            int color = helperStateColor(state);
            LinearLayout card = new LinearLayout(base);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(base,12), dp(base,4), dp(base,12), dp(base,4));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(24, Color.red(color), Color.green(color), Color.blue(color)));
            bg.setCornerRadius(dp(base,14));
            bg.setStroke(Math.max(1, dp(base,1)),
                    Color.argb(105, Color.red(color), Color.green(color), Color.blue(color)));
            card.setBackground(bg);
            TextView icon = new TextView(base);
            icon.setText(helperIcon(r.optString("id")));
            icon.setGravity(Gravity.CENTER);
            icon.setTextColor(color);
            icon.setTextSize(15);
            icon.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable iconBg = new GradientDrawable();
            iconBg.setShape(GradientDrawable.OVAL);
            iconBg.setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)));
            iconBg.setStroke(Math.max(1, dp(base,1)), Color.argb(150, Color.red(color), Color.green(color), Color.blue(color)));
            icon.setBackground(iconBg);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(base,32), dp(base,32));
            iconLp.rightMargin = dp(base,8);
            card.addView(icon, iconLp);
            LinearLayout texts = new LinearLayout(base);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView title = new TextView(base);
            // stateVi tô màu trạng thái riêng, phần còn lại giữ trắng/xám.
            String labelVi = r.optString("labelVi");
            String stateVi = r.optString("stateVi");
            String suffix = (r.optBoolean("verified", true)
                            || stateVi.contains("Chưa kiểm chứng")
                            ? "" : "  ·  chưa kiểm chứng");
            android.text.SpannableStringBuilder titleText =
                    new android.text.SpannableStringBuilder(labelVi + "  ·  ");
            int stateStart = titleText.length();
            titleText.append(stateVi);
            titleText.setSpan(new android.text.style.ForegroundColorSpan(color),
                    stateStart, titleText.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            titleText.append(suffix);
            title.setText(titleText);
            title.setTextColor(Color.rgb(241,245,249));
            title.setTextSize(13);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            // FontScale lớn không cắt: wrap tự do, không maxLines/ellipsis.
            title.setEllipsize(null);
            texts.addView(title);
            TextView detail = new TextView(base);
            String purpose = r.optString("purposeVi");
            String detailVi = r.optString("detailVi");
            String purposeCore = purpose.replace("Mục đích bật: ", "").trim();
            // Bỏ trùng purpose nhưng giữ phần còn lại của detail (vd thời
            // gian còn lại của phiên helper), không nuốt mất.
            String detailText;
            if (purpose.isEmpty()) detailText = detailVi;
            else if (!purposeCore.isEmpty() && detailVi.contains(purposeCore)) {
                String rest = detailVi.substring(
                        detailVi.indexOf(purposeCore) + purposeCore.length())
                        .replaceFirst("^\\s*[·\\-]\\s*", "").trim();
                detailText = rest.isEmpty() ? purpose : purpose + " · " + rest;
            } else detailText = detailVi.isEmpty() ? purpose
                    : purpose + " · " + detailVi;
            detail.setText(detailText);
            detail.setTextColor(Color.rgb(170,184,201));
            detail.setTextSize(12);
            detail.setEllipsize(null);
            texts.addView(detail);
            card.addView(texts, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            // Duration cột cố định 64dp bên phải, không chen vào title.
            TextView duration = new TextView(base);
            duration.setText(r.optString("durationVi"));
            duration.setTextColor(Color.rgb(148,163,184));
            duration.setTextSize(12);
            duration.setGravity(Gravity.END);
            duration.setEllipsize(null); // cột cố định 64dp, wrap không cắt
            LinearLayout.LayoutParams durLp = new LinearLayout.LayoutParams(
                    dp(base,64), LinearLayout.LayoutParams.WRAP_CONTENT);
            durLp.leftMargin = dp(base,8);
            card.addView(duration, durLp);
            // Thẻ cao theo nội dung, tối thiểu 44dp: fontScale lớn thẻ
            // tự cao lên và danh sách cuộn, không cắt chữ như cố định 44dp.
            card.setMinimumHeight(dp(base,44));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            cardLp.leftMargin = dp(base,4); cardLp.rightMargin = dp(base,4);
            cardLp.topMargin = dp(base,4); cardLp.bottomMargin = dp(base,4);
            helperList.addView(card, cardLp);
        }
        { final android.widget.ScrollView sc = helperScroll; if (sc != null) sc.post(() -> { if (helperScroll == sc) sc.scrollTo(0, keepScrollY); }); }
    }
    private static View.OnTouchListener panelSwipeListener(Context base) {
        final float[] down = new float[2];
        final boolean[] switched = new boolean[1];
        return (v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                down[0] = e.getRawX(); down[1] = e.getRawY(); switched[0] = false;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE && !switched[0]) {
                float dx = e.getRawX() - down[0];
                float dy = e.getRawY() - down[1];
                if (Math.abs(dx) > dp(base, 56) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    switched[0] = true;
                    String[] pages = {"journal", "helper", "agents"};
                    int cur = "helper".equals(panelPage) ? 1
                            : "agents".equals(panelPage) ? 2 : 0;
                    int next = dx < 0 ? Math.min(2, cur + 1)
                            : Math.max(0, cur - 1);
                    showPanelPage(base, pages[next]);
                    return true;
                }
            }
            return false;
        };
    }
    /** Renderer journal DUY NHẤT cho panel + app chính Việc gần nhất:
     *  cùng màu state/agent/indent 12dp/bước/%/lỗi. */
    public static CharSequence journalSpannable(Context ctx, int maxEntries) {
        ensureJournalLoaded(ctx);
        StringBuilder b = new StringBuilder();
        java.util.List<Integer> entryStarts = new java.util.ArrayList<>();
        java.util.List<Integer> entryColors = new java.util.ArrayList<>();
        java.util.List<Integer> detailStarts = new java.util.ArrayList<>();
        java.util.Set<Integer> detailLines = new java.util.HashSet<>();
        int lineNo = 0;
        java.text.SimpleDateFormat fmt =
            new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US);
        synchronized (eventHistory) {
            int start = Math.max(0, eventHistory.size()
                    - Math.max(1, maxEntries));
            int i = 0;
            for (org.json.JSONObject e : eventHistory) {
                if (i++ < start) continue;
                if (b.length() > 0) { b.append("\n"); lineNo++; }
                entryStarts.add(b.length());
                // Màu theo state thật của sự kiện, không suy từ chữ tiêu đề.
                entryColors.add(journalStateColor(e.optString("state")));
                String title0 = e.optString("titleVi");
                String icon = title0.startsWith("Đã sửa") ? "✓ "
                        : title0.contains("phát hiện lỗi") || title0.contains("Kẹt")
                                || !e.optString("errorVi").isEmpty() ? "! "
                        : title0.contains("kiểm chứng") || title0.contains("Kiểm chứng")
                                ? "◎ "
                        : "done".equals(e.optString("state")) ? "✓ "
                        : "executing".equals(e.optString("state")) ? "◐ " : "· ";
                String agent = e.optString("agentVi");
                if (agent.isEmpty()) agent = agentViForState(e.optString("state"));
                b.append(icon)
                 .append(fmt.format(new java.util.Date(e.optLong("atMs"))))
                 .append(" · ").append(agent)
                 .append(" · ").append(title0);
                int total = e.optInt("stepTotal");
                if (total > 0) b.append(" · bước ").append(e.optInt("stepCurrent"))
                    .append("/").append(total)
                    .append(" · ").append(Math.max(0, e.optInt("percent"))).append("%");
                String err = e.optString("errorVi");
                if (!err.isEmpty()) b.append(" · lỗi: ").append(err);
                String det = e.optString("detailVi");
                if (!e.optString("doneDetailVi").isEmpty())
                    det += (det.isEmpty() ? "" : "\n") + "Đã xong: "
                            + e.optString("doneDetailVi");
                if (!e.optString("nextDetailVi").isEmpty())
                    det += (det.isEmpty() ? "" : "\n") + "Tiếp: "
                            + e.optString("nextDetailVi");
                if (e.optInt("subTotal") > 0)
                    det += (det.isEmpty() ? "" : "\n") + "Bước con "
                            + e.optInt("subCurrent") + "/"
                            + e.optInt("subTotal");
                if (!det.isEmpty()) {
                    // Detail thụt 12dp cả dòng đầu lẫn dòng wrap bằng
                    // LeadingMarginSpan ở dưới, không đệm khoảng trắng.
                    b.append("\n");
                    detailStarts.add(b.length());
                    b.append(det);
                    for (int k = 1; k <= det.split("\n", -1).length; k++)
                        detailLines.add(lineNo + k);
                    lineNo += det.split("\n", -1).length;
                }
            }
        }
        String journalText = b.length() == 0 ? "Chưa có sự kiện" : b.toString();
        // Màu nhật ký theo state: dòng tiêu đề tô stateColor(state) của
        // đúng sự kiện đó; detail giữ xám mặc định của journalView.
        android.text.SpannableStringBuilder colored =
                new android.text.SpannableStringBuilder(journalText);
        for (int sIdx = 0; sIdx < entryStarts.size(); sIdx++) {
            int from = entryStarts.get(sIdx);
            int to = sIdx + 1 < entryStarts.size()
                    ? Math.max(from, entryStarts.get(sIdx + 1) - 1)
                    : journalText.length();
            int detailFrom = -1;
            for (int d : detailStarts) if (d > from && d <= to) detailFrom = d;
            int titleTo = detailFrom > from ? detailFrom - 1 : to;
            if (titleTo > from) {
                colored.setSpan(new android.text.style.ForegroundColorSpan(
                        entryColors.get(sIdx)), from, titleTo,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                colored.setSpan(new android.text.style.StyleSpan(
                        android.graphics.Typeface.BOLD), from, titleTo,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        // Indent 12dp: tiêu đề dòng đầu sát lề, wrap thụt 12dp; detail
        // thụt 12dp ngay từ dòng đầu (không chỉ dòng wrap).
        int indentPx = ctx == null ? 36 : dp(ctx, 12);
        for (int s = 0; s < entryStarts.size(); s++) {
            int from = entryStarts.get(s);
            int to = s + 1 < entryStarts.size()
                    ? Math.max(from, entryStarts.get(s + 1) - 1)
                    : journalText.length();
            int detailFrom = -1;
            for (int d : detailStarts) if (d > from && d <= to) detailFrom = d;
            int titleTo = detailFrom > from ? detailFrom - 1 : to;
            if (titleTo > from) colored.setSpan(
                    new android.text.style.LeadingMarginSpan.Standard(0, indentPx),
                    from, titleTo, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (detailFrom > from && to > detailFrom) colored.setSpan(
                    new android.text.style.LeadingMarginSpan.Standard(indentPx, indentPx),
                    detailFrom, to, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return colored;
    }
    private static void scheduleJournalSettledCheck() {
        main.removeCallbacks(journalScrollSettled);
        main.postDelayed(journalScrollSettled,
                AegisLogic.JOURNAL_SETTLE_MS);
    }
    private static void scheduleJournalResume(long delayMs) {
        main.removeCallbacks(journalResumeScroll);
        main.postDelayed(journalResumeScroll, delayMs);
    }
    /** Mỗi scroll-change thật (kéo tay hoặc fling sau thả) dời mốc
     *  dừng; hẹn 5 giây chỉ tính từ lần đổi cuối cùng. Cuộn lập
     *  trình tự kéo xuống không qua đây (không touching/fling). */
    private static void noteJournalScrollChanged(Context base) {
        if (journalScroll == null
                || (!journalUserTouching && !journalFlingActive)) return;
        journalLastScrollChangeAtMs = System.currentTimeMillis();
        if (journalScroll.getChildCount() > 0) {
            View child = journalScroll.getChildAt(0);
            int bottomGap = child.getHeight()
                    - (journalScroll.getScrollY()
                            + journalScroll.getHeight());
            journalScrolledAway = bottomGap > dp(base, 48);
        }
        main.removeCallbacks(journalResumeScroll);
        // Flick từ đáy: scroll-change đầu tiên còn gần đáy
        // (scrolledAway=false) vẫn là fling đang chạy, không tắt
        // flingActive; chỉ settled check mới tắt khi dừng thật.
        if (!journalUserTouching) scheduleJournalSettledCheck();
    }
    private static void updateJournal() {
        if (journalView == null) return;
        CharSequence colored = journalSpannable(
                journalView.getContext(), 40);
        if (String.valueOf(colored).equals(
                String.valueOf(journalView.getText()))) return;
        int journalScrollY = journalScroll == null ? 0
                : journalScroll.getScrollY();
        journalView.setText(colored);
        final android.widget.ScrollView jScroll = journalScroll;
        if (jScroll != null) {
            // Không đụng: tin mới tự kéo xuống mới nhất ngay. Đang
            // chạm/fling (kể cả flick từ đáy chưa rời đáy) hoặc chưa
            // settled đủ 5s từ mốc dừng thật: giữ vị trí, không tự
            // kéo đánh nhau với fling. Kiểm lại ngay lúc post chạy
            // vì fling có thể bắt đầu sau khi update được xếp hàng.
            final int keepY = journalScrollY;
            jScroll.post(() -> {
                if (journalScroll != jScroll) return;
                boolean auto = AegisLogic.journalAutoScroll(
                        journalUserTouching, journalReleasedAtMs,
                        journalLastScrollChangeAtMs,
                        System.currentTimeMillis(),
                        journalScrolledAway, journalFlingActive);
                if (auto) {
                    journalScrolledAway = false;
                    journalFlingActive = false;
                    journalReleasedAtMs = 0;
                    jScroll.fullScroll(View.FOCUS_DOWN);
                } else {
                    jScroll.scrollTo(0, keepY);
                }
            });
        }
    }
    private static String labelFor(String s) {
        if ("processing".equals(s)) return "Đang xử lý yêu cầu";
        if ("waiting_lead".equals(s)) return "Đang chờ Lead nhận việc";
        if ("lead_creating".equals(s)) return "Lead đang nghĩ/soạn playbook";
        if ("transferring_playbook".equals(s)) return "Đang chuyển playbook xuống máy";
        if ("capturing_lead".equals(s)) return "Đang chụp/đọc màn hình hỏi Lead";
        if ("executing".equals(s)) return "Đang thực thi";
        if ("waiting_app".equals(s)) return "Đang chờ app/màn hình";
        if ("verifying".equals(s)) return "Đang kiểm chứng kết quả";
        if ("retrying".equals(s)) return "Đang thử lại an toàn";
        if ("needs_confirmation".equals(s)) return "Cần bạn xác nhận";
        if ("helper_on".equals(s)) return "Đang bật app phụ trợ";
        if ("helper_off".equals(s)) return "Đang tắt/đóng băng app phụ trợ";
        if ("done".equals(s)) return "Đã làm xong";
        if ("cancelled".equals(s)) return "Đã hủy yêu cầu";
        if ("stuck".equals(s)) return "Đang kẹt, cần xử lý tiếp";
        return "Sẵn sàng";
    }

    private static boolean isCancellableState(String s) {
        return isAnimatedState(s);
    }
    /** Confirm/Hủy/actionRow tính và áp đồng bộ trong MỘT lượt:
     *  text + Xác nhận + Hủy + layout 50/50/trọn hàng + actionRow
     *  cùng hiện/ẩn một nhịp, không debounce làm confirm trọn hàng
     *  rồi co nửa hàng (reflow), không actionRow rỗng. Hủy chỉ nằm
     *  trong khung mở khi needs_confirmation hoặc có request thật. */
    private static View choiceButton(int index) {
        return choiceRow != null && index >= 0
                && index < choiceRow.getChildCount()
                ? choiceRow.getChildAt(index) : null;
    }
    private static void updateConfirmVisibility() {
        org.json.JSONObject pendingConfirm = appContext == null ? null
                : PlaybookEngine.pendingConfirmJson(appContext);
        boolean needsConfirm = "needs_confirmation".equals(state);
        // Panel thu gọn: confirm text/nút không hiện (bounds [-1]);
        // needs_confirmation tự mở panel, Hào thu gọn là ẩn thật.
        boolean showText = AegisLogic.confirmTextShows(expanded,
                needsConfirm) && confirmScroll != null;
        boolean showConfirm = AegisLogic.confirmButtonShows(expanded,
                needsConfirm, pendingConfirm != null);
        boolean showCancel = expanded && ConfirmCardQueue.pending(
                appContext == null ? null : appContext) == null
                && (needsConfirm
                || (isCancellableState(state) && appContext != null
                    && PlaybookEngine.hasCancellableRequest(appContext)));
        cancelDesiredVisible = showCancel;
        cancelVisibilityGeneration++;
        if (confirmText != null) {
            String text = !detailLabel.isEmpty() ? detailLabel
                    : !errorLabel.isEmpty() ? errorLabel : stateLabel;
            if (pendingConfirm != null
                    && !pendingConfirm.optString("text").isEmpty())
                text = text + "\nYêu cầu: \u201c"
                        + pendingConfirm.optString("text") + "\u201d";
            confirmText.setText(text);
            confirmText.setVisibility(showText ? View.VISIBLE : View.GONE);
        }
        if (confirmScroll != null)
            confirmScroll.setVisibility(showText ? View.VISIBLE : View.GONE);
        if (confirmButton != null) {
            // Chỉ hiện Xác nhận khi có pending thật còn hạn; luồng khác
            // phát needs_confirmation không biến nút thành nút giả.
            confirmButton.setVisibility(showConfirm ? View.VISIBLE : View.GONE);
            String pendingId = pendingConfirm == null ? ""
                    : pendingConfirm.optString("id");
            confirmButton.setEnabled(pendingConfirm != null
                    && !pendingId.equals(confirmInFlightId));
        }
        if (cancelButton != null)
            cancelButton.setVisibility(showCancel ? View.VISIBLE : View.GONE);
        // Một nút trọn hàng / hai nút 50-50 cao 48dp: layout math
        // thuần AegisLogic, áp cùng lượt với visibility ở trên.
        AegisLogic.ConfirmLayout cl = AegisLogic.confirmLayout(
                showConfirm, showCancel);
        if (confirmButton != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    cl.confirmFull
                            ? LinearLayout.LayoutParams.MATCH_PARENT : 0,
                    dp(confirmButton.getContext(), 48),
                    cl.confirmWeight);
            lp.rightMargin = dp(confirmButton.getContext(),
                    cl.confirmRightMarginDp);
            confirmButton.setLayoutParams(lp);
        }
        if (cancelButton != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    cl.cancelFull
                            ? LinearLayout.LayoutParams.MATCH_PARENT : 0,
                    dp(cancelButton.getContext(), 48),
                    cl.cancelWeight);
            lp.leftMargin = dp(cancelButton.getContext(),
                    cl.cancelLeftMarginDp);
            cancelButton.setLayoutParams(lp);
        }
        // Thẻ lựa chọn chờ Hào: hiện 3 nút trong panel, chọn xong
        // ghi bền + báo Lead qua status, không tự làm trước.
        org.json.JSONObject card = appContext == null ? null
                : ConfirmCardQueue.pending(appContext);
        if (choiceRow != null) {
            String cid = card == null ? "" : card.optString("id");
            if (!cid.equals(choiceCardId)) {
                choiceCardId = cid;
                choiceRow.removeAllViews();
                if (card != null && appContext != null) {
                    org.json.JSONArray ch = card.optJSONArray("choices");
                    if (ch != null) for (int i = 0; i < ch.length(); i++) {
                        final String choice = ch.optString(i);
                        Button b = new Button(appContext);
                        b.setAllCaps(false);
                        b.setText(choice);
                        b.setContentDescription("choice-" + choice);
                        b.setTextSize(15);
                        b.setTypeface(Typeface.DEFAULT_BOLD);
                        b.setTextColor(Color.rgb(241, 245, 249));
                        b.setSingleLine(true);
                        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        b.setPadding(dp(appContext, 16), 0,
                                dp(appContext, 16), 0);
                        GradientDrawable choiceBg = new GradientDrawable();
                        choiceBg.setColor(Color.rgb(30, 41, 59));
                        choiceBg.setCornerRadius(dp(appContext, 14));
                        choiceBg.setStroke(Math.max(1, dp(appContext, 1)),
                                Color.argb(170, 56, 189, 248));
                        b.setBackground(choiceBg);
                        b.setMinHeight(dp(appContext, 52));
                        b.setOnClickListener(v -> {
                            try { ConfirmCardQueue.choose(appContext, cid, choice); }
                            catch (Throwable ignored) {}
                            choiceCardId = "";
                            updateConfirmVisibility();
                        });
                        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                        blp.topMargin = dp(appContext, 6);
                        choiceRow.addView(b, blp);
                    }
                }
            }
            choiceRow.setVisibility(expanded && card != null
                    ? View.VISIBLE : View.GONE);
            if (card != null && confirmText != null) {
                confirmText.setText(card.optString("titleVi")
                        + "\n" + card.optString("detailVi"));
                confirmText.setVisibility(expanded ? View.VISIBLE : View.GONE);
                if (confirmScroll != null) confirmScroll.setVisibility(
                        expanded ? View.VISIBLE : View.GONE);
            }
        }
        if (actionRow != null)
            actionRow.setVisibility(AegisLogic.actionRowVisible(
                    showText, showConfirm, showCancel)
                    || (expanded && card != null)
                    ? View.VISIBLE : View.GONE);
        if (expanded && appContext != null && root != null)
            root.post(() -> adjustExpandedForKeyboard(appContext));
    }
    private static void updateCancelVisibility() {
        // Đồng bộ ngay, không debounce hai nhịp gây reflow confirm.
        updateConfirmVisibility();
    }
    public static void cancelForTest(Context ctx) {
        main.post(() -> cancelRequest(ctx.getApplicationContext()));
    }
    private static void cancelRequest(Context base) {
        new Thread(() -> {
            try {
                org.json.JSONObject r = PlaybookEngine.cancelCurrent(base);
                String text = r.optString("text", "");
                if (r.optBoolean("cancelled")) {
                    if (!text.isEmpty()) restoreInputOnFailure(text);
                    setState(base, "cancelled", r.optString("noteVi", "Đã hủy yêu cầu"));
                    main.postDelayed(() -> {
                        if ("cancelled".equals(state)) setState(base, "idle", "Sẵn sàng");
                    }, 6000);
                } else if ("needs_confirmation".equals(state)) {
                    setState(base, "cancelled", "Đã hủy yêu cầu cần xác nhận");
                } else if ("stuck".equals(state)) {
                    setState(base, "cancelled", "Đã hủy trạng thái kẹt");
                } else {
                    setState(base, "idle", "Không có yêu cầu đang chạy để hủy");
                }
            } catch (Exception e) {
                setState(base, "stuck", "Không hủy được: " + e.getClass().getSimpleName());
            }
        }, "floating-cancel").start();
    }
    private static void attach(Context ctx) {
        appContext = ctx.getApplicationContext();
        if (root != null || !LocalAgent.enabled) return;
        // Một icon chính duy nhất: root mồ côi còn attached thì gỡ
        // trước; gỡ không hết thì KHÔNG tạo icon thứ hai.
        if (orphanRoot != null) {
            try {
                WindowManager ow = (WindowManager) orphanRoot.getContext()
                        .getSystemService(Context.WINDOW_SERVICE);
                if (ow != null) ow.removeViewImmediate(orphanRoot);
            } catch (Throwable ignored) {}
            if (orphanRoot.isAttachedToWindow()) {
                // Gỡ không hết: ẩn hẳn mồ côi rồi mới attach, màn
                // hình chỉ còn MỘT icon dù cửa sổ cũ chưa chết.
                try {
                    orphanRoot.setVisibility(View.GONE);
                    orphanRoot.setAlpha(0f);
                } catch (Throwable ignored) {}
                lastAttachError = "orphan_hidden_single_icon_guard";
            }
            orphanRoot = null;
        }
        overlayPermission = Settings.canDrawOverlays(ctx);
        ControlAccessibilityService a11y = AppState.accessibility;
        // Đo thật HyperOS 29/12/2026: TYPE_APPLICATION_OVERLAY hiện ở
        // launcher/Lịch/Muse nhưng bị ẩn trong Cài đặt dù status/window
        // báo VISIBLE/attached. TYPE_ACCESSIBILITY_OVERLAY hiện cả Cài đặt.
        // Ưu tiên Trợ năng; application overlay chỉ dự phòng khi service
        // chưa nối mà quyền hiển thị trên app khác đã cấp. Bank mode vẫn
        // stop() thật và tắt Trợ năng, không lách ngân hàng.
        overlayType = a11y != null || !overlayPermission
                ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                : WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        Context base = a11y != null ? a11y : ctx;
        WindowManager wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) { lastAttachError = "no_window_manager"; return; }
        // Gỡ bubble cũ còn sót từ attach trước (tham chiếu sắp bị ghi
        // đè): một bubble duy nhất, không hộp thoại cũ chồng sau.
        if (bubbleRoot != null) {
            try { wm.removeView(bubbleRoot); } catch (Exception ignored) {}
            bubbleRoot = null; bubbleParams = null;
        }

        try { dockSide = base.getSharedPreferences("floating", Context.MODE_PRIVATE)
                .getString("dockSide", "right"); } catch (Exception ignored) {}
        if (!"left".equals(dockSide)) dockSide = "right";
        LinearLayout container = new LinearLayout(base);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.TOP
                | ("right".equals(dockSide) ? Gravity.END : Gravity.START));

        circle = new FrameLayout(base);
        circle.setContentDescription("Mở khung Hỏi Aegis");
        circle.setBackground(null);
        orbView = new OrbView(base);
        FrameLayout.LayoutParams orbLp = new FrameLayout.LayoutParams(dp(base, 64), dp(base, 64));
        orbLp.gravity = Gravity.CENTER;
        circle.addView(orbView, orbLp);
        int size = dp(base, 64);
        LinearLayout topRow = new LinearLayout(base);
        topRowView = topRow;
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(("right".equals(dockSide) ? Gravity.END : Gravity.START)
                | Gravity.CENTER_VERTICAL);
        // Hộp thoại là cửa sổ riêng FLAG_NOT_TOUCHABLE: nhìn thấy nhưng
        // cảm ứng/AI thao tác xuyên qua, không chặn phần tử mục tiêu.
        bubbleRoot = new LinearLayout(base);
        bubbleRoot.setOrientation(LinearLayout.HORIZONTAL);
        bubbleRoot.setGravity(Gravity.CENTER_VERTICAL);
        bubbleRoot.setClickable(false); bubbleRoot.setFocusable(false);
        detailBubble = new LinearLayout(base);
        detailBubble.setOrientation(LinearLayout.VERTICAL);
        detailBubble.setPadding(dp(base,12), dp(base,8), dp(base,12), dp(base,8));
        detailBubble.setVisibility(View.GONE);
        detailTitle = new TextView(base);
        detailTitle.setTextColor(Color.rgb(241,245,249)); detailTitle.setTextSize(13);
        detailTitle.setTypeface(Typeface.DEFAULT_BOLD); detailTitle.setEllipsize(null);
        detailBubble.addView(detailTitle);
        detailText = new TextView(base);
        detailText.setTextColor(Color.rgb(203,213,225)); detailText.setTextSize(12);
        detailText.setEllipsize(null);
        detailBubble.addView(detailText);
        detailMeta = new TextView(base);
        detailMeta.setTextColor(Color.rgb(148,197,255)); detailMeta.setTextSize(12);
        // Bubble meta/title/detail không cắt bước/%/giây/lỗi: wrap tự do,
        // không maxLines, không ellipsis; chiều cao clamp theo màn hình
        // ở positionBubbleWindow.
        detailMeta.setEllipsize(null);
        detailBubble.addView(detailMeta);
        detailBubble.setClickable(false); detailBubble.setFocusable(false);
        // Cuộn tới meta khi bubble cap chiều cao (dài/font lớn).
        bubbleScroll = new ScrollView(base);
        bubbleScroll.setVerticalScrollBarEnabled(true);
        bubbleScroll.setFillViewport(true);
        bubbleScroll.setClickable(false); bubbleScroll.setFocusable(false);
        bubbleScroll.setVisibility(View.GONE);
        bubbleScroll.addView(detailBubble, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        bubbleArrow = new TextView(base);
        bubbleArrow.setText("right".equals(dockSide) ? "\u25B6" : "\u25C0");
        bubbleArrow.setTextSize(14);
        bubbleArrow.setTextColor(Color.rgb(148,197,255));
        bubbleArrow.setVisibility(View.GONE);
        bubbleArrow.setClickable(false); bubbleArrow.setFocusable(false);
        if ("right".equals(dockSide)) {
            bubbleRoot.addView(bubbleScroll, new LinearLayout.LayoutParams(dp(base,172),
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            bubbleRoot.addView(bubbleArrow, new LinearLayout.LayoutParams(dp(base,22),
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        } else {
            bubbleRoot.addView(bubbleArrow, new LinearLayout.LayoutParams(dp(base,22),
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            bubbleRoot.addView(bubbleScroll, new LinearLayout.LayoutParams(dp(base,172),
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        bubbleRoot.setVisibility(View.GONE);
        topRow.addView(circle, new LinearLayout.LayoutParams(size, size));
        container.addView(topRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        updateDetailBubble();
        // Idle KHÔNG còn viên thuốc luôn hiện cạnh icon (Hào báo vướng
        // 29/12/2026): giữ icon tròn một mình cho gọn. Bật idle bằng
        // giữ icon tròn ~0,6 giây hoặc nút ☾ Idle trong khung mở.
        idleButton = null;

        // Không còn hộp thuốc Hủy cạnh icon tròn (Hào báo ẩn/hiện liên tục,
        // vướng 29/12/2026). Nút Hủy duy nhất nằm trong thẻ trạng thái của
        // khung mở, ổn định theo activeRequest thật + debounce.

        panel = new LinearLayout(base);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(cardBg(base));
        panel.setPadding(dp(base,16), dp(base,16), dp(base,16), dp(base,16));
        panel.setVisibility(View.GONE);

        TextView title = new TextView(base);
        panelTitle = title;
        title.setText("Hỏi Aegis");
        title.setLetterSpacing(0.01f);
        title.setSingleLine(true);
        title.setTextColor(Color.rgb(241,245,249));
        title.setTextSize(18);
        // Vùng kéo/chạm title cao tối thiểu 48dp, chữ căn giữa dọc;
        // keyboard math tính đúng 48dp này (panelTitleNaturalH).
        title.setMinHeight(dp(base, AegisLogic.PANEL_TITLE_MIN_HEIGHT_DP));
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(0, 0, 0, 0); title.setTypeface(Typeface.DEFAULT_BOLD);
        panelTitleNaturalH = dp(base, AegisLogic.PANEL_TITLE_MIN_HEIGHT_DP);
        title.setContentDescription(
                "Kéo để di chuyển panel, chạm để thu nhỏ hoặc mở rộng");
        // Kéo tiêu đề di chuyển panel (tránh vùng AI sắp chạm), chạm
        // tiêu đề thu nhỏ/mở rộng. Ngoài panel cảm ứng xuyên qua vì
        // cửa sổ overlay chỉ rộng bằng panel + NOT_TOUCH_MODAL.
        final float[] titleDown = new float[4];
        final boolean[] titleDragged = new boolean[1];
        title.setOnTouchListener((v, e) -> {
            if (params == null || root == null) return false;
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    titleDown[0] = e.getRawX(); titleDown[1] = e.getRawY();
                    titleDown[2] = params.x; titleDown[3] = params.y;
                    titleDragged[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - titleDown[0];
                    float dy = e.getRawY() - titleDown[1];
                    if (Math.abs(dx) > 12 || Math.abs(dy) > 12)
                        titleDragged[0] = true;
                    if (titleDragged[0]) {
                        // Kéo panel: chỉ clamp trong màn hình, không
                        // snap dock; ghi vị trí để compact/expand giữ.
                        int width = params.width > 0 ? params.width
                                : panelWidthPx(base);
                        int maxX = Math.max(0, screenWidth(base) - width);
                        int rootH = root.getHeight() > 0
                                ? root.getHeight() : dp(base, 120);
                        int maxY = Math.max(0, base.getResources()
                                .getDisplayMetrics().heightPixels - rootH);
                        params.x = AegisLogic.clampInt(
                                (int) (titleDown[2] + dx), 0, maxX);
                        params.y = AegisLogic.clampInt(
                                (int) (titleDown[3] + dy), 0, maxY);
                        panelUserPositioned = true;
                        panelUserX = params.x; panelUserY = params.y;
                        try { wm.updateViewLayout(container, params); }
                        catch (Exception ignored) {}
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (titleDragged[0]) {
                        panelUserPositioned = true;
                        panelUserX = params.x; panelUserY = params.y;
                    } else if (e.getAction() == MotionEvent.ACTION_UP) {
                        panelAutoCompact = false;
                        setPanelCompact(base, !panelCompact);
                    }
                    return true;
                default:
                    return false;
            }
        });
        panel.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        input = new EditText(base);
        input.setHint("Ví dụ: Mở Zalo");
        input.setHintTextColor(Color.rgb(148,163,184));
        input.setTextColor(Color.WHITE);
        input.setMinLines(1); input.setMaxLines(3);
        input.setTextSize(16);
        input.setMinHeight(dp(base,48));
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setLineSpacing(dp(base,4), 1.15f);
        input.setPadding(dp(base,16), dp(base,8), dp(base,48), dp(base,8));
        GradientDrawable inputBg = new GradientDrawable();
        inputBg.setColor(Color.rgb(8, 13, 24));
        inputBg.setCornerRadius(dp(base,18));
        inputBg.setStroke(Math.max(1, dp(base,1)), Color.argb(80, 148, 197, 255));
        input.setBackground(inputBg);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                inputTextLength = s == null ? 0 : s.length();
                // Ô nhập phình 1->3 dòng: co khung trang ngay, không chờ
                // IME inset đổi (inset overlay hay =0, không đáng tin).
                if (expanded && root != null)
                    root.post(() -> adjustExpandedForKeyboard(base));
            }
        });
        input.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            if (expanded && (b - t) != (ob - ot) && root != null)
                root.post(() -> adjustExpandedForKeyboard(base));
        });
        input.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN
                    && !panelInputFocused) {
                panelInputFocused = true;
                if (params != null && root != null) {
                    params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
                    params.softInputMode =
                            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
                    try { wm.updateViewLayout(container, params); }
                    catch (Exception ignored) {}
                }
                v.post(() -> {
                    v.requestFocus();
                    InputMethodManager imm = (InputMethodManager)
                            base.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(v,
                            InputMethodManager.SHOW_IMPLICIT);
                    adjustExpandedForKeyboard(base);
                });
            }
            return false;
        });
        FrameLayout inputRow = new FrameLayout(base);
        inputRowView = inputRow;
        inputRow.addView(input, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        Button send = new Button(base);
        // Hào chốt 29/12/2026: mũi tên hướng phải, vòng tròn vừa trong
        // khung nhập (36dp trong khung cao 48dp), không bự hơn khung.
        send.setAllCaps(false); send.setText("→");
        send.setContentDescription("Gửi yêu cầu");
        send.setTextSize(18); send.setMinWidth(0); send.setMinHeight(0);
        send.setPadding(0, 0, 0, dp(base,1));
        send.setTextColor(Color.rgb(8,13,24)); send.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable sendBg = new GradientDrawable();
        sendBg.setShape(GradientDrawable.OVAL);
        sendBg.setColor(Color.rgb(248,250,252));
        send.setBackground(sendBg);
        send.setOnClickListener(v -> sendRequest(base));
        FrameLayout.LayoutParams sendLp = new FrameLayout.LayoutParams(dp(base,36), dp(base,36));
        sendLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        sendLp.rightMargin = dp(base,8);
        inputRow.addView(send, sendLp);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        inputLp.bottomMargin = dp(base,8);
        panel.addView(inputRow, inputLp);

        // Thẻ trạng thái riêng (Hào chỉ ảnh 29/12/2026): icon động + chữ
        // tiếng Việt + đếm giây, tách khỏi ô nhập và nút Gửi.
        statusCard = new LinearLayout(base);
        statusCard.setOrientation(LinearLayout.HORIZONTAL);
        statusCard.setGravity(Gravity.CENTER_VERTICAL);
        statusCard.setPadding(dp(base,12), dp(base,8), dp(base,12), dp(base,8));
        statusOrb = new OrbView(base);
        LinearLayout.LayoutParams statusIconLp = new LinearLayout.LayoutParams(dp(base,44), dp(base,44));
        statusIconLp.rightMargin = dp(base,12);
        statusCard.addView(statusOrb, statusIconLp);
        LinearLayout statusTextBox = new LinearLayout(base);
        statusTextBox.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(base);
        status.setTextColor(Color.rgb(241,245,249));
        status.setTextSize(15);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setLineSpacing(dp(base,2), 1.12f);
        statusTextBox.addView(status, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        statusElapsed = new TextView(base);
        statusElapsed.setTextColor(Color.rgb(148,163,184));
        statusElapsed.setTextSize(13);
        statusTextBox.addView(statusElapsed, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        statusCard.addView(statusTextBox, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        actionRow = new LinearLayout(base);
        actionRow.setOrientation(LinearLayout.VERTICAL);
        actionRow.setVisibility(View.GONE);
        confirmText = new TextView(base);
        confirmText.setTextColor(Color.rgb(254,243,199));
        confirmText.setTextSize(14);
        confirmText.setLineSpacing(dp(base,2), 1.15f);
        confirmText.setPadding(dp(base,12), dp(base,8), dp(base,12), dp(base,8));
        GradientDrawable confirmCardBg = new GradientDrawable();
        confirmCardBg.setColor(Color.argb(30, 245, 158, 11));
        confirmCardBg.setCornerRadius(dp(base,14));
        confirmCardBg.setStroke(Math.max(1, dp(base,1)), Color.argb(150, 245, 158, 11));
        confirmText.setBackground(confirmCardBg);
        confirmText.setVisibility(View.GONE);
        // Confirm dài/fontScale lớn: cuộn trong khung riêng, không đẩy
        // AFK xuống dưới bàn phím (chiều cao cap ở adjustExpandedForKeyboard).
        confirmScroll = new ScrollView(base);
        confirmScroll.setVerticalScrollBarEnabled(true);
        confirmScroll.setFillViewport(true);
        confirmScroll.addView(confirmText, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        confirmScroll.setVisibility(View.GONE);
        LinearLayout.LayoutParams confirmTextLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        confirmTextLp.bottomMargin = dp(base,8);
        actionRow.addView(confirmScroll, confirmTextLp);
        LinearLayout confirmButtons = new LinearLayout(base);
        confirmButtons.setOrientation(LinearLayout.HORIZONTAL);
        confirmButtons.setGravity(Gravity.CENTER_VERTICAL);
        actionRow.addView(confirmButtons, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        confirmButton = new Button(base);
        confirmButton.setAllCaps(false);
        confirmButton.setText("Xác nhận");
        confirmButton.setContentDescription("Xác nhận yêu cầu");
        confirmButton.setTextColor(Color.rgb(187,247,208));
        confirmButton.setTextSize(14);
        confirmButton.setTypeface(Typeface.DEFAULT_BOLD);
        confirmButton.setMinHeight(dp(base, 48));
        confirmButton.setMinWidth(0); confirmButton.setSingleLine(true);
        confirmButton.setPadding(dp(base, 12), 0, dp(base, 12), 0);
        GradientDrawable confirmBg = new GradientDrawable();
        confirmBg.setColor(Color.argb(34, 34, 197, 94));
        confirmBg.setCornerRadius(dp(base, 999));
        confirmBg.setStroke(Math.max(1, dp(base,1)), Color.argb(170, 34, 197, 94));
        confirmButton.setBackground(confirmBg);
        confirmButton.setVisibility(View.GONE);
        confirmButton.setOnClickListener(v -> {
            org.json.JSONObject pc = PlaybookEngine.pendingConfirmJson(base);
            String pid = pc == null ? "" : pc.optString("id");
            if (!pid.isEmpty() && pid.equals(confirmInFlightId)) return;
            confirmInFlightId = pid;
            v.setEnabled(false);
            // Xác nhận thật: nối PlaybookEngine.confirmPending, kết quả
            // thật mới đổi trạng thái; không pending thì báo kẹt rõ.
            collapse(base);
            new Thread(() -> {
                try {
                    org.json.JSONObject r = PlaybookEngine.confirmPending(base);
                    String action = r.optString("action", "?");
                    if ("escalate_cloud".equals(action))
                        setState(base, "waiting_lead", "Đã xác nhận, đang đánh thức Lead");
                    else if ("confirmed_negated".equals(action))
                        setState(base, "done", r.optString("reply", "Đã xác nhận"));
                    else if (r.optBoolean("ok") && !"ask_user".equals(action))
                        setState(base, "done", "Đã làm xong sau xác nhận");
                    else if ("ask_user".equals(action))
                        event(base, "needs_confirmation", "Cần bạn xác nhận",
                                r.optString("reply", "Cần bạn xác nhận"),
                                "Chờ bạn xác nhận", 0, 0, 0,
                                r.optString("reply", ""), 0);
                    else if (r.optBoolean("executed"))
                        setState(base, "stuck", "Đã chạy một phần rồi kẹt ở bước "
                                + (r.optInt("failedStep", -1) + 1)
                                + ", đã dừng an toàn");
                    else
                        setState(base, "stuck",
                                r.optString("reply", "Không xác nhận được"));
                } catch (Exception e) {
                    setState(base, "stuck", "Không xác nhận được: "
                            + e.getClass().getSimpleName());
                } finally {
                    // Kết thúc lượt: clear in-flight + bật lại nút cho
                    // pending mới (nếu có), không disabled vĩnh viễn.
                    main.post(() -> {
                        if (pid.equals(confirmInFlightId)) confirmInFlightId = "";
                        updateConfirmVisibility();
                    });
                }
            }, "floating-confirm").start();
        });
        // Hào chốt 29/12/2026: hai nút chia hết hàng, mỗi nút nửa hàng.
        LinearLayout.LayoutParams confirmLp = new LinearLayout.LayoutParams(
                0, dp(base, 48), 1f);
        confirmLp.rightMargin = dp(base, 4);
        confirmButtons.addView(confirmButton, confirmLp);
        cancelButton = new Button(base);
        cancelButton.setAllCaps(false);
        cancelButton.setText("Hủy yêu cầu");
        cancelButton.setContentDescription("Hủy yêu cầu đang chạy");
        cancelButton.setTextColor(Color.rgb(252,165,165));
        cancelButton.setTextSize(14);
        cancelButton.setTypeface(Typeface.DEFAULT_BOLD);
        cancelButton.setMinHeight(dp(base, 48));
        cancelButton.setMinWidth(0); cancelButton.setSingleLine(true);
        cancelButton.setPadding(dp(base, 12), 0, dp(base, 12), 0);
        GradientDrawable cancelBg = new GradientDrawable();
        cancelBg.setColor(Color.argb(28, 248, 113, 113));
        cancelBg.setCornerRadius(dp(base, 999));
        cancelBg.setStroke(Math.max(1, dp(base,1)), Color.argb(150, 248, 113, 113));
        cancelButton.setBackground(cancelBg);
        cancelButton.setVisibility(View.GONE);
        cancelButton.setOnClickListener(v -> cancelRequest(base));
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                0, dp(base, 48), 1f);
        cancelLp.leftMargin = dp(base, 4);
        confirmButtons.addView(cancelButton, cancelLp);
        // Thẻ xác nhận nhiều lựa chọn (vd dọn APK): nút xếp dọc
        // dưới hàng Xác nhận/Hủy, dựng lại khi thẻ chờ đổi.
        choiceRow = new LinearLayout(base);
        choiceRow.setOrientation(LinearLayout.VERTICAL);
        choiceRow.setVisibility(View.GONE);
        actionRow.addView(choiceRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        // Hào chốt 29/12/2026: bỏ thẻ trạng thái lớn trùng icon/nhật ký.
        // Chỉ giữ hàng Xác nhận/Hủy khi thật cần; chỗ trống dành nhật ký.
        LinearLayout.LayoutParams actionRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        actionRowLp.bottomMargin = dp(base,8);
        panel.addView(actionRow, actionRowLp);
        // Ba trang: Nhật ký | Helper | Danh sách AI, vuốt ngang hoặc
        // chạm tab; xem được lúc AI đang thao tác máy.
        pageTabs = new LinearLayout(base);
        pageTabs.setOrientation(LinearLayout.HORIZONTAL);
        pageTabs.setPadding(0, 0, 0, dp(base,8));
        journalTab = new Button(base);
        journalTab.setAllCaps(false); journalTab.setText("Nhật ký");
        journalTab.setContentDescription("Trang nhật ký Lead Aegis");
        journalTab.setTextSize(13); journalTab.setMinHeight(dp(base,48));
        journalTab.setOnClickListener(v -> showPanelPage(base, "journal"));
        helperTab = new Button(base);
        helperTab.setAllCaps(false); helperTab.setText("Helper");
        helperTab.setContentDescription("Trang trạng thái helper");
        helperTab.setTextSize(13); helperTab.setMinHeight(dp(base,48));
        helperTab.setOnClickListener(v -> showPanelPage(base, "helper"));
        agentsTab = new Button(base);
        agentsTab.setAllCaps(false); agentsTab.setText("Danh sách AI");
        agentsTab.setContentDescription(
                "Trang danh sách AI Lead và sáu subagent");
        agentsTab.setTextSize(13); agentsTab.setMinHeight(dp(base,48));
        agentsTab.setOnClickListener(v -> showPanelPage(base, "agents"));
        for (Button tab : new Button[]{journalTab, helperTab, agentsTab}) {
            tab.setMinWidth(0);
            tab.setSingleLine(true);
            tab.setPadding(dp(base, 4), 0, dp(base, 4), 0);
        }
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0, dp(base,48), 1f);
        tabLp.rightMargin = dp(base,8);
        pageTabs.addView(journalTab, tabLp);
        LinearLayout.LayoutParams tabLp2 = new LinearLayout.LayoutParams(0, dp(base,48), 0.85f);
        tabLp2.rightMargin = dp(base,8);
        pageTabs.addView(helperTab, tabLp2);
        pageTabs.addView(agentsTab, new LinearLayout.LayoutParams(0, dp(base,48), 1.35f));
        panel.addView(pageTabs, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        panelPageFrame = new FrameLayout(base);
        GradientDrawable pageBg = new GradientDrawable();
        pageBg.setColor(Color.argb(18, 148, 197, 255));
        pageBg.setCornerRadius(dp(base,16));
        pageBg.setStroke(Math.max(1, dp(base,1)), Color.argb(52, 148, 197, 255));
        panelPageFrame.setBackground(pageBg);
        journalView = new TextView(base);
        journalView.setTextColor(Color.rgb(203,213,225));
        journalView.setTextSize(12);
        journalView.setLineSpacing(dp(base,2), 1.15f);
        journalView.setPadding(dp(base,12), dp(base,8), dp(base,12), dp(base,8));
        GradientDrawable journalBg = new GradientDrawable();
        journalBg.setColor(Color.argb(18, 148, 197, 255));
        journalBg.setCornerRadius(dp(base,16));
        journalBg.setStroke(Math.max(1, dp(base,1)), Color.argb(52, 148, 197, 255));
        journalScroll = new ScrollView(base);
        journalScroll.setVerticalScrollBarEnabled(false);
        journalScroll.setFillViewport(true);
        journalScroll.setVerticalFadingEdgeEnabled(true);
        journalScroll.setFadingEdgeLength(dp(base,16));
        journalScroll.setClipToPadding(false);
        View.OnTouchListener journalSwipe = panelSwipeListener(base);
        // Fling sau thả tay vẫn phát scroll-change: mỗi lần đổi dời
        // mốc dừng thật, settled rồi mới hẹn 5 giây tự kéo lại.
        journalScroll.setOnScrollChangeListener(
                (v, scrollX, scrollY, oldScrollX, oldScrollY) ->
                        noteJournalScrollChanged(base));
        journalScroll.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                journalUserTouching = true;
                journalFlingActive = false;
                main.removeCallbacks(journalResumeScroll);
                main.removeCallbacks(journalScrollSettled);
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                noteJournalScrollChanged(base);
            } else if (e.getAction() == MotionEvent.ACTION_UP
                    || e.getAction() == MotionEvent.ACTION_CANCEL) {
                journalUserTouching = false;
                journalReleasedAtMs = System.currentTimeMillis();
                // Flick từ đáy: bật flingActive ngay khi thả bất kể
                // scrolledAway (lúc thả còn ở đáy nên false), settled
                // check luôn chạy để xác nhận dừng thật rồi mới đếm
                // 5 giây từ mốc dừng. Không hẹn tự kéo ngay.
                journalFlingActive = AegisLogic
                        .journalFlingActiveOnRelease(journalScrolledAway);
                main.removeCallbacks(journalResumeScroll);
                scheduleJournalSettledCheck();
            }
            return journalSwipe.onTouch(v, e);
        });
        journalScroll.addView(journalView, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        panelPageFrame.addView(journalScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        helperView = new TextView(base); // giữ text cho status/kiểm chứng
        helperView.setVisibility(View.GONE);
        helperList = new LinearLayout(base);
        helperList.setOrientation(LinearLayout.VERTICAL);
        helperList.setPadding(0, dp(base,4), 0, dp(base,4));
        helperScroll = new ScrollView(base);
        helperScroll.setVerticalScrollBarEnabled(false);
        helperScroll.setFillViewport(true);
        helperScroll.setVerticalFadingEdgeEnabled(true);
        helperScroll.setFadingEdgeLength(dp(base,16));
        helperScroll.setClipToPadding(false);
        helperScroll.setOnTouchListener(panelSwipeListener(base));
        helperScroll.addView(helperList, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        renderHelperCards();
        panelPageFrame.addView(helperScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        agentsList = new LinearLayout(base);
        agentsList.setOrientation(LinearLayout.VERTICAL);
        agentsList.setPadding(0, dp(base,4), 0, dp(base,4));
        agentsScroll = new ScrollView(base);
        agentsScroll.setVerticalScrollBarEnabled(false);
        agentsScroll.setFillViewport(true);
        agentsScroll.setVerticalFadingEdgeEnabled(true);
        agentsScroll.setFadingEdgeLength(dp(base,16));
        agentsScroll.setClipToPadding(false);
        agentsScroll.setOnTouchListener(panelSwipeListener(base));
        agentsScroll.addView(agentsList, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        renderAgentCards();
        panelPageFrame.addView(agentsScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams journalLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(base, 160));
        journalLp.bottomMargin = dp(base,8);
        panel.addView(panelPageFrame, journalLp);
        stylePanelTabs(base);
        updateStatusCard(Math.max(0, System.currentTimeMillis() - stateSinceMs));
        updateCancelVisibility();

        // AFK thanh slide (Hào chốt 29/12/2026): kéo trăng sang phải
        // quá 80% mới bật, thả sớm tự trượt về, chống kích hoạt nhầm.
        // Note mờ nằm ngay trong thanh slide.
        View idleDivider = new View(base);
        panelDivider = idleDivider;
        idleDivider.setBackgroundColor(Color.argb(52, 148, 197, 255));
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(base,1)));
        dividerLp.topMargin = dp(base,8); dividerLp.bottomMargin = dp(base,8);
        dividerLp.leftMargin = dp(base,4); dividerLp.rightMargin = dp(base,4);
        panel.addView(idleDivider, dividerLp);
        AfkSlideView afkSlide = new AfkSlideView(base, () -> activateIdle(base));
        afkSlide.setContentDescription("Giữ icon nổi hoặc trượt thanh này để treo");
        idleButton = afkSlide; afkSlide.reset();
        panel.addView(idleButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(base,56)));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(panelWidthPx(base),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        panelLp.topMargin = dp(base,8);
        container.addView(panel, panelLp);

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = "right".equals(dockSide)
                ? Math.max(dp(base,8), screenWidth(base) - dp(base,64) - dp(base,8))
                : dp(base, 8);
        params.y = base.getSharedPreferences("floating", Context.MODE_PRIVATE)
                .getInt("iconY", dp(base, 240));
        bubbleParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = Math.max(dp(base,4), params.x - dp(base,220));
        bubbleParams.y = params.y + dp(base,4);
        container.setOnApplyWindowInsetsListener((v, insets) -> {
            imeBottomPx = insets.getInsets(WindowInsets.Type.ime()).bottom;
            if (expanded) adjustExpandedForKeyboard(base);
            return insets;
        });

        // Kéo nút tròn; chạm ngắn mở/thu khung nhập.
        final float[] down = new float[4];
        final boolean[] dragged = new boolean[1];
        final boolean[] longPressed = new boolean[1];
        final Runnable[] longPressTask = new Runnable[1];
        circle.setOnTouchListener((v, e) -> {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX(); down[1] = e.getRawY();
                    down[2] = params.x; down[3] = params.y;
                    dragged[0] = false; longPressed[0] = false;
                    longPressTask[0] = () -> {
                        if (!dragged[0]) {
                            longPressed[0] = true;
                            if (pendingSingleTap != null) {
                                main.removeCallbacks(pendingSingleTap);
                                pendingSingleTap = null;
                            }
                            activateIdle(base);
                        }
                    };
                    main.postDelayed(longPressTask[0], 600);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    // Panel đang mở: không kéo icon (tránh dời cửa sổ
                    // panel), chạm vẫn thu panel như cũ.
                    if (expanded) return true;
                    float dx = e.getRawX() - down[0];
                    float dy = e.getRawY() - down[1];
                    // Ngưỡng kéo touchSlop hệ thống (dp thật), khoảng
                    // cách Euclid: rung tay không bắt kéo/hủy AFK oan.
                    int touchSlop = android.view.ViewConfiguration
                            .get(base).getScaledTouchSlop();
                    if (!dragged[0] && Math.hypot(dx, dy) > touchSlop) {
                        dragged[0] = true;
                        if (longPressTask[0] != null) main.removeCallbacks(longPressTask[0]);
                        if (pendingSingleTap != null) {
                            main.removeCallbacks(pendingSingleTap);
                            pendingSingleTap = null;
                        }
                    }
                    if (dragged[0]) {
                        iconDragging = true;
                        hideDetailBubbleNow();
                        int maxX = Math.max(0, screenWidth(base) - dp(base, 64));
                        params.x = Math.max(0, Math.min(maxX, (int) (down[2] + dx)));
                        // Clamp dọc thống nhất H-72dp (icon 64 + lề 8).
                        int maxY = Math.max(0,
                                base.getResources().getDisplayMetrics().heightPixels
                                        - dp(base, 72));
                        params.y = Math.max(0, Math.min(maxY, (int) (down[3] + dy)));
                        try { wm.updateViewLayout(container, params); }
                        catch (Exception ignored) {}
                        positionBubbleWindow();
                        refreshSingleIcon();
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_UP:
                    if (longPressTask[0] != null) main.removeCallbacks(longPressTask[0]);
                    if (longPressed[0]) return true;
                    if (dragged[0]) {
                        // finishDrag chung UP/CANCEL: thả/hủy ở nửa
                        // nào dính cạnh đó, lưu vị trí, dockSide không
                        // stale, icon không kẹt giữa màn hình.
                        dockSide = e.getRawX() < screenWidth(base) / 2f ? "left" : "right";
                        layoutDockSide(base, wm, container);
                        try { base.getSharedPreferences("floating",
                                Context.MODE_PRIVATE).edit()
                                .putInt("iconY", params.y).apply(); }
                        catch (Exception ignored) {}
                        iconDragging = false;
                        dragged[0] = false;
                        // Kéo icon không hiện bubble (mọi state).
                        hideDetailBubbleNow();
                        return true;
                    }
                    if (e.getAction() == MotionEvent.ACTION_CANCEL) {
                        iconDragging = false;
                        updateDetailBubble();
                        return true;
                    }
                    if (pendingSingleTap != null) {
                        // Chạm lần 2 trong cửa sổ: mở/thu bảng điều khiển.
                        main.removeCallbacks(pendingSingleTap);
                        pendingSingleTap = null;
                        if (expanded) collapse(base); else expand(base, wm, container);
                    } else {
                        // Chạm 1 lần: chờ cửa sổ chạm đôi, rồi hiện hộp
                        // thoại và tự mờ ẩn sau thời gian ngắn.
                        pendingSingleTap = () -> {
                            pendingSingleTap = null;
                            if (expanded) {
                                collapse(base);
                                hideDetailBubbleNow();
                            } else {
                                showDetailBubbleBriefly();
                            }
                        };
                        main.postDelayed(pendingSingleTap, SINGLE_TAP_DELAY_MS);
                    }
                    return true;
                default:
                    return false;
            }
        });

        root = container;
        attachOwner = a11y != null ? a11y : base;
        try {
            container.setVisibility(View.VISIBLE);
            container.setAlpha(1f);
            wm.addView(container, params);
            // Một bubble duy nhất: gỡ cửa sổ bubble cũ còn sót trước
            // khi gắn bubble mới (reattach sau cài đè/rebind).
            try { wm.removeView(bubbleRoot); } catch (Exception ignored) {}
            try { wm.addView(bubbleRoot, bubbleParams); } catch (Exception ignored) {}
            refreshSingleIcon();
            attachCount++;
            lastAttachError = "";
            AppState.audit(ctx, "FLOATING_ON", "type=" + overlayType);
        } catch (Throwable e) {
            // AddView lỗi giữa chừng: gỡ container/bubble đã gắn một
            // phần, không để cửa sổ mồ côi thành icon thứ hai/crash.
            try { wm.removeViewImmediate(container); } catch (Throwable ignored) {}
            try { wm.removeViewImmediate(bubbleRoot); } catch (Throwable ignored) {}
            if (container.isAttachedToWindow()) orphanRoot = container;
            root = null; attachOwner = null;
            lastAttachError = e.getClass().getSimpleName() + ": " + e.getMessage();
            AppState.audit(ctx, "FLOATING_FAILED", lastAttachError);
        }
    }
    private static void activateIdle(Context base) {
        phoneOpFinishedEvent();
        collapse(base);
        IdleOverlay.show(base);
        setState(base, "done", "Đã bật màn hình idle");
    }
    private static void adjustExpandedForKeyboard(Context base) {
        if (!expanded || params == null || root == null) return;
        int screenH = base.getResources().getDisplayMetrics().heightPixels;
        // IME inset overlay hay =0 khi phím đã hiện: fallback ước lượng
        // bàn phím 320dp khi đang mở panel nhập, AFK vẫn trên bàn phím.
        // Xem panel không focus ô nhập: không trừ bàn phím ảo.
        int effectiveImePx = !panelInputFocused ? 0
                : imeBottomPx > 0 ? imeBottomPx : dp(base, 320);
        // Landscape thấp: vùng trên bàn phím có thể <240dp, sàn cũ
        // 240dp làm panel 217-233dp vẫn tràn xuống dưới phím.
        int availH = Math.max(dp(base, 120), screenH - effectiveImePx - dp(base, 8));
        int frameH = panelPageFrame != null
                && panelPageFrame.getLayoutParams() != null
                && panelPageFrame.getLayoutParams().height >= 0
                ? panelPageFrame.getLayoutParams().height : dp(base, 160);
        // Đo phần cố định thật (icon+panel trừ khung trang). actionRow đã
        // nằm trong fixedH nên KHÔNG trừ actionH lần nữa (lỗi 0.9.107).
        // Cộng lại phần đã co ở lượt trước (tiêu đề/tab/AFK/padding/
        // confirm) để quyết định co theo chiều cao tự nhiên, không dao
        // động ẩn-hiện qua lại; ô nhập phình 1->3 dòng làm rootH tăng
        // nên khung trang tự co tiếp, thu chữ lại thì khung nở lại.
        int rootH = root.getHeight() > 0 ? root.getHeight() : dp(base, 560);
        // Title minHeight 48dp căn giữa: keyboard math luôn tính đủ
        // 48dp kể cả trước layout đầu tiên, không thiếu hụt tràn phím.
        panelTitleNaturalH = AegisLogic.panelTitleHeightPx(
                panelTitle != null
                        && panelTitle.getVisibility() == View.VISIBLE
                        ? panelTitle.getHeight() : panelTitleNaturalH,
                dp(base, AegisLogic.PANEL_TITLE_MIN_HEIGHT_DP));
        if (pageTabs != null && pageTabs.getVisibility() == View.VISIBLE
                && pageTabs.getHeight() > 0)
            pageTabsNaturalH = pageTabs.getHeight();
        int confirmWant = 0, confirmCapNatural = 0, confirmCurrent = 0;
        boolean confirmVisible = confirmScroll != null
                && confirmScroll.getVisibility() == View.VISIBLE;
        if (confirmVisible) {
            confirmScroll.measure(
                View.MeasureSpec.makeMeasureSpec(
                        panelWidthPx(base) - dp(base, 32), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            confirmWant = confirmScroll.getMeasuredHeight();
            confirmCapNatural = Math.min(confirmWant, dp(base, 160));
            confirmCurrent = confirmScroll.getLayoutParams() != null
                    && confirmScroll.getLayoutParams().height > 0
                    ? confirmScroll.getLayoutParams().height : confirmCapNatural;
        }
        int afkCurrent = idleButton != null && idleButton.getLayoutParams() != null
                && idleButton.getLayoutParams().height > 0
                ? idleButton.getLayoutParams().height : dp(base, 56);
        int padCurrent = panel != null
                ? panel.getPaddingTop() + panel.getPaddingBottom() : dp(base, 32);
        // Phần đã co compact landscape ở lượt trước, cộng lại vào
        // chiều cao tự nhiên để không dao động ẩn-hiện.
        int dividerSave = dp(base, 17), iconSave = dp(base, 16);
        int panelMarginSave = dp(base, 8), inputMarginSave = dp(base, 4);
        boolean dividerGoneNow = panelDivider != null
                && panelDivider.getVisibility() != View.VISIBLE;
        boolean iconCompactNow = circle != null
                && circle.getLayoutParams() != null
                && circle.getLayoutParams().height > 0
                && circle.getLayoutParams().height < dp(base, 64);
        boolean panelMarginNow = panel != null
                && panel.getLayoutParams() instanceof LinearLayout.LayoutParams
                && ((LinearLayout.LayoutParams) panel.getLayoutParams()).topMargin == 0;
        boolean inputMarginNow = inputRowView != null
                && inputRowView.getLayoutParams() instanceof LinearLayout.LayoutParams
                && ((LinearLayout.LayoutParams) inputRowView.getLayoutParams()).bottomMargin
                        < dp(base, 8);
        int fixedH = Math.max(dp(base, 320), rootH - frameH
                + (dividerGoneNow ? dividerSave : 0)
                + (iconCompactNow ? iconSave : 0)
                + (panelMarginNow ? panelMarginSave : 0)
                + (inputMarginNow ? inputMarginSave : 0)
                + (panelTitle != null && panelTitle.getVisibility() != View.VISIBLE
                        ? panelTitleNaturalH : 0)
                + (pageTabs != null && pageTabs.getVisibility() != View.VISIBLE
                        ? pageTabsNaturalH : 0)
                + Math.max(0, confirmCapNatural - confirmCurrent)
                + Math.max(0, dp(base, 56) - afkCurrent)
                + Math.max(0, dp(base, 32) - padCurrent));
        int overflow = dp(base, 160) - (availH - fixedH);
        // Co theo bậc, mỗi bậc chỉ khi bậc trước chưa đủ (fontScale lớn/
        // màn thấp): khung trang 160->48, confirm cap, ẩn tiêu đề, ẩn
        // tab, khung trang 48->0, AFK 56->48, padding panel 16->8.
        // Input/nút/AFK luôn giữ trên phím; hết tràn tự khôi phục đủ.
        int h = overflow <= 0 ? dp(base, 160)
                : Math.max(dp(base, 48), dp(base, 160) - overflow);
        int remaining = Math.max(0, overflow - (dp(base, 160) - h));
        int confirmCap = confirmCapNatural;
        if (confirmVisible && remaining > 0) {
            confirmCap = Math.max(dp(base, 48), confirmCapNatural - remaining);
            remaining -= Math.max(0, confirmCapNatural - confirmCap);
        }
        boolean hideTitle = remaining > 0 && panelTitleNaturalH > 0;
        if (hideTitle) remaining -= panelTitleNaturalH;
        boolean hideTabs = remaining > 0 && pageTabsNaturalH > 0;
        if (hideTabs) remaining -= pageTabsNaturalH;
        if (remaining > 0 && h > 0) {
            int cut = Math.min(h, remaining);
            h -= cut; remaining -= cut;
        }
        int afkH = remaining > 0 ? dp(base, 48) : dp(base, 56);
        if (remaining > 0) remaining -= dp(base, 8);
        int panelPad = remaining > 0 ? dp(base, 8) : dp(base, 16);
        if (remaining > 0) remaining -= dp(base, 16);
        // Bậc compact landscape thấp: ẩn divider, bỏ margin panel,
        // icon 64->48dp (vẫn đủ touch target), margin input 8->4.
        // Tiết kiệm ~45dp đưa AFK lên trên bàn phím; hết tràn khôi phục.
        boolean hideDivider = remaining > 0;
        if (hideDivider) remaining -= dividerSave;
        boolean dropPanelMargin = remaining > 0;
        if (dropPanelMargin) remaining -= panelMarginSave;
        boolean compactIcon = remaining > 0;
        if (compactIcon) remaining -= iconSave;
        boolean dropInputMargin = remaining > 0;
        if (dropInputMargin) remaining -= inputMarginSave;
        if (panelPageFrame != null && panelPageFrame.getLayoutParams() != null
                && panelPageFrame.getLayoutParams().height != h) {
            panelPageFrame.getLayoutParams().height = h;
            panelPageFrame.requestLayout();
        }
        if (confirmVisible && confirmScroll.getLayoutParams() != null
                && confirmScroll.getLayoutParams().height != confirmCap) {
            confirmScroll.getLayoutParams().height = confirmCap;
            confirmScroll.requestLayout();
        }
        if (panelTitle != null)
            panelTitle.setVisibility(hideTitle ? View.GONE : View.VISIBLE);
        if (pageTabs != null)
            pageTabs.setVisibility(hideTabs ? View.GONE : View.VISIBLE);
        if (idleButton != null && idleButton.getLayoutParams() != null
                && idleButton.getLayoutParams().height != afkH) {
            idleButton.getLayoutParams().height = afkH;
            idleButton.requestLayout();
        }
        if (panel != null && panel.getPaddingTop() != panelPad)
            panel.setPadding(dp(base, 16), panelPad, dp(base, 16), panelPad);
        if (panelDivider != null)
            panelDivider.setVisibility(hideDivider ? View.GONE : View.VISIBLE);
        if (panel != null && panel.getLayoutParams()
                instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) panel.getLayoutParams();
            int want = dropPanelMargin ? 0 : dp(base, 8);
            if (lp.topMargin != want) { lp.topMargin = want; panel.setLayoutParams(lp); }
        }
        setIconSize(base, compactIcon ? 48 : 64);
        if (inputRowView != null && inputRowView.getLayoutParams()
                instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) inputRowView.getLayoutParams();
            int want = dropInputMargin ? dp(base, 4) : dp(base, 8);
            if (lp.bottomMargin != want) {
                lp.bottomMargin = want; inputRowView.setLayoutParams(lp);
            }
        }
        int appliedFixedH = fixedH
                - (hideTitle ? panelTitleNaturalH : 0)
                - (hideTabs ? pageTabsNaturalH : 0)
                - Math.max(0, confirmCapNatural - confirmCap)
                - (dp(base, 56) - afkH)
                - (dp(base, 32) - panelPad * 2)
                - (hideDivider ? dividerSave : 0)
                - (dropPanelMargin ? panelMarginSave : 0)
                - (compactIcon ? iconSave : 0)
                - (dropInputMargin ? inputMarginSave : 0);
        rootH = appliedFixedH + h;
        int maxY = screenH - effectiveImePx - rootH - dp(base, 8);
        // Chỉ clamp Y vào vùng trên bàn phím, không snap về mốc cố định.
        int minY = dp(base, 4);
        params.y = AegisLogic.clampInt(params.y, minY, Math.max(minY, maxY));
        if (panelUserPositioned) panelUserY = params.y;
        WindowManager wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        if (wm != null) {
            try { wm.updateViewLayout(root, params); } catch (Exception ignored) {}
        }
    }
    private static void setIconSize(Context base, int sizeDp) {
        int size = dp(base, sizeDp);
        if (circle != null && circle.getLayoutParams() != null
                && circle.getLayoutParams().height != size) {
            circle.getLayoutParams().width = size;
            circle.getLayoutParams().height = size;
            circle.requestLayout();
        }
        if (orbView != null && orbView.getLayoutParams() != null
                && orbView.getLayoutParams().height != size) {
            orbView.getLayoutParams().width = size;
            orbView.getLayoutParams().height = size;
            orbView.requestLayout();
        }
    }
    private static void expand(Context base, WindowManager wm, View container) {
        // Hào chỉ lỗi 29/12/2026: mở panel rồi tắt icon lệch lên trên.
        // Lưu vị trí icon trước khi mở, đóng panel khôi phục đúng chỗ cũ.
        if (!expanded && params != null) savedIconY = params.y;
        expanded = true;
        // Mở panel: khôi phục thẻ xác nhận pending (kể cả sau cài
        // đè/restart) + chỉ 2 nút lựa chọn, không Hủy yêu cầu thừa.
        updateConfirmVisibility();
        hideDetailBubbleNow();
        refreshSingleIcon();
        updateStatusCard(Math.max(0, System.currentTimeMillis() - stateSinceMs));
        if (idleButton != null) idleButton.reset();
        if (circle != null) circle.setContentDescription("Thu lại khung Hỏi Aegis");
        // Ép bề rộng cửa sổ khi mở: WRAP_CONTENT giữ nguyên bề rộng nút tròn
        // và ép panel thành cột hẹp chèn chữ (lỗi Hào chỉ 29/12/2026).
        applyPanelWidthPx(panelCompact ? panelCompactWidthPx(base)
                : panelWidthPx(base));
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        if (panelUserPositioned) {
            // Panel đã kéo: expand lại đúng chỗ đó, chỉ clamp.
            params.x = panelUserX; params.y = panelUserY;
            clampPanelWindow(base, wm, container);
        } else {
            params.y = dp(base, 32);
            positionRootWindow(base, wm, container);
        }
        panel.setVisibility(View.VISIBLE);
        updateCancelVisibility();
        // Mở panel xem Nhật ký/Helper/Danh sách AI lúc AI thao tác:
        // không cướp focus/bàn phím, không chặn AI, icon vẫn hiện.
        // Chỉ chạm ô nhập mới bật focus + bàn phím.
        panelInputFocused = false;
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        try { wm.updateViewLayout(container, params); } catch (Exception ignored) {}
        if ("stuck".equals(state)) {
            long gen = stateGeneration;
            main.postDelayed(() -> {
                synchronized (FloatingButton.class) {
                    if (expanded && stateGeneration == gen && "stuck".equals(state)) {
                        setStateInternal(base, "idle", "Sẵn sàng", 0);
                    }
                }
            }, 1200);
        }
        container.post(() -> adjustExpandedForKeyboard(base));
        stylePanelTabs(base);
        if ("agents".equals(panelPage)) renderAgentCards();
        else if ("helper".equals(panelPage)) refreshHelperPanel();
        else updateJournal();
        main.removeCallbacks(helperPanelRefresh);
        main.postDelayed(helperPanelRefresh, 2000);
        restartAgentsTick();
        // AI đang thao tác máy mà mở panel: co gọn ngay, AI tiếp tục.
        if (phoneOpActive && !panelCompact) {
            panelAutoCompact = true;
            setPanelCompact(base, true);
        }
    }
    /** Co gọn/mở rộng panel xem: compact ẩn ô nhập/AFK, khung trang
     *  96dp vẫn cuộn xem Nhật ký/Helper/Danh sách AI, bề rộng hẹp
     *  hơn; confirm thật vẫn hiện. Không ẩn icon, không dừng AI. */
    private static void setPanelCompact(Context base, boolean compact) {
        panelCompact = compact;
        if (inputRowView != null)
            inputRowView.setVisibility(compact ? View.GONE : View.VISIBLE);
        if (idleButton != null)
            idleButton.setVisibility(compact ? View.GONE : View.VISIBLE);
        if (panelDivider != null)
            panelDivider.setVisibility(compact ? View.GONE : View.VISIBLE);
        if (panelPageFrame != null
                && panelPageFrame.getLayoutParams() != null) {
            panelPageFrame.getLayoutParams().height =
                    dp(base, compact ? 96 : 160);
            panelPageFrame.requestLayout();
        }
        if (params != null && root != null && expanded) {
            applyPanelWidthPx(compact ? panelCompactWidthPx(base)
                    : panelWidthPx(base));
            WindowManager wm = (WindowManager) base.getSystemService(
                    Context.WINDOW_SERVICE);
            // Compact/expand giữ chỗ đã kéo, chỉ clamp, không snap dock.
            if (wm != null) clampPanelWindow(base, wm, root);
            root.post(() -> adjustExpandedForKeyboard(base));
        }
        if (panelTitle != null) panelTitle.setText(
                compact ? "Hỏi Aegis · thu nhỏ" : "Hỏi Aegis");
    }
    private static void collapse(Context base) {
        boolean wasExpanded = expanded;
        expanded = false;
        main.removeCallbacks(helperPanelRefresh);
        main.removeCallbacks(agentsTick);
        if (circle != null) circle.setContentDescription("Mở khung Hỏi Aegis");
        if (panel != null) panel.setVisibility(View.GONE);
        // Khôi phục compact landscape: icon nổi một mình luôn 64dp.
        setIconSize(base, 64);
        if (panelDivider != null) panelDivider.setVisibility(View.VISIBLE);
        if (panel != null && panel.getLayoutParams()
                instanceof LinearLayout.LayoutParams)
            ((LinearLayout.LayoutParams) panel.getLayoutParams()).topMargin = dp(base, 8);
        if (inputRowView != null && inputRowView.getLayoutParams()
                instanceof LinearLayout.LayoutParams)
            ((LinearLayout.LayoutParams) inputRowView.getLayoutParams()).bottomMargin = dp(base, 8);
        updateCancelVisibility();
        if (params != null) {
            if (wasExpanded && savedIconY >= 0) {
                params.y = savedIconY;
                try { base.getSharedPreferences("floating", Context.MODE_PRIVATE)
                        .edit().putInt("iconY", savedIconY).apply(); }
                catch (Exception ignored) {}
            }
            savedIconY = -1;
            params.width = WindowManager.LayoutParams.WRAP_CONTENT;
            params.height = dp(base, 64);
            params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
            Context b = root != null ? root.getContext() : base;
            WindowManager wm = (WindowManager) b.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && root != null) positionRootWindow(b, wm, root);
        }
        InputMethodManager imm = (InputMethodManager)
                base.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && input != null)
            imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        panelCompact = false; panelAutoCompact = false;
        panelInputFocused = false;
        // Khôi phục đủ trạng thái compact để lần mở sau không còn
        // tiêu đề "thu nhỏ"/khung trang 96dp/bề rộng panel con cũ.
        if (panelTitle != null) panelTitle.setText("Hỏi Aegis");
        if (panelPageFrame != null
                && panelPageFrame.getLayoutParams() != null)
            panelPageFrame.getLayoutParams().height = dp(base, 160);
        applyPanelWidthPx(panelWidthPx(base));
        if (params != null)
            params.width = WindowManager.LayoutParams.WRAP_CONTENT;
        if (inputRowView != null) inputRowView.setVisibility(View.VISIBLE);
        if (idleButton != null) idleButton.setVisibility(View.VISIBLE);
        refreshSingleIcon();
        hideDetailBubbleNow();
    }
    private static void restoreInputOnFailure(String text) {
        main.post(() -> {
            // Chỉ khôi phục khi ô vẫn trống; không ghi đè yêu cầu mới Hào
            // có thể đã nhập trong lúc yêu cầu trước đang xử lý.
            if (input != null && input.getText().toString().trim().isEmpty()) {
                input.setText(text);
                input.setSelection(input.getText().length());
                inputRestoredOnFailure = true;
            }
        });
    }
    private static void sendRequest(Context base) {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) { setState(base, "stuck", "Nhập yêu cầu trước đã"); return; }
        // Hào chốt 29/12/2026: bấm Gửi là xóa trắng ô nhập ngay. Nếu gửi/
        // thực thi thất bại thì khôi phục chữ cũ để sửa và gửi lại.
        input.setText("");
        inputClearedOnSend = true;
        inputRestoredOnFailure = false;
        collapse(base);
        setState(base, "processing", "Đang xử lý yêu cầu");
        new Thread(() -> {
            try {
                JSONObject r = PlaybookEngine.trigger(base, text, true);
                String action = r.optString("action", "?");
                boolean ok = r.optBoolean("ok");
                if ("cancelled".equals(action)) {
                    restoreInputOnFailure(text);
                    setState(base, "cancelled", r.optString("reply", "Đã hủy yêu cầu"));
                } else if ("escalate_cloud".equals(action))
                    setState(base, "waiting_lead", "Đã gửi việc lạ, đang đánh thức Lead");
                else if (ok && !"ask_user".equals(action))
                    setState(base, "done", "Đã làm xong theo playbook");
                else if ("ask_user".equals(action)) {
                    restoreInputOnFailure(text);
                    event(base, "needs_confirmation", "Cần bạn xác nhận",
                            r.optString("reply", "Cần bạn xác nhận"), "Chờ bạn xác nhận",
                            executionStepCurrent, executionStepTotal, completedSteps,
                            r.optString("reply", ""), 0);
                } else {
                    restoreInputOnFailure(text);
                    setState(base, "stuck", "Kẹt ở bước " + r.optInt("failedStep", -1) + ", đã dừng an toàn");
                }
                // done/cancelled tự về idle trong setStateInternal sau 4 giây;
                // stuck/needs_confirmation giữ nguyên, không mặc định giữa chừng.
            } catch (Exception e) {
                restoreInputOnFailure(text);
                setState(base, "stuck", "Kẹt: " + e.getClass().getSimpleName());
            }
        }, "floating-command").start();
    }
    private static void detach() {
        savedIconY = -1;
        iconDragging = false;
        if (root == null) {
            // Bubble mồ côi (root đã null nhưng cửa sổ bubble còn):
            // gỡ luôn, không để hộp thoại cũ chồng sau bubble mới.
            if (bubbleRoot != null) {
                try {
                    WindowManager wm0 = (WindowManager) bubbleRoot
                            .getContext().getSystemService(
                                    Context.WINDOW_SERVICE);
                    if (wm0 != null) wm0.removeView(bubbleRoot);
                } catch (Exception ignored) {}
                bubbleRoot = null; bubbleParams = null;
                detailBubble = null; bubbleScroll = null;
            }
            // Root đã null nhưng view con còn stale: null CẢ HAI nút
            // confirm/cancel + trạng thái mở, không bounds stale.
            confirmButton = null; cancelButton = null;
            confirmText = null; confirmScroll = null;
            actionRow = null; panel = null; expanded = false;
            cancelDesiredVisible = false; confirmInFlightId = "";
            return;
        }
        Context base = root.getContext();
        WindowManager wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        try { if (wm != null && bubbleRoot != null) wm.removeView(bubbleRoot); } catch (Exception ignored) {}
        // Detach/gắn lại icon không xóa chủ lane đang chạy; deadline của
        // từng token vẫn tự gỡ đúng chủ, gắn lại hiện đúng cờ còn lại.
        // Bounds/gap/side reset [-1]/-1/none, không stale sau detach.
        try { root.setVisibility(View.GONE); root.setAlpha(0f); }
        catch (Throwable ignored) {}
        try { if (wm != null) wm.removeViewImmediate(root); detachCount++; }
        catch (Throwable ignored) {}
        if (root.isAttachedToWindow()) {
            // Gỡ không hết: giữ mồ côi để attach sau gỡ tiếp, tuyệt
            // đối không null rồi tạo icon thứ hai chồng lên.
            orphanRoot = root;
            AppState.audit(appContext, "FLOATING_ORPHAN",
                    "detach_still_attached_single_icon_guard");
        }
        bubbleGeneration++;
        if (pendingSingleTap != null) { main.removeCallbacks(pendingSingleTap); pendingSingleTap = null; }
        root = null; attachOwner = null; circle = null; idleButton = null; cancelButton = null; confirmButton = null; actionRow = null; cancelDesiredVisible = false; cancelVisibilityGeneration++; badge = null; panel = null; input = null; status = null; statusCard = null; journalView = null; journalScroll = null; helperView = null; helperList = null; helperScroll = null; confirmText = null; confirmScroll = null; panelTitle = null; confirmInFlightId = ""; panelPageFrame = null; pageTabs = null; journalTab = null; helperTab = null; agentsTab = null; agentsList = null; agentsScroll = null; statusIcon = null; orbView = null; statusOrb = null; statusElapsed = null; iconView = null; detailBubble = null; bubbleScroll = null; bubbleRoot = null; topRowView = null; panelDivider = null; inputRowView = null; bubbleParams = null; bubbleArrow = null; detailTitle = null; detailText = null; detailMeta = null; main.removeCallbacks(heartbeat);
        expanded = false;
    }


    /** Thanh slide AFK: kéo thumb trăng quá 80% mới kích hoạt. */
    private static final class AfkSlideView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable onActivate;
        private float progress = 0f, downX = 0f; private boolean dragging = false, fired = false;
        AfkSlideView(Context c, Runnable onActivate) {
            super(c); this.onActivate = onActivate; setWillNotDraw(false);
            setClickable(true); setFocusable(true);
        }
        void reset() { progress = 0f; dragging = false; fired = false; invalidate(); }
        float progressForStatus() { return progress; }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); reset(); }
        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == View.VISIBLE && !dragging) reset();
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            float trackW = Math.max(1, getWidth() - getHeight());
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    if (e.getX() <= getHeight() * 1.2f) { dragging = true; fired = false; downX = e.getX(); getParent().requestDisallowInterceptTouchEvent(true); return true; }
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) return false;
                    progress = Math.max(0f, Math.min(1f, (e.getX() - downX) / trackW));
                    invalidate(); return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    if (!dragging) return false;
                    dragging = false;
                    if (progress >= 0.8f && !fired) { fired = true; progress = 1f; invalidate(); onActivate.run(); reset(); }
                    else { progress = 0f; invalidate(); }
                    return true;
            }
            return super.onTouchEvent(e);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight(), r = h / 2f;
            // Track
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.argb(38, 125, 211, 252));
            canvas.drawRoundRect(0, 0, w, h, r, r, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1f, h * .02f));
            paint.setColor(Color.argb(90, 125, 211, 252));
            canvas.drawRoundRect(1, 1, w - 1, h - 1, r, r, paint);
            // Fill theo tiến trình kéo
            if (progress > 0) {
                paint.setStyle(Paint.Style.FILL); paint.setColor(Color.argb(70, 56, 189, 248));
                canvas.drawRoundRect(0, 0, h + (w - h) * progress, h, r, r, paint);
            }
            // Note mờ ngay trong thanh, mờ dần khi kéo
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb((int)(190 * (1 - Math.max(0f, progress - .55f) * 1.8f)), 203, 213, 225));
            paint.setTextAlign(Paint.Align.CENTER); paint.setTypeface(Typeface.DEFAULT);
            // 13sp theo scaledDensity (tôn trọng cỡ chữ hệ thống), không
            // marquee chạy chữ nữa: dài quá thì cắt ellipsis tĩnh.
            paint.setTextSize(13f * getResources().getDisplayMetrics().scaledDensity);
            Paint.FontMetrics fm = paint.getFontMetrics();
            String afkText = "Giữ icon nổi/Trượt thanh này để treo";
            float avail = w - h * 1.15f;
            float afkX = h + (w - h) / 2f;
            // Không ellipsis, sàn chữ 12sp: co một dòng chỉ tới 12sp;
            // cần co dưới 12sp thì xuống hai dòng ở đúng 12sp, không
            // bao giờ co dưới sàn (fontScale lớn/màn hẹp).
            float scaledDensity = getResources().getDisplayMetrics().scaledDensity;
            float floorSize = 12f * scaledDensity;
            float baseSize = 13f * scaledDensity;
            paint.setTextSize(baseSize);
            float measured = paint.measureText(afkText);
            if (measured > avail && measured > 0) {
                float shrunk = baseSize * avail / measured;
                if (shrunk >= floorSize) {
                    paint.setTextSize(shrunk);
                    Paint.FontMetrics fm1 = paint.getFontMetrics();
                    canvas.drawText(afkText, afkX,
                            h / 2f - (fm1.ascent + fm1.descent) / 2f, paint);
                } else {
                    paint.setTextSize(floorSize);
                    // Chia hai dòng cân nhau để dòng dài nhất ngắn nhất
                    // có thể ở sàn 12sp, không co chữ dưới sàn.
                    String line1 = "Giữ icon nổi/Trượt";
                    String line2 = "thanh này để treo";
                    Paint.FontMetrics fm2 = paint.getFontMetrics();
                    float lineH = fm2.descent - fm2.ascent;
                    canvas.drawText(line1, afkX,
                            h / 2f - lineH / 2f - fm2.descent, paint);
                    canvas.drawText(line2, afkX,
                            h / 2f + lineH / 2f - fm2.descent, paint);
                }
            } else {
                canvas.drawText(afkText, afkX,
                        h / 2f - (fm.ascent + fm.descent) / 2f, paint);
            }
            // Thumb trăng Minimal Ring
            float cx = r + (w - h) * progress, cy = r, tr = r * .86f;
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(10,16,28));
            canvas.drawCircle(cx, cy, tr, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1.5f, tr * .055f));
            paint.setColor(Color.argb(230, 226, 232, 240)); canvas.drawCircle(cx, cy, tr, paint);
            float mr = tr * .52f, mx = cx - tr * .08f;
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(186,230,253));
            canvas.drawCircle(mx, cy, mr, paint);
            paint.setColor(Color.rgb(10,16,28));
            canvas.drawCircle(mx + mr * .48f, cy - mr * .08f, mr * .88f, paint);
            paint.setColor(Color.rgb(56,189,248));
            canvas.drawCircle(cx, cy - tr, Math.max(2.5f, tr * .10f), paint);
        }
    }

    /** Trăng mảnh trong vòng Minimal Ring cho hàng Idle phương án A. */
    private static final class MoonRingView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        MoonRingView(Context c) { super(c); setWillNotDraw(false); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(getWidth(), getHeight()) * 0.42f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(10,16,28));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.5f, r * 0.055f));
            paint.setColor(Color.argb(215, 226, 232, 240));
            canvas.drawCircle(cx, cy, r, paint);
            // Lưỡi trăng: đĩa sky bị đĩa nền cắt lệch phải.
            float mr = r * 0.52f, mx = cx - r * 0.08f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(186,230,253));
            canvas.drawCircle(mx, cy, mr, paint);
            paint.setColor(Color.rgb(10,16,28));
            canvas.drawCircle(mx + mr * 0.48f, cy - mr * 0.08f, mr * 0.88f, paint);
            // Chấm sky trên vòng + chấm nhỏ trong vòng: dấu ấn Bản 3.
            paint.setColor(Color.rgb(56,189,248));
            canvas.drawCircle(cx, cy - r, Math.max(2.5f, r * 0.10f), paint);
            canvas.drawCircle(cx + r * 0.36f, cy + r * 0.30f,
                    Math.max(2f, r * 0.075f), paint);
        }
    }

    /** Ba phong cách animation để Hào chọn; vẽ vector trực tiếp, mượt và
     *  không phóng to toàn icon như bản cũ. */
    private static final class OrbView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        OrbView(Context c) { super(c); setWillNotDraw(false); }
        /** Cỡ chữ thật theo sp (fontScale của máy), không theo r:
         *  %/giây luôn >=12sp sàn cứng, kể cả icon co compact 48dp
         *  hay status 44dp (không co tỉ lệ xuống 9-10,5sp). */
        private float sp(float value) {
            float viewDp = Math.min(getWidth(), getHeight())
                    / getResources().getDisplayMetrics().density;
            return AegisLogic.iconTextSp(value, viewDp)
                    * getResources().getDisplayMetrics().scaledDensity;
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            // Vòng visual Ø57dp trong ô chạm 64dp (tỉ lệ 57/128 bán
            // kính), vẫn chừa mép cho stroke/bóng, không bị cắt góc.
            float r = Math.min(getWidth(), getHeight())
                    * (AegisLogic.ICON_VISUAL_DP / 128f);
            // Một icon chính: màu/vòng theo tiến trình tổng quát Lead,
            // glyph tâm theo thao tác Aegis khi đang thao tác máy.
            String effectiveState = phoneOpInterleaved()
                    ? (systemPhaseState.isEmpty() ? "processing" : systemPhaseState)
                    : state;
            // verifying: arc icon cùng teal đậm rgb(15,118,110) với
            // glyph ✓, không dùng teal nhạt của journal/bubble.
            int color = "verifying".equals(effectiveState)
                    ? AegisLogic.VERIFYING_GLYPH_COLOR
                    : stateColor(effectiveState);
            boolean animated = isAnimatedState(state);
            float phase = animationPhase;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(55, 0, 0, 0));
            canvas.drawCircle(cx, cy + r * 0.04f, r, paint);
            if (animationStyle == 2) drawSoftHalo(canvas, cx, cy, r, color, animated, phase);
            else if (animationStyle == 3) drawMinimalRing(canvas, cx, cy, r, color, animated, phase);
            else drawGraphiteOrbit(canvas, cx, cy, r, color, animated, phase);
            String symbol = "done".equals(state) ? "✓" : "cancelled".equals(state) ? "×"
                    : "stuck".equals(state) || "needs_confirmation".equals(state) ? "!" : "";
            // Bản 3: biểu tượng nằm giữa vòng tròn chính, không badge nhỏ phía trên.
            if (!symbol.isEmpty() && animationStyle != 3) {
                float bx = cx + r * 0.72f, by = cy - r * 0.72f, br = r * 0.34f;
                paint.setStyle(Paint.Style.FILL); paint.setColor(color);
                canvas.drawCircle(bx, by, br, paint);
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(2f, r * 0.055f));
                paint.setColor(Color.WHITE); canvas.drawCircle(bx, by, br, paint);
                paint.setStyle(Paint.Style.FILL); paint.setColor(Color.WHITE);
                paint.setTextAlign(Paint.Align.CENTER); paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextSize(br * 1.12f);
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(symbol, bx, by - (fm.ascent + fm.descent) / 2f, paint);
            }
        }
        private void drawGraphiteOrbit(Canvas canvas, float cx, float cy, float r,
                                       int color, boolean animated, float phase) {
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(15, 23, 42));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1.5f, r * 0.035f));
            paint.setColor(Color.argb(90, 226, 232, 240)); canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.argb(18, 255, 255, 255));
            oval.set(cx - r * .55f, cy - r * .72f, cx + r * .18f, cy - r * .38f);
            canvas.drawOval(oval, paint);
            float rr = r * .76f;
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(3f, r * .09f));
            paint.setColor(Color.argb(55, Color.red(color), Color.green(color), Color.blue(color)));
            oval.set(cx - rr, cy - rr, cx + rr, cy + rr); canvas.drawArc(oval, 0, 360, false, paint);
            float start = animated ? phase * 360f : -90f;
            float sweep = animated ? 105f : 300f;
            paint.setStrokeWidth(Math.max(4f, r * .11f)); paint.setColor(color);
            canvas.drawArc(oval, start, sweep, false, paint);
            float cr = r * (animated ? .25f + .025f * (float)Math.sin(phase * Math.PI * 2) : .25f);
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(248, 250, 252));
            canvas.drawCircle(cx, cy, cr, paint); paint.setColor(color);
            canvas.drawCircle(cx, cy, cr * .45f, paint);
            double a = Math.toRadians(start + sweep);
            paint.setColor(Color.WHITE);
            canvas.drawCircle(cx + rr * (float)Math.cos(a), cy + rr * (float)Math.sin(a),
                    Math.max(3f, r * .10f), paint);
        }
        private void drawSoftHalo(Canvas canvas, float cx, float cy, float r,
                                  int color, boolean animated, float phase) {
            if (animated) {
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(2f, r * .045f));
                for (int k = 0; k < 3; k++) {
                    float t = (phase + k / 3f) % 1f;
                    paint.setColor(Color.argb((int)(58 * (1 - t)), Color.red(color),
                            Color.green(color), Color.blue(color)));
                    canvas.drawCircle(cx, cy, r * (.86f + .12f * t), paint);
                }
            }
            int base = Color.rgb(
                    (248 + Color.red(color)) / 2, (250 + Color.green(color)) / 2,
                    (252 + Color.blue(color)) / 2);
            paint.setStyle(Paint.Style.FILL); paint.setColor(base); canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1.5f, r * .035f));
            paint.setColor(Color.argb(180, Color.red(color), Color.green(color), Color.blue(color)));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.argb(55, 255, 255, 255));
            oval.set(cx - r * .52f, cy - r * .70f, cx + r * .22f, cy - r * .36f);
            canvas.drawOval(oval, paint);
            float cr = r * (animated ? .30f + .035f * (float)Math.sin(phase * Math.PI * 2) : .30f);
            paint.setColor(color); canvas.drawCircle(cx, cy, cr, paint);
            paint.setColor(Color.WHITE); canvas.drawCircle(cx, cy, cr * .42f, paint);
            paint.setColor(Color.argb(210, Color.red(color), Color.green(color), Color.blue(color)));
            for (int i = 0; i < 3; i++) {
                double a = Math.toRadians(-90 + i * 120 + (animated ? phase * 90 : 0));
                canvas.drawCircle(cx + r * .62f * (float)Math.cos(a),
                        cy + r * .62f * (float)Math.sin(a), r * .075f, paint);
            }
        }
        /** Vẽ ✓/!/× bằng vector theo hộp bao đối xứng quanh (cx, cy).
         *  Không dùng glyph chữ: FontMetrics ascent/descent không phải hộp
         *  mực thật nên từng glyph bị lệch tâm quang học. */
        private void drawCenteredStatusSymbol(Canvas canvas, float cx, float cy,
                                              float r, int color, String symbol) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
            Path path = new Path();
            if ("✓".equals(symbol)) {
                // Hộp bao rộng .64r, cao .48r; tâm hộp đúng (cx, cy).
                paint.setStrokeWidth(Math.max(4f, r * .11f));
                path.moveTo(cx - r * .32f, cy + r * .02f);
                path.lineTo(cx - r * .10f, cy + r * .24f);
                path.lineTo(cx + r * .32f, cy - r * .24f);
                canvas.drawPath(path, paint);
            } else if ("×".equals(symbol)) {
                // Hai nét chéo trong hộp .52r × .52r, giao điểm đúng tâm.
                paint.setStrokeWidth(Math.max(4f, r * .10f));
                path.moveTo(cx - r * .26f, cy - r * .26f);
                path.lineTo(cx + r * .26f, cy + r * .26f);
                path.moveTo(cx + r * .26f, cy - r * .26f);
                path.lineTo(cx - r * .26f, cy + r * .26f);
                canvas.drawPath(path, paint);
            } else if ("!".equals(symbol)) {
                // Thân + chấm trong hộp cao .68r; trọng tâm quang học ở cy.
                paint.setStrokeWidth(Math.max(4f, r * .12f));
                path.moveTo(cx, cy - r * .34f);
                path.lineTo(cx, cy + r * .10f);
                canvas.drawPath(path, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy + r * .29f, r * .065f, paint);
            }
        }
        /** Glyph thao tác máy vẽ vector thuần: không chữ cái agent,
         *  không glyph font. */
        private void drawPhoneOpGlyph(Canvas canvas, float cx, float cy,
                                      float r, String kind) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(Math.max(3f, r * .16f));
            paint.setColor(Color.rgb(15, 23, 42));
            Path path = new Path();
            switch (kind) {
                case "tap":
                    canvas.drawCircle(cx, cy, r * .72f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(cx, cy, r * .24f, paint);
                    break;
                case "swipe":
                    path.moveTo(cx, cy - r * .85f); path.lineTo(cx, cy + r * .85f);
                    path.moveTo(cx - r * .34f, cy - r * .52f);
                    path.lineTo(cx, cy - r * .88f);
                    path.lineTo(cx + r * .34f, cy - r * .52f);
                    path.moveTo(cx - r * .34f, cy + r * .52f);
                    path.lineTo(cx, cy + r * .88f);
                    path.lineTo(cx + r * .34f, cy + r * .52f);
                    canvas.drawPath(path, paint);
                    break;
                case "type":
                    canvas.drawRoundRect(cx - r * .95f, cy - r * .62f,
                            cx + r * .95f, cy + r * .62f, r * .18f, r * .18f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    for (int row = 0; row < 2; row++)
                        for (int col = 0; col < 4; col++)
                            canvas.drawCircle(cx - r * .60f + col * r * .40f,
                                    cy - r * .24f + row * r * .44f, r * .09f, paint);
                    break;
                case "open":
                    canvas.drawRoundRect(cx - r * .78f, cy - r * .78f,
                            cx + r * .78f, cy + r * .78f, r * .20f, r * .20f, paint);
                    path.moveTo(cx - r * .78f, cy - r * .34f);
                    path.lineTo(cx + r * .78f, cy - r * .34f);
                    canvas.drawPath(path, paint);
                    break;
                case "install":
                    path.moveTo(cx, cy - r * .88f); path.lineTo(cx, cy + r * .34f);
                    path.moveTo(cx - r * .38f, cy - r * .02f);
                    path.lineTo(cx, cy + r * .40f);
                    path.lineTo(cx + r * .38f, cy - r * .02f);
                    path.moveTo(cx - r * .72f, cy + r * .82f);
                    path.lineTo(cx + r * .72f, cy + r * .82f);
                    canvas.drawPath(path, paint);
                    break;
                case "verify":
                    // Kiểm chứng = ✓ teal, không kính lúp tối khó đọc.
                    drawCenteredStatusSymbol(canvas, cx, cy, r * 1.35f,
                            AegisLogic.VERIFYING_GLYPH_COLOR, "✓");
                    break;
                case "helper_on":
                    // Bật helper = mặt trời/bánh răng indigo: vòng tâm
                    // + 8 tia, khác hẳn nút nguồn xám của helper_off.
                    paint.setColor(AegisLogic.HELPER_ON_GLYPH_COLOR);
                    canvas.drawCircle(cx, cy, r * .40f, paint);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.toRadians(i * 45);
                        path.moveTo(cx + r * .58f * (float) Math.cos(a),
                                cy + r * .58f * (float) Math.sin(a));
                        path.lineTo(cx + r * .90f * (float) Math.cos(a),
                                cy + r * .90f * (float) Math.sin(a));
                    }
                    canvas.drawPath(path, paint);
                    break;
                case "helper_off":
                    paint.setColor(AegisLogic.HELPER_OFF_GLYPH_COLOR);
                    oval.set(cx - r * .62f, cy - r * .52f,
                            cx + r * .62f, cy + r * .72f);
                    canvas.drawArc(oval, -55, 290, false, paint);
                    path.moveTo(cx, cy - r * .85f);
                    path.lineTo(cx, cy - r * .15f);
                    canvas.drawPath(path, paint);
                    break;
                case "helper":
                    canvas.drawCircle(cx, cy, r * .42f, paint);
                    for (int i = 0; i < 6; i++) {
                        double a = Math.toRadians(i * 60);
                        path.moveTo(cx + r * .58f * (float) Math.cos(a),
                                cy + r * .58f * (float) Math.sin(a));
                        path.lineTo(cx + r * .88f * (float) Math.cos(a),
                                cy + r * .88f * (float) Math.sin(a));
                    }
                    canvas.drawPath(path, paint);
                    break;
                case "capture":
                    canvas.drawRoundRect(cx - r * .92f, cy - r * .60f,
                            cx + r * .92f, cy + r * .68f, r * .18f, r * .18f, paint);
                    canvas.drawCircle(cx, cy + r * .04f, r * .34f, paint);
                    break;
                default:
                    oval.set(cx - r * .72f, cy - r * .72f, cx + r * .72f, cy + r * .72f);
                    canvas.drawArc(oval, -90, 270, false, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(cx, cy, r * .20f, paint);
                    break;
            }
        }
        private void drawMinimalRing(Canvas canvas, float cx, float cy, float r,
                                     int color, boolean animated, float phase) {
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(248, 250, 252));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1.5f, r * .035f));
            paint.setColor(Color.rgb(203, 213, 225)); canvas.drawCircle(cx, cy, r, paint);
            float rr = r * .84f;
            oval.set(cx - rr, cy - rr, cx + rr, cy + rr);
            paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeWidth(Math.max(4f, r * .11f));
            paint.setColor(Color.rgb(226, 232, 240));
            canvas.drawArc(oval, 0, 360, false, paint);

            // Phone-op đang chạy chen icon kể cả done/idle/stuck:
            // glyph + %/giây lane vẽ ở nhánh phoneOpActive dưới,
            // biểu tượng terminal chỉ khi không thao tác máy.
            if (!animated && !AegisLogic.phoneOpShowsOnIcon(phoneOpActive)) {
                paint.setColor(color); canvas.drawArc(oval, -90, 360, false, paint);
                String symbol = "done".equals(state) ? "✓"
                        : "cancelled".equals(state) ? "×"
                        : "stuck".equals(state) ? "!" : "";
                if (symbol.isEmpty()) {
                    paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(15, 23, 42));
                    canvas.drawCircle(cx, cy, r * .16f, paint);
                } else {
                    drawCenteredStatusSymbol(canvas, cx, cy, r, color, symbol);
                }
                return;
            }

            // Một icon chính, không chữ cái agent: vòng arc = % thật
            // tổng quát Lead (chưa tổng thì vòng quét), tâm = glyph
            // thao tác máy khi phoneOp, ngược lại %/giây pha.
            boolean interleaved = phoneOpInterleaved();
            if ("processing".equals(state) || "lead_creating".equals(state)
                    || interleaved || phoneOpActive) {
                float pulse = .5f + .5f * (float) Math.sin(phase * Math.PI * 2);
                paint.setColor(color);
                if (executionStepTotal > 0) {
                    float frac = AegisLogic.progressFraction(completedSteps,
                            executionStepTotal, executionSubCurrent,
                            executionSubTotal);
                    canvas.drawArc(oval, -90, 360f * frac, false, paint);
                } else {
                    canvas.drawArc(oval, phase * 360f,
                            58f + 72f * pulse, false, paint);
                }
                long phaseSec = AegisLogic.phoneOpIconSeconds(state,
                        phaseResetMs, phoneOpSinceMs,
                        System.currentTimeMillis());
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.rgb(15, 23, 42));
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                if (phoneOpActive) {
                    // Glyph thao tác phía trên + %/giây chính 12sp
                    // phía dưới, cả hai nằm trong vòng visual 57dp.
                    drawPhoneOpGlyph(canvas, cx, cy - r * .34f, r * .26f,
                            phoneOpGlyph(phoneOpLabel.isEmpty()
                                    ? smallOpLabel : phoneOpLabel));
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(Color.rgb(15, 23, 42));
                    paint.setTextAlign(Paint.Align.CENTER);
                    paint.setTypeface(Typeface.DEFAULT_BOLD);
                    paint.setTextSize(sp(AegisLogic.ICON_SECONDARY_TEXT_SP));
                    String under = executionStepTotal > 0
                            ? AegisLogic.progressPercent(completedSteps,
                                    executionStepTotal, executionSubCurrent,
                                    executionSubTotal) + "%"
                            : phaseSec + "s";
                    canvas.drawText(under, cx, cy + r * .58f, paint);
                } else if (executionStepTotal > 0) {
                    paint.setTextSize(sp(AegisLogic.ICON_PRIMARY_TEXT_SP));
                    Paint.FontMetrics fm = paint.getFontMetrics();
                    canvas.drawText(AegisLogic.progressPercent(completedSteps,
                                    executionStepTotal, executionSubCurrent,
                                    executionSubTotal) + "%", cx,
                            cy - r * .07f - (fm.ascent + fm.descent) / 2f,
                            paint);
                    paint.setTextSize(sp(AegisLogic.ICON_SECONDARY_TEXT_SP));
                    canvas.drawText(phaseSec + "s", cx, cy + r * .58f, paint);
                } else {
                    paint.setTextSize(sp(phaseSec >= 100 ? 14f : 16f));
                    Paint.FontMetrics fm = paint.getFontMetrics();
                    canvas.drawText(phaseSec + "s", cx,
                            cy - (fm.ascent + fm.descent) / 2f, paint);
                }
                return;
            }

            if ("waiting_lead".equals(state)) {
                // Nền trắng (vẽ ở đầu MinimalRing) + arc tím đậm thở
                // chậm + chữ giây tối trên trắng: 12s đọc rõ, không
                // chữ trắng trên vòng tím nhạt như bản FAIL.
                float breath = .5f + .5f * (float) Math.sin(phase * Math.PI * 2);
                int arc = AegisLogic.WAITING_LEAD_ARC_COLOR;
                // Alpha sàn 240 (>=226) để contrast trên nền icon
                // thật >=4,5 ở mọi nhịp thở, không mờ xuống 170.
                paint.setColor(Color.argb(
                        AegisLogic.waitingArcAlpha(breath),
                        Color.red(arc), Color.green(arc), Color.blue(arc)));
                canvas.drawArc(oval, -90, 360, false, paint);
                long seconds = Math.max(0, (System.currentTimeMillis() - stateSinceMs) / 1000);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(AegisLogic.WAITING_LEAD_TEXT_COLOR);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextSize(sp(seconds >= 100 ? 14f : 16f));
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(seconds + "s", cx,
                        cy - (fm.ascent + fm.descent) / 2f, paint);
                return;
            }

            if ("capturing_lead".equals(state)) {
                // Máy ảnh ở tâm + vòng quét: đang chụp màn hình hỏi Lead.
                paint.setColor(color);
                canvas.drawArc(oval, phase * 360f, 110f, false, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2.5f, r * .07f));
                paint.setColor(Color.rgb(15, 23, 42));
                canvas.drawRoundRect(cx - r*.34f, cy - r*.22f, cx + r*.34f, cy + r*.26f,
                        r*.10f, r*.10f, paint);
                canvas.drawCircle(cx, cy + r*.02f, r*.13f, paint);
                paint.setStyle(Paint.Style.FILL); paint.setColor(color);
                canvas.drawCircle(cx + r*.22f, cy - r*.13f, r*.045f, paint);
                return;
            }

            if ("transferring_playbook".equals(state) || "waiting_app".equals(state)
                    || "verifying".equals(state) || "retrying".equals(state)
                    || "needs_confirmation".equals(state)
                    || "helper_on".equals(state) || "helper_off".equals(state)) {
                float frac = executionStepTotal > 0
                        ? AegisLogic.progressFraction(completedSteps,
                                executionStepTotal, executionSubCurrent,
                                executionSubTotal)
                        : 0f;
                // Arc khớp glyph: verifying teal, helper_on indigo,
                // helper_off xám (đủ contrast trên nền trắng).
                paint.setColor("verifying".equals(state)
                        ? AegisLogic.VERIFYING_GLYPH_COLOR
                        : "helper_on".equals(state)
                        ? AegisLogic.HELPER_ON_GLYPH_COLOR
                        : "helper_off".equals(state)
                        ? AegisLogic.HELPER_OFF_GLYPH_COLOR : color);
                if (executionStepTotal > 0) canvas.drawArc(oval, -90, 360f * frac, false, paint);
                else canvas.drawArc(oval, phase * 360f, 100f, false, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(3f, r * .09f));
                paint.setColor(Color.rgb(15, 23, 42));
                Path path = new Path();
                // Có bước x/y 12sp ở dưới thì glyph dịch lên, không
                // chồng chữ; không bước thì glyph đúng tâm.
                canvas.save();
                if (executionStepTotal > 0)
                    canvas.translate(0, -r * .24f);
                if ("transferring_playbook".equals(state)) {
                    path.moveTo(cx, cy - r*.32f); path.lineTo(cx, cy + r*.18f);
                    path.moveTo(cx - r*.20f, cy - r*.02f); path.lineTo(cx, cy + r*.20f);
                    path.lineTo(cx + r*.20f, cy - r*.02f);
                    path.moveTo(cx - r*.30f, cy + r*.34f); path.lineTo(cx + r*.30f, cy + r*.34f);
                    canvas.drawPath(path, paint);
                } else if ("waiting_app".equals(state)) {
                    canvas.drawCircle(cx, cy, r*.30f, paint);
                    path.moveTo(cx, cy); path.lineTo(cx, cy - r*.20f);
                    path.moveTo(cx, cy); path.lineTo(cx + r*.16f, cy + r*.08f);
                    canvas.drawPath(path, paint);
                } else if ("verifying".equals(state)) {
                    // Kiểm chứng = ✓ teal rõ, không kính lúp tối.
                    drawCenteredStatusSymbol(canvas, cx, cy, r * .92f,
                            AegisLogic.VERIFYING_GLYPH_COLOR, "✓");
                } else if ("retrying".equals(state)) {
                    // Đầu mũi tên phải xoay đồng bộ với cung (Hào khoanh
                    // 29/12/2026: cánh cố định làm đầu mũi tên ngược chiều).
                    // Cung chạy thuận chiều kim đồng hồ, mũi tên ở đầu cuối
                    // cung, hai cánh đối xứng quanh hướng ngược tiếp tuyến.
                    oval.set(cx - r*.30f, cy - r*.30f, cx + r*.30f, cy + r*.30f);
                    canvas.drawArc(oval, -40 + phase * 360f, 270f, false, paint);
                    double aa = Math.toRadians(230 + phase * 360f);
                    float cos = (float) Math.cos(aa), sin = (float) Math.sin(aa);
                    float ax = cx + r*.30f * cos;
                    float ay = cy + r*.30f * sin;
                    // Tiếp tuyến thuận chiều kim đồng hồ t=(-sin,cos),
                    // pháp tuyến hướng ra n=(cos,sin).
                    float wing = r * .19f;
                    float back = .82f, spread = .57f;
                    float w1x = ax + wing * (sin * back + cos * spread);
                    float w1y = ay + wing * (-cos * back + sin * spread);
                    float w2x = ax + wing * (sin * back - cos * spread);
                    float w2y = ay + wing * (-cos * back - sin * spread);
                    paint.setStrokeCap(Paint.Cap.ROUND);
                    paint.setStrokeJoin(Paint.Join.ROUND);
                    path.moveTo(w1x, w1y); path.lineTo(ax, ay); path.lineTo(w2x, w2y);
                    canvas.drawPath(path, paint);
                } else if ("needs_confirmation".equals(state)) {
                    drawCenteredStatusSymbol(canvas, cx, cy, r, color, "!");
                } else if ("helper_on".equals(state)) {
                    // Bật helper = mặt trời/bánh răng indigo (vòng tâm
                    // + 8 tia), khác hẳn nút nguồn xám của helper_off.
                    paint.setColor(AegisLogic.HELPER_ON_GLYPH_COLOR);
                    canvas.drawCircle(cx, cy, r * .18f, paint);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.toRadians(i * 45);
                        path.moveTo(cx + r * .27f * (float) Math.cos(a),
                                cy + r * .27f * (float) Math.sin(a));
                        path.lineTo(cx + r * .42f * (float) Math.cos(a),
                                cy + r * .42f * (float) Math.sin(a));
                    }
                    canvas.drawPath(path, paint);
                } else {
                    // helper_off: nút nguồn xám.
                    paint.setColor(AegisLogic.HELPER_OFF_GLYPH_COLOR);
                    oval.set(cx - r*.28f, cy - r*.24f, cx + r*.28f, cy + r*.32f);
                    canvas.drawArc(oval, -55, 290, false, paint);
                    path.moveTo(cx, cy - r*.36f); path.lineTo(cx, cy - r*.05f);
                    canvas.drawPath(path, paint);
                }
                canvas.restore();
                if (executionStepTotal > 0) {
                    paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(15, 23, 42));
                    paint.setTextAlign(Paint.Align.CENTER); paint.setTypeface(Typeface.DEFAULT_BOLD);
                    paint.setTextSize(sp(AegisLogic.ICON_SECONDARY_TEXT_SP));
                    canvas.drawText(executionStepCurrent + "/" + executionStepTotal,
                            cx, cy + r*.55f, paint);
                }
                return;
            }

            // Executing: chấm chạy quanh vòng + cung tiến trình bước ở giữa.
            float fraction = executionStepTotal > 0
                    ? AegisLogic.progressFraction(completedSteps,
                            executionStepTotal, executionSubCurrent,
                            executionSubTotal)
                    : 0f;
            paint.setColor(Color.argb(70, Color.red(color), Color.green(color), Color.blue(color)));
            canvas.drawArc(oval, -90, 360f * fraction, false, paint);
            double a = Math.toRadians(-90 + phase * 360f);
            float x = cx + rr * (float) Math.cos(a), y = cy + rr * (float) Math.sin(a);
            paint.setStyle(Paint.Style.FILL); paint.setColor(color);
            canvas.drawCircle(x, y, r * .12f, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(2f, r * .04f));
            paint.setColor(Color.WHITE); canvas.drawCircle(x, y, r * .12f, paint);
            if (executionStepTotal > 0) {
                String center = executionStepCurrent + "/" + executionStepTotal;
                paint.setStyle(Paint.Style.FILL); paint.setColor(Color.rgb(15, 23, 42));
                paint.setTextAlign(Paint.Align.CENTER); paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextSize(sp(AegisLogic.ICON_PRIMARY_TEXT_SP));
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(center, cx, cy - (fm.ascent + fm.descent) / 2f, paint);
            } else {
                // Chevron chạy ngang theo phase, không đứng yên như glyph >.
                float shift = (phase - .5f) * r * .28f;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(4f, r * .11f));
                paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(Color.rgb(15, 23, 42));
                Path chev = new Path();
                chev.moveTo(cx - r*.18f + shift, cy - r*.26f);
                chev.lineTo(cx + r*.16f + shift, cy);
                chev.lineTo(cx - r*.18f + shift, cy + r*.26f);
                canvas.drawPath(chev, paint);
            }
        }
    }
}
