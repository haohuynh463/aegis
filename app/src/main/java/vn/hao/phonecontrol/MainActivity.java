package vn.hao.phonecontrol;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Giao diện chính kiến trúc hai tầng (Hào chốt 28/12/2026):
 * một công tắc bật/tắt duy nhất làm trung tâm. Bật = AI trên máy nhìn màn
 * hình trực tiếp + kết nối mây cho việc khó. Tắt = ngủ hẳn, không hao pin.
 * Không còn chế độ Bình thường/Hiệu năng.
 */
public class MainActivity extends Activity {
    private static final int BG = Color.rgb(7, 11, 20);         // than gần đen Minimal Ring
    private static final int CARD = Color.rgb(13, 19, 32);
    private static final int ACCENT = Color.rgb(56, 189, 248);  // sky
    private static final int GREEN = Color.rgb(52, 211, 153);
    private static final int TEXT = Color.rgb(241, 245, 249);
    private static final int MUTED = Color.rgb(148, 163, 184);
    private static final int DANGER = Color.rgb(248, 113, 113);

    private TextView heroState;
    private TextView heroSub;
    private Button powerButton;
    // Bounds/nhãn nút nguồn cho status JSON: emulator tap thật theo
    // bounds khi uiautomator dump lỗi idle state do Trợ năng đang bật.
    static volatile int[] powerButtonBounds = new int[]{-1,-1,-1,-1};
    static volatile String powerButtonLabel = "";
    private TextView statusCard;
    private TextView logCard;
    private LinearLayout securityCard;
    private final android.os.Handler pollHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean polling=false;
    // Khung tiến trình bật/tắt INLINE ngay dưới nút Bật/Tắt (Hào đổi
    // 29/12/2026: bỏ màn hình riêng/dialog toàn màn hình). Một khung riêng
    // trong màn hình chính, thu gọn được, xong tự gọn thành tóm tắt.
    private ScrollView rootScroll;
    private LinearLayout powerPanel;
    private LinearLayout powerRows;
    private TextView powerTitle;
    private TextView powerSummary;
    private TextView powerChevron;
    private View powerProgressFill;
    private final android.os.Handler powerHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean powerPolling = false;
    private boolean powerExpanded = false;
    private boolean powerTurningOn = true;
    private boolean powerHasProblem = false;
    private boolean powerFirstBuild = true;
    private long powerTransitionStart = -1;
    private String powerRowsSignature = "";
    private int powerReadErrors = 0;
    private float powerProgressFraction = -1f;
    private boolean powerManualExpanded = false;
    private long powerHelperEnsureSeenAt = 0;
    private boolean powerHelperEnsureSeeded = false;
    // Context lượt ensure/release-helper ngoài transition: tiêu đề/
    // tóm tắt/giây lấy từ mốc helper riêng, không dùng mốc transition
    // bật/tắt cũ. Generation giết timer tự thu của lượt trước khi có
    // lượt helper/transition mới chen vào trong 1500ms chờ thu.
    private boolean powerHelperContext = false;
    private long powerHelperStartedAtMs = 0;
    private long powerHelperCompletedAtMs = 0;
    private long powerCompactGeneration = 0;
    private long receiptShownSeq = -1;
    private EditText requestInput;
    private TextView requestResult;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        LocalAgent.init(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(20);
        root.setPadding(pad, dp(36), pad, dp(32));

        TextView title = text("Aegis", 30, TEXT, true);
        title.setLetterSpacing(0.01f);
        root.addView(title);
        TextView subtitle = text(
                "Một vòng tròn. Một yêu cầu. AI làm trên máy.", 14, MUTED, false);
        subtitle.setPadding(0, dp(8), 0, dp(24));
        root.addView(subtitle);

        // ---- Thẻ trung tâm: công tắc duy nhất ----
        LinearLayout hero = card();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        // Vòng Minimal Ring căn tâm làm dấu ấn trung tâm thẻ chính.
        View ring = new View(this) {
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                float cx = getWidth() / 2f, cy = getHeight() / 2f;
                float r = Math.min(cx, cy) - dp(6);
                android.graphics.Paint ringPaint = new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG);
                ringPaint.setStyle(android.graphics.Paint.Style.STROKE);
                ringPaint.setStrokeWidth(dp(3));
                ringPaint.setColor(Color.rgb(248, 250, 252));
                canvas.drawCircle(cx, cy, r, ringPaint);
                android.graphics.Paint dot = new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG);
                dot.setColor(ACCENT);
                canvas.drawCircle(cx, cy - r, dp(5), dot);
                canvas.drawCircle(cx, cy, dp(4), dot);
            }
        };
        LinearLayout.LayoutParams ringLp = new LinearLayout.LayoutParams(dp(96), dp(96));
        ringLp.gravity = Gravity.CENTER_HORIZONTAL;
        ringLp.bottomMargin = dp(16);
        hero.addView(ring, ringLp);
        heroState = text("ĐANG TẮT", 20, MUTED, true);
        heroState.setLetterSpacing(0.08f);
        heroState.setGravity(Gravity.CENTER);
        hero.addView(heroState);
        heroSub = text("AI ngủ hẳn, không nhìn màn hình, không hao pin.",
                14, MUTED, false);
        heroSub.setGravity(Gravity.CENTER);
        heroSub.setPadding(dp(8), dp(8), dp(8), dp(16));
        hero.addView(heroSub);

        powerButton = new Button(this);
        powerButton.setAllCaps(false);
        powerButton.setTextSize(20);
        powerButton.setTypeface(Typeface.DEFAULT_BOLD);
        powerButton.setTextColor(Color.rgb(8,13,24));
        powerButton.setPadding(dp(32), dp(16), dp(32), dp(16));
        android.graphics.drawable.Drawable powerIcon = getDrawable(
                android.R.drawable.ic_lock_power_off);
        if (powerIcon != null) {
            powerIcon = powerIcon.mutate();
            powerIcon.setTint(Color.rgb(8,13,24));
            int iconSize = dp(26);
            powerIcon.setBounds(0, 0, iconSize, iconSize);
            powerButton.setCompoundDrawables(powerIcon, null, null, null);
            powerButton.setCompoundDrawablePadding(dp(12));
        }
        powerButton.setOnClickListener(v -> toggleAi());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hero.addView(powerButton, bp);
        hero.addView(buildPowerPanel());
        // Animation gọn khi khung hiện/thu: chỉ appearing/disappearing,
        // tắt CHANGING để poll dựng lại dòng không giật scroll.
        android.animation.LayoutTransition heroTransition =
                new android.animation.LayoutTransition();
        heroTransition.setDuration(220);
        heroTransition.disableTransitionType(
                android.animation.LayoutTransition.CHANGING);
        hero.setLayoutTransition(heroTransition);
        root.addView(hero, margins());

        TextView floatNote = text(
                "Nút tròn AI nổi trên app khác: bấm vào để nhập yêu cầu.",
                14, MUTED, false);
        floatNote.setPadding(dp(4), dp(4), dp(4), dp(8));
        root.addView(floatNote);

        // ---- Trạng thái ----
        root.addView(sectionLabel("Trạng thái"));
        statusCard = text("", 15, TEXT, false);
        statusCard.setBackground(cardBg());
        statusCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.addView(statusCard, margins());

        // ---- Nhật ký việc gần nhất ----
        root.addView(sectionLabel("Việc gần nhất"));
        logCard = text("", 13, MUTED, false);
        logCard.setBackground(cardBg());
        logCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.addView(logCard, margins());

        // ---- Xác nhận bảo mật: CHỈ hiện khi thật cần (blocked) ----
        securityCard = card();
        securityCard.setVisibility(View.GONE);
        root.addView(securityCard, margins());

        // ---- Dừng khẩn cấp: phụ, nhỏ, cuối trang ----
        Button stop = new Button(this);
        stop.setAllCaps(false);
        stop.setText("Dừng khẩn cấp");
        stop.setTextSize(14);
        stop.setMinHeight(dp(48));
        stop.setTextColor(DANGER);
        stop.setBackground(outlineBg(DANGER));
        stop.setOnClickListener(v -> {
            try { BootstrapManager.stop(this, "emergency_stop"); } catch (Exception ignored) {}
            Intent i = new Intent(this, ControlService.class)
                    .setAction(ControlService.ACTION_STOP);
            startService(i);
            showPowerProgress(false);
            refreshDelayed();
        });
        LinearLayout.LayoutParams sp = margins();
        sp.topMargin = dp(28);
        root.addView(stop, sp);

        TextView note = text("\nThanh toán, OTP, mật khẩu, gửi tin và xóa dữ liệu "
                + "vẫn cần bạn xác nhận riêng.", 12, MUTED, false);
        root.addView(note);

        // Một công tắc duy nhất: chỉ mở phiên/kết nối khi AI đang bật.
        if (LocalAgent.enabled) ControlService.startAuto(this);

        rootScroll = new ScrollView(this);
        rootScroll.setBackgroundColor(BG);
        rootScroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(rootScroll);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh(); startPolling(); resumePowerPanel();
    }
    @Override protected void onPause(){
        super.onPause(); polling=false;
        pollHandler.removeCallbacksAndMessages(null);
        powerPolling=false;
        powerHandler.removeCallbacksAndMessages(null);
    }
    @Override protected void onDestroy(){
        powerPolling=false;
        powerHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
    private void startPolling(){
        if(polling) return; polling=true;
        pollHandler.postDelayed(new Runnable(){ public void run(){
            if(!polling) return; refresh();
            String phase=""; try{phase=BootstrapManager.status(MainActivity.this).optString("phase","");}catch(Exception ignored){}
            long delay=("starting".equals(phase)||"stopping".equals(phase)||"core_ready".equals(phase))?500:(LocalAgent.enabled?2000:0);
            if(delay>0) pollHandler.postDelayed(this,delay); else polling=false;
        }},500);
    }

    private void toggleAi() {
        boolean on = !LocalAgent.enabled;
        try {
            if (on) BootstrapManager.start(this, "power_button");
            else BootstrapManager.stop(this, "power_button");
        } catch (Throwable e) { toast("Lỗi bật/tắt: " + e.getClass().getSimpleName()); }
        showPowerProgress(on);
        refreshDelayed(); startPolling();
    }


    /** Khung riêng ngay dưới nút Bật/Tắt: tiêu đề bấm để thu/mở, thanh
     *  tiến độ, tóm tắt và 14 dòng helper/tác vụ. Không dialog, không
     *  toàn màn hình, trang chính vẫn cuộn được mọi lúc. */
    private View buildPowerPanel() {
        powerPanel = new LinearLayout(this);
        powerPanel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(9, 14, 24));
        bg.setCornerRadius(dp(18));
        bg.setStroke(Math.max(1, dp(1)), Color.argb(110, 56, 189, 248));
        powerPanel.setBackground(bg);
        powerPanel.setPadding(dp(16), dp(12), dp(16), dp(8));
        // Checklist 14 dòng là một phần menu chính: LUÔN hiện trạng
        // thái thật (không chỉ khi bật/tắt), mặc định mở gọn; Hào
        // thu tay bằng tiêu đề, panel/tóm tắt vẫn ở menu chính.
        powerPanel.setVisibility(View.VISIBLE);
        powerExpanded = true;

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        powerTitle = text("Đang bật Aegis", 16, TEXT, true);
        header.addView(powerTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        powerChevron = text("⌃", 16, MUTED, true);
        powerChevron.setPadding(dp(8), 0, 0, 0);
        header.addView(powerChevron);
        header.setMinimumHeight(dp(48));
        header.setOnClickListener(v -> {
            // Thao tác tay thắng timer tự thu gọn. Mở tay phải đọc lại
            // trạng thái thật + poll tiếp nếu còn dòng đang chạy (kể cả
            // helper ngoài transition), không hiện dòng/tiêu đề stale.
            boolean expand = !powerExpanded;
            powerManualExpanded = expand;
            setPowerExpanded(expand);
            if (expand && !refreshPowerProgress()) startPowerPolling();
        });
        powerPanel.addView(header);

        powerSummary = text("Đang chờ sự kiện thật từng dòng…", 13, MUTED, false);
        powerSummary.setPadding(0, dp(4), 0, 0);
        powerPanel.addView(powerSummary);

        android.widget.FrameLayout track = new android.widget.FrameLayout(this);
        View trackBg = new View(this);
        trackBg.setBackground(pillBg(Color.rgb(30, 41, 59)));
        track.addView(trackBg, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        powerProgressFill = new View(this);
        powerProgressFill.setBackground(pillBg(ACCENT));
        powerProgressFill.setScaleX(0f);
        track.addView(powerProgressFill, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        trackLp.topMargin = dp(8);
        trackLp.bottomMargin = dp(8);
        powerPanel.addView(track, trackLp);

        powerRows = new LinearLayout(this);
        powerRows.setOrientation(LinearLayout.VERTICAL);
        powerPanel.addView(powerRows);
        android.animation.LayoutTransition panelTransition =
                new android.animation.LayoutTransition();
        panelTransition.setDuration(220);
        panelTransition.disableTransitionType(
                android.animation.LayoutTransition.CHANGING);
        powerPanel.setLayoutTransition(panelTransition);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        powerPanel.setLayoutParams(lp);
        return powerPanel;
    }

    private void setPowerExpanded(boolean expanded) {
        powerExpanded = expanded;
        if (powerRows != null)
            powerRows.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (powerChevron != null) powerChevron.setText(expanded ? "⌃" : "⌄");
    }

    /**
     * Tiến trình bật/tắt từng dòng ngay trong màn hình chính (Hào đổi
     * 29/12/2026, thay màn hình riêng/dialog). Chỉ đọc
     * BootstrapManager.status: dòng chỉ đổi khi sự kiện/kiểm chứng thật ở
     * Bootstrap/CleanOff, UI không tự suy/ghi cho có. Xong sạch tự thu gọn
     * thành tóm tắt; còn lỗi/kẹt/chưa kiểm chứng thì giữ mở đúng dòng màu
     * đó (vẫn thu gọn tay được, không kẹt toàn màn hình).
     */
    private void showPowerProgress(boolean turningOn) {
        powerManualExpanded = false;
        // Lượt transition bật/tắt: context transition, giết timer thu
        // của lượt helper/transition trước.
        powerHelperContext = false;
        powerHelperStartedAtMs = 0;
        powerHelperCompletedAtMs = 0;
        powerCompactGeneration++;
        powerTurningOn = turningOn;
        powerHasProblem = false;
        powerFirstBuild = true;
        powerRowsSignature = "";
        powerReadErrors = 0;
        powerProgressFraction = -1f;
        try {
            powerTransitionStart = BootstrapManager.status(this)
                    .optLong("transitionStartedAtMs", -1);
        } catch (Exception ignored) { powerTransitionStart = -1; }
        boolean wasGone = powerPanel.getVisibility() != View.VISIBLE;
        powerPanel.setVisibility(View.VISIBLE);
        setPowerExpanded(true);
        if (wasGone) {
            powerPanel.setAlpha(0f);
            powerPanel.setTranslationY(-dp(8));
            powerPanel.animate().alpha(1f).translationY(0f)
                    .setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        }
        ensurePowerPanelVisible();
        startPowerPolling();
    }

    /** Nút Dừng khẩn cấp ở cuối trang: kéo khung vào tầm nhìn nếu đang
     *  ngoài màn hình; bấm Bật/Tắt thì khung đã ngay dưới nút, không nhảy. */
    private void ensurePowerPanelVisible() {
        if (rootScroll == null || powerPanel == null) return;
        powerPanel.post(() -> {
            android.graphics.Rect rect = new android.graphics.Rect();
            boolean visible = powerPanel.getGlobalVisibleRect(rect)
                    && rect.height() >= dp(72);
            if (visible) return;
            View hero = (View) powerPanel.getParent();
            int y = Math.max(0, hero.getTop() + powerPanel.getTop() - dp(72));
            rootScroll.smoothScrollTo(0, y);
        });
    }

    private void startPowerPolling() {
        if (powerPolling) return;
        powerPolling = true;
        powerHandler.post(new Runnable() {
            public void run() {
                if (!powerPolling) return;
                if (refreshPowerProgress()) {
                    powerPolling = false;
                    refresh();
                    // Xong sạch: giữ xem kết quả 1500ms rồi tự gọn thành
                    // tóm tắt. Có dòng cần xem: giữ mở, Hào tự thu bằng
                    // tiêu đề khi đã xem (không chặn trang).
                    if (!powerHasProblem) schedulePowerCompact();
                } else if (powerPolling) {
                    powerHandler.postDelayed(this, powerReadErrors > 0 ? 1000 : 300);
                }
            }
        });
    }

    private void schedulePowerCompact() {
        // 0.9.115: checklist luôn hiện ở menu chính, không tự thu
        // sau khi xong; chỉ Hào thu tay bằng tiêu đề.
        if (true) return;
        final long generation = ++powerCompactGeneration;
        final boolean forHelper = powerHelperContext;
        final long forHelperStarted = powerHelperStartedAtMs;
        final long forTransitionStart = powerTransitionStart;
        powerHandler.postDelayed(() -> {
            // Timer của lượt cũ không thu khung của lượt mới: generation
            // đổi khi có lượt helper/transition mới hoặc hẹn thu mới.
            if (generation != powerCompactGeneration) return;
            if (powerManualExpanded || !powerExpanded) return;
            try {
                org.json.JSONObject b = BootstrapManager.status(this);
                if (b.optBoolean("transitionActive", false)) return;
                long helperAt = b.optLong("helperActivityAtMs", 0);
                long transitionCompleted =
                        b.optLong("transitionCompletedAtMs", 0);
                if (forHelper) {
                    if (!powerHelperContext
                            || powerHelperStartedAtMs != forHelperStarted
                            || helperAt != forHelperStarted) return;
                } else {
                    if (powerHelperContext
                            || powerTransitionStart != forTransitionStart)
                        return;
                    // Helper lượt mới sau transition chưa được refresh
                    // tiêu thụ/mở khung: timer transition cũ không thu.
                    if (helperAt > transitionCompleted
                            && helperAt != powerHelperEnsureSeenAt) return;
                    if (b.optBoolean("transitionHasProblem", false)) return;
                    // Biên nhận verdict xấu/không sạch: không tự thu gọn,
                    // giữ mở cho Hào xem tới khi tự thu bằng tiêu đề.
                    org.json.JSONObject receipt =
                            b.optJSONObject("shutdownReceipt");
                    org.json.JSONObject verdict = receipt == null ? null
                            : receipt.optJSONObject("verdict");
                    if ((verdict != null
                                    && verdict.optBoolean("problem", false))
                            || (receipt != null && !powerTurningOn
                                    && "shutdown".equals(
                                            receipt.optString("phase"))
                                    && !"clean".equals(
                                            receipt.optString("result"))))
                        return;
                }
                // Kiểm mọi component tại lúc timer bắn, không tin trạng
                // thái lúc hẹn: còn starting/stopping/waiting (helper
                // ensure/release chen vào) hoặc dòng cần xem thì giữ mở,
                // poll của lượt mới sẽ hẹn thu lại khi terminal sạch.
                org.json.JSONArray arr = b.optJSONArray("components");
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    String state = arr.getJSONObject(i).optString("state", "");
                    if ("starting".equals(state) || "stopping".equals(state)
                            || "waiting".equals(state)
                            || "blocked".equals(state) || "error".equals(state)
                            || "degraded".equals(state)) return;
                }
                if (powerHasProblem) return;
            } catch (Exception ignored) { return; }
            setPowerExpanded(false);
        }, 1500);
    }

    /** Quay lại app giữa chừng: còn dòng đang chạy (transition hoặc
     *  helper ensure/release ngoài transition) thì poll tiếp; đã
     *  terminal sạch mà còn mở thì hẹn gọn lại; terminal có dòng cần
     *  xem giữ mở. Không schedule thu khi chưa terminal. */
    private void resumePowerPanel() {
        if (powerPanel == null) return;
        powerPanel.setVisibility(View.VISIBLE);
        // Refresh tiến trình thật trước khi quyết định poll/thu gọn,
        // không dùng trạng thái cũ từ trước khi rời app.
        boolean terminal = refreshPowerProgress();
        if (!terminal) startPowerPolling();
        else if (powerExpanded && !powerHasProblem) schedulePowerCompact();
    }

    /** Đường tiêu thụ helperAt DUY NHẤT: mọi nơi nhận/seed/bỏ qua mốc
     *  helper đều qua đây. refreshPowerProgress nhận context mà không
     *  tiêu thụ thì refresh() thấy helperAt chưa seen và bung lại khung
     *  đè thu tay/compact của Hào. */
    private void consumeHelperActivity(long helperAt) {
        powerHelperEnsureSeeded = true;
        powerHelperEnsureSeenAt = helperAt;
    }

    private boolean refreshPowerProgress() {
        try {
            BootstrapManager.reconcileChecklist(this);
            org.json.JSONObject b = BootstrapManager.status(this);
            powerReadErrors = 0;
            String direction = b.optString("transitionDirection", "");
            if ("on".equals(direction)) powerTurningOn = true;
            else if ("off".equals(direction)) powerTurningOn = false;
            long started = b.optLong("transitionStartedAtMs", 0);
            if (started > 0) powerTransitionStart = started;
            org.json.JSONArray arr = b.optJSONArray("components");
            boolean active = b.optBoolean("transitionActive", false);
            boolean problem = b.optBoolean("transitionHasProblem", false);
            org.json.JSONObject receipt = b.optJSONObject("shutdownReceipt");
            org.json.JSONObject verdict = receipt == null ? null
                    : receipt.optJSONObject("verdict");
            boolean receiptClean = receipt != null
                    && "shutdown".equals(receipt.optString("phase"))
                    && "clean".equals(receipt.optString("result"));
            boolean receiptProblem = false;
            if (powerTurningOn) {
                receiptProblem = verdict != null
                        && verdict.optBoolean("problem", false);
            } else if (receipt != null && !active
                    && "shutdown".equals(receipt.optString("phase"))) {
                receiptProblem = !"clean".equals(receipt.optString("result"));
            }
            problem = problem || receiptProblem;
            int done = 0, needReview = 0, total = arr == null ? 0 : arr.length();
            boolean anyStopping = false, anyInProgress = false;
            StringBuilder signature = new StringBuilder();
            if (arr != null) for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject c = arr.getJSONObject(i);
                String state = c.optString("state", "");
                boolean inProgress = "starting".equals(state)
                        || "stopping".equals(state) || "waiting".equals(state);
                if ("stopping".equals(state)) anyStopping = true;
                if (inProgress) anyInProgress = true;
                // Trong transition: terminal theo hướng bật/tắt. Ngoài
                // transition (ensure/release-helper): mọi trạng thái
                // không còn chạy đều là cuối, gồm off sau release và
                // ready của helper không đụng tới; chỉ starting/
                // stopping/waiting giữ poll. Thiếu off ở ngữ cảnh này
                // poll vô hạn, thiếu stopping poll dừng sớm/stale.
                boolean terminal = active
                        ? (powerTurningOn
                                ? ("ready".equals(state) || "not_needed".equals(state)
                                        || "suspended_bank".equals(state) || "degraded".equals(state)
                                        || "blocked".equals(state) || "error".equals(state))
                                : ("off".equals(state) || "not_needed".equals(state)
                                        || "degraded".equals(state) || "blocked".equals(state)
                                        || "error".equals(state)))
                        : !inProgress;
                if (terminal) done++;
                if ("blocked".equals(state) || "error".equals(state)
                        || "degraded".equals(state)) needReview++;
                signature.append(c.optString("id", "")).append(':').append(state)
                        .append(':').append(c.optString("detailVi", "")).append('\n');
            }
            // Context lượt helper ngoài transition: mốc riêng
            // helperActivityAtMs/helperCompletedAtMs. Lượt helper mới
            // chưa được refresh() tiêu thụ (helperAt khác mốc đã thấy)
            // vẫn nhận context ngay tại poll/mở tay/resume và giết
            // timer thu của lượt trước; helper cũ đã seed/tiêu thụ
            // không cướp context transition/biên nhận.
            long transitionCompleted = b.optLong("transitionCompletedAtMs", 0);
            long helperAt = b.optLong("helperActivityAtMs", 0);
            long helperCompleted = b.optLong("helperCompletedAtMs", 0);
            if (active) {
                powerHelperContext = false;
            } else if (helperAt > 0 && helperAt > transitionCompleted
                    && helperAt > powerHelperStartedAtMs
                    && helperAt != powerHelperEnsureSeenAt
                    && powerPanel.getVisibility() == View.VISIBLE) {
                powerHelperContext = true;
                powerHelperStartedAtMs = helperAt;
                powerHelperCompletedAtMs = 0;
                powerCompactGeneration++;
                consumeHelperActivity(helperAt);
            } else if (powerHelperContext && transitionCompleted > 0
                    && transitionCompleted >= powerHelperStartedAtMs) {
                // Transition mới hơn lượt helper đã khép context helper.
                powerHelperContext = false;
            }
            if (powerHelperContext && helperCompleted > 0
                    && helperCompleted >= powerHelperStartedAtMs)
                powerHelperCompletedAtMs = helperCompleted;
            // Lượt helper chỉ xét dòng component thật của lượt này;
            // verdict/biên nhận transition cũ không biến release sạch
            // thành "có dòng cần xem" và không chặn tự thu gọn.
            if (powerHelperContext && !active) problem = needReview > 0;
            powerHasProblem = problem;
            if (receipt != null) signature.append(receipt.toString());
            // Chỉ dựng lại 14 dòng khi trạng thái thật đổi; poll 300ms
            // không đổi thì không đụng view, scroll trang giữ nguyên.
            if (!signature.toString().equals(powerRowsSignature)) {
                powerRowsSignature = signature.toString();
                final int keepScrollY = rootScroll == null ? 0 : rootScroll.getScrollY();
                final boolean stagger = powerFirstBuild;
                powerFirstBuild = false;
                powerRows.removeAllViews();
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    View row = powerRow(arr.getJSONObject(i), powerTurningOn);
                    powerRows.addView(row);
                    if (stagger) {
                        row.setAlpha(0f);
                        row.setTranslationY(dp(6));
                        row.animate().alpha(1f).translationY(0f)
                                .setStartDelay(i * 24L).setDuration(180).start();
                    }
                }
                addReceiptRows(receipt, verdict);
                // Lần dựng đầu không khôi phục scroll: ensurePowerPanelVisible
                // đang đưa khung vào tầm nhìn, scrollTo cũ sẽ hủy cuộn đó.
                if (!stagger && rootScroll != null)
                    rootScroll.post(() -> rootScroll.scrollTo(0, keepScrollY));
            }
            long nowMs = System.currentTimeMillis();
            long secs;
            if (powerHelperContext && !active && powerHelperStartedAtMs > 0) {
                long endMs = anyInProgress ? nowMs
                        : powerHelperCompletedAtMs >= powerHelperStartedAtMs
                                && powerHelperCompletedAtMs > 0
                                ? powerHelperCompletedAtMs : nowMs;
                secs = Math.max(0, (endMs - powerHelperStartedAtMs) / 1000);
            } else {
                long endMs = !active && transitionCompleted > started
                        ? transitionCompleted : nowMs;
                secs = started > 0 ? Math.max(0, (endMs - started) / 1000) : 0;
            }
            powerTitle.setText(active
                    ? (powerTurningOn ? "Đang bật Aegis" : "Đang tắt Aegis")
                    : anyInProgress
                            ? (anyStopping ? "Đang tắt app phụ trợ"
                                    : "Đang bật app phụ trợ")
                    : powerHelperContext
                            ? (problem ? "App phụ trợ xong, có dòng cần xem"
                                    : "App phụ trợ đã xong")
                    : (problem ? (powerTurningOn ? "Bật xong, có dòng cần xem" : "Tắt xong, có dòng cần xem")
                            : (powerTurningOn ? "Đã bật Aegis"
                                    : receiptClean ? "Đã tắt sạch" : "Đã tắt Aegis")));
            if (!active && !anyInProgress && !powerHelperContext
                    && started == 0)
                powerTitle.setText("Helper / tác vụ (14 dòng)");
            powerTitle.setTextColor(!active && problem
                    ? Color.rgb(251, 191, 36) : TEXT);
            boolean stuck = active && started > 0
                    && System.currentTimeMillis() - started > 30000;
            powerSummary.setText(active
                    ? done + "/" + total + " dòng đã xong · " + secs
                            + " giây · chỉ đổi khi kiểm chứng thật"
                            + (stuck ? " · lâu hơn thường, bấm tiêu đề để thu gọn" : "")
                    : anyInProgress
                            ? done + "/" + total + " dòng đã xong · "
                                    + (powerHelperContext
                                            ? secs + " giây · " : "")
                                    + "đang chờ kiểm chứng thật"
                    : problem
                            ? done + "/" + total + " dòng đã có kết quả · " + secs
                                    + " giây · " + needReview
                                    + " cần xem ở dòng đỏ/vàng bên dưới"
                            : done + "/" + total + " dòng đã xong · " + secs
                                    + " giây · bấm tiêu đề để thu/mở từng dòng");
            powerSummary.setTextColor(!active && problem
                    ? Color.rgb(251, 191, 36) : MUTED);
            float fraction = total > 0 ? done / (float) total : 0f;
            powerProgressFill.setBackground(pillBg(
                    !active && !anyInProgress && problem ? Color.rgb(251, 191, 36)
                            : (active || anyInProgress) ? ACCENT : GREEN));
            if (fraction != powerProgressFraction) {
                powerProgressFraction = fraction;
                powerProgressFill.post(() -> {
                    powerProgressFill.setPivotX(0f);
                    powerProgressFill.animate().scaleX(fraction)
                            .setDuration(300).start();
                });
            }
            return !active && total > 0 && done == total;
        } catch (Exception e) {
            powerReadErrors++;
            powerSummary.setText("Không đọc được tiến trình thật: "
                    + e.getClass().getSimpleName()
                    + (powerReadErrors >= 10 ? " · đã dừng cập nhật, bấm tiêu đề để thu gọn"
                            : " · đang thử lại"));
            if (powerReadErrors >= 10) powerPolling = false;
            return false;
        }
    }

    /** Section biên nhận trong cùng khung inline dưới nút Bật/Tắt:
     *  bật lại hiện verdict/incident; tắt hiện before->after từng mục
     *  theo thứ tự cố định kèm nguồn + mốc giờ. Không dialog/bảng nổi. */
    private void addReceiptRows(org.json.JSONObject receipt,
                                org.json.JSONObject verdict) {
        if (receipt == null) return;
        TextView header = text("Biên nhận tắt máy", 14, TEXT, true);
        header.setPadding(0, dp(8), 0, dp(8));
        powerRows.addView(header);
        if (powerTurningOn) {
            String summary = verdict == null ? ""
                    : verdict.optString("summaryVi", "");
            if (summary.isEmpty())
                summary = "Chưa kiểm chứng được lần tắt trước: chưa có kết luận";
            boolean ok = verdict != null
                    && "verified_clean".equals(verdict.optString("code"));
            powerRows.addView(receiptLine(summary,
                    ok ? GREEN : Color.rgb(251, 191, 36)));
            org.json.JSONArray incidents = verdict == null ? null
                    : verdict.optJSONArray("incidentItems");
            if (incidents != null) for (int i = 0; i < incidents.length(); i++)
                powerRows.addView(receiptLine("Incident: "
                        + incidents.optString(i), DANGER));
            return;
        }
        org.json.JSONArray after = receipt.optJSONArray("after");
        org.json.JSONArray before = receipt.optJSONArray("before");
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                "HH:mm:ss", java.util.Locale.US);
        if (after != null && after.length() > 0) {
            for (int i = 0; i < after.length(); i++) {
                org.json.JSONObject it = after.optJSONObject(i);
                if (it == null) continue;
                String result = it.optString("result", "");
                int color = "ok".equals(result) ? GREEN
                        : "error".equals(result) ? DANGER
                        : Color.rgb(251, 191, 36);
                String line = it.optString("labelVi") + ": "
                        + it.optString("beforeState", "?") + " → "
                        + it.optString("state", "?")
                        + ("ok".equals(result) ? " ✓"
                                : "error".equals(result) ? " ✗ lỗi"
                                : " ? chưa kiểm chứng")
                        + "\n" + it.optString("detail")
                        + "\nNguồn: " + it.optString("source")
                        + " · " + fmt.format(new java.util.Date(
                                it.optLong("atMs", 0)));
                powerRows.addView(receiptLine(line, color));
            }
        } else if (before != null) {
            for (int i = 0; i < before.length(); i++) {
                org.json.JSONObject it = before.optJSONObject(i);
                if (it == null) continue;
                powerRows.addView(receiptLine(it.optString("labelVi")
                        + ": trước=" + it.optString("state", "?")
                        + " · đang chờ kiểm chứng after"
                        + "\nNguồn: " + it.optString("source")
                        + " · " + fmt.format(new java.util.Date(
                                it.optLong("atMs", 0))), MUTED));
            }
        }
        String phase = receipt.optString("phase", "");
        String result = receipt.optString("result", "");
        String finalLine;
        int finalColor;
        if ("clean".equals(result)) {
            finalLine = "Đã tắt sạch · biên nhận seq="
                    + receipt.optLong("seq") + ", hash khớp";
            finalColor = GREEN;
        } else if ("shutdown".equals(phase)) {
            finalLine = "Chưa tắt sạch · lỗi=" + receipt.optJSONArray("errorItems")
                    + " · chưa kiểm chứng=" + receipt.optJSONArray("unknownItems")
                    + " · seq=" + receipt.optLong("seq");
            finalColor = DANGER;
        } else {
            finalLine = "Đang ghi biên nhận seq=" + receipt.optLong("seq")
                    + " · after chỉ xong khi đọc lại khớp";
            finalColor = MUTED;
        }
        if (!receipt.optString("writeError", "").isEmpty()) {
            finalLine += "\nLỗi ghi biên nhận: "
                    + receipt.optString("writeError");
            finalColor = DANGER;
        }
        powerRows.addView(receiptLine(finalLine, finalColor));
    }

    private View receiptLine(String text, int color) {
        TextView t = text(text, 12, color, false);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(14));
        bg.setStroke(Math.max(1, dp(1)), Color.argb(70, 148, 197, 255));
        t.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private View powerRow(org.json.JSONObject c, boolean turningOn) {
        String state = c.optString("state", "");
        String label;
        int color;
        switch (state) {
            case "waiting": label = "Chờ"; color = MUTED; break;
            case "starting": label = "Đang bật"; color = ACCENT; break;
            case "ready": label = "Đã bật"; color = GREEN; break;
            case "stopping": label = "Đang tắt"; color = ACCENT; break;
            case "off": label = "Đã tắt"; color = MUTED; break;
            case "not_needed": label = "Chờ nhu cầu"; color = MUTED; break;
            case "suspended_bank": label = "Đã tắt · ngân hàng"; color = GREEN; break;
            case "blocked": label = "Kẹt"; color = DANGER; break;
            case "degraded": label = "Chưa kiểm chứng"; color = Color.rgb(251, 191, 36); break;
            case "error": label = "Lỗi"; color = DANGER; break;
            default: label = state; color = MUTED; break;
        }
        String glyph;
        switch (state) {
            case "ready": case "suspended_bank": glyph = "✓"; break;
            case "starting": case "stopping": glyph = "◐"; break;
            case "blocked": case "error": case "degraded": glyph = "!"; break;
            case "off": case "not_needed": glyph = "○"; break;
            default: glyph = "·"; break;
        }
        boolean problemRow = "blocked".equals(state) || "error".equals(state)
                || "degraded".equals(state);
        LinearLayout row = new LinearLayout(this);
        row.setContentDescription("checklist-" + c.optString("id", "")
                + "-" + state);
        row.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(CARD);
        rowBg.setCornerRadius(dp(14));
        rowBg.setStroke(Math.max(1, dp(problemRow ? 2 : 1)),
                problemRow ? color : Color.argb(70, 148, 197, 255));
        row.setBackground(rowBg);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = text(glyph, 13, color, true);
        icon.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        iconLp.rightMargin = dp(8);
        top.addView(icon, iconLp);
        TextView name = text(c.optString("labelVi", c.optString("id", "")), 14, TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, 0, dp(8), 0);
        top.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView st = text(label, 13, color, true);
        st.setSingleLine(true);
        st.setGravity(Gravity.END);
        top.addView(st);
        row.addView(top);
        String detail = c.optString("detailVi", "");
        if (!detail.isEmpty()) {
            TextView d = text(detail, 12, problemRow ? color : MUTED, false);
            d.setPadding(dp(28), dp(4), 0, 0);
            row.addView(d);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);
        return row;
    }

    private void sendRequest() {
        String text = requestInput.getText().toString().trim();
        if (text.isEmpty()) { toast("Nhập yêu cầu trước đã"); return; }
        if (!LocalAgent.enabled) { toast("Bật AI trước đã"); return; }
        requestResult.setText("AI trên máy đang xử lý…");
        new Thread(() -> {
            try {
                org.json.JSONObject r = LocalModel.command(this,
                    new org.json.JSONObject().put("text", text).put("execute", true));
                org.json.JSONObject intent = r.optJSONObject("intent");
                String action = intent == null ? "?" : intent.optString("action", "?");
                String reply = intent == null ? "" : intent.optString("reply", "");
                boolean ok = r.optBoolean("ok");
                long ms = r.optLong("totalMs", -1);
                String msg = (ok ? "Đã làm xong" : "Chưa làm được")
                    + " (" + action + (ms >= 0 ? ", " + ms + " ms" : "") + ")"
                    + (reply.isEmpty() ? "" : "\n" + reply)
                    + ("escalate_cloud".equals(action)
                        ? "\nViệc này cần AI trên mây xử lý tiếp." : "")
                    + ("ask_user".equals(action)
                        ? "\nAI chưa chắc, cần bạn xác nhận/nói rõ hơn." : "");
                runOnUiThread(() -> { requestResult.setText(msg); refresh(); });
            } catch (Exception e) {
                AppState.audit(this, "LOCAL_COMMAND_UI_ERROR",
                    e.getClass().getSimpleName() + ": " + e.getMessage());
                runOnUiThread(() -> requestResult.setText(
                    "Chưa làm được, chi tiết đã ghi lại để kiểm tra"));
            }
        }, "local-command-ui").start();
    }

    private void refresh() {
        // Checklist luôn hiện: mỗi refresh menu chính đọc lại 14 dòng
        // thật; còn dòng đang chạy thì poll 300ms tới terminal.
        if (powerPanel != null) {
            powerPanel.setVisibility(View.VISIBLE);
            try {
                if (!refreshPowerProgress()) startPowerPolling();
            } catch (Throwable ignored) {}
        }
        // Bật/tắt khởi phát từ nơi khác (icon nổi/Lead) mà đang chạy:
        // khung inline tự hiện đúng một lần cho lượt đó, không mở lại
        // sau khi Hào đã thu gọn/tóm tắt của cùng lượt.
        try {
            org.json.JSONObject b = BootstrapManager.status(this);
            long started = b.optLong("transitionStartedAtMs", -1);
            if (b.optBoolean("transitionActive", false) && started > 0
                    && started != powerTransitionStart)
                showPowerProgress(!"off".equals(
                        b.optString("transitionDirection", "on")));
            // Helper ensure/release sau khi transition đã xong vẫn cập
            // nhật khung inline: mở khung + poll lại dòng thật.
            // Mở MainActivity sau lượt tắt đã xong (panel đang ẩn): vẫn
            // hiện biên nhận một lần cho seq đó, verdict xấu giữ mở.
            org.json.JSONObject receipt0 = b.optJSONObject("shutdownReceipt");
            org.json.JSONObject verdict0 = receipt0 == null ? null
                    : receipt0.optJSONObject("verdict");
            boolean verdictProblem = verdict0 != null
                    && verdict0.optBoolean("problem", false);
            if (receipt0 != null && !b.optBoolean("transitionActive", false)
                    && "shutdown".equals(receipt0.optString("phase"))
                    && receipt0.optLong("seq", 0) > 0
                    && receipt0.optLong("seq", 0) != receiptShownSeq
                    && (!LocalAgent.enabled || verdictProblem)
                    && powerPanel.getVisibility() != View.VISIBLE) {
                receiptShownSeq = receipt0.optLong("seq", 0);
                powerTurningOn = LocalAgent.enabled;
                powerHelperContext = false;
                powerHelperStartedAtMs = 0;
                powerHelperCompletedAtMs = 0;
                powerCompactGeneration++;
                powerManualExpanded = false;
                powerFirstBuild = true;
                powerRowsSignature = "";
                powerPanel.setVisibility(View.VISIBLE);
                setPowerExpanded(true);
                if (!refreshPowerProgress()) startPowerPolling();
                else if (!powerHasProblem) schedulePowerCompact();
            }
            long helperAt = b.optLong("helperActivityAtMs", 0);
            // Seed mốc helper ở lần refresh đầu của lượt mở app này:
            // helper ensure/release đã xảy ra trước khi mở/xoay màn hình
            // không tự bung khung 14 dòng; chỉ hoạt động mới sau seed
            // mới mở khung inline.
            long transitionCompleted = b.optLong("transitionCompletedAtMs", 0);
            if (!powerHelperEnsureSeeded) {
                consumeHelperActivity(helperAt);
            } else if (b.optBoolean("transitionActive", false)
                    || (transitionCompleted > 0 && helperAt > 0
                            && helperAt <= transitionCompleted)) {
                // Tiêu thụ helper activity xảy ra trong transition: khung
                // transition đã hiện việc này, mốc cũ không được bung lại
                // khung 14 dòng sau thu gọn tay/tóm tắt sạch. Kể cả refresh
                // đầu tiên đến SAU khi transition đã xong (helperAt vẫn
                // <= mốc hoàn tất) cũng tiêu thụ; chỉ helper activity mới
                // sau transition (helperAt > mốc hoàn tất) mới mở khung.
                consumeHelperActivity(helperAt);
            }
            if (helperAt > 0 && helperAt != powerHelperEnsureSeenAt
                    && !b.optBoolean("transitionActive", false)) {
                consumeHelperActivity(helperAt);
                // Lượt helper mới: context/mốc riêng + giết timer thu
                // của lượt trước, kể cả lượt này chen vào trong 1500ms
                // chờ thu của transition/helper trước.
                powerHelperContext = true;
                powerHelperStartedAtMs = helperAt;
                powerHelperCompletedAtMs = 0;
                powerCompactGeneration++;
                if (powerPanel.getVisibility() != View.VISIBLE)
                    powerPanel.setVisibility(View.VISIBLE);
                powerManualExpanded = false;
                setPowerExpanded(true);
                powerRowsSignature = "";
                startPowerPolling();
            }
        } catch (Exception ignored) {}
        boolean on = LocalAgent.enabled;
        boolean a11y = AppState.accessibility != null;
        boolean stopped = AppState.isEmergencyStop(this);

        heroState.setText(on ? "AI ĐANG BẬT" : "ĐANG TẮT");
        heroState.setTextColor(on ? GREEN : MUTED);
        heroSub.setText(on
                ? "AI trên máy nhìn màn hình trực tiếp, phản ứng ngay. "
                        + "Việc khó chuyển cho AI trên mây."
                : "AI ngủ hẳn, không nhìn màn hình, không hao pin.");
        powerButton.setText(on ? "Tắt AI" : "Bật AI");
        powerButtonLabel = on ? "Tắt AI" : "Bật AI";
        powerButton.post(() -> {
            int[] loc = new int[2];
            powerButton.getLocationOnScreen(loc);
            powerButtonBounds = new int[]{loc[0], loc[1],
                    loc[0] + powerButton.getWidth(),
                    loc[1] + powerButton.getHeight()};
        });
        powerButton.setBackground(pillBg(on ? Color.rgb(226, 232, 240) : Color.rgb(248, 250, 252)));

        String battery = batteryText();
        statusCard.setText(compactStatus(on, a11y, battery));

        // Việc gần nhất khớp journal panel: cùng renderer màu/agent/
        // indent/bước/%/lỗi, lịch sử bền qua cài đè/restart.
        logCard.setText(FloatingButton.journalSpannable(this, 12));
        refreshSecurityCard();
    }

    private String compactStatus(boolean on, boolean a11y, String battery) {
        if (!on) return "AI đang tắt\nPin: " + battery;
        String phase = "ready";
        String issue = "";
        try {
            org.json.JSONObject b = BootstrapManager.status(this);
            phase = b.optString("phase", "ready");
            org.json.JSONArray arr = b.optJSONArray("components");
            if (arr != null) for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject c = arr.getJSONObject(i);
                String st = c.optString("state", "");
                if ("blocked".equals(st) || "degraded".equals(st)) {
                    issue = c.optString("labelVi", "") + ": " + c.optString("detailVi", st);
                    break;
                }
            }
        } catch (Exception ignored) {}
        StringBuilder sb = new StringBuilder();
        sb.append("ready".equals(phase) && a11y ? "Sẵn sàng" : "Đang khởi động");
        sb.append(" • ").append(AppState.relayState);
        sb.append("\nPin: ").append(battery);
        sb.append(" • Idle: ").append(AppState.idleActive ? "đang bật" : "tự bật sau " + (LocalAgent.idleAutoWaitMs / 60000) + " phút");
        if (!a11y) sb.append("\nTrợ năng chưa nối");
        if (!issue.isEmpty()) sb.append("\n").append(issue);
        return sb.toString();
    }
    private void refreshSecurityCard(){
        try{
            org.json.JSONArray arr=BootstrapManager.status(this).optJSONArray("components");
            java.util.List<org.json.JSONObject> blocked=new java.util.ArrayList<>();
            if(arr!=null) for(int i=0;i<arr.length();i++){ org.json.JSONObject c=arr.getJSONObject(i); if(c.optBoolean("needsUser",false)) blocked.add(c); }
            securityCard.removeAllViews();
            if(blocked.isEmpty()){ securityCard.setVisibility(View.GONE); return; }
            securityCard.setVisibility(View.VISIBLE);
            securityCard.addView(text("Cần bạn xác nhận một lần",16,TEXT,true));
            for(org.json.JSONObject c:blocked){
                String id=c.optString("id","");
                TextView d=text(c.optString("labelVi","")+": "+c.optString("detailVi",""),14,MUTED,false);
                d.setPadding(0,dp(8),0,dp(8)); securityCard.addView(d);
                if("accessibility".equals(id)) securityCard.addView(secondaryButton("Mở cài đặt Trợ năng",v->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))),margins());
                else if("adb_shell".equals(id)||"adb_pair".equals(id)){
                    // Ghép ADB một lần ngay trong Aegis: mã 6 số
                    // Hào đọc trong Cài đặt, không lưu/log/relay.
                    TextView guide=text("Cài đặt > Tùy chọn nhà phát triển > Gỡ lỗi không dây > Ghép nối thiết bị bằng mã ghép nối. Nhập IP:cổng và mã 6 số hiện trên màn hình vào đây (một lần duy nhất, sau đó Aegis tự nối lại).",13,MUTED,false);
                    guide.setPadding(0,dp(4),0,dp(8)); securityCard.addView(guide);
                    EditText hostPort=new EditText(this);
                    hostPort.setHint("IP:cổng (ví dụ 192.168.1.5:37123)");
                    hostPort.setTextColor(TEXT); hostPort.setHintTextColor(MUTED);
                    securityCard.addView(hostPort,margins());
                    EditText code=new EditText(this);
                    code.setHint("Mã ghép 6 số");
                    code.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                    code.setTextColor(TEXT); code.setHintTextColor(MUTED);
                    securityCard.addView(code,margins());
                    securityCard.addView(secondaryButton("Ghép ADB một lần",v->{
                        String hp=hostPort.getText().toString().trim();
                        String cd=code.getText().toString().trim();
                        code.setText("");
                        int colon=hp.lastIndexOf(':');
                        if(colon<=0){ Toast.makeText(this,"Nhập IP:cổng đúng định dạng",Toast.LENGTH_LONG).show(); return; }
                        String host=hp.substring(0,colon).trim();
                        int port;
                        try{ port=Integer.parseInt(hp.substring(colon+1).trim()); }
                        catch(Exception e){ Toast.makeText(this,"Cổng không hợp lệ",Toast.LENGTH_LONG).show(); return; }
                        Toast.makeText(this,"Đang ghép ADB…",Toast.LENGTH_SHORT).show();
                        new Thread(()->{
                            String msg;
                            try{
                                org.json.JSONObject r=NearRootManager.pair(this,new org.json.JSONObject().put("host",host).put("port",port).put("code",cd));
                                String rawErr=r.optString("error","unknown");
                                if(!r.optBoolean("ok",false)) AppState.audit(this,"ADB_PAIR_UI_ERROR",rawErr);
                                msg=r.optBoolean("ok",false)?"Đã ghép ADB, shell UID 2000 sẵn sàng":"Ghép chưa đạt: "+AegisLogic.friendlyErrorVi(rawErr);
                            }catch(Exception e){ AppState.audit(this,"ADB_PAIR_UI_ERROR",e.getClass().getSimpleName()); msg="Ghép chưa đạt, chi tiết đã ghi lại để kiểm tra"; }
                            String fmsg=msg; runOnUiThread(()->{ Toast.makeText(this,fmsg,Toast.LENGTH_LONG).show(); refresh(); });
                        },"adb-pair-ui").start();
                    }),margins());
                    securityCard.addView(secondaryButton("Mở cài đặt nhà phát triển",v->{
                        try{ startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
                        catch(Exception e){ startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                    }),margins());
                }
                else if("tailscale".equals(id)) securityCard.addView(secondaryButton("Mở Tailscale để xác nhận VPN",v->{Intent i=getPackageManager().getLaunchIntentForPackage("com.tailscale.ipn"); if(i!=null)startActivity(i);}),margins());
                else securityCard.addView(secondaryButton("Mở cài đặt app",v->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())))),margins());
            }
        }catch(Exception ignored){ securityCard.setVisibility(View.GONE); }
    }

    private String batteryText() {
        Intent batt = registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (batt == null) return "không đọc được";
        int level = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int temp = batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
        int status = batt.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        String s = (scale > 0 ? level * 100 / scale : -1) + "%";
        if (temp >= 0) s += ", " + (temp / 10.0) + "°C";
        if (status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL) s += ", đang sạc";
        return s;
    }

    // ---------- Helpers giao diện ----------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView sectionLabel(String s) {
        TextView t = text(s, 13, MUTED, true);
        t.setAllCaps(true);
        t.setPadding(dp(4), dp(24), 0, dp(8));
        t.setLetterSpacing(0.12f);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(cardBg());
        c.setPadding(dp(24), dp(24), dp(24), dp(24));
        return c;
    }

    private GradientDrawable cardBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(24));
        g.setStroke(Math.max(1, dp(1)), Color.argb(70, 148, 197, 255));
        return g;
    }

    private GradientDrawable pillBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(999));
        return g;
    }

    private GradientDrawable outlineBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.TRANSPARENT);
        g.setCornerRadius(dp(999));
        g.setStroke(dp(1), color);
        return g;
    }

    private Button secondaryButton(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(15);
        b.setMinHeight(dp(48));
        b.setTextColor(TEXT);
        b.setBackground(cardBg());
        b.setPadding(dp(16), dp(16), dp(16), dp(16));
        b.setOnClickListener(listener);
        return b;
    }

    private LinearLayout.LayoutParams margins() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(8);
        return p;
    }

    private void refreshDelayed() {
        statusCard.postDelayed(this::refresh, 600);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
