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
    // Chiều cao nội dung bubble (body) tách khỏi chiều cao cửa sổ
    // WM: cửa sổ không co khi đang hiện (shrink 200->132 làm frame
    // WM rỗng global=False, Debug FAIL 05-done PR#6), body giữ
    // đúng bubbleH; diag bubbleContentHeight đối chiếu 2 giá trị.
    private static volatile int bubbleContentHeight = 0;
    private static String bubbleChildrenDockSide = "";
    // Hình học bubble ĐÓNG BĂNG trong một lần hiện (Debug FAIL
    // 05-done PR#6 head 0a61f2e: frame WM rỗng loc[0,0] dù
    // params[28,170]): đã position ở GONE->VISIBLE với dock này
    // thì positionBubbleWindow chỉ invalidate, không
    // updateViewLayout/setLayoutParams body/Y/height nữa. Chỉ
    // resize lại khi ẩn->hiện (reset ở nhánh !show) hoặc dock đổi.
    private static String bubbleFrozenDockSide = "";
    private static volatile String dockSide = "right";
    private static volatile int savedIconY = -1;
    private static volatile boolean bubbleAutoHidden = false;
    // Ẩn chủ động (panel/kéo/idle/confirmation) tách khỏi tự ẩn
    // hết cửa sổ: intent/probe chỉ bị chặn bởi userHidden, fade
    // end-action đặt autoHidden không giết ý định đang hiện
    // (emulator FAIL 05-done PR#6).
    private static volatile boolean bubbleUserHidden = false;
    private static volatile long bubbleShownAtMs = 0;
    private static volatile long bubbleHideAtMs = 0;
    private static volatile long bubbleGeneration = 0;
    // Bubble self-heal (Debug-Emulator FAIL 0.9.117): lỗi addView/
    // updateViewLayout bubble không còn nuốt im lặng; ý định hiện
    // (intent) tách khỏi generation fade để gia hạn cửa sổ khi
    // re-add/reattach mà self-heal vẫn chỉ thử đúng 1 lần/intent.
    private static volatile String lastBubbleAttachError = "";
    private static volatile int bubbleSelfHealCount = 0;
    private static volatile String lastBubbleSelfHealAction = "";
    private static volatile long bubbleIntentId = 0;
    private static volatile long bubbleHealedIntentId = -1;
    private static volatile long bubbleAttachPendingSinceMs = 0;
    private static volatile long bubbleDetachIntentAtMs = 0;
    private static volatile long lastBubbleRepairAttemptMs = 0;
    // Repair tối đa 1 lượt/intent (Debug FAIL BadToken re-add
    // head ee6cc9ba PR#6): stage 0 chưa sửa, stage>=1 đã tiêu
    // lượt duy nhất (relayout/re-add/remove-readd sau lỗi, hoặc
    // owner_stale_full_reattach khi Trợ năng sống null). Intent
    // mới hoặc bubble really-visible trở lại thì reset stage 0.
    private static volatile long bubbleRepairIntentId = -1;
    private static volatile int bubbleRepairStage = 0;
    private static final long BUBBLE_SHOW_MS = 3500;
    private static final long BUBBLE_FADE_MS = 600;
    // Thời gian hiện bubble của lần hiện hiện tại: done 4,5s giữ
    // rõ kết quả, pha thường 3,5s (AegisLogic.bubbleShowMsForState).
    private static volatile long bubbleShowMs = BUBBLE_SHOW_MS;
    private static final long SINGLE_TAP_DELAY_MS = 320;
    private static Runnable pendingSingleTap;
    private static TextView detailTitle;
    private static TextView detailText;
    // Khối "Sắp làm" riêng, nền/chữ mờ hơn khối "Đang làm"
    // (detailText) để mắt tách hai khối ngay, không rối 3 dòng.
    private static TextView detailNext;
    // Khung "Dữ kiện cũ" riêng, tách hẳn khối Đang làm (Hào
    // 30/12/2026): dòng stale không nằm chung khung việc đang làm.
    private static TextView detailStale;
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
    // Hào chốt 30/12/2026: BỎ Danh sách AI khỏi giao diện.
    // Panel chỉ Nhật ký | Helper; registry giữ nội bộ cho
    // bubble/status, AI thao tác máy + Đang/Sắp ở bubble.
    private static volatile String panelPage = "journal"; // journal|helper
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
    private static View orphanBubbleRoot = null;
    // Mốc addView root gần nhất: WindowManager gắn cửa sổ bất đồng
    // bộ, root vừa addView có thể chưa isAttachedToWindow trong vài
    // chục ms. ensureVisible trong cửa sổ này mà tưởng root rớt rồi
    // null + attach root thứ hai là sinh 2 icon/2 bubble (đo thật
    // 14:21 30/12/2026: FLOATING_ON hai lần cách nhau 16ms lúc Bật).
    private static volatile long attachPendingSinceMs = 0;
    private static volatile long lastOwnerSwitchMs = 0;
    private static volatile int detachCount = 0;
    private static volatile boolean attachCounted = false;
    // 0.9.118: HyperOS suppress APPLICATION_OVERLAY ở Tùy chọn nhà
    // phát triển (isReadyForDisplay=false, cửa sổ còn attach):
    // systemHidden là trạng thái thật cho status/bubble/log,
    // visible=false khi đang bị hệ thống ẩn. Không đổi overlay
    // type/lách chính sách; thoát dev-options tự hiện lại + emit.
    private static volatile boolean systemHidden = false;
    private static volatile String systemHiddenReason = "";
    private static volatile long systemHiddenSinceMs = 0;
    private static volatile long systemHiddenCount = 0;
    private static volatile String foregroundPackageNow = "";
    private static volatile String foregroundClassNow = "";
    // Snapshot chữ bubble lần hiện gần nhất cho status: bubble ẩn
    // thì chữ trên view đã dọn sạch (chống chữ ma), status vẫn
    // còn bằng chứng nội dung vừa hiện.
    private static volatile String lastBubbleTextSnapshot = "";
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
                // done giữ 4,5s: probe bubble mỗi nhịp 1 giây,
                // bubble rớt giữa done tự sửa không chờ pha kế.
                if ("done".equals(state)) probeBubbleWindow();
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
        // systemHidden: hệ thống không hiển thị cửa sổ dù root
        // VISIBLE+attached (dev-options) -> báo false thật.
        return root != null && root.getVisibility() == View.VISIBLE
                && root.isAttachedToWindow() && !hiddenForCommand
                && !systemHidden;
    }
    public static boolean isSystemHidden() { return systemHidden; }
    /** Foreground window thật từ AccessibilityEvent
     *  TYPE_WINDOW_STATE_CHANGED (package + class activity).
     *  Vào dev-options: ghi log/journal rõ bị hệ thống ẩn (bubble
     *  không hiện được vì chính hệ thống suppress), status
     *  visible=false/systemHidden=true. Thoát ra: icon hiện lại
     *  + bubble/journal emit trạng thái. Chỉ chuyển trạng thái
     *  mới emit, không spam mỗi event. */
    public static synchronized void noteForegroundWindow(
            Context ctx, String pkg, String className) {
        String p = pkg == null ? "" : pkg.trim();
        String c = className == null ? "" : className.trim();
        if (!p.isEmpty()) foregroundPackageNow = p;
        if (!c.isEmpty()) foregroundClassNow = c;
        if (p.isEmpty()) return;
        boolean next = AegisLogic.systemHiddenNext(
                systemHidden, p, c);
        if (next == systemHidden) return;
        Context base = ctx != null ? ctx : appContext;
        if (next) {
            systemHidden = true;
            systemHiddenReason =
                    AegisLogic.SYSTEM_HIDDEN_REASON_DEV_OPTIONS;
            systemHiddenSinceMs = System.currentTimeMillis();
            systemHiddenCount++;
            if (base != null) AppState.audit(base,
                    "ICON_SYSTEM_HIDDEN",
                    systemHiddenReason + " pkg=" + p
                            + " class=" + c);
            // Journal/log ghi rõ; bubble bị hệ thống suppress nên
            // không hứa hiện được ở màn hình này.
            smallOp(base, AegisLogic.SYSTEM_HIDDEN_LABEL_VI,
                    AegisLogic.SYSTEM_HIDDEN_DETAIL_VI,
                    false, 0, "Aegis", systemHiddenReason);
            main.post(FloatingButton::updateDetailBubble);
        } else {
            long hiddenForMs = systemHiddenSinceMs > 0
                    ? System.currentTimeMillis()
                            - systemHiddenSinceMs : 0;
            systemHidden = false;
            systemHiddenReason = "";
            systemHiddenSinceMs = 0;
            if (base != null) AppState.audit(base,
                    "ICON_SYSTEM_SHOWN",
                    "pkg=" + p + " class=" + c
                            + " hiddenForMs=" + hiddenForMs);
            // Hiện lại thật + emit bubble/journal trạng thái.
            restoreIconVisibility(base);
            smallOp(base, AegisLogic.SYSTEM_SHOWN_LABEL_VI,
                    "Icon/bubble đã hiện lại, tiếp tục báo tiến trình",
                    false, 0, "Aegis", "");
        }
    }
    /** Mọi sự kiện pha/thao tác nhỏ/lane máy/áp pha lên icon đều
     *  tự khôi phục root VISIBLE/reattach khi AI bật: done->idle
     *  rồi root GONE, processing sau done không hiện lại là lỗi
     *  P0. Chỉ không khôi phục khi ngân hàng/AFK idle/tắt thật
     *  (ensureVisible tự chặn) hoặc đang ẩn để chụp màn hình
     *  (captureHideDepth>0 chưa quá 5 giây; quá hạn watchdog
     *  trong ensureVisible tự hiện lại). */
    private static void restoreIconVisibility(Context ctx) {
        // Đang bị hệ thống ẩn ở dev-options: không reattach/churn
        // chống chính sách hệ thống; thoát ra noteForegroundWindow
        // tự khôi phục + emit.
        if (systemHidden) return;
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
            if (systemHidden) {
                lastEnsureAction =
                        "system_hidden_dev_options_no_reattach";
                return;
            }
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
                probeBubbleWindow();
                return;
            }
            if (root == null) { attach(appContext); return; }
            // Root vừa addView chưa kịp attached (attach bất đồng bộ):
            // tuyệt đối không null/attach thêm trong grace 3 giây,
            // đó là đường sinh icon thứ hai lúc Bật (14:21 30/12).
            if (!root.isAttachedToWindow()
                    && attachPendingSinceMs > 0
                    && System.currentTimeMillis() - attachPendingSinceMs
                            < 3000) {
                lastEnsureAction = "attach_pending_keep_root";
                probeBubbleWindow();
                return;
            }
            // Đang mở panel/thao tác máy/pha animated: hoãn đổi
            // owner/type overlay (detach+attach làm panel sập/bubble
            // mất giữa chừng, emulator 09-panel/07-processing fail);
            // về idle/done ensure sau mới đổi.
            if (root.isAttachedToWindow()
                    && (expanded || phoneOpActive
                            || !"idle".equals(state)
                            || System.currentTimeMillis()
                                    - lastProgressMs < 10000
                            || System.currentTimeMillis()
                                    - lastOwnerSwitchMs < 10000
                            || !(AppState.accessibility != null
                            && (attachOwner != AppState.accessibility
                            || overlayType != WindowManager.LayoutParams
                                    .TYPE_ACCESSIBILITY_OVERLAY)))) {
                if (root.getVisibility() != View.VISIBLE) {
                    root.setVisibility(View.VISIBLE);
                    root.setAlpha(1f);
                }
                lastEnsureAction = "single_icon_keep_attached_root";
                // Root ổn không có nghĩa bubble ổn: probe bubble
                // ngay tại nhánh giữ root (pha processing/done),
                // không chờ hết cửa sổ bubble mới phát hiện rớt.
                probeBubbleWindow();
                return;
            }
            if (AppState.accessibility != null && attachOwner != AppState.accessibility) {
                // AccessibilityService instance đổi sau cài đè/rebind: cửa sổ
                // cũ bị WindowManager gỡ nhưng root vẫn báo attached (đo thật
                // 29/12/2026: status visible, dumpsys không có cửa sổ, icon
                // mất ở Hail/home/Termux). Gắn lại bằng service hiện tại.
                lastEnsureAction = "reattach_accessibility_owner_changed";
                lastOwnerSwitchMs = System.currentTimeMillis();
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
                lastOwnerSwitchMs = System.currentTimeMillis();
                detach();
                attach(appContext);
                return;
            }
            if (!root.isAttachedToWindow()) {
                // Root cũ rớt cửa sổ thật (quá grace attach): đi qua
                // detach() để ẩn + gỡ cả root lẫn bubble và giữ
                // orphan quét tiếp; null tham chiếu trực tiếp bỏ
                // cửa sổ cũ còn sống thành icon/bubble thứ hai.
                lastEnsureAction = "reattach_detached_root_via_detach";
                detach();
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
            probeBubbleWindow();
        });
    }
    public static String state() { return state; }
    public static boolean isExpanded() { return expanded; }
    /** Bounds icon chính tính tươi từ params mỗi lần đọc status: một
     *  icon (không tách) vẫn có bounds thật, kéo xong không stale.
     *  Detach/hide/root mất -> [-1,-1,-1,-1]. */
    private static int[] mainVisualBoundsNow() {
        if (root == null || params == null || circle == null
                || hiddenForCommand || systemHidden
                || appContext == null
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
                hiddenForCommand || systemHidden, v.isEnabled(),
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
    private static org.json.JSONArray bubbleLocationJson() {
        org.json.JSONArray a = new org.json.JSONArray();
        if (bubbleRoot == null) return a.put(-1).put(-1);
        int[] loc = new int[2];
        bubbleRoot.getLocationOnScreen(loc);
        return a.put(loc[0]).put(loc[1]);
    }
    private static org.json.JSONArray bubbleGlobalRectJson() {
        org.json.JSONArray a = new org.json.JSONArray();
        android.graphics.Rect r = globalVisibleRect(bubbleRoot);
        if (r == null) return a.put(-1).put(-1).put(-1).put(-1);
        return a.put(r.left).put(r.top).put(r.right).put(r.bottom);
    }
    public static JSONObject statusJson() throws Exception {
        long now = System.currentTimeMillis();
        int[] loc = new int[2];
        if (root != null) root.getLocationOnScreen(loc);
        int[] mainBounds = mainVisualBoundsNow();
        ensureJournalLoaded(appContext);
        return new JSONObject().put("visible", isVisible())
            .put("systemHidden", systemHidden)
            .put("systemHiddenReason", systemHiddenReason)
            .put("systemHiddenSinceMs", systemHiddenSinceMs)
            .put("systemHiddenCount", systemHiddenCount)
            .put("systemHiddenLabelVi", systemHidden
                    ? AegisLogic.SYSTEM_HIDDEN_LABEL_VI : "")
            .put("foregroundClass", foregroundClassNow)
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
            .put("foregroundPackage", !foregroundPackageNow.isEmpty()
                    ? foregroundPackageNow
                    : appContext == null ? LocalAgent.lastPackage
                    : BankMode.lastForeground(appContext))
            .put("lastAttachError", lastAttachError)
            .put("attachCount", attachCount)
            .put("detachCount", detachCount)
            .put("attachPending", attachPendingSinceMs > 0)
            .put("orphanRootAttached", orphanRoot != null
                    && orphanRoot.isAttachedToWindow())
            .put("orphanBubbleAttached", orphanBubbleRoot != null
                    && orphanBubbleRoot.isAttachedToWindow())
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
            .put("smallOpErrorVi",
                    AegisLogic.friendlyErrorVi(smallOpError))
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
            .put("errorVi", errorLabel)
            .put("errorFriendlyVi",
                    AegisLogic.friendlyErrorVi(errorLabel))
            .put("eventSeq", eventSeq)
            .put("requestElapsedMs", requestStartedMs > 0 ? now - requestStartedMs : 0)
            .put("phaseElapsedMs", now - phaseResetMs)
            .put("relayReconnectedMs", relayReconnectedMs)
            .put("detailBubbleVisible", viewReallyVisible(bubbleRoot, false))
            .put("detailBubbleRemoved", false)
            .put("detailBubbleText", lastBubbleTextSnapshot)
            .put("detailInExpandedPanel", true)
            .put("dockSide", dockSide)
            .put("bubbleSide", "right".equals(dockSide) ? "left_of_icon" : "right_of_icon")
            .put("bubbleArrowDirection", "right".equals(dockSide) ? "right" : "left")
            .put("bubbleAutoHidden", bubbleAutoHidden)
            .put("bubbleUserHidden", bubbleUserHidden)
            .put("bubbleIntentId", bubbleIntentId)
            .put("bubbleGeneration", bubbleGeneration)
            .put("bubbleRootAttached", bubbleRoot != null
                    && bubbleRoot.isAttachedToWindow())
            .put("bubbleRootVisibility", bubbleRoot == null ? -1
                    : bubbleRoot.getVisibility())
            .put("bubbleRootAlpha", bubbleRoot == null ? -1
                    : (double) bubbleRoot.getAlpha())
            .put("bubblePinnedAnimated", false)
            .put("bubbleBounds", viewBoundsJson(bubbleRoot, false, bubbleRoot))
            .put("bubbleRootWidth", bubbleRoot == null ? -1 : bubbleRoot.getWidth())
            .put("bubbleRootHeight", bubbleRoot == null ? -1 : bubbleRoot.getHeight())
            .put("bubbleRootEnabled", bubbleRoot != null && bubbleRoot.isEnabled())
            .put("bubbleGlobalVisible", globalVisibleRect(bubbleRoot) != null)
            .put("detailBubbleVisibility", detailBubble == null ? -1 : detailBubble.getVisibility())
            .put("bubbleScrollVisibility", bubbleScroll == null ? -1 : bubbleScroll.getVisibility())
            .put("bubbleShownAtMs", bubbleShownAtMs)
            .put("bubbleHideAtMs", bubbleHideAtMs)
            .put("bubbleShowMs", bubbleShowMs)
            .put("lastBubbleAttachError", lastBubbleAttachError)
            .put("bubbleSelfHealCount", bubbleSelfHealCount)
            .put("lastBubbleSelfHealAction", lastBubbleSelfHealAction)
            .put("bubbleAttachPending", bubbleAttachPendingSinceMs > 0)
            .put("bubbleParamsX", bubbleParams == null ? -1 : bubbleParams.x)
            .put("bubbleParamsY", bubbleParams == null ? -1 : bubbleParams.y)
            .put("bubbleParamsWidth", bubbleParams == null ? -1 : bubbleParams.width)
            .put("bubbleParamsHeight", bubbleParams == null ? -1 : bubbleParams.height)
            .put("bubbleContentHeight", bubbleContentHeight)
            .put("bubbleGeometryFrozen",
                    dockSide.equals(bubbleFrozenDockSide))
            .put("bubbleRepairStage", bubbleRepairStage)
            .put("bubbleRepairIntentId", bubbleRepairIntentId)
            .put("bubbleLocationOnScreen", bubbleLocationJson())
            .put("bubbleGlobalRect", bubbleGlobalRectJson())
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
            .put("agentsVisible", false)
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
            .put("journalScrollY", journalScroll == null ? -1
                    : journalScroll.getScrollY())
            .put("journalScrolledAway", journalScrolledAway)
            .put("journalUserTouching", journalUserTouching)
            .put("journalScrollOnOpenPolicy",
                    "open_or_reopen_scroll_latest_unless_viewing_history_touch_fling_or_released_lt_5s")
            .put("panelTabs", new org.json.JSONArray().put("Nhật ký").put("Helper"))
            .put("journalTabBounds", viewBoundsJson(journalTab, true, root))
            .put("helperTabBounds", viewBoundsJson(helperTab, true, root))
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
            .put("confirmLayoutPolicy", "synchronous_visibility_no_reflow_no_empty_action_row_single_button_full_row_two_buttons_50_50_height_48dp_choice_card_hides_confirm_cancel")
            .put("bubbleBlockPolicy", "title_agent_task_now_block_state_color_next_block_muted_meta_phone_op_owner_step_percent_seconds_no_done_block_wrap_no_ellipsis")
            .put("helperChecklistPolicy", "bootstrap_components_14_rows_same_source_as_main_activity_reconcile_real_state_always_visible")
            .put("helperChecklistRows", helperPanelRows.length())
            .put("singleIconPolicy", "one_root_circle_orb_done_hold_4500ms_then_idle_processing_after_done_restores_visible_never_gone_except_bank_afk_off_capture")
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
                // File/live merge có thể lệch thứ tự (persist
                // async): sắp lại theo seq trước khi khôi phục
                // khóa dedupe dòng cuối từng làn.
                java.util.List<org.json.JSONObject> merged =
                        new java.util.ArrayList<>(eventHistory);
                sortJournalBySeq(merged);
                eventHistory.clear();
                eventHistory.addAll(merged);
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
                StringBuilder b = new StringBuilder();
                int kept;
                synchronized (eventHistory) {
                    for (org.json.JSONObject x : eventHistory)
                        b.append(x.toString()).append("\n");
                    kept = eventHistory.size();
                }
                boolean ok = writeFileAtomic(
                        new java.io.File(ctx.getFilesDir(),
                                "aegis-journal.tmp"), f,
                        b.toString().getBytes(
                                java.nio.charset.StandardCharsets.UTF_8));
                if (ok) {
                    journalPersistedCount = kept;
                    journalCompactionPending = false;
                } else {
                    // Dòng vừa ghi đã fsync trong file cũ nên dữ
                    // liệu bền; chỉ compaction chưa xong.
                    journalCompactionPending = true;
                }
            }
            return true;
        } catch (Exception ex) {
            journalPersistent = false;
            journalLoadError = "persist:" + ex.getClass().getSimpleName()
                    + ":" + ex.getMessage();
            return false;
        }
    }
    private static void appendJournal(Context ctx, org.json.JSONObject e) {
        synchronized (eventHistory) {
            // Chèn theo seq phát sinh thật, không theo thứ tự
            // thread/render tới: sự kiện async tới muộn nhưng seq
            // nhỏ hơn vẫn đứng trước (mở app trước kiểm chứng).
            java.util.List<org.json.JSONObject> all =
                    new java.util.ArrayList<>(eventHistory);
            all.add(e);
            sortJournalBySeq(all);
            eventHistory.clear();
            eventHistory.addAll(all);
            while (eventHistory.size() > JOURNAL_KEEP)
                eventHistory.removeFirst();
        }
        persistJournalEntry(ctx, e);
    }
    /** Sắp xếp journal theo seq tăng dần (atMs phụ, legacy
     *  seq<=0 trước theo atMs): cùng khóa với
     *  AegisLogic.journalDisplay, dùng khi append/load merge. */
    private static void sortJournalBySeq(
            java.util.List<org.json.JSONObject> all) {
        all.sort((a, b) -> {
            long sa = a.optLong("seq"), sb = b.optLong("seq");
            int ga = sa > 0 ? 1 : 0, gb = sb > 0 ? 1 : 0;
            if (ga != gb) return Integer.compare(ga, gb);
            if (sa != sb) return Long.compare(sa, sb);
            return Long.compare(a.optLong("atMs"), b.optLong("atMs"));
        });
    }
    /** Trùng khóa với dòng cuối CÙNG LÀN (smallOp/main): A-B-A qua
     *  làn kia vẫn dedupe, kể cả sau restart (khóa đã khôi phục). */
    private static boolean journalDuplicate(String key, boolean small) {
        if (key.equals(small ? lastSmallOpKey : lastMainJournalKey))
            return true;
        synchronized (eventHistory) {
            java.util.Iterator<org.json.JSONObject> it =
                    eventHistory.descendingIterator();
            while (it.hasNext()) {
                org.json.JSONObject e = it.next();
                if (e.optBoolean("smallOp") != small) continue;
                return key.equals(journalEntryKey(e));
            }
        }
        return false;
    }
    private static boolean journalDuplicate(String key) {
        return journalDuplicate(key, false)
                || journalDuplicate(key, true);
    }
    /** Cập nhật registry từ progress thật. Nhiệm vụ mới (agent mới/vừa tắt
     *  rồi hoạt động lại) reset startedAt; đổi title không reset; heartbeat giữ startedAt,
     *  chỉ cập nhật lastSeen/bước/%/lỗi. */
    static synchronized void noteAgentProgress(Context ctx, String agent,
            String state, String title, String detail, int step,
            int total, int completed, String error) {
        noteAgentProgress(ctx, agent, state, title, detail, "", "",
                step, total, completed, 0, 0, error);
    }
    static synchronized void noteAgentProgress(Context ctx, String agent,
            String state, String title, String detail, String doneDetail,
            String nextDetail, int step, int total, int completed,
            int subCurrent, int subTotal, String error) {
        if (!AppState.relayConnected && AppState.sessionActive)
            AppState.progressPendingSync++;
        if (agent == null || agent.trim().isEmpty()) return;
        ensureJournalLoaded(ctx);
        // Bước con của CHÍNH event này truyền vào registry, không
        // lấy executionSub toàn cục của pha chính. Cập nhật ngay
        // thẻ agent khi panel/tab agents đang mở (realtime), bền
        // qua cài đè bằng serialize ghi nguyên tử.
        boolean changed = agentsRegistry.update(agent, state, title,
                detail, doneDetail, nextDetail, step, total, completed,
                subCurrent, subTotal, error,
                System.currentTimeMillis());
        if (!changed) return;
        persistAgents(ctx);
    }
    private static boolean persistAgents(Context ctx) {
        if (ctx == null) return false;
        boolean ok = writeFileAtomic(
                new java.io.File(ctx.getFilesDir(),
                        AgentRegistry.PERSIST_FILE + ".tmp"),
                new java.io.File(ctx.getFilesDir(),
                        AgentRegistry.PERSIST_FILE),
                agentsRegistry.serialize().getBytes(
                        java.nio.charset.StandardCharsets.UTF_8));
        if (!ok) journalPersistent = false;
        return ok;
    }
    /** Seq chống replay bền qua restart process. */
    private static boolean persistProgressSeq(Context ctx) {
        if (ctx == null) return false;
        try {
            org.json.JSONObject entries = new org.json.JSONObject();
            synchronized (progressSeqSeen) {
                pruneProgressSeqLocked(System.currentTimeMillis());
                for (java.util.Map.Entry<String, ProgressSeqEntry> en
                        : progressSeqSeen.entrySet())
                    entries.put(en.getKey(), new org.json.JSONObject()
                            .put("seq", en.getValue().seq)
                            .put("lastSeenMs", en.getValue().lastSeenMs));
            }
            org.json.JSONObject obj = new org.json.JSONObject()
                    .put("_v", 2).put("entries", entries);
            boolean ok = writeFileAtomic(
                    new java.io.File(ctx.getFilesDir(),
                            "aegis-progress-seq.tmp"),
                    progressSeqFile(ctx), obj.toString().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
            if (!ok) journalPersistent = false;
            return ok;
        } catch (Exception e) {
            journalPersistent = false;
            return false;
        }
    }
    /** Status agents: thứ tự canonical Lead + 6 subagent (+ hàng
     *  phụ), đủ trường hoạt động/tắt/nhiệm vụ/đang làm/bước/%/
     *  giây pha-tổng/lỗi từ AgentRegistry.snapshotCanonical. */
    static org.json.JSONArray agentsJson(long now) throws Exception {
        ensureJournalLoaded(appContext);
        agentsRegistry.setPhoneOpOwner(
                phoneOpActive ? smallOpAgent : "");
        org.json.JSONArray out = new org.json.JSONArray();
        for (AgentRegistry.Row r : agentsRegistry.snapshotCanonical(now)) {
            out.put(new org.json.JSONObject()
                .put("agent", r.agent).put("active", r.active)
                .put("hasData", r.hasData)
                .put("state", r.state).put("stateVi", r.stateVi)
                .put("presence", r.presence)
                .put("title", r.title).put("detail", r.detail)
                .put("doneDetail", r.doneDetail)
                .put("nextDetail", r.nextDetail)
                .put("stepCurrent", r.stepCurrent)
                .put("stepTotal", r.stepTotal)
                .put("completedSteps", r.completedSteps)
                .put("subCurrent", r.subCurrent)
                .put("subTotal", r.subTotal)
                .put("percent", r.percent)
                .put("phoneOperating", r.phoneOpOwner && r.active)
                .put("sortGroup", r.sortGroup)
                .put("error", r.error)
                .put("startedAtMs", r.startedAtMs)
                .put("detailSinceMs", r.phaseStartedAtMs)
                .put("phaseSeconds", r.phaseSeconds)
                .put("lastSeenMs", r.lastSeenMs)
                .put("activeSeconds", r.activeSeconds)
                .put("lastSeenAgeMs", r.lastSeenAgeMs));
        }
        return out;
    }
    /** Sự kiện thật duy nhất đổi icon/hộp thoại. stepCurrent là bước đang làm,
     *  completedSteps là bước đã kiểm chứng; % chỉ từ completedSteps. */
    /** Trả token phoneOp của chính event này (0 nếu lane thật khác đã giữ
     *  cờ, event chỉ cập nhật nhãn). Caller helper_on không lane thật
     *  (relay nối lại/gắn lại icon) phoneOpFinished(token) đúng chủ. */
    public static synchronized long event(Context ctx, String s, String title,
            String detail, String waitFor, int stepCurrent, int stepTotal,
            int completed, String error, long timeoutMs) {
        // Processing/pha bất kỳ sau done/idle đều tự khôi phục
        // root VISIBLE/reattach, không chờ ensureVisible từ nơi
        // khác (đường event thường trước đây không gọi).
        restoreIconVisibility(ctx);
        ensureJournalLoaded(ctx);
        long timeout = timeoutMs > 0 ? timeoutMs : defaultTimeout(s);
        // Helper/thao tác máy chèn vào pha Lead đang chạy: KHÔNG đổi
        // state chính/bước/% (bản cũ helper_on ghi đè 4/4 75% thành
        // 0/0 -1% rồi kẹt). Chỉ smallOp + token phoneOp nội bộ, icon
        // chính duy nhất đổi glyph, bubble giữ bước/%/giây pha Lead.
        if (isPhoneOpState(s) && systemPhaseActive
                && !isPhoneOpState(systemPhaseState)) {
            // Đổi sub/done/next vẫn là đổi bước: reset giây pha,
            // smallOp bên dưới hiện bubble ngay.
            if (pendingProgressDetailChanged) {
                pendingProgressDetailChanged = false;
                stateSinceMs = System.currentTimeMillis();
                phaseResetMs = stateSinceMs;
            }
            String agent = ("helper_on".equals(s) || "helper_off".equals(s))
                    ? "Helper" : "Aegis";
            return smallOp(ctx, title, detail, true,
                    Math.min(timeout, 180000L), agent, error);
        }
        long token = 0;
        if (isPhoneOpState(s)) token = notePhoneOp(title,
                ("helper_on".equals(s) || "helper_off".equals(s))
                        ? Math.min(timeout, 30000L) : timeout, false);
        else phoneOpFinishedEvent();
        setStateInternal(ctx, s, title, detail, waitFor, stepCurrent, stepTotal,
                completed, error, timeout);
        return token;
    }
    public static synchronized void eventPreserveStep(Context ctx, String s,
            String title, String detail, String waitFor, String error, long timeoutMs) {
        event(ctx, s, title, detail, waitFor, executionStepCurrent,
                executionStepTotal, completedSteps, error, timeoutMs);
    }
    /** Lane thao tác máy thật bắt đầu: trả token sở hữu duy nhất.
     *  Deadline tự ẩn chỉ gỡ đúng token này, không gỡ lane khác. */
    public static synchronized long phoneOpBegin(String label, long timeoutMs) {
        // Lane thao tác máy thật bắt đầu: icon phải hiện ngay
        // (trừ ngân hàng/AFK/tắt/chụp), không thao tác ngầm.
        restoreIconVisibility(null);
        boolean wasActive = !phoneOpOwners.isEmpty();
        long token = ++phoneOpNextToken;
        if (token == 0) token = ++phoneOpNextToken;
        long timeout = timeoutMs > 0 ? timeoutMs : 180000L;
        phoneOpOwners.put(token, new PhoneOpOwner(
                label == null ? "" : label,
                System.currentTimeMillis() + timeout));
        schedulePhoneOpDeadline(token, timeout);
        recomputePhoneOp();
        // Lane đầu tiên lúc done/idle: bubble đã auto-hide cũng
        // hiện lại ngắn 3,5 giây khi panel đóng, không thao tác
        // ngầm chỉ với glyph. Lane lồng nhau không hồi sinh bubble.
        if (AegisLogic.phoneOpBeginShowsBubble(wasActive, expanded,
                iconDragging, hiddenForCommand))
            main.post(() -> showDetailBubbleBriefly(BUBBLE_SHOW_MS));
        return token;
    }
    /** Chỉ gỡ đúng chủ token này; còn chủ khác thì cờ vẫn bật. Token 0/
     *  đã hết deadline/đã gỡ là no-op, không xóa lane khác đang chạy. */
    public static synchronized void phoneOpFinished(long token) {
        if (token <= 0) return;
        if (phoneOpOwners.remove(token) == null) return;
        if (token == eventPhoneOpToken) eventPhoneOpToken = 0;
        if (token == smallOpPhoneOpToken) smallOpPhoneOpToken = 0;
        // Không gỡ đăng ký remote ở đây: deadline hết trước khi remote
        // xong thì remoteEnd(token) vẫn phải trừ đúng bộ đếm của nó.
        recomputePhoneOp();
    }
    /** Auto-idle/terminal/non-phone chỉ clear token của event trạng thái,
     *  không đụng token lane thật (NearRoot/Bootstrap/remote) đang chạy. */
    public static synchronized void phoneOpFinishedEvent() {
        phoneOpFinished(eventPhoneOpToken);
    }
    private static synchronized void phoneOpRefresh(long token, String label,
            long timeoutMs) {
        PhoneOpOwner owner = phoneOpOwners.get(token);
        if (owner == null) return;
        if (label != null && !label.isEmpty()) owner.label = label;
        long timeout = timeoutMs > 0 ? timeoutMs : 180000L;
        owner.deadlineMs = System.currentTimeMillis() + timeout;
        // Đưa chủ vừa refresh về cuối để nhãn hiện là việc mới nhất.
        phoneOpOwners.remove(token);
        phoneOpOwners.put(token, owner);
        schedulePhoneOpDeadline(token, timeout);
        recomputePhoneOp();
    }
    private static void schedulePhoneOpDeadline(long token, long delayMs) {
        main.postDelayed(() -> {
            synchronized (FloatingButton.class) {
                PhoneOpOwner owner = phoneOpOwners.get(token);
                if (owner == null) return;
                long remain = owner.deadlineMs - System.currentTimeMillis();
                if (remain > 0) { schedulePhoneOpDeadline(token, remain + 50); return; }
                phoneOpFinished(token);
            }
        }, Math.max(1, delayMs) + 50);
    }
    private static synchronized void recomputePhoneOp() {
        phoneOpGeneration++;
        phoneOpOwnerCount = phoneOpOwners.size();
        boolean wasActive = phoneOpActive;
        String prevLabel = phoneOpLabel;
        phoneOpActive = !phoneOpOwners.isEmpty();
        long deadline = 0; String label = "";
        for (PhoneOpOwner owner : phoneOpOwners.values()) {
            deadline = Math.max(deadline, owner.deadlineMs);
            if (!owner.label.isEmpty()) label = owner.label;
        }
        phoneOpDeadlineMs = phoneOpActive ? deadline : 0;
        phoneOpLabel = phoneOpActive ? label : "";
        long nowMs = System.currentTimeMillis();
        if (phoneOpActive && !wasActive) phoneOpSinceMs = nowMs;
        if (!phoneOpActive) {
            phoneOpSinceMs = 0;
            phoneOpLabelAtMs = 0;
        } else if (!phoneOpLabel.isEmpty()
                && !phoneOpLabel.equals(prevLabel)) {
            phoneOpLabelAtMs = nowMs;
        }
        main.post(() -> {
            refreshSingleIcon();
            updateDetailBubble();
            // AI thao tác máy lúc panel mở: panel tự co gọn, AI tiếp
            // tục, icon vẫn hiện; xong thao tác khôi phục kích thước.
            if (expanded && appContext != null && phoneOpActive
                    && !panelCompact) {
                panelAutoCompact = true;
                setPanelCompact(appContext, true);
            } else if (expanded && appContext != null && !phoneOpActive
                    && panelAutoCompact) {
                panelAutoCompact = false;
                main.postDelayed(() -> {
                    if (expanded && !phoneOpActive && panelCompact)
                        setPanelCompact(appContext, false);
                }, 1200);
            }
            if (isAnimatedState(state) || phoneOpActive) {
                main.removeCallbacks(heartbeat);
                main.postDelayed(heartbeat, 50);
            }
        });
    }
    private static boolean hasExplicitPhoneOpOwner() {
        for (Long token : phoneOpOwners.keySet())
            if (token != eventPhoneOpToken && token != smallOpPhoneOpToken)
                return true;
        return false;
    }
    /** Event/smallOp là thông báo hiển thị, không phải lane thật: đã có
     *  chủ lane thật thì không tạo token trùng (chỉ cập nhật nhãn của chủ
     *  mới nhất, trả 0); chưa có lane thật mới giữ token hiển thị riêng
     *  với deadline của chính nó. */
    private static synchronized long notePhoneOp(String label, long timeoutMs,
            boolean small) {
        long display = small ? smallOpPhoneOpToken : eventPhoneOpToken;
        if (display > 0 && phoneOpOwners.containsKey(display)) {
            phoneOpRefresh(display, label, timeoutMs);
            return display;
        }
        if (hasExplicitPhoneOpOwner()) {
            if (label != null && !label.isEmpty()
                    && !phoneOpOwners.isEmpty()) {
                PhoneOpOwner latest = null;
                for (PhoneOpOwner owner : phoneOpOwners.values()) latest = owner;
                if (latest != null) { latest.label = label; recomputePhoneOp(); }
            }
            return 0;
        }
        long token = phoneOpBegin(label, timeoutMs);
        if (small) smallOpPhoneOpToken = token; else eventPhoneOpToken = token;
        return token;
    }
    /** Thao tác máy chèn vào việc chính non-phone (pha Lead hoặc pha
     *  animated nội bộ): icon chính duy nhất hiện glyph thao tác máy
     *  + vòng % tổng quát Lead, bubble hiện cả hai. Không icon phụ. */
    private static boolean phoneOpInterleaved() {
        boolean mainNonPhone = systemPhaseActive
                ? !isPhoneOpState(systemPhaseState)
                : isAnimatedState(state) && !isPhoneOpState(state);
        return phoneOpActive && mainNonPhone
                && System.currentTimeMillis() < phoneOpDeadlineMs;
    }
    public static synchronized long eventIfIdle(Context ctx, String s, String title,
            String detail, String waitFor) {
        ensureVisible(ctx);
        // done/cancelled đang giữ 4,5 giây cho Hào đọc kết quả:
        // helper transient không được cướp pha/bubble, chỉ vào
        // smallOp/Nhật ký như khi đang có pha chính.
        if ("idle".equals(state)
                || ("retrying".equals(state) && executionStepTotal == 0)) {
            return event(ctx, s, title, detail, waitFor, 0, 0, 0, "", 0);
        } else {
            // Hào chốt 29/12/2026: tiến độ tự bắt sự kiện thật, không phụ
            // thuộc Lead gửi tay. Đang có pha chính thì sự kiện thật vẫn
            // vào hộp thoại/nhật ký dạng thao tác nhỏ, không mất, không
            // cướp pha/% của việc chính.
            return smallOp(ctx, title, detail, isPhoneOpState(s),
                    isPhoneOpState(s) ? defaultTimeout(s) : 0,
                    ("helper_on".equals(s) || "helper_off".equals(s))
                            ? "Helper" : "Aegis", "");
        }
    }
    private static long defaultTimeout(String s) {
        if ("waiting_lead".equals(s) || "lead_creating".equals(s)
                || "transferring_playbook".equals(s)) return WAITING_LEAD_TIMEOUT_MS;
        if ("needs_confirmation".equals(s) || "idle".equals(s)
                || "done".equals(s) || "cancelled".equals(s) || "stuck".equals(s)) return 0;
        if ("processing".equals(s)) return PROCESSING_TIMEOUT_MS;
        if ("helper_on".equals(s) || "helper_off".equals(s)) return 30000L;
        return 180000L;
    }
    public static void progress(Context ctx, String s, String msg) {
        int cur = executionStepCurrent, total = executionStepTotal, done = completedSteps;
        if (msg != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?i)(?:bước|step)\\s*(\\d+)\\s*/\\s*(\\d+)").matcher(msg);
            if (m.find()) { cur = Integer.parseInt(m.group(1)); total = Integer.parseInt(m.group(2)); done = Math.max(0, cur - 1); }
        }
        if ("done".equals(s) && total > 0) { cur = total; done = total; }
        event(ctx, s, msg == null ? labelFor(s) : msg, "", waitForFor(s), cur, total, done,
                "stuck".equals(s) ? msg : "", 0);
    }
    private static String waitForFor(String s) {
        if ("waiting_lead".equals(s)) return "Chờ Lead nhận việc";
        if ("lead_creating".equals(s)) return "Chờ Lead nghĩ/soạn playbook";
        if ("transferring_playbook".equals(s)) return "Chờ playbook xuống máy";
        if ("waiting_app".equals(s)) return "Chờ app/màn hình đổi";
        if ("needs_confirmation".equals(s)) return "Chờ bạn xác nhận";
        if ("capturing_lead".equals(s)) return "Chờ gửi màn hình cho Lead";
        return "";
    }
    public static void setAnimationStyle(int style) {
        animationStyle = Math.max(1, Math.min(3, style));
        main.post(() -> {
            if (orbView != null) orbView.invalidate();
            if (statusOrb != null) statusOrb.invalidate();
        });
    }
    public static int animationStyle() { return animationStyle; }
    /** Đồng bộ mọi thao tác Lead từ xa lên icon nổi/hộp thoại. Nếu việc
     *  trong máy phát sự kiện chi tiết hơn trong lúc remote chạy, remoteEnd
     *  không được ghi đè bằng done/mặc định giữa chừng. */
    /** Ghi thao tác nhỏ vào hộp thoại/nhật ký mà không đổi pha icon. */
    public static synchronized long smallOp(Context ctx, String label, String detail) {
        return smallOp(ctx, label, detail, false, 0);
    }
    public static synchronized long smallOp(Context ctx, String label, String detail,
            boolean phoneOp, long timeoutMs) {
        return smallOp(ctx, label, detail, phoneOp, timeoutMs, "Aegis", "");
    }
    /** smallOp với agent thao tác thật + lỗi thật: journal/bubble ghi
     *  đúng agent (Lead/Helper/Aegis), không gán agent pha chính. */
    public static synchronized long smallOp(Context ctx, String label, String detail,
            boolean phoneOp, long timeoutMs, String agent, String error) {
        restoreIconVisibility(ctx);
        ensureJournalLoaded(ctx);
        String labelNorm = label == null ? "" : label;
        String detailNorm = detail == null ? "" : detail;
        String agentNorm = agent == null || agent.isEmpty()
                ? "Aegis" : agent;
        String errorNorm = error == null ? "" : error;
        // Khóa smallOp không gồm sub/step/done/next pha chính:
        // pha chính tiến bước con không làm smallOp cũ hiện lại.
        String key = AegisLogic.smallOpKey(labelNorm, detailNorm,
                agentNorm, errorNorm);
        // smallOp trùng hệt lần trước (heartbeat/retry/A-B-A qua
        // main event): chỉ giữ token phoneOp sống, KHÔNG hiện lại
        // bubble, không journal/audit lặp, không refresh stale pha
        // chính (lastProgressMs/systemPhaseProgressMs giữ nguyên).
        if (key.equals(lastSmallOpKey)) {
            return phoneOp ? notePhoneOp(labelNorm, timeoutMs, true) : 0;
        }
        lastSmallOpKey = key;
        long token = phoneOp ? notePhoneOp(labelNorm, timeoutMs, true) : 0;
        smallOpLabel = labelNorm;
        smallOpDetail = detailNorm;
        smallOpAgent = agentNorm;
        smallOpError = errorNorm;
        smallOpAtMs = System.currentTimeMillis();
        // smallOp là thao tác nhỏ, không phải heartbeat pha chính:
        // không refresh lastProgressMs của pha Lead đang chạy.
        try {
            org.json.JSONObject e = new org.json.JSONObject()
                .put("seq", ++eventSeq).put("state", state)
                .put("titleVi", smallOpLabel).put("detailVi", smallOpDetail)
                .put("waitForVi", waitForLabel)
                .put("stepCurrent", executionStepCurrent)
                .put("stepTotal", executionStepTotal)
                .put("completedSteps", completedSteps)
                .put("percent", AegisLogic.progressPercent(completedSteps,
                        executionStepTotal, executionSubCurrent,
                        executionSubTotal))
                .put("subCurrent", executionSubCurrent)
                .put("subTotal", executionSubTotal)
                .put("doneDetailVi", systemPhaseDoneDetail)
                .put("nextDetailVi", systemPhaseNextDetail)
                .put("agentVi", smallOpAgent)
                .put("errorVi", smallOpError)
                .put("atMs", smallOpAtMs).put("smallOp", true)
                .put("dedupeKey", key);
            // Dedupe theo làn smallOp ở trên đã chặn trùng; journal
            // dòng cuối trùng (restart process) vẫn không thêm dòng.
            if (!journalDuplicate(key, true)) {
                appendJournal(ctx, e);
            } else {
                eventSeq--; // không tiêu seq cho dòng trùng bị bỏ
            }
        } catch (Exception ignored) {}
        main.post(() -> {
            refreshSingleIcon();
            updateStatusCard(Math.max(0, System.currentTimeMillis() - phaseResetMs));
            if (!expanded) showDetailBubbleBriefly(); else updateDetailBubble();
            if (isAnimatedState(state) || phoneOpActive) {
                main.removeCallbacks(heartbeat);
                main.postDelayed(heartbeat, 50);
            }
        });
        if (ctx != null) AppState.audit(ctx, "SMALL_OP", smallOpLabel);
        return token;
    }
    /** Trả token sở hữu của chính remote này; caller giữ token và đưa
     *  lại cho remoteEnd, kể cả khi nhiều remote chạy đồng thời. */
    /** Agent đang thao tác máy qua remote: agent của pha hệ thống
     *  đang chạy (Debug/UI-Emulator/...), rỗng mới là Lead. Không ghi
     *  cứng Lead khi subagent đang làm (evidence 0.9.112). */
    private static String remoteAgent() {
        return systemPhaseActive && !systemPhaseAgent.isEmpty()
                ? systemPhaseAgent : "Lead";
    }
    public static synchronized long remoteBegin(Context ctx, String label, long timeoutMs) {
        ensureVisible(ctx);
        if (activeRemoteOps == 0) {
            // Epoch mới: xóa provenance/kết quả gộp của epoch trước,
            // không để failure/cancelled cũ rò sang lượt remote sau.
            remoteEpochDisplaySeqs.clear();
            remoteEpochCancelled = false;
            remoteEpochFailureLabel = "";
        }
        activeRemoteOps++;
        // Thao tác thật trên điện thoại: token sở hữu riêng của remote,
        // event/smallOp bên dưới không tạo token trùng.
        long token = phoneOpBegin(
                label == null ? remoteAgent() + " đang thao tác" : label,
                timeoutMs > 0 ? timeoutMs : 180000);
        remotePhoneOpTokens.put(token, -1L);
        if (systemPhaseActive) {
            // Đang có pha hệ thống lớn: thao tác nhỏ chỉ hiện ở hộp thoại/
            // nhật ký, icon giữ nguyên pha/% của việc chính, không nhảy.
            smallOp(ctx, label == null ? remoteAgent() + " đang thao tác" : label,
                    "Thao tác trên điện thoại", true,
                    timeoutMs > 0 ? timeoutMs : 180000, remoteAgent(), "");
            // Hiển thị chính là pha hệ thống, không phải của remote:
            // không ghi seq này vào epoch provenance.
            remotePhoneOpTokens.put(token, stateEventSeq);
            return token;
        }
        boolean capture = label != null && (label.contains("chụp") || label.contains("đọc màn hình"));
        String target = capture ? "capturing_lead" : "executing";
        if (isWaitingOrTerminalGuardState(state) && !target.equals(state)) {
            remoteSavedState = state; remoteSavedLabel = stateLabel;
            remoteSavedDetail = detailLabel; remoteSavedWaitFor = waitForLabel;
        }
        eventPreserveStep(ctx, target, label == null ? labelFor(target) : label,
                capture ? "Đọc/chụp màn hình thật để gửi Lead" : remoteAgent() + " đang thao tác qua Aegis",
                capture ? "Chờ gửi màn hình cho Lead" : "", "",
                timeoutMs > 0 ? timeoutMs : 180000);
        remoteEpochDisplaySeqs.add(stateEventSeq);
        remotePhoneOpTokens.put(token, stateEventSeq);
        return token;
    }
    private static boolean isWaitingOrTerminalGuardState(String s) {
        return "waiting_lead".equals(s) || "lead_creating".equals(s)
            || "transferring_playbook".equals(s) || "needs_confirmation".equals(s)
            || "stuck".equals(s);
    }
    public static synchronized void remoteProgress(Context ctx, String label) {
        lastProgressMs = System.currentTimeMillis();
        if (activeRemoteOps > 0 && !remotePhoneOpTokens.isEmpty()) {
            long latest = 0;
            for (Long t : remotePhoneOpTokens.keySet()) latest = t;
            phoneOpRefresh(latest, phoneOpLabel, 180000);
        }
        parseExecutionStep(label);
        if (isAnimatedState(state) && label != null && !label.isEmpty()) {
            detailLabel = label;
            main.post(() -> updateStatusCard(System.currentTimeMillis() - stateSinceMs));
        }
    }
    public static synchronized void remoteEnd(Context ctx, boolean ok,
            boolean cancelled, String label, long token) {
        // Chỉ gỡ đúng token của remote vừa xong, bất kể thứ tự kết thúc;
        // token lạ/đã kết thúc là no-op, không trừ bộ đếm của remote khác.
        Long ownedSeq = remotePhoneOpTokens.remove(token);
        if (ownedSeq == null) return;
        activeRemoteOps = Math.max(0, activeRemoteOps - 1);
        phoneOpFinished(token);
        // Kết quả gộp cả epoch đồng thời: một remote fail/cancel không
        // bị remote xong sau (hoặc xong trước) nuốt mất.
        if (cancelled) remoteEpochCancelled = true;
        else if (!ok && remoteEpochFailureLabel.isEmpty())
            remoteEpochFailureLabel = label == null
                    ? "Thao tác từ xa bị kẹt" : label;
        if (activeRemoteOps > 0) return;
        // Remote cuối của epoch: chốt kết quả/provenance rồi xóa epoch
        // ở mọi đường ra, không rò sang epoch sau.
        boolean epochCancelled = remoteEpochCancelled;
        String epochFailure = remoteEpochFailureLabel;
        boolean epochOk = epochFailure.isEmpty() && !epochCancelled;
        boolean remoteOwnsDisplay = remoteEpochDisplaySeqs.contains(stateEventSeq)
                && ("executing".equals(state) || "capturing_lead".equals(state)
                        || "waiting_app".equals(state) || "verifying".equals(state));
        remoteEpochDisplaySeqs.clear();
        remoteEpochCancelled = false;
        remoteEpochFailureLabel = "";
        if (systemPhaseActive) {
            // Xong một thao tác nhỏ không phải xong cả quy trình: chỉ ghi
            // nhật ký/hộp thoại, tuyệt đối không phát done/xanh lá.
            if (epochOk) smallOp(ctx, smallOpLabel.isEmpty() ? remoteAgent() + " đã thao tác" : smallOpLabel,
                    "",
                    false, 0, remoteAgent(), "");
            else if (!epochCancelled) smallOp(ctx, "Thao tác nhỏ bị kẹt",
                    epochFailure.isEmpty() ? smallOpLabel : epochFailure,
                    false, 0, remoteAgent(), epochFailure);
            return;
        }
        // Hiển thị hiện tại không do epoch remote này tạo (event nội bộ
        // chi tiết hơn, waiting_lead/stuck/terminal thật...): giữ nguyên,
        // chỉ bỏ saved state cũ. Ngược lại event của remote đồng thời
        // (seq trong epoch, kể cả kết thúc ngược thứ tự) không chặn
        // terminal: khép idle/stuck/cancelled theo kết quả gộp thật.
        if (!remoteOwnsDisplay) { remoteSavedState = ""; return; }
        if (!remoteSavedState.isEmpty()) {
            String prev = remoteSavedState, prevLabel = remoteSavedLabel;
            String prevDetail = remoteSavedDetail, prevWait = remoteSavedWaitFor;
            remoteSavedState = "";
            if (epochCancelled) eventPreserveStep(ctx, "cancelled", "Đã hủy yêu cầu", "", "", "", 0);
            else {
                eventPreserveStep(ctx, prev, prevLabel, prevDetail, prevWait, "", 0);
                // Restore saved state không nuốt failure của epoch:
                // vẫn hiện smallOp kẹt trong hộp thoại/nhật ký.
                if (!epochFailure.isEmpty())
                    smallOp(ctx, "Thao tác nhỏ bị kẹt", epochFailure,
                            false, 0, remoteAgent(), epochFailure);
            }
            return;
        }
        if (epochCancelled) eventPreserveStep(ctx, "cancelled",
                "Đã hủy yêu cầu", "", "", "", 0);
        else if (epochOk) {
            // Không có pha hệ thống cha thì đây cũng chỉ là một thao tác
            // nhỏ của Lead: ghi nhật ký rồi về Sẵn sàng, không xanh lá
            // "đã thao tác xong" sau từng lệnh (Hào chỉ lỗi 29/12/2026).
            smallOp(ctx, smallOpLabel.isEmpty() ? remoteAgent() + " đã thao tác" : smallOpLabel,
                    "",
                    false, 0, remoteAgent(), "");
            event(ctx, "idle", "Sẵn sàng", "", "", 0, 0, 0, "", 0);
        }
        else eventPreserveStep(ctx, "stuck", epochFailure,
                "Dừng an toàn, mở khung xem lỗi", "", epochFailure, 0);
    }
    private static void parseExecutionStep(String label) {
        if (label == null) return;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)(?:bước|step)\\s*(\\d+)\\s*/\\s*(\\d+)")
                .matcher(label);
        if (m.find()) {
            executionStepCurrent = Integer.parseInt(m.group(1));
            executionStepTotal = Math.max(0, Integer.parseInt(m.group(2)));
        }
    }
    public static void leadProgress(Context ctx, String s, String title, String detail,
            String waitFor, int stepCurrent, int stepTotal, int completed,
            String error, long timeoutMs) {
        leadProgress(ctx, s, title, detail, waitFor, stepCurrent, stepTotal,
                completed, error, timeoutMs, "");
    }
    // synchronized toàn bộ: event() + add seq vào epoch + đổi pha hệ
    // thống là một khối nguyên tử với remoteBegin/remoteEnd (cùng khóa
    // FloatingButton.class). Không khóa thì remoteEnd chen giữa event
    // và add seq, executing kẹt không ai khép terminal.
    public static synchronized void leadProgress(Context ctx, String s, String title, String detail,
            String waitFor, int stepCurrent, int stepTotal, int completed,
            String error, long timeoutMs, String agentVi) {
        leadProgress(ctx, s, title, detail, "", "", waitFor, stepCurrent,
                stepTotal, completed, 0, 0, error, timeoutMs, agentVi);
    }
    public static synchronized void leadProgress(Context ctx, String s, String title,
            String detail, String doneDetail, String nextDetail,
            String waitFor, int stepCurrent, int stepTotal, int completed,
            int subCurrent, int subTotal,
            String error, long timeoutMs, String agentVi) {
        leadProgressChecked(ctx, s, title, detail, doneDetail,
                nextDetail, waitFor, stepCurrent, stepTotal, completed,
                subCurrent, subTotal, error, timeoutMs, agentVi, "", 0);
    }
    /** Ghi seq đã NHẬN + bền qua restart. Chỉ gọi khi progress
     *  được nhận/heartbeat trùng: priority-rejected không ăn seq,
     *  retry cùng seq sau khi pha chính hết vẫn nhận được. */
    private static void recordProgressSeq(Context ctx, String seqKey,
            long progressSeq) {
        if (seqKey == null || seqKey.isEmpty() || progressSeq <= 0)
            return;
        long now = System.currentTimeMillis();
        synchronized (progressSeqSeen) {
            pruneProgressSeqLocked(now);
            ProgressSeqEntry seen = progressSeqSeen.get(seqKey);
            if (seen != null && progressSeq <= seen.seq) return;
            if (seen == null) evictProgressSeqLocked();
            // Remove+put đưa session vừa thấy xuống cuối (LRU):
            // session đang sống không bị evict trước session chết.
            progressSeqSeen.remove(seqKey);
            progressSeqSeen.put(seqKey,
                    new ProgressSeqEntry(progressSeq, now));
        }
        persistProgressSeq(ctx);
    }
    /** Progress từ relay/HTTP: validator + seq chống replay.
     *  Trả null nếu nhận, chuỗi lỗi nếu từ chối (không đổi pha,
     *  không ghi registry, không refresh stale). Seq theo
     *  agent|session: payload cũ phát lại (seq <= đã thấy) bị chặn;
     *  session mới (process phát mới) bắt đầu seq riêng. */
    public static synchronized String leadProgressChecked(Context ctx,
            String s, String title, String detail, String doneDetail,
            String nextDetail, String waitFor, int stepCurrent,
            int stepTotal, int completed, int subCurrent, int subTotal,
            String error, long timeoutMs, String agentVi,
            String progressSession, long progressSeq) {
        return leadProgressChecked(ctx, s, title, detail, doneDetail,
                nextDetail, waitFor, stepCurrent, stepTotal, completed,
                subCurrent, subTotal, error, timeoutMs, agentVi,
                progressSession, progressSeq, "");
    }
    public static synchronized String leadProgressChecked(Context ctx,
            String s, String title, String detail, String doneDetail,
            String nextDetail, String waitFor, int stepCurrent,
            int stepTotal, int completed, int subCurrent, int subTotal,
            String error, long timeoutMs, String agentVi,
            String progressSession, long progressSeq, String presence) {
        // Presence làn riêng (agent phía hệ thống Lead bắt đầu/
        // xong/kẹt): chỉ registry Danh sách AI + một dòng journal
        // đúng seq, KHÔNG đổi pha chính icon/bubble/bước máy.
        if (presence != null && !presence.trim().isEmpty()) {
            String pState = AegisLogic.presenceState(presence);
            String agentName = AegisLogic.canonicalAgentName(agentVi);
            if (pState.isEmpty()) return "validation:bad_presence";
            if (!AegisLogic.isCanonicalAgent(agentName))
                return "validation:presence_agent_not_canonical";
            if ("stuck".equals(pState)
                    && (error == null || error.trim().isEmpty())
                    && (title == null || title.trim().isEmpty()))
                return "validation:presence_stuck_needs_error";
            ensureJournalLoaded(ctx);
            String pTitle = title == null || title.trim().isEmpty()
                    ? agentName + " " + presence.trim().toUpperCase(
                            java.util.Locale.ROOT) : title;
            noteAgentProgress(ctx, agentName, pState, pTitle,
                    detail == null ? "" : detail, "", "",
                    Math.max(0, stepCurrent), Math.max(0, stepTotal),
                    Math.max(0, completed), 0, 0,
                    error == null ? "" : error);
            try {
                String key = AegisLogic.journalKey(pState, pTitle,
                        detail == null ? "" : detail,
                        Math.max(0, stepCurrent),
                        Math.max(0, stepTotal),
                        Math.max(0, completed), agentName,
                        error == null ? "" : error);
                if (!journalDuplicate(key, false)) {
                    org.json.JSONObject e = new org.json.JSONObject()
                        .put("seq", ++eventSeq).put("state", pState)
                        .put("titleVi", pTitle)
                        .put("detailVi", detail == null ? "" : detail)
                        .put("waitForVi", "")
                        .put("stepCurrent", Math.max(0, stepCurrent))
                        .put("stepTotal", Math.max(0, stepTotal))
                        .put("completedSteps", Math.max(0, completed))
                        .put("percent", AegisLogic.progressPercent(
                                Math.max(0, completed),
                                Math.max(0, stepTotal), 0, 0))
                        .put("agentVi", agentName)
                        .put("errorVi", error == null ? "" : error)
                        .put("atMs", System.currentTimeMillis())
                        .put("presence", presence.trim().toLowerCase(
                                java.util.Locale.ROOT))
                        .put("dedupeKey", key);
                    appendJournal(ctx, e);
                }
            } catch (Exception ignored) {}
            if (expanded && "journal".equals(panelPage))
                main.post(() -> updateJournal());
            return null;
        }
        java.util.Set<String> allowed = new java.util.HashSet<>(java.util.Arrays.asList(
            "processing","capturing_lead","waiting_lead","lead_creating",
            "transferring_playbook","executing","waiting_app","verifying",
            "retrying","needs_confirmation","helper_on","helper_off",
            "done","stuck","cancelled","idle"));
        if (!allowed.contains(s)) return "unknown_state";
        // Validator điện thoại đầy đủ như canonical: agent/timeout/
        // step bounds/detail/next/title/error, không chỉ bước.
        String invalid = AegisLogic.progressValidationError(s,
                stepCurrent, stepTotal, completed, subCurrent, subTotal,
                agentVi, title, detail, doneDetail, nextDetail, error,
                timeoutMs);
        if (invalid != null) return "validation:" + invalid;
        if (progressSeq < 0) return "validation:negative_seq";
        if (progressSession != null && progressSession.length() > 128)
            return "validation:session_too_long";
        // Seq mà không session (hoặc session mà seq=0) là payload
        // không chống replay được: từ chối thay vì nhận không khóa.
        // Đường nội bộ không seq/session (cả hai rỗng) vẫn qua.
        boolean hasSession = progressSession != null
                && !progressSession.trim().isEmpty();
        if (progressSeq > 0 && !hasSession)
            return "validation:missing_progress_session";
        if (hasSession && progressSeq == 0)
            return "validation:missing_progress_seq";
        // Load seq bền TRƯỚC khi kiểm replay: restart process rồi
        // phát lại payload cũ vẫn bị chặn.
        ensureJournalLoaded(ctx);
        String agentForSeq = agentVi != null && !agentVi.trim().isEmpty()
                ? agentVi.trim()
                : inferPhaseAgent(title == null ? "" : title, s);
        String seqKey = "";
        if (progressSession != null && !progressSession.isEmpty()
                && progressSeq > 0) {
            seqKey = agentForSeq + "|" + progressSession;
            ProgressSeqEntry seen;
            synchronized (progressSeqSeen) {
                // Hết TTL = ngoài cửa sổ replay: dọn trước khi
                // kiểm, session quay lại sau TTL bắt đầu cửa sổ
                // mới. Đầy store không còn từ chối session mới
                // (recordProgressSeq evict LRU khi ghi thật).
                pruneProgressSeqLocked(System.currentTimeMillis());
                seen = progressSeqSeen.get(seqKey);
            }
            if (seen != null && progressSeq <= seen.seq)
                return "progress_replay_seq";
            // Chưa ghi seq ở đây: priority-rejected bên dưới không
            // được ăn seq (retry cùng seq phải còn nhận được).
        }
        ensureVisible(ctx);
        String agentName = agentVi != null && !agentVi.trim().isEmpty()
                ? agentVi.trim()
                : inferPhaseAgent(title == null ? "" : title, s);
        String titleNorm = title == null || title.isEmpty()
                ? labelFor(s) : title;
        // Đổi sub/done/next là đổi bước thật (reset giây pha + hiện
        // bubble), kể cả state/title/bước chính không đổi.
        int oldSubCurrent = executionSubCurrent;
        int oldSubTotal = executionSubTotal;
        String oldDoneDetail = systemPhaseDoneDetail;
        String oldNextDetail = systemPhaseNextDetail;
        String waitNorm = waitFor == null ? waitForFor(s) : waitFor;
        boolean detailChanged = AegisLogic.progressDetailChanged(
                oldSubCurrent, oldSubTotal, oldDoneDetail, oldNextDetail,
                Math.max(0, subCurrent), Math.max(0, subTotal),
                doneDetail, nextDetail, waitForLabel, waitNorm);
        // Registry Danh sách AI luôn cập nhật dữ kiện thật, kể cả khi
        // progress này không được đè pha chính icon/bubble.
        executionSubCurrent = Math.max(0, subCurrent);
        executionSubTotal = Math.max(0, subTotal);
        systemPhaseDoneDetail = doneDetail == null ? "" : doneDetail;
        systemPhaseNextDetail = nextDetail == null ? "" : nextDetail;
        noteAgentProgress(ctx, agentName, s, titleNorm,
                detail == null ? "" : detail,
                systemPhaseDoneDetail, systemPhaseNextDetail,
                Math.max(0, stepCurrent),
                Math.max(0, stepTotal), Math.max(0, completed),
                Math.max(0, subCurrent), Math.max(0, subTotal),
                error == null ? "" : error);
        // Heartbeat trùng hệt (kể cả sub/done/next): chỉ giữ sống,
        // không journal lặp, không hiện lại bubble, không reset giây.
        if (!detailChanged && systemPhaseActive && s.equals(systemPhaseState)
                && agentName.equals(systemPhaseAgent)
                && titleNorm.equals(systemPhaseTitle)
                && Math.max(0, stepCurrent) == executionStepCurrent
                && Math.max(0, stepTotal) == executionStepTotal
                && Math.max(0, completed) == completedSteps
                && (detail == null ? "" : detail).equals(detailLabel)
                && waitNorm.equals(waitForLabel)
                && (error == null ? "" : error).equals(errorLabel)) {
            lastProgressMs = System.currentTimeMillis();
            systemPhaseProgressMs = lastProgressMs;
            recordProgressSeq(ctx, seqKey, progressSeq);
            return null;
        }
        // Ưu tiên pha: Build/install bước thấp không đè pha
        // Code/UI/Debug/Lead đang tươi chưa xong (lỗi máy thật:
        // install Build 1/2 0% đè Debug 4/4 75%).
        long phaseAgeMs = System.currentTimeMillis()
                - (systemPhaseProgressMs > 0 ? systemPhaseProgressMs
                        : lastProgressMs);
        if (!AegisLogic.acceptMainPhase(systemPhaseActive, systemPhaseAgent,
                systemPhaseState, executionStepCurrent, completedSteps,
                executionStepTotal, phaseAgeMs, agentName, s,
                Math.max(0, stepCurrent), Math.max(0, completed),
                Math.max(0, stepTotal))) {
            // Progress bị từ chối không ghi đè sub/done/next của pha
            // chính (registry đã ghi riêng) và KHÔNG refresh stale:
            // pha chính vẫn già đi thật để hết 180s vai khác nhận.
            executionSubCurrent = oldSubCurrent;
            executionSubTotal = oldSubTotal;
            systemPhaseDoneDetail = oldDoneDetail;
            systemPhaseNextDetail = oldNextDetail;
            // Không recordProgressSeq: seq chưa bị ăn.
            return "priority_rejected";
        }
        systemPhaseProgressMs = System.currentTimeMillis();
        pendingProgressDetailChanged = detailChanged;
        if (("done".equals(s) || "idle".equals(s)) && activeRemoteOps > 0) {
            // Không terminal khi remote còn chạy thật: pha Lead kết thúc
            // nhưng thao tác máy vẫn chạy, icon chính hiện thao tác máy
            // (một icon), remoteEnd mới khép về Sẵn sàng.
            // Giữ agent qua event() để journal ghi đúng agent phát
            // (agentVi(executing)=agentName), clear pha sau event.
            systemPhaseActive = true; systemPhaseState = "executing";
            systemPhaseTitle = ""; systemPhaseAgent = agentName;
            event(ctx, "executing",
                    phoneOpLabel.isEmpty()
                            ? agentName + " đang thao tác" : phoneOpLabel,
                    "Pha Lead đã xong, thao tác trên điện thoại vẫn đang chạy",
                    "", stepCurrent, stepTotal, completed, "", 180000);
            systemPhaseActive = false; systemPhaseState = "";
            systemPhaseTitle = ""; systemPhaseAgent = "";
            // Executing này do remote còn chạy tạo ra: remote cuối
            // kết thúc được khép terminal, không kẹt executing.
            remoteEpochDisplaySeqs.add(stateEventSeq);
            recordProgressSeq(ctx, seqKey, progressSeq);
            return null;
        }
        boolean terminalProgress = "done".equals(s) || "idle".equals(s)
                || "cancelled".equals(s) || "stuck".equals(s);
        // Kể cả terminal: giữ pha/agent qua event() để journal +
        // bubble ghi đúng agent phát (agentVi(s)=agentName), clear
        // ngay sau event, không giữ agent cũ trên icon.
        systemPhaseActive = true; systemPhaseState = s;
        systemPhaseTitle = title == null || title.isEmpty()
                ? labelFor(s) : title;
        systemPhaseAgent = agentName;
        // % hệ thống Lead không lên Aegis: event pha hệ thống
        // mang bước 0; đang thao tác máy thì giữ nguyên bước/%
        // máy đang chạy, emit hệ thống không ghi đè.
        event(ctx, s, title == null || title.isEmpty() ? labelFor(s) : title,
            detail == null ? "" : detail, waitFor == null ? waitForFor(s) : waitFor,
            phoneOpActive ? executionStepCurrent : 0,
            phoneOpActive ? executionStepTotal : 0,
            phoneOpActive ? completedSteps : 0,
            error == null ? "" : error,
            timeoutMs > 0 ? timeoutMs : 180000);
        if (terminalProgress) {
            systemPhaseActive = false; systemPhaseState = "";
            systemPhaseTitle = ""; systemPhaseAgent = "";
        }
        recordProgressSeq(ctx, seqKey, progressSeq);
        return null;
    }
    public static void simulateForTest(Context ctx, String s, long timeoutMs) {
        int cur = "executing".equals(s) || "waiting_app".equals(s) || "verifying".equals(s) ? 2 : 0;
        int total = cur > 0 ? 4 : 0;
        int done = cur > 0 ? 1 : 0;
        event(ctx, s, labelFor(s), "Mô phỏng kiểm tra giao diện", waitForFor(s),
                cur, total, done, "stuck".equals(s) ? "Lỗi mô phỏng" : "", timeoutMs);
    }
    public static void reattachForTest(Context ctx) {
        main.post(() -> {
            lastEnsureAction = "reattach_requested";
            detach();
            attach(ctx.getApplicationContext());
            long token = event(ctx, "helper_on", "Đang khôi phục icon nổi", "Gắn lại lớp phủ Aegis", "", 0, 0, 0, "", 0);
            // Gắn lại icon không phải lane thao tác máy thật: chỉ gỡ token
            // helper_on này, lane thật khác đang chạy vẫn giữ cờ.
            phoneOpFinished(token);
        });
    }
    public static void expandForTest(Context ctx) {
        main.post(() -> {
            if (root == null) attach(ctx.getApplicationContext());
            if (root != null && panel != null) {
                Context base = root != null ? root.getContext() : ctx.getApplicationContext();
                WindowManager wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) expand(base, wm, root);
            }
        });
    }
    public static void showPanelPageForTest(Context ctx, String page) {
        expandForTest(ctx);
        main.postDelayed(() -> showPanelPage(ctx.getApplicationContext(), page), 250);
    }
    public static void collapseForTest(Context ctx) {
        main.post(() -> collapse(ctx.getApplicationContext()));
    }

    /** Ẩn trước lệnh cần màn hình để không dính vào ảnh/cây giao diện. */
    public static synchronized void hideForCommand() {
        if (root == null) return;
        captureHideDepth++;
        hideForCommandCount++;
        if (captureHideDepth > 1) return; // gộp capture chồng nhau, không nhấp nháy
        hiddenForCommand = true;
        hiddenSinceMs = System.currentTimeMillis();
                // Tự hiện lại sau 5 giây kể cả khi showAfterCommand không bao giờ
        // được gọi (relay đứt/process lệnh chết giữa screenshot).
        main.postDelayed(() -> ensureVisible(appContext), 5100);
        main.post(() -> {
            if (root != null) root.setVisibility(View.GONE);
            if (bubbleRoot != null) bubbleRoot.setVisibility(View.GONE);
        });
        try { Thread.sleep(120); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    public static synchronized void showAfterCommand() {
        if (captureHideDepth > 0) captureHideDepth--;
        if (captureHideDepth > 0) return;
        hiddenForCommand = false;
        hiddenSinceMs = 0;
        main.post(() -> {
            if (root != null && LocalAgent.enabled && !BankMode.isActive(appContext)
                    && !AppState.idleActive
                    && root.getVisibility() != View.VISIBLE) {
                root.setVisibility(View.VISIBLE); root.setAlpha(1f);
            }
            updateDetailBubble();
            refreshSingleIcon();
        });
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }
    private static GradientDrawable circleBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(3, Color.argb(160, 255, 255, 255));
        return g;
    }
    private static GradientDrawable cardBg(Context c) {
        GradientDrawable g = new GradientDrawable();
        // Minimal Ring: nền than gần đen, viền tóc mảnh, bo lớn.
        g.setColor(Color.rgb(13, 19, 32));
        g.setCornerRadius(dp(c, 28));
        g.setStroke(Math.max(1, dp(c, 1)), Color.argb(90, 148, 197, 255));
        return g;
    }
    private static void setState(Context ctx, String s, String msg) {
        progress(ctx, s, msg);
    }
    private static synchronized void setStateInternal(Context ctx, String s, String msg, long timeoutMs) {
        setStateInternal(ctx, s, msg, "", waitForFor(s), executionStepCurrent,
                executionStepTotal, completedSteps, "stuck".equals(s) ? msg : "", timeoutMs);
    }
    private static synchronized void setStateInternal(Context ctx, String s, String msg,
            String detail, String waitFor, int stepCurrent, int stepTotal,
            int completed, String error, long timeoutMs) {
        // Không xanh lá/mặc định giữa chừng: còn pending/active request thật
        // thì done/idle bị hạ thành executing/waiting đúng pha đang chạy.
        boolean activeWork = false;
        try { activeWork = ctx != null && PlaybookEngine.hasCancellableRequest(ctx); }
        catch (Exception ignored) {}
        // Remote còn chạy thì không done/idle, kể cả sự kiện nội bộ phát.
        boolean remoteForcedExecuting = false;
        if (activeRemoteOps > 0 && ("done".equals(s) || "idle".equals(s))) {
            remoteForcedExecuting = true;
            s = "executing";
            msg = phoneOpLabel.isEmpty() ? "Lead đang thao tác" : phoneOpLabel;
            detail = "Thao tác trên điện thoại vẫn đang chạy"; waitFor = "";
        }
        // Ack Lead muộn không ghi đè pha thực thi/kiểm chứng đang chạy thật.
        if ("lead_creating".equals(s) && executionStepTotal > 0
                && completedSteps < executionStepTotal
                && ("executing".equals(state) || "waiting_app".equals(state)
                    || "verifying".equals(state))) return;
        if (activeWork && "done".equals(s)) {
            s = "executing"; msg = "Một bước đã xong, việc vẫn đang chạy";
            detail = "Chưa kiểm chứng toàn bộ yêu cầu"; waitFor = "";
        } else if (activeWork && "idle".equals(s)) {
            s = isWaitingOrTerminalGuardState(state) ? state : "executing";
            msg = stateLabel; detail = detailLabel; waitFor = waitForLabel;
        }
        // Agent ghi journal chụp trước khi clear pha terminal:
        // stuck/done của Debug-Device ghi Debug-Device, không rơi
        // về Aegis vì systemPhaseAgent vừa bị xóa.
        boolean terminalForAgent = "done".equals(s) || "idle".equals(s)
                || "cancelled".equals(s) || "stuck".equals(s);
        String journalAgent = terminalForAgent && systemPhaseActive
                && !systemPhaseAgent.isEmpty() ? systemPhaseAgent
                : agentVi(s);
        if ("idle".equals(s)) {
            systemPhaseActive = false; systemPhaseState = ""; systemPhaseTitle = "";
            systemPhaseAgent = "";
            // Auto-idle trực tiếp: chỉ clear token event, lane thật khác
            // (remote/NearRoot) đang chạy vẫn giữ cờ đúng chủ.
            phoneOpFinishedEvent();
            msg = "Sẵn sàng"; detail = ""; waitFor = ""; error = "";
            stepCurrent = 0; stepTotal = 0; completed = 0; timeoutMs = 0;
        }
        if ("done".equals(s) || "cancelled".equals(s) || "stuck".equals(s)) {
            // Terminal trực tiếp (không qua leadProgress): pha hệ thống
            // phải clear ngay, không giữ agent/title cũ trên icon/journal
            // tới auto-idle; phoneOp chỉ clear token event đúng chủ.
            systemPhaseActive = false; systemPhaseState = ""; systemPhaseTitle = "";
            systemPhaseAgent = "";
            phoneOpFinishedEvent();
        }
        if ("done".equals(s) || "cancelled".equals(s)) { waitFor = ""; error = ""; }
        // Terminal/idle trùng hệt lần main trước: không hiện lại
        // bubble, không journal/seq/auto-idle lặp (retry/replay).
        int effStep = Math.max(0, stepCurrent);
        int effTotal = Math.max(0, stepTotal);
        int effCompleted = Math.max(0, Math.min(completed,
                effTotal > 0 ? effTotal : completed));
        if ("done".equals(s) && effTotal > 0) {
            effStep = effTotal; effCompleted = effTotal;
        }
        String mainKey = AegisLogic.journalKey(s,
                msg == null || msg.isEmpty() ? labelFor(s) : msg,
                detail == null ? "" : detail, effStep, effTotal,
                effCompleted, journalAgent, error == null ? "" : error,
                executionSubCurrent, executionSubTotal,
                systemPhaseDoneDetail, systemPhaseNextDetail,
                waitFor == null ? "" : waitFor);
        boolean terminalState = "done".equals(s) || "idle".equals(s)
                || "cancelled".equals(s) || "stuck".equals(s);
        if (terminalState && s.equals(state)
                && mainKey.equals(lastMainJournalKey)) {
            pendingProgressDetailChanged = false;
            return;
        }
        long gen = ++stateGeneration;
        long now = System.currentTimeMillis();
        // Snapshot pha + ghi journal/seq NGAY khi sự kiện tới:
        // hàng đợi dưới đây chỉ giữ việc LÊN icon/bubble đủ lâu
        // để đọc, tuyệt đối không nuốt/trì hoãn sự kiện thật.
        QueuedPhase item = new QueuedPhase();
        item.ctx = ctx;
        item.state = s;
        item.msg = msg == null || msg.isEmpty() ? labelFor(s) : msg;
        item.detail = detail == null ? "" : detail;
        item.waitFor = waitFor == null ? "" : waitFor;
        item.error = error == null ? "" : error;
        item.journalAgent = journalAgent;
        item.step = effStep;
        item.total = effTotal;
        item.completed = effCompleted;
        item.subCurrent = executionSubCurrent;
        item.subTotal = executionSubTotal;
        item.doneDetail = systemPhaseDoneDetail;
        item.nextDetail = systemPhaseNextDetail;
        item.timeoutMs = timeoutMs;
        item.gen = gen;
        item.enqueuedAtMs = now;
        // Bước con cùng state: title/detail/step/completed/sub
        // đổi so với pha ĐANG hiện cũng là detailChanged để giữ
        // đủ 1,5s đọc (không chỉ sub/done/next từ leadProgress).
        item.detailChanged = pendingProgressDetailChanged
                || (s.equals(state) && (!item.msg.equals(stateLabel)
                        || !item.detail.equals(detailLabel)
                        || item.step != executionStepCurrent
                        || item.completed != completedSteps
                        || item.subCurrent != displayedSubCurrent
                        || item.subTotal != displayedSubTotal
                        || !item.doneDetail.equals(displayedDoneDetail)
                        || !item.nextDetail.equals(displayedNextDetail)));
        pendingProgressDetailChanged = false;
        eventSeq++;
        stateEventSeq = eventSeq;
        if (remoteForcedExecuting) remoteEpochDisplaySeqs.add(stateEventSeq);
        try {
            org.json.JSONObject e = new org.json.JSONObject()
                .put("seq", eventSeq).put("state", item.state)
                .put("titleVi", item.msg)
                .put("detailVi", item.detail).put("waitForVi", item.waitFor)
                .put("stepCurrent", item.step).put("stepTotal", item.total)
                .put("completedSteps", item.completed)
                .put("percent", AegisLogic.progressPercent(item.completed,
                        item.total, item.subCurrent, item.subTotal))
                .put("subCurrent", item.subCurrent)
                .put("subTotal", item.subTotal)
                .put("doneDetailVi", item.doneDetail)
                .put("nextDetailVi", item.nextDetail)
                .put("agentVi", journalAgent)
                .put("errorVi", item.error).put("atMs", now);
            // Dedupe theo làn main: heartbeat A, smallOp B chen
            // giữa, heartbeat A lại (A-B-A) không thêm dòng A nữa;
            // journalDuplicate dòng cuối chặn trùng sau restart.
            try { e.put("dedupeKey", mainKey); }
            catch (Exception ignored) {}
            if (!mainKey.equals(lastMainJournalKey)
                    && !journalDuplicate(mainKey, false)) {
                appendJournal(ctx, e);
            }
            lastMainJournalKey = mainKey;
        } catch (Exception ignored) {}
        if (ctx != null) AppState.audit(ctx, "FLOATING_STATE",
                s + " " + item.msg);
        // Quyết định hiển thị: stuck/confirmation/phone-op thật
        // chen ngay (xóa hàng đợi hiển thị cũ hơn, journal của
        // chúng đã ghi đủ, không hiện lại sau pha ưu tiên gây
        // sai trạng thái hiện tại); pha thường giữ pha đang hiện
        // tối thiểu 1,5s, done 4,5s, FIFO nhưng có trần lag
        // ~4,5s/depth>=3: gộp pha trung gian non-terminal,
        // done/cancelled nhảy backlog stale sau giữ pha hiện tại.
        if (AegisLogic.phasePreemptsHold(s)) {
            clearPhaseQueueLocked();
            applyPhaseLocked(item);
            return;
        }
        if (!phaseQueue.isEmpty()) {
            QueuedPhase tail = phaseQueue.peekLast();
            if (tail != null && AegisLogic.phaseCoalescesWithTail(
                    tail.state, s)) {
                item.detailChanged = item.detailChanged
                        || tail.detailChanged;
                phaseQueue.pollLast();
            }
            String[] queuedStates = new String[phaseQueue.size()];
            int qi = 0;
            for (QueuedPhase q : phaseQueue) queuedStates[qi++] = q.state;
            long projectedLagMs = AegisLogic.phaseQueueProjectedLagMs(
                    state, displayPhaseSinceMs, now, queuedStates, s);
            QueuedPhase oldest = phaseQueue.peekFirst();
            long oldestAtMs = oldest == null ? 0 : oldest.enqueuedAtMs;
            phaseQueue.addLast(item);
            if (AegisLogic.phaseJumpsBacklog(s)
                    || AegisLogic.phaseQueueCompactionNeeded(
                            phaseQueue.size(), projectedLagMs,
                            oldestAtMs, now))
                compactPhaseQueueLocked(s);
            refreshPhaseQueueDepthLocked();
            revertDisplayedDetailLocked();
            // Timer hẹn ở cuối giữ pha hiện tại vẫn đúng cho đầu
            // hàng đợi mới (done nhảy backlog); mất timer thì hẹn lại.
            if (phaseQueueTimer == null && !phaseQueue.isEmpty())
                schedulePhaseQueueLocked(AegisLogic.phaseQueueDelayMs(
                        state, displayPhaseSinceMs,
                        System.currentTimeMillis(),
                        phaseQueue.peekFirst().state,
                        phaseQueue.peekFirst().detailChanged));
            return;
        }
        long delayMs = AegisLogic.phaseQueueDelayMs(state,
                displayPhaseSinceMs, now, s, item.detailChanged);
        if (delayMs <= 0) {
            applyPhaseLocked(item);
            return;
        }
        phaseQueue.addLast(item);
        refreshPhaseQueueDepthLocked();
        revertDisplayedDetailLocked();
        schedulePhaseQueueLocked(delayMs);
    }
    /** Pha còn xếp hàng: trả sub/done/next global về snapshot
     *  pha đang hiện để bubble/meta không rò pha chưa lên icon. */
    private static void revertDisplayedDetailLocked() {
        executionSubCurrent = displayedSubCurrent;
        executionSubTotal = displayedSubTotal;
        systemPhaseDoneDetail = displayedDoneDetail;
        systemPhaseNextDetail = displayedNextDetail;
    }
    private static void refreshPhaseQueueDepthLocked() {
        phaseQueueDepth = phaseQueue.size();
        QueuedPhase head = phaseQueue.peekFirst();
        phaseQueueOldestEnqueuedAtMs =
                head == null ? 0 : head.enqueuedAtMs;
    }
    /** Gộp hiển thị theo mask AegisLogic: bỏ pha trung gian
     *  non-terminal stale khỏi hàng đợi (journal đã ghi đủ). */
    private static void compactPhaseQueueLocked(String incomingState) {
        if (phaseQueue.size() <= 1) return;
        String[] states = new String[phaseQueue.size()];
        int i = 0;
        for (QueuedPhase q : phaseQueue) states[i++] = q.state;
        boolean[] keep = AegisLogic.phaseQueueKeepMask(
                states, incomingState);
        int idx = 0;
        java.util.Iterator<QueuedPhase> it = phaseQueue.iterator();
        while (it.hasNext()) {
            it.next();
            if (!keep[idx++]) {
                it.remove();
                phaseQueueCoalescedCount++;
            }
        }
        refreshPhaseQueueDepthLocked();
    }
    private static void clearPhaseQueueLocked() {
        phaseQueue.clear();
        refreshPhaseQueueDepthLocked();
        phaseQueueGeneration++;
        if (phaseQueueTimer != null) {
            main.removeCallbacks(phaseQueueTimer);
            phaseQueueTimer = null;
        }
    }
    private static void schedulePhaseQueueLocked(long delayMs) {
        if (phaseQueueTimer != null)
            main.removeCallbacks(phaseQueueTimer);
        final long gen = ++phaseQueueGeneration;
        phaseQueueTimer = () -> {
            synchronized (FloatingButton.class) {
                if (gen != phaseQueueGeneration) return;
                phaseQueueTimer = null;
                // Trần lag lúc áp: đầu hàng đợi non-terminal chờ
                // quá 4,5 giây mà còn pha mới hơn thì bỏ qua, áp
                // pha mới hơn thay vì hiện trạng thái stale.
                long nowMs = System.currentTimeMillis();
                while (phaseQueue.size() > 1) {
                    QueuedPhase head = phaseQueue.peekFirst();
                    if (head == null
                            || !AegisLogic.phaseQueueHeadStale(
                                    head.state, head.enqueuedAtMs,
                                    nowMs, phaseQueue.size()))
                        break;
                    phaseQueue.pollFirst();
                    phaseQueueCoalescedCount++;
                }
                QueuedPhase head = phaseQueue.pollFirst();
                refreshPhaseQueueDepthLocked();
                if (head != null) applyPhaseLocked(head);
            }
        };
        main.postDelayed(phaseQueueTimer, Math.max(0L, delayMs));
    }
    /** Áp một pha lên icon/bubble (caller giữ khóa class). Mọi
     *  lần áp, kể cả idle/processing sau done, đều tự khôi phục
     *  root VISIBLE/reattach trừ ngân hàng/AFK/tắt/chụp. */
    private static void applyPhaseLocked(QueuedPhase item) {
        Context ctx = item.ctx;
        final String stateName = item.state;
        long now = System.currentTimeMillis();
        restoreIconVisibility(ctx);
        if (isAnimatedState(stateName) && !"helper_on".equals(stateName)
                && !"helper_off".equals(stateName)
                && requestStartedMs == 0) requestStartedMs = now;
        if ("idle".equals(stateName)) requestStartedMs = 0;
        boolean sameState = stateName.equals(state)
                && isAnimatedState(stateName);
        // Đổi title/bước/sub/done/next = pha mới: reset giây pha
        // (stateSince/phaseReset) + hiện bubble, giữ giây tổng.
        boolean phaseChanged = !sameState || item.detailChanged
                || !item.msg.equals(stateLabel)
                || !item.detail.equals(detailLabel)
                || !item.waitFor.equals(waitForLabel)
                || !item.error.equals(errorLabel)
                || item.step != executionStepCurrent
                || item.total != executionStepTotal
                || item.completed != completedSteps;
        // Đồng hồ giữ pha reset khi đổi pha/bước con thật (pha
        // vừa lên phải đủ 1,5s đọc); heartbeat trùng hệt
        // (phaseChanged=false) không kéo dài giữ.
        if (!stateName.equals(state) || phaseChanged)
            displayPhaseSinceMs = now;
        // Terminal lên icon: xóa smallOp cũ không mới hơn pha này
        // để bubble done/stuck/cancelled không bị che. Giữ
        // lastSmallOpKey (dedupe) + token lane phone-op nguyên vẹn;
        // smallOp mới hơn pha terminal vẫn hiện như thao tác mới.
        if (AegisLogic.smallOpClearsOnTerminal(stateName,
                smallOpAtMs, now)) {
            smallOpLabel = "";
            smallOpDetail = "";
            smallOpAgent = "Aegis";
            smallOpError = "";
            smallOpAtMs = 0;
            smallOpClearedOnTerminalCount++;
        }
        state = stateName;
        stateLabel = item.msg;
        detailLabel = item.detail;
        waitForLabel = item.waitFor;
        errorLabel = item.error;
        executionStepCurrent = item.step;
        executionStepTotal = item.total;
        completedSteps = item.completed;
        executionSubCurrent = item.subCurrent;
        executionSubTotal = item.subTotal;
        systemPhaseDoneDetail = item.doneDetail;
        systemPhaseNextDetail = item.nextDetail;
        displayedSubCurrent = item.subCurrent;
        displayedSubTotal = item.subTotal;
        displayedDoneDetail = item.doneDetail;
        displayedNextDetail = item.nextDetail;
        if (phaseChanged) { stateSinceMs = now; phaseResetMs = now; }
        lastProgressMs = now;
        stateTimeoutMs = item.timeoutMs;
        heartbeatTick = 0;
        main.removeCallbacks(heartbeat);
        final long gen = item.gen;
        main.post(() -> {
            // Một icon duy nhất: done giữ rõ 4,5s rồi về sẵn sàng,
            // processing/pha bất kỳ sau done hiện lại ngay, root/
            // circle/orb không kẹt GONE/alpha 0 (trừ ngân hàng/
            // AFK/tắt thật/đang ẩn chụp màn hình).
            boolean iconBlocked = !LocalAgent.enabled
                    || AppState.idleActive || hiddenForCommand;
            try {
                if (ctx != null && BankMode.isActive(ctx))
                    iconBlocked = true;
            } catch (Exception ignored) {}
            if (!iconBlocked && root != null
                    && root.getVisibility() != View.VISIBLE) {
                root.setVisibility(View.VISIBLE); root.setAlpha(1f);
            }
            if (!iconBlocked && circle != null
                    && circle.getVisibility() != View.VISIBLE) {
                circle.setVisibility(View.VISIBLE); circle.setAlpha(1f);
            }
            if (!iconBlocked && orbView != null
                    && orbView.getVisibility() != View.VISIBLE) {
                orbView.setVisibility(View.VISIBLE); orbView.setAlpha(1f);
            }
            if (circle != null) {
                circle.setBackground(null);
                circle.animate().cancel();
                circle.setScaleX(1f); circle.setScaleY(1f);
            }
            if (!sameState) animationPhase = 0.18f;
            if (orbView != null) orbView.invalidate();
            if (statusOrb != null) statusOrb.invalidate();
            refreshSingleIcon();
            updateStatusCard(0);
            if ("idle".equals(stateName)) hideDetailBubbleNow();
            else if ("needs_confirmation".equals(stateName)) {
                hideDetailBubbleNow();
                if (ctx != null) expandForTest(ctx);
            } else if (phaseChanged || !isAnimatedState(stateName)) {
                // Chỉ hiện bubble khi đổi pha/bước thật hoặc terminal;
                // heartbeat trùng không hiện lại, bubble tự ẩn 3,5s
                // (done giữ bubble 4,5s cùng icon).
                // Duration theo stateName capture của pha này,
                // không theo state global có thể đã đổi trước
                // khi runnable chạy (done 4,5s không rút 3,5s).
                showDetailBubbleBriefly(AegisLogic
                        .bubbleShowMsForState(stateName));
            } else updateDetailBubble();
            updateCancelVisibility();
            if (AegisLogic.heartbeatRuns(isAnimatedState(stateName),
                    phoneOpActive, stateName))
                main.postDelayed(heartbeat, AegisLogic
                        .heartbeatIntervalMs(isAnimatedState(stateName),
                                phoneOpActive, stateName));
            long autoIdleMs = AegisLogic.autoIdleDelayMs(stateName);
            if (autoIdleMs > 0)
                scheduleAutoIdle(ctx, gen, stateName, autoIdleMs);
        });
        // Pha kế tiếp trong hàng đợi lên sau khi pha này đủ giữ.
        if (!phaseQueue.isEmpty()) {
            QueuedPhase head = phaseQueue.peekFirst();
            schedulePhaseQueueLocked(AegisLogic.phaseQueueDelayMs(
                    stateName, displayPhaseSinceMs,
                    System.currentTimeMillis(), head.state,
                    head.detailChanged));
        }
    }
    /** Về idle sau done/cancelled/helper transient CHỈ khi thật hết
     *  việc: còn pha Lead (systemPhaseActive), lane thao tác máy
     *  (phoneOpActive), remote hay request đang chạy thì giữ nguyên
     *  pha/icon và kiểm lại sau 1 giây, tuyệt đối không về chấm idle
     *  giữa luồng xóa pha (UI FAIL 0.9.111). Helper transient không
     *  lane/pha (đã sẵn sàng/relay nối lại) vẫn gọn về idle sau 4s,
     *  done giữ rõ 4,5s. Đã có pha mới xếp hàng (processing sau
     *  done) thì auto-idle bị thay thế, không chèn idle vào giữa. */
    private static void scheduleAutoIdle(Context ctx, long gen,
            String stateName, long delayMs) {
        main.postDelayed(() -> {
            synchronized (FloatingButton.class) {
                if (stateGeneration != gen || !stateName.equals(state)) return;
                if (!phaseQueue.isEmpty()) return;
                boolean stillActive = false;
                try { stillActive = ctx != null
                        && PlaybookEngine.hasCancellableRequest(ctx); }
                catch (Exception ignored) {}
                if (systemPhaseActive || phoneOpActive
                        || activeRemoteOps > 0 || stillActive) {
                    scheduleAutoIdle(ctx, gen, stateName, 1000);
                    return;
                }
                setStateInternal(ctx, "idle", "Sẵn sàng", "", "", 0, 0, 0, "", 0);
            }
        }, delayMs);
    }
    /** Màu dòng journal: processing dùng rgb(96,165,250) đủ
     *  contrast trên nền panel tối; arc icon giữ xanh đậm riêng. */
    private static int journalStateColor(String s) {
        return "processing".equals(s)
                ? AegisLogic.JOURNAL_PROCESSING_COLOR : stateColor(s);
    }
    private static int stateColor(String s) {
        return "processing".equals(s) ? Color.rgb(37, 99, 235)
                : "waiting_lead".equals(s) || "lead_creating".equals(s) ? Color.rgb(192, 132, 252)
                : "transferring_playbook".equals(s) ? Color.rgb(167, 139, 250)
                : "executing".equals(s) || "capturing_lead".equals(s) ? Color.rgb(14, 165, 233)
                : "waiting_app".equals(s) ? Color.rgb(34, 211, 238)
                : "verifying".equals(s) ? Color.rgb(45, 212, 191)
                : "retrying".equals(s) ? Color.rgb(251, 146, 60)
                : "needs_confirmation".equals(s) ? Color.rgb(250, 204, 21)
                : "helper_on".equals(s) ? Color.rgb(129, 140, 248)
                : "helper_off".equals(s) ? Color.rgb(148, 163, 184)
                : "done".equals(s) ? Color.rgb(52, 211, 153)
                : "cancelled".equals(s) ? Color.rgb(148, 163, 184)
                : "stuck".equals(s) ? Color.rgb(248, 113, 113)
                : Color.rgb(56, 189, 248);
    }
    /** Relay nối lại: reset đồng hồ pha (không reset tổng yêu cầu), giữ
     *  nguyên pha thật đang chạy; rảnh thì hiện helper_on ngắn. */
    public static synchronized void noteRelayReconnected(Context ctx) {
        long now = System.currentTimeMillis();
        relayReconnectedMs = now;
        phaseResetMs = now;
        stateSinceMs = now;
        phaseResetMs = now;
        lastProgressMs = now;
        // done/cancelled đang giữ kết quả: relay nối lại chỉ ghi
        // vào detail/bubble hiện tại (nhánh else), không phát
        // helper_on đè mất done trước 4,5 giây.
        if ("idle".equals(state) || "retrying".equals(state)) {
            long token = event(ctx, "helper_on", "Relay đã nối lại", "Lead đánh thức được", "", 0, 0, 0, "", 0);
            // Relay nối lại không phải lane thao tác máy thật: chỉ gỡ token
            // helper_on này, lane thật khác vẫn giữ cờ/icon phụ.
            phoneOpFinished(token);
        } else {
            detailLabel = (detailLabel.isEmpty() ? "" : detailLabel + " · ") + "Relay đã nối lại";
            main.post(() -> { updateStatusCard(0); updateDetailBubble();
                if (orbView != null) orbView.invalidate(); });
        }
    }
    /** Bubble KHÔNG ghim (Hào chốt thắng chuẩn ghim cũ): hiện khi đổi
     *  pha/thao tác hoặc chạm 1, tự ẩn sau 3,5s + fade 0,6s; riêng
     *  done giữ bubble 4,5s cùng icon cho rõ kết quả. Chạm 2 mở
     *  panel ẩn ngay, kéo không hiện. Icon chính vẫn đổi pha/%/giây
     *  liên tục khi bubble đã ẩn. */
    private static void showDetailBubbleBriefly() {
        showDetailBubbleBriefly(AegisLogic.bubbleShowMsForState(state));
    }
    /** Ý định hiện bubble còn hiệu lực (trước pha fade): chưa ẩn
     *  tay/panel/kéo/chụp, còn trong cửa sổ hiện. Probe/self-heal
     *  chỉ sửa khi ý định này còn, không hồi sinh bubble đã hết. */
    private static boolean bubbleIntentVisible(long now) {
        return !expanded && !iconDragging && !hiddenForCommand
                && !bubbleUserHidden && bubbleShownAtMs > 0
                && now - bubbleShownAtMs < bubbleShowMs
                && root != null
                && root.getVisibility() == View.VISIBLE;
    }
    /** Ý định hiện bị detach cắt ngang gần đây (đổi owner/reattach):
     *  attach/ensure trong 10 giây được gia hạn cửa sổ, quá hạn
     *  không hồi sinh bubble cũ sau tắt/ngân hàng lâu. */
    private static boolean bubbleDetachIntentRecent(long now) {
        return bubbleDetachIntentAtMs > 0
                && now - bubbleDetachIntentAtMs < 10000
                && !expanded && !iconDragging && !hiddenForCommand
                && !bubbleUserHidden;
    }
    private static void scheduleBubbleFade(final long gen) {
        main.postDelayed(() -> {
            synchronized (FloatingButton.class) {
                if (gen != bubbleGeneration || expanded || bubbleRoot == null)
                    return;
                bubbleRoot.animate().alpha(0f).setDuration(BUBBLE_FADE_MS)
                    .withEndAction(() -> {
                        synchronized (FloatingButton.class) {
                            if (gen != bubbleGeneration) return;
                            bubbleAutoHidden = true;
                            updateDetailBubble();
                        }
                    }).start();
            }
        }, bubbleShowMs);
    }
    /** Gia hạn trọn cửa sổ hiện sau re-add/reattach/self-heal thành
     *  công: detach/attach không ăn mất thời gian đọc bubble. Fade
     *  hẹn lại theo generation mới; intent giữ nguyên nên
     *  self-heal vẫn tối đa 1 lần cho ý định hiện này. */
    private static void extendBubbleWindow() {
        // Generation++ TRƯỚC cancel: cancel kích withEndAction
        // của fade cũ, gen cũ không còn khớp nên không đặt
        // autoHidden=true đè cửa sổ vừa gia hạn (05-done).
        final long gen = ++bubbleGeneration;
        bubbleDetachIntentAtMs = 0;
        bubbleShownAtMs = System.currentTimeMillis();
        bubbleHideAtMs = bubbleShownAtMs + bubbleShowMs;
        if (bubbleRoot != null) {
            bubbleRoot.animate().cancel();
            bubbleRoot.setAlpha(1f);
        }
        bubbleAutoHidden = false;
        scheduleBubbleFade(gen);
    }
    private static void auditBubble(String action) {
        lastBubbleSelfHealAction = action;
        if (appContext != null) AppState.audit(appContext,
                "BUBBLE_SELF_HEAL", action
                        + (lastBubbleAttachError.isEmpty() ? ""
                                : " err=" + lastBubbleAttachError));
    }
    /** Params bubble MỚI token=null, giữ nguyên hình học đóng
     *  băng (x/y/width/height/gravity/flags/type/format): params
     *  cũ mang window token của session Trợ năng đã chết, re-add
     *  nguyên params ném BadTokenException (Debug FAIL head
     *  ee6cc9ba PR#6). Gán lại bubbleParams để position/status
     *  dùng đúng params đang gắn cửa sổ. */
    private static WindowManager.LayoutParams freshBubbleParams() {
        WindowManager.LayoutParams old = bubbleParams;
        WindowManager.LayoutParams fresh =
                new WindowManager.LayoutParams(old.width, old.height,
                        old.type, old.flags, old.format);
        fresh.gravity = old.gravity;
        fresh.x = old.x;
        fresh.y = old.y;
        fresh.horizontalMargin = old.horizontalMargin;
        fresh.verticalMargin = old.verticalMargin;
        fresh.horizontalWeight = old.horizontalWeight;
        fresh.verticalWeight = old.verticalWeight;
        fresh.windowAnimations = old.windowAnimations;
        fresh.alpha = old.alpha;
        fresh.dimAmount = old.dimAmount;
        fresh.screenBrightness = old.screenBrightness;
        fresh.buttonBrightness = old.buttonBrightness;
        fresh.softInputMode = old.softInputMode;
        fresh.token = null;
        bubbleParams = fresh;
        return fresh;
    }
    /** Sửa cửa sổ bubble tối đa 1 lượt/intent (Debug FAIL
     *  BadToken re-add head ee6cc9ba PR#6):
     *  1) Trước mọi remove: cửa sổ TYPE_ACCESSIBILITY_OVERLAY mà
     *     Trợ năng sống null hoặc attachOwner không còn là
     *     service sống thì token/owner đã stale — audit
     *     owner_stale_full_reattach, detach+attach(appContext)
     *     gắn lại toàn bộ bằng owner hiện tại, không remove/re-add
     *     bubble lẻ bằng params/token cũ.
     *  2) WindowManager lấy từ service sống/appContext, không từ
     *     bubbleRoot.getContext() (context của owner đã chết).
     *  3) Re-add luôn freshBubbleParams() token=null, giữ hình
     *     học đóng băng.
     *  4) Attached mà frame WM rỗng, owner còn sống: ưu tiên
     *     KHÔNG remove — updateViewLayout fresh params +
     *     requestLayout/invalidate + toggle INVISIBLE->VISIBLE.
     *     Chỉ remove+re-add khi relayout ném lỗi hoặc cửa sổ đã
     *     detached sau relayout. Lượt sửa này (kể cả thất bại)
     *     là lượt duy nhất của intent; probe sau cùng intent
     *     không retry nữa. */
    private static String repairBubbleWindow(String reason) {
        if (systemHidden) return "system_hidden_no_repair";
        if (bubbleRoot == null || bubbleParams == null) {
            lastBubbleAttachError = reason + ":bubble_root_null";
            auditBubble(reason + "_no_bubble");
            return lastBubbleSelfHealAction;
        }
        // Intent mới: lượt retry bắt đầu lại. Cùng intent (kể cả
        // sau extendBubbleWindow, generation đổi nhưng intent
        // giữ) stage giữ nguyên để chặn retry lần 2.
        if (bubbleRepairIntentId != bubbleIntentId) {
            bubbleRepairIntentId = bubbleIntentId;
            bubbleRepairStage = 0;
        }
        ControlAccessibilityService live = AppState.accessibility;
        if (bubbleParams.type
                == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                && (live == null || attachOwner != live)) {
            // live==null: attach dự phòng có thể vẫn tạo cửa sổ
            // accessibility (không quyền overlay) với owner là
            // appContext, probe sau lại thấy stale — lượt full
            // reattach này tiêu luôn retry của intent để không
            // vòng detach/attach mỗi giây. live!=null thì sau
            // attach owner khớp service sống, không vòng lặp,
            // bubble mới còn nguyên 1 lượt repair.
            if (live == null && bubbleRepairStage >= 1) {
                auditBubble(reason + "_retry_exhausted_failed");
                return lastBubbleSelfHealAction;
            }
            if (live == null) bubbleRepairStage = 1;
            lastBubbleAttachError = "";
            auditBubble("owner_stale_full_reattach");
            detach();
            if (appContext != null) attach(appContext);
            return "owner_stale_full_reattach";
        }
        if (bubbleRepairStage >= 1) {
            auditBubble(reason + "_retry_exhausted_failed");
            return lastBubbleSelfHealAction;
        }
        Context wmContext = live != null ? live : appContext;
        WindowManager wm = wmContext == null ? null
                : (WindowManager) wmContext.getSystemService(
                        Context.WINDOW_SERVICE);
        if (wm == null) {
            lastBubbleAttachError = reason + ":no_window_manager";
            auditBubble(reason + "_no_wm");
            return lastBubbleSelfHealAction;
        }
        bubbleRoot.animate().cancel();
        bubbleRoot.setAlpha(1f);
        // Tiêu lượt retry duy nhất của intent trước khi thử,
        // thất bại cũng không retry cùng intent.
        bubbleRepairStage = 1;
        String action;
        if (!bubbleRoot.isAttachedToWindow()) {
            try {
                bubbleAttachPendingSinceMs = System.currentTimeMillis();
                wm.addView(bubbleRoot, freshBubbleParams());
                lastBubbleAttachError = "";
                action = reason + "_readd";
            } catch (Exception e) {
                lastBubbleAttachError = reason + "_addView:"
                        + e.getClass().getSimpleName() + ":"
                        + e.getMessage();
                auditBubble(reason + "_readd_failed");
                return lastBubbleSelfHealAction;
            }
        } else {
            if (detailBubble != null)
                detailBubble.setVisibility(View.VISIBLE);
            if (bubbleScroll != null)
                bubbleScroll.setVisibility(View.VISIBLE);
            if (bubbleArrow != null)
                bubbleArrow.setVisibility(View.VISIBLE);
            try {
                // Owner sống + attached: không remove. Fresh
                // params (token=null, hình học đóng băng) +
                // requestLayout/invalidate + toggle
                // INVISIBLE->VISIBLE ép WM cấp frame mới.
                wm.updateViewLayout(bubbleRoot, freshBubbleParams());
                bubbleRoot.requestLayout();
                bubbleRoot.invalidate();
                bubbleRoot.setVisibility(View.INVISIBLE);
                bubbleRoot.setVisibility(View.VISIBLE);
                if (!bubbleRoot.isAttachedToWindow())
                    throw new IllegalStateException(
                            "detached_after_relayout");
                lastBubbleAttachError = "";
                action = reason + "_relayout";
            } catch (Exception e) {
                // Chỉ tới đây mới remove: relayout lỗi hoặc
                // detached. Re-add fresh params token=null.
                lastBubbleAttachError = reason + "_updateViewLayout:"
                        + e.getClass().getSimpleName() + ":"
                        + e.getMessage();
                try { wm.removeViewImmediate(bubbleRoot); }
                catch (Exception ignored) {}
                try {
                    bubbleAttachPendingSinceMs =
                            System.currentTimeMillis();
                    bubbleRoot.setVisibility(View.VISIBLE);
                    wm.addView(bubbleRoot, freshBubbleParams());
                    lastBubbleAttachError = "";
                    action = reason + "_remove_readd";
                } catch (Exception e2) {
                    lastBubbleAttachError = reason + "_readd:"
                            + e2.getClass().getSimpleName() + ":"
                            + e2.getMessage();
                    auditBubble(reason + "_readd_failed");
                    return lastBubbleSelfHealAction;
                }
            }
        }
        extendBubbleWindow();
        updateDetailBubble();
        positionBubbleWindow(true);
        auditBubble(action);
        return action;
    }
    /** ensureVisible probe bubble: còn ý định hiện mà không
     *  really-visible thì sửa, throttle 1 giây + grace attach bất
     *  đồng bộ (addView vừa xong chưa attached không re-add churn
     *  làm attachCount nhảy). Bubble thật sự hiện thì no-op. */
    private static void probeBubbleWindow() {
        // Hệ thống đang suppress overlay (dev-options): probe/
        // repair chỉ churn re-add chống chính sách, không sửa
        // được; thoát ra noteForegroundWindow khôi phục.
        if (systemHidden) return;
        long now = System.currentTimeMillis();
        if (!bubbleIntentVisible(now)
                && !bubbleDetachIntentRecent(now)) return;
        if (viewReallyVisible(bubbleRoot, false)) {
            if (bubbleRoot != null
                    && bubbleRoot.isAttachedToWindow())
                lastBubbleAttachError = "";
            // Bubble hiện thật trở lại: leo thang của intent này
            // kết thúc, hỏng lại sau đó bắt đầu từ relayout.
            bubbleRepairStage = 0;
            bubbleRepairIntentId = bubbleIntentId;
            return;
        }
        if (bubbleAttachPendingSinceMs > 0
                && now - bubbleAttachPendingSinceMs < 1500
                && lastBubbleAttachError.isEmpty()) return;
        if (now - lastBubbleRepairAttemptMs < 1000) return;
        lastBubbleRepairAttemptMs = now;
        repairBubbleWindow("ensure");
    }
    /** Self-heal ~1 giây sau khi hiện: chưa really-visible thì
     *  re-layout/re-add đúng 1 lần cho intent này + audit, không
     *  chờ hết cửa sổ 3,5-4,5 giây (chờ 30 giây vẫn không tự lành
     *  là FAIL Debug-Emulator 0.9.117). */
    private static void scheduleBubbleSelfHeal(final long intentId) {
        scheduleBubbleSelfHeal(intentId, 1000);
    }
    private static void scheduleBubbleSelfHeal(final long intentId,
            long delayMs) {
        main.postDelayed(() -> {
            synchronized (FloatingButton.class) {
                if (intentId != bubbleIntentId
                        || bubbleHealedIntentId == intentId) return;
                long now = System.currentTimeMillis();
                if (!bubbleIntentVisible(now)
                        && !bubbleDetachIntentRecent(now)) return;
                if (viewReallyVisible(bubbleRoot, false)) return;
                if (bubbleAttachPendingSinceMs > 0
                        && now - bubbleAttachPendingSinceMs < 1000
                        && lastBubbleAttachError.isEmpty()) {
                    // Grace attach chưa hết: hẹn lại +500ms thay
                    // return mất lượt self-heal duy nhất của
                    // intent; chưa mark healed khi chưa repair.
                    scheduleBubbleSelfHeal(intentId, 500);
                    return;
                }
                lastBubbleRepairAttemptMs = now;
                String action = repairBubbleWindow("self_heal");
                // Chỉ mark healed/đếm khi repair thật sự sửa
                // (readd/relayout/remove_readd); lỗi/no_bubble/
                // no_wm giữ intent để probe/heartbeat thử tiếp.
                if (!action.contains("failed")
                        && !action.contains("no_bubble")
                        && !action.contains("no_wm")) {
                    bubbleHealedIntentId = intentId;
                    bubbleSelfHealCount++;
                }
            }
        }, delayMs);
    }
    private static void showDetailBubbleBriefly(long showMs) {
        if (expanded || iconDragging) { hideDetailBubbleNow(); return; }
        bubbleUserHidden = false;
        bubbleAutoHidden = false;
        bubbleDetachIntentAtMs = 0;
        bubbleShowMs = Math.max(0L, showMs);
        bubbleShownAtMs = System.currentTimeMillis();
        bubbleHideAtMs = bubbleShownAtMs + bubbleShowMs;
        final long gen = ++bubbleGeneration;
        final long intentId = ++bubbleIntentId;
        // Hủy fade cũ + alpha=1 TRƯỚC update: update trước cancel
        // để animator fade cũ chạy tiếp trên nội dung mới, bubble
        // mờ dần/biến mất dù vừa hiện lại.
        if (bubbleRoot != null) {
            bubbleRoot.animate().cancel();
            bubbleRoot.setAlpha(1f);
        }
        updateDetailBubble();
        scheduleBubbleFade(gen);
        scheduleBubbleSelfHeal(intentId);
    }
    private static void hideDetailBubbleNow() {
        bubbleGeneration++;
        bubbleUserHidden = true;
        bubbleAutoHidden = true;
        bubbleDetachIntentAtMs = 0;
        // Ẩn ngay giữa fade: hủy animator + alpha về 1, lần hiện
        // sau không mờ/kẹt alpha dở dang.
        if (bubbleRoot != null) {
            bubbleRoot.animate().cancel();
            bubbleRoot.setAlpha(1f);
        }
        updateDetailBubble();
    }
    /** Dọn sạch chữ bubble cũ + invalidate mọi lớp chữ/nền trước
     *  khi vẽ pha mới (0.9.118 chữ ma chồng lớp khi đổi pha,
     *  evidence 0.9.117 urgent-after-home): TextView setText mới
     *  trên cửa sổ đóng băng hình học có thể để lại pixel chữ cũ
     *  ở vùng nội dung co lại. Xóa text + invalidate từng view,
     *  detailBubble và bubbleRoot; không resize cửa sổ (giữ đóng
     *  băng hình học chống frame WM rỗng). */
    private static void clearBubbleText() {
        TextView[] views = {detailTitle, detailText, detailNext,
                detailStale, detailMeta};
        for (TextView v : views) {
            if (v == null) continue;
            v.setText("");
            v.invalidate();
        }
        if (detailNext != null)
            detailNext.setVisibility(View.GONE);
        if (detailStale != null)
            detailStale.setVisibility(View.GONE);
        if (detailBubble != null) detailBubble.invalidate();
        if (bubbleScroll != null) bubbleScroll.invalidate();
        if (bubbleRoot != null) bubbleRoot.invalidate();
    }
    private static void updateDetailBubble() {
        if (detailBubble == null || detailTitle == null || bubbleRoot == null) return;
        // Không ghim: chỉ hiện trong cửa sổ hiện+fade kể từ lần hiện
        // gần nhất (3,5s pha thường, 4,5s done); heartbeat không
        // hồi sinh bubble.
        boolean show = AegisLogic.bubbleVisibleAt(bubbleShownAtMs,
                System.currentTimeMillis(), expanded, iconDragging,
                hiddenForCommand, bubbleShowMs)
                && !bubbleAutoHidden && !systemHidden
                && root != null && root.getVisibility() == View.VISIBLE;
        if ("idle".equals(state) && bubbleShownAtMs == 0) show = false;
        bubbleRoot.setVisibility(show ? View.VISIBLE : View.GONE);
        detailBubble.setVisibility(show ? View.VISIBLE : View.GONE);
        if (bubbleScroll != null)
            bubbleScroll.setVisibility(show ? View.VISIBLE : View.GONE);
        if (bubbleArrow != null) {
            bubbleArrow.setVisibility(show ? View.VISIBLE : View.GONE);
            bubbleArrow.setText("right".equals(dockSide) ? "\u25B6" : "\u25C0");
        }
        if (!show) {
            // Ẩn là điểm duy nhất được co cửa sổ: reset height về
            // WRAP_CONTENT chỉ ghi params, KHÔNG updateViewLayout
            // (cửa sổ đang GONE; lần hiện sau windowH tính lại từ
            // bubbleH). Co cửa sổ khi đang hiện làm frame WM rỗng
            // global=False (Debug FAIL 05-done PR#6).
            if (bubbleParams != null)
                bubbleParams.height =
                        WindowManager.LayoutParams.WRAP_CONTENT;
            // Ẩn (GONE) mở đóng băng: lần hiện sau
            // GONE->VISIBLE được resize đúng 1 lượt rồi đóng
            // băng lại; đang hiện thì không resize nữa.
            bubbleFrozenDockSide = "";
            // Ẩn là dọn sạch chữ cũ mọi state (không chỉ idle):
            // lần hiện sau không chớp/chồng chữ pha trước.
            clearBubbleText();
            if ("idle".equals(state)) {
                detailTitle.setText("Sẵn sàng");
                detailTitle.invalidate();
            }
            return;
        }
        int color = stateColor(state);
        // Bubble đẹp hơn, không phình: gradient navy chéo + bo
        // 20dp, vẫn cap rộng 196dp/cao 360dp ở positionBubbleWindow.
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(17, 28, 48), Color.rgb(10, 16, 28)});
        bg.setCornerRadius(dp(detailBubble.getContext(), 20));
        bg.setStroke(Math.max(1, dp(detailBubble.getContext(), 1)),
                Color.argb(170, Color.red(color), Color.green(color), Color.blue(color)));
        detailBubble.setBackground(bg);
        // Dọn chữ pha cũ trước khi vẽ pha mới, kể cả khi bubble
        // đang hiện liên tục và chỉ đổi pha/bước.
        clearBubbleText();
        long nowMs = System.currentTimeMillis();
        // Chỉ smallOp/phone-op MỚI HƠN pha đang hiển thị mới che
        // tiêu đề bubble: smallOp cũ không che done/stuck/cancelled
        // (đã xóa khi terminal áp) hay pha mới hơn; phoneOpBegin
        // lúc done/idle hiện nhãn lane mới. Pha chính nằm ở meta
        // agent/bước/%/giây.
        if (!smallOpLabel.isEmpty()
                && System.currentTimeMillis() - smallOpAtMs > 15000) {
            smallOpLabel = ""; smallOpDetail = ""; smallOpAtMs = 0;
        }
        int titleSource = AegisLogic.bubbleTitleSource(state,
                displayPhaseSinceMs,
                smallOpLabel.isEmpty() ? 0 : smallOpAtMs,
                phoneOpActive, phoneOpLabelAtMs,
                !phoneOpLabel.isEmpty(), nowMs);
        boolean showSmall = titleSource
                == AegisLogic.BUBBLE_TITLE_SMALL_OP;
        boolean showPhoneOp = titleSource
                == AegisLogic.BUBBLE_TITLE_PHONE_OP;
        // Bubble: thao tác Aegis chi tiết + tiến trình của agent
        // đúng pha đang chạy. Không title/detail subagent (chỉ ở
        // Danh sách AI/journal).
        // Tiêu đề = ai làm nhiệm vụ + bước nhỏ hiện tại; khối
        // Đang/Sắp tách nền màu riêng bên dưới, meta = ai thao
        // tác máy + bước/%/giây. Bỏ rối 3 dòng cùng một màu cũ.
        String taskAgent = showSmall ? smallOpAgent
                : showPhoneOp ? "Aegis" : agentVi(state);
        String taskLabel = showSmall ? smallOpLabel
                : showPhoneOp ? phoneOpLabel : labelFor(state);
        String taskLabelVi = AegisLogic.friendlyErrorVi(taskLabel);
        // Nhãn rõ ràng (Hào chốt 30/12/2026): dòng đầu
        // "AI đang làm: [tên]", khối Đang làm/Sắp làm tách màu
        // bên dưới; %/giây/lỗi giữ ở meta.
        detailTitle.setText("AI đang làm: "
                + (taskAgent.isEmpty() ? "Aegis" : taskAgent));
        String bubbleDetail = showSmall ? smallOpDetail
                : showPhoneOp ? phoneOpLabel : detailLabel;
        if (bubbleDetail.isEmpty()) bubbleDetail = waitForLabel;
        bubbleDetail = AegisLogic.friendlyErrorVi(bubbleDetail);
        String doing = taskLabelVi;
        if (!bubbleDetail.isEmpty()
                && !bubbleDetail.equals(taskLabelVi))
            doing = doing.isEmpty() ? bubbleDetail
                    : doing + " · " + bubbleDetail;
        // Chuẩn 30/12: hộp thoại chỉ Đang làm + Sắp làm, bỏ
        // Đã xong (Đã xong nằm ở Nhật ký).
        detailText.setText("Đang làm: " + doing);
        detailText.setVisibility(View.VISIBLE);
        GradientDrawable nowBg = new GradientDrawable();
        nowBg.setColor(Color.argb(46, Color.red(color),
                Color.green(color), Color.blue(color)));
        nowBg.setCornerRadius(dp(detailBubble.getContext(), 10));
        nowBg.setStroke(Math.max(1, dp(detailBubble.getContext(), 1)),
                Color.argb(150, Color.red(color),
                        Color.green(color), Color.blue(color)));
        detailText.setBackground(nowBg);
        if (detailNext != null) {
            boolean hasNext = !systemPhaseNextDetail.isEmpty()
                    && !"done".equals(state) && !"idle".equals(state);
            detailNext.setText(hasNext
                    ? "Sắp làm: " + AegisLogic.friendlyErrorVi(
                            systemPhaseNextDetail) : "");
            detailNext.setVisibility(hasNext ? View.VISIBLE : View.GONE);
            if (hasNext) {
                GradientDrawable nextBg = new GradientDrawable();
                nextBg.setColor(Color.argb(22, 148, 163, 184));
                nextBg.setCornerRadius(dp(detailBubble.getContext(), 10));
                nextBg.setStroke(Math.max(1,
                        dp(detailBubble.getContext(), 1)),
                        Color.argb(70, 148, 163, 184));
                detailNext.setBackground(nextBg);
            }
        }
        // Nguyên tử một event: smallOp hiện thì meta chỉ của
        // smallOp (agent + giây smallOp), không trộn %/bước/giây
        // của pha hệ thống khác; phone-op tương tự.
        String meta = showSmall
                ? ((nowMs - smallOpAtMs) / 1000) + " s"
                : metaText(phoneOpActive
                ? AegisLogic.phoneOpIconSeconds(state, phaseResetMs,
                        phoneOpSinceMs, nowMs) * 1000L
                : nowMs - phaseResetMs, true);
        // Agent đang thao tác máy hiện rõ; không thao tác máy thì
        // agent của pha hệ thống đang chạy (agentVi(state):
        // systemPhaseAgent khi đúng pha, Lead khi chờ Lead...).
        // Bước x/y + % thật + giây pha/tổng + lỗi ở meta.
        String agent = showSmall ? smallOpAgent
                : showPhoneOp ? "Aegis" : agentVi(state);
        String metaLine = (phoneOpActive
                ? "Thao tác máy: " + smallOpAgent + " · " : "")
                + agent + (meta.isEmpty() ? "" : " · " + meta);
        // Watchdog stale: pha đang chạy mà >15s không sự kiện thật
        // thì nói rõ ngay trên bubble, icon không đơ im lặng.
        long staleMs = System.currentTimeMillis() - lastProgressMs;
        if (detailStale != null) {
            boolean stale = staleMs > 60000 && !"idle".equals(state);
            detailStale.setVisibility(stale ? View.VISIBLE : View.GONE);
            if (stale) {
                // Khung riêng màu hổ phách, tách hẳn khối Đang làm
                // bên dưới (không ghi đè chữ Đang làm nữa).
                detailStale.setText("Dữ kiện cũ " + (staleMs / 1000)
                        + " s, chưa có sự kiện mới");
                GradientDrawable staleBg = new GradientDrawable();
                staleBg.setColor(Color.argb(40, 251, 191, 36));
                staleBg.setCornerRadius(dp(detailBubble.getContext(), 10));
                staleBg.setStroke(Math.max(1,
                        dp(detailBubble.getContext(), 1)),
                        Color.argb(180, 251, 191, 36));
                detailStale.setBackground(staleBg);
                metaLine += " · stale " + (staleMs / 1000) + " s";
            }
        }
        if (!(staleMs > 60000 && !"idle".equals(state))
                && isAnimatedState(state) && staleMs > 15000)
            metaLine += " · chưa có sự kiện mới " + (staleMs / 1000) + " s";
        // Mất relay: hiện rõ mất kết nối/chờ đồng bộ + giây stale,
        // sự kiện local vẫn hiện bình thường (không đơ giả).
        if (LocalAgent.enabled && AppState.sessionActive
                && !AppState.relayConnected)
            metaLine += " · " + NetworkState.labelVi()
                    + " · mất relay " + AppState.relayStaleSec()
                    + " s, chờ đồng bộ";
        if (showSmall && !smallOpError.isEmpty()) {
            // Mã thô chỉ ở status/log; bubble hiện câu thân thiện.
            String friendly = AegisLogic.friendlyErrorVi(smallOpError);
            if (!friendly.isEmpty() && !metaLine.contains(friendly))
                metaLine += " · lỗi: " + friendly;
        }
        if (systemHidden)
            metaLine += " · " + AegisLogic.SYSTEM_HIDDEN_LABEL_VI;
        detailMeta.setText(metaLine);
        detailMeta.setVisibility(View.VISIBLE);
        lastBubbleTextSnapshot = String.valueOf(detailTitle.getText())
                + " | " + String.valueOf(detailText.getText())
                + " | " + String.valueOf(detailMeta.getText());
        // Vẽ lại toàn bộ lớp chữ/nền sau khi đặt nội dung mới:
        // không để frame cũ chồng dưới chữ mới.
        detailTitle.invalidate();
        detailText.invalidate();
        if (detailNext != null) detailNext.invalidate();
        if (detailStale != null) detailStale.invalidate();
        detailMeta.invalidate();
        detailBubble.invalidate();
        bubbleRoot.invalidate();
        positionBubbleWindow();
    }
    private static int screenWidth(Context c) {
        return c.getResources().getDisplayMetrics().widthPixels;
    }
    /** Bề rộng panel responsive: min(356dp, màn hình - 16dp). */
    private static int panelWidthPx(Context c) {
        return Math.min(dp(c, 356), Math.max(0, screenWidth(c) - dp(c, 16)));
    }
    /** Bề rộng panel thu gọn khi AI thao tác máy. */
    private static int panelCompactWidthPx(Context c) {
        return Math.min(dp(c, 320), panelWidthPx(c));
    }
    /** Đặt bề rộng cửa sổ VÀ panel con cùng một giá trị, không bao
     *  giờ lệch nhau (lệch là gravity END/START cắt chữ một phía,
     *  lỗi panel lệch trái/cắt chữ 0.9.112). Mọi đường đổi bề rộng
     *  panel (expand/compact/collapse) phải qua đây. */
    private static void applyPanelWidthPx(int widthPx) {
        if (params != null) params.width = widthPx;
        if (panel != null && panel.getLayoutParams() != null
                && panel.getLayoutParams().width != widthPx) {
            panel.getLayoutParams().width = widthPx;
            panel.requestLayout();
        }
    }
    private static void layoutDockSide(Context base, WindowManager wm, View container) {
        container.setLayoutDirection("right".equals(dockSide)
                ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_LTR);
        if (container instanceof LinearLayout) {
            ((LinearLayout) container).setGravity(Gravity.TOP
                    | ("right".equals(dockSide) ? Gravity.END : Gravity.START));
        }
        try { base.getSharedPreferences("floating", Context.MODE_PRIVATE)
                .edit().putString("dockSide", dockSide).apply(); } catch (Exception ignored) {}
        positionRootWindow(base, wm, container);
        positionBubbleWindow();
    }
    private static void positionRootWindow(Context base, WindowManager wm, View container) {
        if (params == null || container == null) return;
        int margin = dp(base, 8);
        int w = expanded && params.width > 0 ? params.width
                : expanded ? panelWidthPx(base) : dp(base, 64);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = "right".equals(dockSide)
                ? Math.max(margin, screenWidth(base) - w - margin) : margin;
        params.y = Math.max(0, Math.min(params.y,
                base.getResources().getDisplayMetrics().heightPixels - dp(base, 72)));
        try { wm.updateViewLayout(container, params); } catch (Exception ignored) {}
        refreshSingleIcon();
    }
    /** Compact/expand panel đã kéo: giữ nguyên vị trí người dùng,
     *  chỉ clamp vào màn hình theo bề rộng mới, không snap dock. */
    private static void clampPanelWindow(Context base, WindowManager wm,
            View container) {
        if (params == null || container == null) return;
        int width = params.width > 0 ? params.width : panelWidthPx(base);
        int maxX = Math.max(0, screenWidth(base) - width);
        int rootH = container.getHeight() > 0
                ? container.getHeight() : dp(base, 120);
        int maxY = Math.max(0, base.getResources()
                .getDisplayMetrics().heightPixels - rootH);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = AegisLogic.clampInt(params.x, 0, maxX);
        params.y = AegisLogic.clampInt(params.y, 0, maxY);
        if (panelUserPositioned) {
            panelUserX = params.x; panelUserY = params.y;
        }
        try { wm.updateViewLayout(container, params); } catch (Exception ignored) {}
        refreshSingleIcon();
    }
    private static void positionBubbleWindow() {
        positionBubbleWindow(false);
    }
    /** Đặt vị trí/kích thước bubble, ĐÓNG BĂNG hình học trong một
     *  lần hiện (Debug FAIL 05-done PR#6 head 0a61f2e: frame WM
     *  rỗng loc[0,0] params[28,170]): bubble VISIBLE + attached +
     *  dock không đổi sau lượt position đầu (GONE->VISIBLE) thì
     *  chỉ invalidate, tuyệt đối không updateViewLayout/
     *  setLayoutParams body/Y/height — nội dung đổi chiều cao
     *  giữa processing->done cũng không resize. Resize chỉ ở
     *  GONE->VISIBLE (bubbleFrozenDockSide reset khi ẩn) hoặc
     *  dock đổi. force=true từ repair cũng không phá đóng băng:
     *  repair relayout/remove_readd dùng đúng params đóng băng.
     *  Lỗi updateViewLayout ghi lastBubbleAttachError, không
     *  nuốt. Chưa attached (attach bất đồng bộ) ở lượt đầu chỉ
     *  ghi params, WindowManager layout khi gắn; ensure/self-heal
     *  chịu trách nhiệm re-add nếu rớt thật. */
    private static void positionBubbleWindow(boolean force) {
        if (bubbleRoot == null || bubbleParams == null || params == null
                || detailBubble == null || bubbleArrow == null
                || bubbleRoot.getVisibility() != View.VISIBLE) return;
        if (dockSide.equals(bubbleFrozenDockSide)
                && bubbleParams.width > 0 && bubbleParams.height > 0) {
            // Đóng băng: VISIBLE+attached (hoặc đang re-add cùng
            // params sau repair)+dock không đổi -> chỉ vẽ lại.
            bubbleRoot.invalidate();
            detailBubble.invalidate();
            return;
        }
        Context base = bubbleRoot.getContext();
        WindowManager wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            lastBubbleAttachError = "position:no_window_manager";
            return;
        }
        // Màn hẹp: bubble co theo màn hình, không tràn; chữ wrap tự cao.
        int bubbleContentW = Math.min(dp(base, 196),
                Math.max(dp(base, 120), screenWidth(base) - dp(base, 64)
                        - dp(base, 22) - dp(base, 16)));
        int bubbleW = bubbleContentW + dp(base, 22);
        int iconX = params.x;
        int iconW = dp(base, 64);
        // Dock phải: hộp thoại bên trái icon, tam giác phải chỉ vào icon.
        // Dock trái: hộp thoại bên phải icon, tam giác trái chỉ vào icon.
        int newX = "right".equals(dockSide)
                ? Math.max(dp(base, 4), iconX - bubbleW - dp(base, 2))
                : Math.min(screenWidth(base) - bubbleW - dp(base, 4),
                        iconX + iconW + dp(base, 2));
        int screenH = base.getResources().getDisplayMetrics().heightPixels;
        // Bubble cực dài/font lớn: cap chiều cao và cuộn trong
        // ScrollView tới meta (agent/bước/%/giây/lỗi ở cuối), không
        // cắt meta như LinearLayout cap cứng trước đây.
        int maxBubbleH = Math.max(dp(base, 72),
                Math.min(screenH - dp(base, 8), dp(base, 360)));
        detailBubble.measure(
                View.MeasureSpec.makeMeasureSpec(bubbleContentW,
                        View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,
                        View.MeasureSpec.UNSPECIFIED));
        int naturalH = detailBubble.getMeasuredHeight();
        int bubbleH = naturalH > 0
                ? Math.min(maxBubbleH, naturalH) : dp(base, 72);
        // Width phải đặt tường minh: WRAP_CONTENT từng đo ra 0
        // ở pha done (rootWH=0x132, bubble VISIBLE/alpha 1 nhưng
        // globalVisible=false, emulator 30/12/2026) dù bubbleScroll
        // đã exact-width. Đặt đúng bubbleW đã tính cho dock.
        // Cửa sổ WM KHÔNG co khi đang hiện: shrink 200->132 làm
        // frame WM rỗng global=False (Debug FAIL 05-done PR#6).
        // windowH = max(height hiện tại, bubbleH) chỉ tăng trong
        // một lần hiện; body giữ bubbleH; ẩn mới reset
        // WRAP_CONTENT (updateDetailBubble nhánh !show).
        // bubbleParams.height âm (WRAP_CONTENT sau ẩn) -> windowH
        // = bubbleH của lần hiện mới.
        int windowH = Math.max(bubbleParams.height, bubbleH);
        bubbleContentHeight = bubbleH;
        int newY = Math.max(dp(base, 4), Math.min(
                params.y + dp(base, 32) - windowH / 2,
                Math.max(dp(base, 4), screenH - windowH - dp(base, 4))));
        View bubbleBody = bubbleScroll != null ? bubbleScroll : detailBubble;
        boolean childrenOk = dockSide.equals(bubbleChildrenDockSide)
                && bubbleBody.getParent() == bubbleRoot
                && bubbleArrow.getParent() == bubbleRoot
                && bubbleBody.getLayoutParams() != null
                && bubbleBody.getLayoutParams().width == bubbleContentW
                && bubbleBody.getLayoutParams().height == bubbleH
                && bubbleArrow.getLayoutParams() != null
                && bubbleArrow.getLayoutParams().width == dp(base, 22);
        boolean unchanged = bubbleParams.x == newX
                && bubbleParams.y == newY
                && bubbleParams.width == bubbleW
                && bubbleParams.height == windowH
                && bubbleParams.gravity
                        == (Gravity.TOP | Gravity.START)
                && childrenOk;
        if (unchanged && !force) {
            // Hình học đã đúng ở lượt GONE->VISIBLE/dock đổi:
            // đóng băng từ đây, các lượt sau chỉ invalidate.
            bubbleFrozenDockSide = dockSide;
            bubbleRoot.invalidate();
            detailBubble.invalidate();
            return;
        }
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = newX;
        bubbleParams.y = newY;
        bubbleParams.width = bubbleW;
        bubbleParams.height = windowH;
        // Thứ tự con chỉ đổi khi dock đổi phía; LayoutParams con
        // chỉ đặt lại khi kích thước thật sự đổi (hoặc force sửa).
        if (!dockSide.equals(bubbleChildrenDockSide)
                || bubbleBody.getParent() != bubbleRoot
                || bubbleArrow.getParent() != bubbleRoot) {
            LinearLayout.LayoutParams bubbleLp =
                    new LinearLayout.LayoutParams(bubbleContentW, bubbleH);
            LinearLayout.LayoutParams arrowLp =
                    new LinearLayout.LayoutParams(dp(base, 22),
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            bubbleRoot.removeAllViews();
            if ("right".equals(dockSide)) {
                bubbleRoot.addView(bubbleBody, bubbleLp);
                bubbleRoot.addView(bubbleArrow, arrowLp);
            } else {
                bubbleRoot.addView(bubbleArrow, arrowLp);
                bubbleRoot.addView(bubbleBody, bubbleLp);
            }
            bubbleChildrenDockSide = dockSide;
        } else if (!childrenOk || force) {
            bubbleBody.setLayoutParams(new LinearLayout.LayoutParams(
                    bubbleContentW, bubbleH));
            bubbleArrow.setLayoutParams(new LinearLayout.LayoutParams(
                    dp(base, 22),
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        if (bubbleRoot.isAttachedToWindow()) {
            try {
                wm.updateViewLayout(bubbleRoot, bubbleParams);
                lastBubbleAttachError = "";
            } catch (Exception e) {
                lastBubbleAttachError = "position_updateViewLayout:"
                        + e.getClass().getSimpleName() + ":"
                        + e.getMessage();
            }
        }
        // Lượt resize duy nhất của lần hiện này (GONE->VISIBLE
        // hoặc dock đổi) xong: đóng băng hình học tới khi ẩn.
        bubbleFrozenDockSide = dockSide;
        bubbleRoot.requestLayout();
        bubbleRoot.invalidate();
        final android.widget.ScrollView scroll = bubbleScroll;
        if (scroll != null) {
            final boolean overflow = naturalH > bubbleH;
            scroll.post(() -> {
                if (bubbleScroll != scroll) return;
                if (overflow) scroll.fullScroll(View.FOCUS_DOWN);
                else scroll.scrollTo(0, 0);
            });
        }
    }
    /** Suy pha Lead/hệ thống từ tiêu đề khi Lead chưa gửi agentVi riêng. */
    private static String inferPhaseAgent(String title, String s) {
        String t = title == null ? "" : title.toLowerCase(java.util.Locale.ROOT);
        if (t.contains("nghiên cứu") || t.contains("research")) return "Nghiên cứu";
        if (t.contains("debug") || t.contains("rà lỗi")) return "Debug";
        if (t.contains("build") || t.contains("đóng gói")) return "Build";
        if (t.contains("giao diện") || t.contains(" ui") || t.startsWith("ui")) return "UI";
        if (t.contains("code") || t.contains("sửa") || t.contains("viết")) return "Code";
        if ("waiting_lead".equals(s) || t.contains("chờ")) return "Chờ";
        return "Lead";
    }
    /** Trạng thái thao tác thật trên điện thoại (icon chính đổi glyph). */
    private static boolean isPhoneOpState(String s) {
        // verifying là thao tác máy nhất quán mọi nơi (icon/bubble/journal).
        return "executing".equals(s) || "waiting_app".equals(s)
                || "verifying".equals(s)
                || "capturing_lead".equals(s) || "helper_on".equals(s)
                || "helper_off".equals(s);
    }
    private static String phoneOpGlyph(String label) {
        String t = label == null ? "" : label.toLowerCase(java.util.Locale.ROOT);
        if (t.contains("vuốt")) return "swipe";
        if (t.contains("nhập") || t.contains("gõ") || t.contains("type")) return "type";
        if (t.contains("mở app") || t.contains("open")) return "open";
        if (t.contains("cài") || t.contains("install")) return "install";
        if (t.contains("kiểm chứng") || t.contains("xác minh")) return "verify";
        if (t.contains("helper") || t.contains("phụ trợ") || t.contains("cận root")) {
            if (t.contains("tắt") || t.contains("đóng băng")) return "helper_off";
            if (t.contains("bật") || t.contains("khôi phục")
                    || t.contains("nối lại")) return "helper_on";
            return "helper";
        }
        if (t.contains("chụp") || t.contains("đọc màn hình") || t.contains("vlm")) return "capture";
        if (t.contains("chạm") || t.contains("tap")) return "tap";
        return "generic";
    }
    /** Chuẩn icon (Hào chốt 29/12/2026, thắng cụm hai icon): chỉ MỘT
     *  icon chính Minimal Ring. Thao tác máy: glyph thao tác ở tâm +
     *  vòng % tổng quát Lead. Không thao tác máy: %/giây pha Lead.
     *  Không chữ cái agent, không cửa sổ phụ. */
    private static void refreshSingleIcon() {
        if (orbView != null) orbView.invalidate();
        if (statusOrb != null) statusOrb.invalidate();
        if (circle != null) {
            String label = phoneOpActive && !phoneOpLabel.isEmpty()
                    ? smallOpAgent + " đang thao tác: " + phoneOpLabel
                    : labelFor(state);
            circle.setContentDescription(label);
        }
    }
    /** Agent nào đang làm: hiện rõ trong hộp thoại theo sự kiện thật. */
    private static String agentViForState(String s) {
        if ("waiting_lead".equals(s) || "lead_creating".equals(s)
                || "transferring_playbook".equals(s)) return "Lead";
        if ("helper_on".equals(s) || "helper_off".equals(s)) return "Helper";
        if ("needs_confirmation".equals(s)) return "Chờ Hào";
        if ("capturing_lead".equals(s)) return "Aegis → Lead";
        return "Aegis";
    }
    private static String agentVi(String s) {
        // Chỉ event đúng pha hệ thống mới mang agent pha đó; helper/
        // executing chèn vào ghi Helper/Aegis, không gán Debug/Build.
        if (systemPhaseActive && !systemPhaseAgent.isEmpty()
                && s != null && s.equals(systemPhaseState))
            return systemPhaseAgent;
        if ("waiting_lead".equals(s) || "lead_creating".equals(s)
                || "transferring_playbook".equals(s)) return "Lead";
        if ("helper_on".equals(s) || "helper_off".equals(s)) return "Helper";
        if ("needs_confirmation".equals(s)) return "Chờ Hào";
        if ("capturing_lead".equals(s)) return "Aegis → Lead";
        return "Aegis";
    }
    private static String metaText(long elapsedMs) { return metaText(elapsedMs, false); }
    /** compact=true cho hộp thoại: một dòng rút gọn, không tràn 2 dòng. */
    private static String metaText(long elapsedMs, boolean compact) {
        StringBuilder b = new StringBuilder();
        // Chỉ %/bước thao tác máy; pha hệ thống Lead không hiện %.
        if (AegisLogic.showStepPercent(systemPhaseActive,
                phoneOpActive, executionStepTotal)) {
            if (compact) {
                b.append("Bước ").append(executionStepCurrent).append("/")
                 .append(executionStepTotal).append(" · ")
                 .append(AegisLogic.progressPercent(completedSteps, executionStepTotal, executionSubCurrent, executionSubTotal)).append("%");
            } else {
                b.append("Bước ").append(executionStepCurrent).append("/")
                 .append(executionStepTotal).append(" · đã kiểm chứng ")
                 .append(completedSteps).append("/").append(executionStepTotal)
                 .append(" · ").append(AegisLogic.progressPercent(completedSteps, executionStepTotal, executionSubCurrent, executionSubTotal)).append("%");
            }
        } else if (!systemPhaseActive
                && (executionStepCurrent > 0 || completedSteps > 0)) {
            // Chưa biết tổng bước: hiện bước thật + giây, không bịa %.
            b.append("Bước ").append(Math.max(executionStepCurrent, completedSteps));
            if (completedSteps > 0)
                b.append(" · đã kiểm chứng ").append(completedSteps);
        }
        // Không bỏ waitFor/lỗi để rút gọn: bubble wrap tự cao, giữ đủ
        // bước/%/giây/chờ/lỗi.
        if (!waitForLabel.isEmpty()) {
            if (b.length() > 0) b.append(" · ");
            b.append(waitForLabel);
        }
        if (isAnimatedState(state) || phoneOpActive) {
            // Mọi pha animated (kể cả processing chưa có bước) đều có
            // giây tăng; helper chèn trên terminal cũng vậy.
            if (b.length() > 0) b.append(" · ");
            if (compact) {
                // NBSP trước s: giây không bị wrap tách số khỏi đơn vị.
                b.append(Math.max(0, elapsedMs) / 1000).append("\u00A0s");
                if (requestStartedMs > 0)
                    b.append("/").append((System.currentTimeMillis() - requestStartedMs) / 1000).append("\u00A0s");
            } else {
                b.append("pha ").append(elapsedMs / 1000).append(" giây");
                if (requestStartedMs > 0) {
                    b.append(" · tổng ").append((System.currentTimeMillis() - requestStartedMs) / 1000)
                     .append(" giây");
                }
            }
        }
        if (!errorLabel.isEmpty()) {
            if (b.length() > 0) b.append(" · ");
            b.append(AegisLogic.friendlyErrorVi(errorLabel));
        }
        return b.toString();
    }
    private static void updateStatusCard(long elapsedMs) {
        if (statusCard == null || status == null) return;
        int color = stateColor(state);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(26, Color.red(color), Color.green(color), Color.blue(color)));
        bg.setCornerRadius(20 * statusCard.getResources().getDisplayMetrics().density);
        bg.setStroke(Math.max(1, (int)(statusCard.getResources().getDisplayMetrics().density)),
                Color.argb(110, Color.red(color), Color.green(color), Color.blue(color)));
        statusCard.setBackground(bg);
        status.setText(stateLabel);
        if (statusOrb != null) statusOrb.invalidate();
        if (statusElapsed != null) {
            String meta = metaText(elapsedMs);
            String baseDetail = systemPhaseActive && !smallOpLabel.isEmpty()
                    ? smallOpLabel + (detailLabel.isEmpty() ? "" : " · " + detailLabel)
                    : detailLabel;
            String detail = baseDetail.isEmpty() ? meta
                    : meta.isEmpty() ? baseDetail : baseDetail + " · " + meta;
            statusElapsed.setText(detail);
            statusElapsed.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
        }
        updateJournal();
    }
    private static void stylePanelTabs(Context base) {
        if (journalTab == null || helperTab == null) return;
        for (Button tab : new Button[]{journalTab, helperTab}) {
            boolean active = (tab == journalTab && "journal".equals(panelPage))
                    || (tab == helperTab && "helper".equals(panelPage));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(active ? Color.argb(52, 56, 189, 248) : Color.argb(18, 148, 197, 255));
            bg.setCornerRadius(dp(base, 999));
            bg.setStroke(Math.max(1, dp(base,1)),
                    active ? Color.argb(190, 56, 189, 248) : Color.argb(52, 148, 197, 255));
            tab.setBackground(bg);
            tab.setTextColor(active ? Color.rgb(224,242,254) : Color.rgb(148,163,184));
            tab.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (journalScroll != null) journalScroll.setVisibility(
                "journal".equals(panelPage) ? View.VISIBLE : View.GONE);
        if (helperScroll != null) helperScroll.setVisibility(
                "helper".equals(panelPage) ? View.VISIBLE : View.GONE);
    }
    private static void showPanelPage(Context base, String page) {
        panelPage = "helper".equals(page) ? "helper" : "journal";
        stylePanelTabs(base);
        if ("helper".equals(panelPage)) refreshHelperPanel();
        else { updateJournal(); scrollJournalToLatestOnOpen(); }
    }
    private static void refreshHelperPanel() {
        Context ctx = appContext;
        if (ctx == null || helperView == null) return;
        new Thread(() -> {
            try {
                // Đủ 14 dòng checklist khớp MainActivity: cùng
                // nguồn BootstrapManager.status().components +
                // reconcile trước khi đọc, luôn trạng thái thật.
                // Không dùng HelperStatus.snapshot (chỉ 8 dòng).
                BootstrapManager.reconcileChecklist(ctx);
                org.json.JSONArray rows = BootstrapManager.status(ctx)
                        .optJSONArray("components");
                if (rows == null) rows = new org.json.JSONArray();
                StringBuilder b = new StringBuilder();
                b.append("Helper / tác vụ (").append(rows.length())
                 .append(" dòng)");
                for (int i = 0; i < rows.length(); i++) {
                    org.json.JSONObject r = rows.getJSONObject(i);
                    b.append("\n● ").append(r.optString("labelVi"))
                     .append(" — ")
                     .append(helperStateVi(r.optString("state")))
                     .append("\n    ").append(
                             AegisLogic.friendlyErrorVi(
                                     r.optString("detailVi")));
                }
                helperPanelRows = rows;
                helperPanelText = b.toString();
                helperPanelUpdatedAtMs = System.currentTimeMillis();
            } catch (Exception e) {
                helperPanelText = "Chưa đọc được trạng thái helper, "
                        + "chi tiết đã ghi lại để kiểm tra";
                helperPanelUpdatedAtMs = System.currentTimeMillis();
            }
            main.post(() -> {
                if (helperView != null) helperView.setText(helperPanelText);
                renderHelperCards();
            });
        }, "helper-panel-status").start();
    }
    /** Nhãn trạng thái checklist khớp MainActivity.powerRow. */
    private static String helperStateVi(String state) {
        if ("waiting".equals(state)) return "Chờ";
        if ("starting".equals(state)) return "Đang bật";
        if ("ready".equals(state) || "on".equals(state)) return "Đã bật";
        if ("stopping".equals(state)) return "Đang tắt";
        if ("off".equals(state)) return "Đã tắt";
        if ("not_needed".equals(state)) return "Chờ nhu cầu";
        if ("suspended_bank".equals(state)) return "Đã tắt · ngân hàng";
        if ("blocked".equals(state)) return "Kẹt";
        if ("degraded".equals(state)) return "Chưa kiểm chứng";
        if ("error".equals(state)) return "Lỗi";
        if ("frozen".equals(state)) return "Đóng băng";
        return state == null || state.isEmpty() ? "Chưa kiểm chứng" : state;
    }
    private static int helperStateColor(String state) {
        if ("ready".equals(state) || "on".equals(state)
                || "suspended_bank".equals(state))
            return Color.rgb(34,197,94);
        if ("starting".equals(state) || "stopping".equals(state))
            return Color.rgb(56,189,248);
        if ("frozen".equals(state)) return Color.rgb(125,211,252);
        if ("waiting".equals(state) || "degraded".equals(state))
            return Color.rgb(245,158,11);
        if ("blocked".equals(state) || "error".equals(state))
            return Color.rgb(248,113,113);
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
        if ("accessibility".equals(id)) return "♿";
        if ("floating".equals(id)) return "◎";
        if ("relay".equals(id)) return "⇅";
        if ("llm".equals(id)) return "✦";
        if ("rotation".equals(id)) return "⟳";
        if ("bank_clean".equals(id)) return "⛨";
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
        TextView helperHeader = new TextView(base);
        helperHeader.setText("Helper / tác vụ (" + rows.length()
                + " dòng) · trạng thái thật");
        helperHeader.setTextColor(Color.rgb(148,163,184));
        helperHeader.setTextSize(12);
        helperHeader.setTypeface(Typeface.DEFAULT_BOLD);
        helperHeader.setEllipsize(null);
        helperHeader.setPadding(dp(base,8), dp(base,6), dp(base,8), dp(base,2));
        helperList.addView(helperHeader, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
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
            if (stateVi.isEmpty()) stateVi = helperStateVi(state);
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
            String detailVi = AegisLogic.friendlyErrorVi(
                    r.optString("detailVi"));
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
            // Checklist 14 dòng không có durationVi: ẩn cột rỗng,
            // không chiếm 64dp làm chữ chính bị hẹp/cắt.
            duration.setVisibility(r.optString("durationVi").isEmpty()
                    ? View.GONE : View.VISIBLE);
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
                    String[] pages = {"journal", "helper"};
                    int cur = "helper".equals(panelPage) ? 1 : 0;
                    int next = dx < 0 ? Math.min(1, cur + 1)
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
            // Thứ tự seq thật + gom trùng liên tiếp (AegisLogic.
            // journalDisplay): render/async/load không đảo mở app
            // -> kiểm chứng; heartbeat trùng hiện một dòng ×N với
            // giờ/detail mới nhất, lỗi/đổi pha không bị gom.
            java.util.List<org.json.JSONObject> raw =
                    new java.util.ArrayList<>(eventHistory);
            java.util.List<AegisLogic.JournalEntry> entries =
                    new java.util.ArrayList<>();
            for (int i = 0; i < raw.size(); i++) {
                org.json.JSONObject r = raw.get(i);
                entries.add(new AegisLogic.JournalEntry(i,
                        r.optLong("seq"), r.optLong("atMs"),
                        r.optString("agentVi"), r.optString("state"),
                        r.optString("titleVi"), r.optString("errorVi"),
                        r.optInt("stepCurrent"), r.optInt("stepTotal"),
                        r.optInt("completedSteps")));
            }
            java.util.List<AegisLogic.JournalEntry> display =
                    AegisLogic.journalDisplay(entries);
            int start = Math.max(0, display.size()
                    - Math.max(1, maxEntries));
            for (int di = start; di < display.size(); di++) {
                AegisLogic.JournalEntry je = display.get(di);
                org.json.JSONObject e = raw.get(je.lastIndex);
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
                 .append(fmt.format(new java.util.Date(je.lastAtMs)))
                 .append(" · ").append(agent)
                 .append(" · ").append(title0);
                int total = e.optInt("stepTotal");
                if (total > 0) b.append(" · bước ").append(e.optInt("stepCurrent"))
                    .append("/").append(total)
                    .append(" · ").append(Math.max(0, e.optInt("percent"))).append("%");
                if (je.repeat > 1) b.append(" · ×").append(je.repeat);
                // Journal panel là mặt người dùng: mã thô map thân
                // thiện, bản thô giữ trong eventHistory/status.
                String err = AegisLogic.friendlyErrorVi(
                        e.optString("errorVi"));
                if (!err.isEmpty()) b.append(" · lỗi: ").append(err);
                String det = AegisLogic.friendlyErrorVi(
                        e.optString("detailVi"));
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
    /** Mở panel lần đầu/mở lại/chuyển về tab Nhật ký: cuộn sẵn
     *  tới dòng mới nhất (Hào báo 0.9.118: lần đầu hiện dòng cũ
     *  nhất vì updateJournal text không đổi thì return sớm và
     *  expand không cuộn). Đang xem lịch sử (chạm/fling/vuốt lên
     *  chưa thả đủ 5 giây) thì giữ vị trí; thả đủ 5 giây tự về
     *  mới nhất như quy tắc thường. Cuộn sau layout (post lồng
     *  post): panel vừa VISIBLE chưa đo chiều cao, fullScroll
     *  ngay có thể về 0. Kiểm lại gate lúc post chạy. */
    private static void scrollJournalToLatestOnOpen() {
        if (!expanded || !"journal".equals(panelPage)
                || journalScroll == null || journalView == null)
            return;
        if (!AegisLogic.journalScrollToLatestOnOpen(
                journalUserTouching, journalReleasedAtMs,
                journalLastScrollChangeAtMs,
                System.currentTimeMillis(), journalScrolledAway,
                journalFlingActive)) return;
        final android.widget.ScrollView jScroll = journalScroll;
        jScroll.post(() -> {
            if (journalScroll != jScroll || !expanded
                    || !"journal".equals(panelPage)) return;
            if (!AegisLogic.journalScrollToLatestOnOpen(
                    journalUserTouching, journalReleasedAtMs,
                    journalLastScrollChangeAtMs,
                    System.currentTimeMillis(), journalScrolledAway,
                    journalFlingActive)) return;
            journalScrolledAway = false;
            journalFlingActive = false;
            journalReleasedAtMs = 0;
            jScroll.fullScroll(View.FOCUS_DOWN);
            // Layout lượt hai (panel/compact/keyboard adjust) có
            // thể đổi chiều cao khung sau post đầu: cuộn lại một
            // nhịp nữa nếu vẫn không bị người dùng giữ lịch sử.
            jScroll.post(() -> {
                if (journalScroll != jScroll || !expanded
                        || !"journal".equals(panelPage)
                        || journalUserTouching || journalFlingActive
                        || journalScrolledAway) return;
                jScroll.fullScroll(View.FOCUS_DOWN);
            });
        });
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
        if (choiceRow == null || index < 0) return null;
        int seen = 0;
        for (int i = 0; i < choiceRow.getChildCount(); i++) {
            View row = choiceRow.getChildAt(i);
            if (row instanceof LinearLayout) {
                LinearLayout ll = (LinearLayout) row;
                for (int j = 0; j < ll.getChildCount(); j++) {
                    if (seen == index) return ll.getChildAt(j);
                    seen++;
                }
            } else {
                if (seen == index) return row;
                seen++;
            }
        }
        return null;
    }
    private static void updateConfirmVisibility() {
        org.json.JSONObject pendingConfirm = appContext == null ? null
                : PlaybookEngine.pendingConfirmJson(appContext);
        boolean needsConfirm = "needs_confirmation".equals(state);
        // Panel thu gọn: confirm text/nút không hiện (bounds [-1]);
        // needs_confirmation tự mở panel, Hào thu gọn là ẩn thật.
        boolean showText = AegisLogic.confirmTextShows(expanded,
                needsConfirm) && confirmScroll != null;
        org.json.JSONObject card = appContext == null ? null
                : ConfirmCardQueue.pending(appContext);
        // Thẻ lựa chọn là thẻ xác nhận duy nhất lúc đó: ẩn hẳn
        // Xác nhận/Hủy, không nút thừa chồng dưới thẻ.
        boolean showConfirm = card == null
                && AegisLogic.confirmButtonShows(expanded,
                needsConfirm, pendingConfirm != null);
        boolean showCancel = expanded && card == null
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
        // Thẻ lựa chọn chờ Hào: chọn xong ghi bền + báo Lead qua
        // status, không tự làm trước. card đã đọc ở đầu method.
        if (choiceRow != null) {
            String cid = card == null ? "" : card.optString("id");
            if (!cid.equals(choiceCardId)) {
                choiceCardId = cid;
                choiceRow.removeAllViews();
                if (card != null && appContext != null) {
                    org.json.JSONArray ch = card.optJSONArray("choices");
                    // 1 nút trọn hàng, 2 nút 50/50 một hàng, nhiều
                    // hơn xếp hàng đôi (lẻ cuối trọn hàng), cao 48dp.
                    LinearLayout choiceLine = null;
                    if (ch != null) for (int i = 0; i < ch.length(); i++) {
                        if (i % 2 == 0) {
                            choiceLine = new LinearLayout(appContext);
                            choiceLine.setOrientation(LinearLayout.HORIZONTAL);
                            LinearLayout.LayoutParams lineLp =
                                    new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT);
                            lineLp.topMargin = dp(appContext, 6);
                            choiceRow.addView(choiceLine, lineLp);
                        }
                        final String choice = ch.optString(i);
                        Button b = new Button(appContext);
                        b.setAllCaps(false);
                        b.setText(choice);
                        b.setContentDescription("choice-" + choice);
                        b.setTextSize(15);
                        b.setTypeface(Typeface.DEFAULT_BOLD);
                        b.setTextColor(Color.rgb(241, 245, 249));
                        b.setSingleLine(false);
                        b.setEllipsize(null);
                        b.setMinWidth(0);
                        b.setPadding(dp(appContext, 8), 0,
                                dp(appContext, 8), 0);
                        GradientDrawable choiceBg = new GradientDrawable();
                        choiceBg.setColor(Color.rgb(30, 41, 59));
                        choiceBg.setCornerRadius(dp(appContext, 14));
                        choiceBg.setStroke(Math.max(1, dp(appContext, 1)),
                                Color.argb(170, 56, 189, 248));
                        b.setBackground(choiceBg);
                        b.setMinHeight(dp(appContext, 48));
                        b.setOnClickListener(v -> {
                            try { ConfirmCardQueue.choose(appContext, cid, choice); }
                            catch (Throwable ignored) {}
                            choiceCardId = "";
                            updateConfirmVisibility();
                        });
                        boolean pair = ch.length() > 1
                                && !(i == ch.length() - 1 && i % 2 == 0);
                        LinearLayout.LayoutParams blp = pair
                                ? new LinearLayout.LayoutParams(0,
                                        dp(appContext, 48), 1f)
                                : new LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        dp(appContext, 48));
                        if (pair && i % 2 == 0)
                            blp.rightMargin = dp(appContext, 4);
                        if (pair && i % 2 == 1)
                            blp.leftMargin = dp(appContext, 4);
                        choiceLine.addView(b, blp);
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
    /** Gỡ một cửa sổ mồ côi; gỡ không hết thì ẩn hẳn (GONE+alpha 0)
     *  để màn hình chỉ còn một icon/bubble, caller giữ tham chiếu
     *  quét tiếp tới khi thật sự detached. */
    private static void sweepOrphan(View orphan) {
        if (orphan == null) return;
        try {
            orphan.setVisibility(View.GONE);
            orphan.setAlpha(0f);
        } catch (Throwable ignored) {}
        try {
            WindowManager ow = (WindowManager) orphan.getContext()
                    .getSystemService(Context.WINDOW_SERVICE);
            if (ow != null) ow.removeViewImmediate(orphan);
        } catch (Throwable ignored) {}
        if (orphan.isAttachedToWindow())
            lastAttachError = "orphan_hidden_single_icon_guard";
    }
    private static void attach(Context ctx) {
        appContext = ctx.getApplicationContext();
        if (root != null || !LocalAgent.enabled) return;
        // Một icon chính duy nhất: quét root/bubble mồ côi trước;
        // gỡ không hết thì ẩn hẳn và GIỮ tham chiếu quét tiếp ở
        // attach/ensure sau, không null bỏ cửa sổ cũ tự hiện lại.
        sweepOrphan(orphanRoot);
        if (orphanRoot != null && !orphanRoot.isAttachedToWindow())
            orphanRoot = null;
        sweepOrphan(orphanBubbleRoot);
        if (orphanBubbleRoot != null
                && !orphanBubbleRoot.isAttachedToWindow())
            orphanBubbleRoot = null;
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
        // đè): một bubble duy nhất, gỡ không hết giữ orphan quét tiếp.
        if (bubbleRoot != null) {
            sweepOrphan(bubbleRoot);
            if (bubbleRoot.isAttachedToWindow())
                orphanBubbleRoot = bubbleRoot;
            bubbleRoot = null; bubbleParams = null; bubbleChildrenDockSide = ""; bubbleFrozenDockSide = "";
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
        detailBubble.setPadding(dp(base,12), dp(base,10), dp(base,12), dp(base,10));
        detailBubble.setVisibility(View.GONE);
        detailTitle = new TextView(base);
        detailTitle.setTextColor(Color.rgb(241,245,249)); detailTitle.setTextSize(13);
        detailTitle.setTypeface(Typeface.DEFAULT_BOLD); detailTitle.setEllipsize(null);
        detailBubble.addView(detailTitle);
        detailStale = new TextView(base);
        detailStale.setTextColor(Color.rgb(251,191,36));
        detailStale.setTextSize(12);
        detailStale.setTypeface(Typeface.DEFAULT_BOLD);
        detailStale.setEllipsize(null);
        detailStale.setPadding(dp(base,8), dp(base,6), dp(base,8), dp(base,6));
        detailStale.setVisibility(View.GONE);
        LinearLayout.LayoutParams staleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        staleLp.topMargin = dp(base,6);
        detailBubble.addView(detailStale, staleLp);
        detailText = new TextView(base);
        detailText.setTextColor(Color.rgb(241,245,249)); detailText.setTextSize(12);
        detailText.setEllipsize(null);
        detailText.setLineSpacing(dp(base,2), 1.15f);
        detailText.setPadding(dp(base,8), dp(base,6), dp(base,8), dp(base,6));
        LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        nowLp.topMargin = dp(base,6);
        detailBubble.addView(detailText, nowLp);
        detailNext = new TextView(base);
        detailNext.setTextColor(Color.rgb(148,163,184)); detailNext.setTextSize(12);
        detailNext.setEllipsize(null);
        detailNext.setLineSpacing(dp(base,2), 1.15f);
        detailNext.setPadding(dp(base,8), dp(base,6), dp(base,8), dp(base,6));
        detailNext.setVisibility(View.GONE);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        nextLp.topMargin = dp(base,6);
        detailBubble.addView(detailNext, nextLp);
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
        bubbleRoot.addOnAttachStateChangeListener(
                new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) {
                        if (bubbleRoot == v) {
                            bubbleAttachPendingSinceMs = 0;
                            lastBubbleAttachError = "";
                        }
                    }
                    @Override public void onViewDetachedFromWindow(View v) {}
                });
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
        input.setHint("Nhập yêu cầu của bạn");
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
        // Hai trang: Nhật ký | Helper, vuốt ngang hoặc chạm tab;
        // xem được lúc AI đang thao tác máy. Không Danh sách AI.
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
        for (Button tab : new Button[]{journalTab, helperTab}) {
            tab.setMinWidth(0);
            tab.setSingleLine(true);
            tab.setPadding(dp(base, 4), 0, dp(base, 4), 0);
        }
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0, dp(base,48), 1f);
        tabLp.rightMargin = dp(base,8);
        pageTabs.addView(journalTab, tabLp);
        pageTabs.addView(helperTab,
                new LinearLayout.LayoutParams(0, dp(base,48), 1f));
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
        attachPendingSinceMs = System.currentTimeMillis();
        container.addOnAttachStateChangeListener(
                new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) {
                        if (root == v) attachPendingSinceMs = 0;
                    }
                    @Override public void onViewDetachedFromWindow(View v) {}
                });
        try {
            container.setVisibility(View.VISIBLE);
            container.setAlpha(1f);
            wm.addView(container, params);
            boolean bubbleAdded = false;
            try {
                bubbleAttachPendingSinceMs = System.currentTimeMillis();
                wm.addView(bubbleRoot, bubbleParams);
                bubbleAdded = true;
                lastBubbleAttachError = "";
            } catch (Exception e) {
                // Không nuốt lỗi bubble: status/audit thấy ngay,
                // ensureVisible probe re-add + gia hạn cửa sổ.
                lastBubbleAttachError = "attach_addView:"
                        + e.getClass().getSimpleName() + ":"
                        + e.getMessage();
                if (appContext != null) AppState.audit(appContext,
                        "BUBBLE_ATTACH_FAILED", lastBubbleAttachError);
            }
            refreshSingleIcon();
            // Detach/attach cắt ngang ý định hiện (đổi owner):
            // gia hạn trọn cửa sổ + hẹn self-heal, không để bubble
            // hết hạn trong lúc gắn lại. Quá 10 giây không hồi sinh.
            if (bubbleAdded && bubbleDetachIntentRecent(
                    System.currentTimeMillis())) {
                extendBubbleWindow();
                scheduleBubbleSelfHeal(bubbleIntentId);
            } else if (!bubbleAdded) {
                // Giữ detach-intent cho ensure probe re-add kịp
                // trong 10 giây; root đã gắn nên probe chạy được.
                main.post(FloatingButton::probeBubbleWindow);
            } else {
                bubbleDetachIntentAtMs = 0;
            }
            // Reattach giữa cửa sổ bubble đang hiện (vd đổi owner
            // Trợ năng lúc done giữ): bubbleRoot/detailBubble mới
            // mặc định GONE, phải khôi phục đúng trạng thái đang
            // hiện theo bubbleShownAtMs/bubbleAutoHidden hiện tại,
            // không reset đồng hồ giữ. updateDetailBubble tự ẩn
            // nếu đã quá cửa sổ/idle/panel mở.
            main.post(FloatingButton::updateDetailBubble);
            attachCount++; attachCounted = true;
            lastAttachError = "";
            AppState.audit(ctx, "FLOATING_ON", "type=" + overlayType);
        } catch (Throwable e) {
            // AddView lỗi giữa chừng: gỡ container/bubble đã gắn một
            // phần, không để cửa sổ mồ côi thành icon thứ hai/crash.
            sweepOrphan(container);
            sweepOrphan(bubbleRoot);
            if (container.isAttachedToWindow()) orphanRoot = container;
            if (bubbleRoot != null && bubbleRoot.isAttachedToWindow())
                orphanBubbleRoot = bubbleRoot;
            attachPendingSinceMs = 0;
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
        if ("helper".equals(panelPage)) refreshHelperPanel();
        else { updateJournal(); scrollJournalToLatestOnOpen(); }
        main.removeCallbacks(helperPanelRefresh);
        main.postDelayed(helperPanelRefresh, 2000);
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
        // Đang có ý định hiện bubble mà detach cắt ngang: nhớ mốc
        // để attach/ensure gia hạn cửa sổ (tối đa 10 giây), thay
        // vì bubbleShownAtMs cũ hết hạn trong lúc gắn lại.
        if (bubbleIntentVisible(System.currentTimeMillis()))
            bubbleDetachIntentAtMs = System.currentTimeMillis();
        bubbleAttachPendingSinceMs = 0;
        if (root == null) {
            // Bubble mồ côi (root đã null nhưng cửa sổ bubble còn):
            // gỡ luôn, không để hộp thoại cũ chồng sau bubble mới.
            if (bubbleRoot != null) {
                sweepOrphan(bubbleRoot);
                if (bubbleRoot.isAttachedToWindow())
                    orphanBubbleRoot = bubbleRoot;
                bubbleRoot = null; bubbleParams = null; bubbleChildrenDockSide = ""; bubbleFrozenDockSide = "";
                detailBubble = null; bubbleScroll = null;
            }
            // Root đã null nhưng view con còn stale: null CẢ HAI nút
            // confirm/cancel + trạng thái mở, không bounds stale.
            confirmButton = null; cancelButton = null;
            confirmText = null; confirmScroll = null;
            actionRow = null; panel = null; expanded = false;
            cancelDesiredVisible = false; confirmInFlightId = "";
            if (attachCounted) { detachCount++; attachCounted = false; }
            return;
        }
        Context base = root.getContext();
        WindowManager wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        if (bubbleRoot != null) {
            sweepOrphan(bubbleRoot);
            if (bubbleRoot.isAttachedToWindow())
                orphanBubbleRoot = bubbleRoot;
        }
        attachPendingSinceMs = 0;
        // Detach/gắn lại icon không xóa chủ lane đang chạy; deadline của
        // từng token vẫn tự gỡ đúng chủ, gắn lại hiện đúng cờ còn lại.
        // Bounds/gap/side reset [-1]/-1/none, không stale sau detach.
        try { root.setVisibility(View.GONE); root.setAlpha(0f); }
        catch (Throwable ignored) {}
        try { if (wm != null) wm.removeViewImmediate(root); }
        catch (Throwable ignored) {}
        // Đếm detach một lần cho mỗi attach kể cả khi hệ thống đã gỡ
        // overlay trước (removeViewImmediate ném lỗi): attach-detach
        // phản ánh số icon đang gắn, không tích lũy giả.
        if (attachCounted) { detachCount++; attachCounted = false; }
        if (root.isAttachedToWindow()) {
            // Gỡ không hết: giữ mồ côi để attach sau gỡ tiếp, tuyệt
            // đối không null rồi tạo icon thứ hai chồng lên.
            orphanRoot = root;
            AppState.audit(appContext, "FLOATING_ORPHAN",
                    "detach_still_attached_single_icon_guard");
        }
        bubbleGeneration++;
        if (pendingSingleTap != null) { main.removeCallbacks(pendingSingleTap); pendingSingleTap = null; }
        root = null; attachOwner = null; circle = null; idleButton = null; cancelButton = null; confirmButton = null; actionRow = null; cancelDesiredVisible = false; cancelVisibilityGeneration++; badge = null; panel = null; input = null; status = null; statusCard = null; journalView = null; journalScroll = null; helperView = null; helperList = null; helperScroll = null; confirmText = null; confirmScroll = null; panelTitle = null; confirmInFlightId = ""; panelPageFrame = null; pageTabs = null; journalTab = null; helperTab = null; statusIcon = null; orbView = null; statusOrb = null; statusElapsed = null; iconView = null; detailBubble = null; bubbleScroll = null; bubbleRoot = null; topRowView = null; panelDivider = null; inputRowView = null; bubbleParams = null; bubbleArrow = null; bubbleFrozenDockSide = ""; bubbleChildrenDockSide = ""; detailTitle = null; detailText = null; detailNext = null; detailStale = null; detailMeta = null; main.removeCallbacks(heartbeat);
        expanded = false;
        journalUserTouching = false;
        journalScrolledAway = false;
        journalFlingActive = false;
        journalReleasedAtMs = 0;
        journalLastScrollChangeAtMs = 0;
    }


    /** Thanh slide AFK: kéo thumb trăng quá 80% mới kích hoạt. */
    private static final class AfkSlideView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable onActivate;
        private float progress = 0f, displayProgress = 0f, downX = 0f;
        private float dragStartProgress = 0f;
        private boolean dragging = false, fired = false;
        private android.animation.ValueAnimator settleAnimator;
        AfkSlideView(Context c, Runnable onActivate) {
            super(c); this.onActivate = onActivate; setWillNotDraw(false);
            setClickable(true); setFocusable(true);
        }
        void reset() {
            if (settleAnimator != null) settleAnimator.cancel();
            progress = 0f; displayProgress = 0f;
            dragging = false; fired = false; invalidate();
        }
        /** Thả sớm: thumb trượt mượt về 0 (ease-out), không nhảy
         *  cứng; ngưỡng bật vẫn đúng 80% ở onTouchEvent. */
        private void settleTo(float target) {
            if (settleAnimator != null) settleAnimator.cancel();
            settleAnimator = android.animation.ValueAnimator
                    .ofFloat(displayProgress, target);
            settleAnimator.setDuration(260);
            settleAnimator.setInterpolator(
                    new android.view.animation.DecelerateInterpolator(1.6f));
            settleAnimator.addUpdateListener(a -> {
                displayProgress = (float) a.getAnimatedValue();
                invalidate();
            });
            settleAnimator.start();
        }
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
                    if (e.getX() <= getHeight() * 1.2f) {
                        if (settleAnimator != null) settleAnimator.cancel();
                        dragging = true; fired = false; downX = e.getX();
                        progress = displayProgress;
                        dragStartProgress = displayProgress;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) return false;
                    // Kéo trực tiếp: display bám tay 1:1, mượt ở
                    // thả-về-0 + glow ngưỡng, không lag cảm ứng.
                    progress = Math.max(0f, Math.min(1f,
                            dragStartProgress
                                    + (e.getX() - downX) / trackW));
                    displayProgress = progress;
                    invalidate(); return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    if (!dragging) return false;
                    dragging = false;
                    if (AegisLogic.afkShouldActivate(progress) && !fired) {
                        fired = true; progress = 1f; displayProgress = 1f;
                        invalidate(); onActivate.run(); reset();
                    } else {
                        progress = AegisLogic.afkReleaseProgress(progress);
                        settleTo(0f);
                    }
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
            if (displayProgress > 0) {
                paint.setStyle(Paint.Style.FILL); paint.setColor(Color.argb(70, 56, 189, 248));
                canvas.drawRoundRect(0, 0, h + (w - h) * displayProgress, h, r, r, paint);
            }
            // Note mờ ngay trong thanh, mờ dần khi kéo
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb((int)(190 * (1 - Math.max(0f, displayProgress - .55f) * 1.8f)), 203, 213, 225));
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
            // Sao trail + glow khi gần/qua ngưỡng 80%: độc đáo
            // nhưng trong đúng khung thanh cũ, không phình panel.
            if (displayProgress > 0.02f) {
                paint.setStyle(Paint.Style.FILL);
                for (int i = 1; i <= 3; i++) {
                    float sx = r + (w - h) * displayProgress
                            - h * 0.28f * i;
                    if (sx < r) break;
                    paint.setColor(Color.argb(
                            (int) (120 * displayProgress / i),
                            186, 230, 253));
                    canvas.drawCircle(sx,
                            r + (i % 2 == 0 ? -r * .28f : r * .28f),
                            Math.max(1.5f, r * .05f), paint);
                }
            }
            if (displayProgress >= AegisLogic.AFK_ACTIVATE_THRESHOLD) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2f, h * .045f));
                paint.setColor(Color.argb(200, 52, 211, 153));
                canvas.drawRoundRect(1, 1, w - 1, h - 1, r, r, paint);
            }
            // Thumb trăng Minimal Ring
            float cx = r + (w - h) * displayProgress, cy = r, tr = r * .86f;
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
            // Nhận diện Aegis: vòng ngoài mảnh màu trạng thái
            // (vòng kép khiên), vẫn trong Ø visual cũ, không đổi
            // ô chạm/hành vi chạm-kéo.
            paint.setStrokeWidth(Math.max(1.5f, r * .03f));
            paint.setColor(Color.argb(110, Color.red(color),
                    Color.green(color), Color.blue(color)));
            canvas.drawCircle(cx, cy, r * .94f, paint);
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
                    // Lõi kim cương Aegis thay chấm tròn generic.
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(Color.rgb(15, 23, 42));
                    Path core = new Path();
                    core.moveTo(cx, cy - r * .20f);
                    core.lineTo(cx + r * .15f, cy);
                    core.lineTo(cx, cy + r * .20f);
                    core.lineTo(cx - r * .15f, cy);
                    core.close();
                    canvas.drawPath(core, paint);
                    paint.setColor(color);
                    canvas.drawCircle(cx, cy, r * .055f, paint);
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
                if (AegisLogic.showStepPercent(systemPhaseActive, phoneOpActive, executionStepTotal)) {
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
                    String under = AegisLogic.showStepPercent(systemPhaseActive, phoneOpActive, executionStepTotal)
                            ? AegisLogic.progressPercent(completedSteps,
                                    executionStepTotal, executionSubCurrent,
                                    executionSubTotal) + "%"
                            : phaseSec + "s";
                    canvas.drawText(under, cx, cy + r * .58f, paint);
                } else if (AegisLogic.showStepPercent(systemPhaseActive, phoneOpActive, executionStepTotal)) {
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
