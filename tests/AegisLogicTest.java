package vn.hao.phonecontrol;
/** Test logic thuần JVM, fake clock: bubble/journal/confirm/priority/% */
public final class AegisLogicTest {
    static int n = 0;
    static void check(String name, boolean cond) {
        if (!cond) throw new AssertionError(name);
        n++; System.out.println("PASS " + name);
    }
    public static void main(String[] args) {
        long t0 = 1_000_000L;
        check("bubble hiện 0s", AegisLogic.bubbleVisibleAt(t0, t0, false, false, false));
        check("bubble hiện 3.4s", AegisLogic.bubbleVisibleAt(t0, t0 + 3400, false, false, false));
        check("bubble fade 3.5-4.1s", AegisLogic.bubbleFadingAt(t0, t0 + 3800)
                && AegisLogic.bubbleVisibleAt(t0, t0 + 3800, false, false, false));
        check("bubble ẩn 4.2s mọi state", !AegisLogic.bubbleVisibleAt(t0, t0 + 4200, false, false, false));
        check("bubble ẩn panel/kéo/chụp", !AegisLogic.bubbleVisibleAt(t0, t0, true, false, false)
                && !AegisLogic.bubbleVisibleAt(t0, t0, false, true, false)
                && !AegisLogic.bubbleVisibleAt(t0, t0, false, false, true));
        // Journal fake clock: không đụng tự kéo; vuốt cũ ngừng; thả 5s kéo lại
        check("journal không đụng tự kéo", AegisLogic.journalAutoScroll(false, 0, t0, false));
        check("journal đang chạm không kéo", !AegisLogic.journalAutoScroll(true, 0, t0, true));
        check("journal thả 4.9s chưa kéo", !AegisLogic.journalAutoScroll(false, t0, t0 + 4900, true));
        check("journal thả 5s kéo lại", AegisLogic.journalAutoScroll(false, t0, t0 + 5000, true));
        // Confirm layout math
        AegisLogic.ConfirmLayout one = AegisLogic.confirmLayout(true, false);
        check("confirm một nút trọn hàng", one.confirmFull && !one.cancelFull
                && one.confirmWeight == 0f);
        AegisLogic.ConfirmLayout two = AegisLogic.confirmLayout(true, true);
        check("confirm hai nút 50/50", two.confirmWeight == 1f && two.cancelWeight == 1f
                && two.confirmRightMarginDp == 4 && two.cancelLeftMarginDp == 4);
        // Progress priority: Build không đè Debug tươi; Debug đè Build
        check("Build không đè Debug tươi", !AegisLogic.acceptMainPhase(
                true, "Debug", "processing", 3, 4, 5000, "Build", "processing"));
        check("Debug đè Build", AegisLogic.acceptMainPhase(
                true, "Build", "processing", 1, 2, 5000, "Debug", "processing"));
        // completed==total: vai ưu tiên thấp (Build heartbeat cũ)
        // không đè pha cuối tươi; vai bằng/terminal thì chuyển.
        check("pha xong Build không đè Debug 4/4", !AegisLogic.acceptMainPhase(
                true, "Debug", "processing", 4, 4, 5000, "Build", "processing"));
        check("pha xong vai bằng cho chuyển", AegisLogic.acceptMainPhase(
                true, "Debug", "processing", 4, 4, 5000, "Lead", "processing"));
        check("pha xong done vai khác nhận", AegisLogic.acceptMainPhase(
                true, "Debug", "processing", 4, 4, 5000, "Lead", "done"));
        check("pha stale cho chuyển", AegisLogic.acceptMainPhase(
                true, "Debug", "processing", 3, 4, 181000, "Build", "processing"));
        check("stuck luôn nhận", AegisLogic.acceptMainPhase(
                true, "Debug", "processing", 3, 4, 5000, "Build", "stuck"));
        // Agent active heartbeat 360s (checkpoint 5 phút + grace)
        check("agent active heartbeat tươi", AegisLogic.agentActive("processing", t0, t0 + 359000));
        check("agent tắt mất heartbeat", !AegisLogic.agentActive("processing", t0, t0 + 361000));
        check("agent done tắt", !AegisLogic.agentActive("done", t0, t0));
        // % bước con mịn: completed 0/4 + sub 3/7 -> 11%, không kẹt 0%
        check("percent bước con 0/4 sub3/7=11", AegisLogic.progressPercent(0, 4, 3, 7) == 11);
        check("percent không sub 1/4=25", AegisLogic.progressPercent(1, 4, 0, 0) == 25);
        check("percent total0=-1 không bịa", AegisLogic.progressPercent(0, 0, 1, 2) == -1);
        check("percent cap 100", AegisLogic.progressPercent(4, 4, 7, 7) == 100);
        // Journal dedupe key
        String k1 = AegisLogic.journalKey("processing", "t", "d", 1, 4, 0, "Code", "");
        String k2 = AegisLogic.journalKey("processing", "t", "d", 1, 4, 0, "Code", "");
        String k3 = AegisLogic.journalKey("processing", "t", "d2", 1, 4, 0, "Code", "");
        check("journalKey heartbeat trùng", k1.equals(k2) && !k1.equals(k3));
        // 9 UI FAIL 0.9.112: màu/contrast + vòng visual + chữ chính
        check("journal processing rgb96,165,250",
                AegisLogic.JOURNAL_PROCESSING_COLOR == 0xFF60A5FA);
        check("waiting_lead arc tím đậm chữ tối trên trắng",
                AegisLogic.WAITING_LEAD_ARC_COLOR == 0xFF9333EA
                && AegisLogic.WAITING_LEAD_TEXT_COLOR == 0xFF4C1D95);
        check("verifying teal đậm 15,118,110 helper_on indigo khác off xám",
                AegisLogic.VERIFYING_GLYPH_COLOR == 0xFF0F766E
                && AegisLogic.HELPER_ON_GLYPH_COLOR == 0xFF4F46E5
                && AegisLogic.HELPER_OFF_GLYPH_COLOR == 0xFF64748B);
        // UI FAIL vòng 2 (1): waiting arc alpha sàn >=226 và contrast
        // thật trên nền icon rgb(248,250,252) >=4,5 ở mọi nhịp thở
        boolean waitingContrastOk = true;
        for (float breath = 0f; breath <= 1.001f; breath += 0.05f) {
            int alpha = AegisLogic.waitingArcAlpha(breath);
            int blended = AegisLogic.blendOver(
                    (alpha << 24) | (AegisLogic.WAITING_LEAD_ARC_COLOR
                            & 0xFFFFFF),
                    AegisLogic.ICON_BG_COLOR);
            if (alpha < 226 || AegisLogic.contrastRatio(
                    blended, AegisLogic.ICON_BG_COLOR) < 4.5)
                waitingContrastOk = false;
        }
        check("waiting arc alpha>=226 contrast>=4.5 mọi nhịp thở",
                waitingContrastOk
                && AegisLogic.WAITING_LEAD_ARC_ALPHA_MIN >= 226
                && AegisLogic.waitingArcAlpha(0f)
                        == AegisLogic.WAITING_LEAD_ARC_ALPHA_MIN
                && AegisLogic.waitingArcAlpha(1f) == 255);
        // UI FAIL vòng 2 (2): verifying glyph+arc teal 15,118,110
        // contrast >=4,5 trên nền icon
        check("verifying glyph+arc contrast>=4.5",
                AegisLogic.contrastRatio(AegisLogic.VERIFYING_GLYPH_COLOR,
                        AegisLogic.ICON_BG_COLOR) >= 4.5);
        // UI FAIL vòng 2 (3): chữ icon compact 48dp sàn cứng 12sp
        check("chữ icon compact48 sàn cứng 12sp",
                AegisLogic.iconTextSp(12f, 48f) >= 12f
                && AegisLogic.iconTextSp(14f, 48f) >= 12f
                && AegisLogic.iconTextSp(16f, 48f) >= 12f
                && AegisLogic.iconTextSp(12f, 44f) >= 12f);
        check("chữ icon 64dp giữ cỡ gốc",
                AegisLogic.iconTextSp(12f, 64f) == 12f
                && AegisLogic.iconTextSp(14f, 64f) == 14f
                && AegisLogic.iconTextSp(16f, 64f) == 16f);
        check("vòng visual 57 trong 64, chữ chính >=12sp",
                AegisLogic.iconVisualDp(64) == 57
                && AegisLogic.ICON_VISUAL_DP >= 56
                && AegisLogic.ICON_VISUAL_DP <= 58
                && AegisLogic.ICON_PRIMARY_TEXT_SP >= 12f
                && AegisLogic.ICON_SECONDARY_TEXT_SP >= 12f);
        // Title panel 48dp trong keyboard math kể cả chưa layout
        check("title panel minHeight48 keyboard math",
                AegisLogic.PANEL_TITLE_MIN_HEIGHT_DP == 48
                && AegisLogic.panelTitleHeightPx(0, 126) == 126
                && AegisLogic.panelTitleHeightPx(140, 126) == 140);
        // Kéo panel compact/expand chỉ clamp, không snap dock
        check("clamp panel giữ vị trí giữa màn",
                AegisLogic.clampInt(500, 0, 900) == 500
                && AegisLogic.clampInt(-50, 0, 900) == 0
                && AegisLogic.clampInt(1200, 0, 900) == 900);
        // Journal fling: thả t0, scroll-change tới t0+2000 (dừng thật),
        // settled sau 180ms, resume đúng t0+7000 không phải t0+5000
        check("journal fling chưa settled khi còn đổi",
                !AegisLogic.journalScrollSettled(false, t0, t0 + 2000, t0 + 2100));
        check("journal fling settled sau dừng thật",
                AegisLogic.journalScrollSettled(false, t0, t0 + 2000, t0 + 2180));
        check("journal resume 5s từ dừng thật",
                AegisLogic.journalResumeDelayMs(t0, t0 + 2000, t0 + 2180) == 4820
                && AegisLogic.journalResumeDelayMs(t0, t0, t0 + 180) == 4820);
        check("journal đang chạm không settled",
                !AegisLogic.journalScrollSettled(true, t0, t0, t0 + 5000));
        // UI FAIL vòng 2 (4): flick từ đáy — thả tay lúc còn ở đáy
        // (scrolledAway=false) vẫn flingActive; updateJournal không
        // tự kéo khi fling, kể cả chưa rời đáy; fling dừng thật ở
        // t0+2000 (scroll-change cuối) thì đủ 5s từ stoppedAt mới kéo
        check("flick từ đáy flingActive khi thả bất kể scrolledAway",
                AegisLogic.journalFlingActiveOnRelease(false)
                && AegisLogic.journalFlingActiveOnRelease(true));
        check("updateJournal không auto khi fling từ đáy chưa rời đáy",
                !AegisLogic.journalAutoScroll(false, t0, t0 + 300,
                        t0 + 400, false, true));
        check("updateJournal không auto khi fling đã rời đáy",
                !AegisLogic.journalAutoScroll(false, t0, t0 + 2000,
                        t0 + 3000, true, true));
        check("settled nhưng chưa đủ 5s từ stoppedAt không auto",
                !AegisLogic.journalAutoScroll(false, t0, t0 + 2000,
                        t0 + 6999, true, false));
        check("đủ 5s từ stoppedAt mới auto lại",
                AegisLogic.journalAutoScroll(false, t0, t0 + 2000,
                        t0 + 7000, true, false));
        check("fling dừng ở đáy settled xong auto bình thường",
                AegisLogic.journalAutoScroll(false, 0, 0,
                        t0 + 1000, false, false));
        // Đổi sub/done/next là đổi bước; trùng hệt thì không
        check("đổi sub là đổi bước", AegisLogic.progressDetailChanged(
                1, 6, "a", "b", 2, 6, "a", "b"));
        check("đổi done là đổi bước", AegisLogic.progressDetailChanged(
                1, 6, "a", "b", 1, 6, "a2", "b"));
        check("đổi next là đổi bước", AegisLogic.progressDetailChanged(
                1, 6, "a", "b", 1, 6, "a", "b2"));
        check("sub/done/next trùng không đổi bước",
                !AegisLogic.progressDetailChanged(1, 6, "a", "b", 1, 6, "a", "b"));
        String k4 = AegisLogic.journalKey("processing", "t", "d", 1, 4, 0,
                "Code", "", 2, 6, "a", "b");
        String k5 = AegisLogic.journalKey("processing", "t", "d", 1, 4, 0,
                "Code", "", 3, 6, "a", "b");
        check("journalKey đổi sub không dedupe", !k4.equals(k5));
        // Confirm đồng bộ: actionRow không rỗng
        check("actionRow rỗng ẩn", !AegisLogic.actionRowVisible(false, false, false));
        check("actionRow có confirm/cancel/text hiện",
                AegisLogic.actionRowVisible(true, false, false)
                && AegisLogic.actionRowVisible(false, true, false)
                && AegisLogic.actionRowVisible(false, false, true));
        // Debug FAIL 0.9.112: priority heartbeat vai khác không lật
        check("heartbeat Code không lật Debug tươi",
                !AegisLogic.acceptMainPhase(true, "Debug", "processing",
                        3, 8, 5000, "Code", "processing"));
        check("heartbeat chính vai Debug nhận",
                AegisLogic.acceptMainPhase(true, "Debug", "processing",
                        3, 8, 5000, "Debug", "processing"));
        check("done vai khác không giết pha tươi",
                !AegisLogic.acceptMainPhase(true, "Debug", "processing",
                        3, 8, 5000, "Code", "done"));
        check("done chính vai nhận",
                AegisLogic.acceptMainPhase(true, "Debug", "processing",
                        8, 8, 5000, "Debug", "done"));
        check("chuyển vai tiến bước thật nhận",
                AegisLogic.acceptMainPhase(true, "Code", "processing",
                        2, 1, 8, 5000, "UI", "processing", 3, 2, 8));
        check("heartbeat vai khác cùng bước không lật",
                !AegisLogic.acceptMainPhase(true, "Debug", "processing",
                        3, 2, 8, 5000, "Code", "processing", 3, 2, 8));
        // Validator điện thoại: completed>step/done chưa đủ/sub sai
        check("validator completed>step từ chối",
                AegisLogic.progressValidationError(
                        "processing", 1, 4, 4, 0, 0) != null);
        check("validator done total0 từ chối",
                AegisLogic.progressValidationError(
                        "done", 0, 0, 0, 0, 0) != null);
        check("validator done đủ nhận",
                AegisLogic.progressValidationError(
                        "done", 4, 4, 4, 0, 0) == null);
        check("validator sub>subtotal từ chối",
                AegisLogic.progressValidationError(
                        "processing", 1, 4, 0, 5, 4) != null);
        // Confirm chỉ hiện khi expanded; bounds cha GONE là stale
        check("confirm thu gọn không hiện text/nút",
                !AegisLogic.confirmTextShows(false, true)
                && !AegisLogic.confirmButtonShows(false, true, true)
                && AegisLogic.confirmTextShows(true, true)
                && AegisLogic.confirmButtonShows(true, true, true)
                && !AegisLogic.confirmButtonShows(true, true, false));
        check("bounds cha GONE/panel thu gọn không thật",
                !AegisLogic.boundsReallyVisible(true, true, false, true, 100)
                && !AegisLogic.boundsReallyVisible(false, true, true, true, 100)
                && AegisLogic.boundsReallyVisible(true, true, true, true, 100));
        // startedAt: đổi title không reset (wasActive giữ tuổi)
        check("startedAt chỉ reset khi mới/tắt rồi bật lại",
                !AegisLogic.agentStartedAtResets(true, true)
                && AegisLogic.agentStartedAtResets(true, false)
                && AegisLogic.agentStartedAtResets(false, false));
        // journalKey chống va chạm A|B/C vs A/B|C (A-B-A)
        check("journalKey không va chạm dấu phân cách",
                !AegisLogic.journalKey("processing", "A|B", "C",
                        1, 4, 0, "Code", "").equals(
                        AegisLogic.journalKey("processing", "A", "B|C",
                                1, 4, 0, "Code", "")));
        // ---- Debug FAIL vòng 2 ----
        // 1 smallOpKey không gồm sub/step pha chính
        check("smallOpKey bỏ sub pha chính",
                AegisLogic.smallOpKey("a", "b", "Lead", "")
                        .equals(AegisLogic.smallOpKey("a", "b", "Lead", ""))
                && !AegisLogic.smallOpKey("a", "b", "Lead", "")
                        .equals(AegisLogic.smallOpKey("a", "b2", "Lead", "")));
        // 2 validator agent/timeout/step bounds/detail-next
        check("validator agent lạ từ chối",
                AegisLogic.progressValidationError("processing", 1, 4, 0,
                        0, 0, "Hacker", "t", "d", "", "n", "", 1000) != null);
        check("validator timeout âm/tràn từ chối",
                AegisLogic.progressValidationError("processing", 1, 4, 0,
                        0, 0, "Code", "t", "d", "", "n", "", -1) != null
                && AegisLogic.progressValidationError("processing", 1, 4, 0,
                        0, 0, "Code", "t", "d", "", "n", "",
                        7200001L) != null);
        check("validator step bounds từ chối",
                AegisLogic.progressValidationError("processing", 10001,
                        10001, 0, 0, 0, "Code", "t", "d", "", "n", "",
                        1000) != null);
        check("validator thiếu detail/next từ chối",
                AegisLogic.progressValidationError("processing", 1, 4, 0,
                        0, 0, "Code", "t", "", "", "n", "", 1000) != null
                && AegisLogic.progressValidationError("processing", 1, 4,
                        0, 0, 0, "Code", "t", "d", "", "", "", 1000) != null
                && AegisLogic.progressValidationError("processing", 1, 4,
                        0, 0, 0, "Code", "t", "d", "", "n", "",
                        1000) == null);
        check("validator stuck thiếu error/done thiếu doneDetail",
                AegisLogic.progressValidationError("stuck", 1, 4, 0,
                        0, 0, "Code", "t", "d", "", "n", "", 1000) != null
                && AegisLogic.progressValidationError("done", 4, 4, 4,
                        0, 0, "Lead", "t", "", "", "", "", 1000) != null);
        // 3 priority completed=total (ở trên) + seq ở FloatingButton
        check("priority Build không đè completed=total bước dài",
                !AegisLogic.acceptMainPhase(true, "Debug", "processing",
                        9, 9, 9, 5000, "Build", "processing", 1, 0, 6));
        // 4 confirm bounds height/alpha/hidden/attached
        check("bounds height0/alpha0/hidden/detached không thật",
                !AegisLogic.boundsReallyVisible(true, true, true, true,
                        100, 0, true, false)
                && !AegisLogic.boundsReallyVisible(true, true, true, true,
                        100, 50, false, false)
                && !AegisLogic.boundsReallyVisible(true, true, true, true,
                        100, 50, true, true)
                && !AegisLogic.boundsReallyVisible(true, true, true, false,
                        100, 50, true, false)
                && AegisLogic.boundsReallyVisible(true, true, true, true,
                        100, 50, true, false));
        // 5 startedAt done lặp/heartbeat>45 cùng nhiệm vụ
        check("startedAt done lặp không reset",
                !AegisLogic.agentStartedAtResets(true, "done", 9, 9, 9,
                        t0, "done", 9, 9, 9, t0 + 60000));
        check("startedAt heartbeat>45 cùng nhiệm vụ không reset",
                !AegisLogic.agentStartedAtResets(true, "processing", 3, 9,
                        2, t0, "processing", 3, 9, 2, t0 + 60000)
                && !AegisLogic.agentStartedAtResets(true, "processing",
                        3, 9, 2, t0, "processing", 4, 9, 3, t0 + 60000));
        check("startedAt nhiệm vụ mới sau stale/terminal reset",
                AegisLogic.agentStartedAtResets(true, "processing", 8, 9,
                        7, t0, "processing", 1, 9, 0, t0 + 60000)
                && AegisLogic.agentStartedAtResets(true, "done", 9, 9, 9,
                        t0, "processing", 1, 9, 0, t0 + 1000)
                && AegisLogic.agentStartedAtResets(false, "", 0, 0, 0,
                        0, "processing", 1, 9, 0, t0));
        // 6 freeze target NameNotFound/disabled/suspended
        check("freeze disabled chưa suspended chưa đạt",
                !AegisLogic.freezeTargetReached(true, true, false, true, true)
                && AegisLogic.freezeTargetReached(true, true, true, true, true)
                && AegisLogic.freezeTargetReached(true, false, false, false, true)
                && !AegisLogic.freezeTargetReached(false, false, false, false, true));
        check("unfreeze disabled/suspended/chưa cài chưa đạt",
                !AegisLogic.freezeTargetReached(true, true, false, true, false)
                && !AegisLogic.freezeTargetReached(true, true, true, false, false)
                && !AegisLogic.freezeTargetReached(true, false, false, false, false)
                && AegisLogic.freezeTargetReached(true, true, false, false, false));
        // Debug FAIL vòng 2 (bản sửa tiếp): waitFor/confirm/agents
        check("journalKey waitFor đổi không dedupe, trùng dedupe",
                !AegisLogic.journalKey("processing", "t", "d", 1, 4, 0,
                        "Code", "", 1, 2, "x", "n", "chờ A").equals(
                        AegisLogic.journalKey("processing", "t", "d", 1, 4, 0,
                                "Code", "", 1, 2, "x", "n", "chờ B"))
                && AegisLogic.journalKey("processing", "t", "d", 1, 4, 0,
                        "Code", "", 1, 2, "x", "n", "chờ A").equals(
                        AegisLogic.journalKey("processing", "t", "d", 1, 4, 0,
                                "Code", "", 1, 2, "x", "n", "chờ A")));
        check("progressDetailChanged waitFor một mình là đổi pha",
                AegisLogic.progressDetailChanged(1, 2, "x", "n",
                        1, 2, "x", "n", "chờ A", "chờ B")
                && !AegisLogic.progressDetailChanged(1, 2, "x", "n",
                        1, 2, "x", "n", "chờ A", "chờ A"));
        check("bounds enabled/offscreen không thật",
                !AegisLogic.boundsReallyVisible(true, true, true, true,
                        100, 48, true, false, false, true)
                && !AegisLogic.boundsReallyVisible(true, true, true, true,
                        100, 48, true, false, true, false)
                && AegisLogic.boundsReallyVisible(true, true, true, true,
                        100, 48, true, false, true, true));
        check("startedAt stuck->retry cùng nhiệm vụ không reset",
                !AegisLogic.agentStartedAtResets(true, "stuck", 3, 9, 2,
                        t0, "retrying", 3, 9, 2, t0 + 120000)
                && !AegisLogic.agentStartedAtResets(true, "stuck", 3, 9, 2,
                        t0, "processing", 4, 9, 3, t0 + 120000)
                && AegisLogic.agentStartedAtResets(true, "stuck", 3, 9, 2,
                        t0, "processing", 1, 5, 0, t0 + 120000));
        check("startedAt total0 nhiệm vụ mới reset",
                AegisLogic.agentStartedAtResets(true, "processing", 0, 0, 0,
                        t0, "processing", 0, 0, 0, t0 + 60000)
                && AegisLogic.agentStartedAtResets(true, "processing",
                        5, 0, 4, t0, "processing", 1, 0, 0, t0 + 1000,
                        "Việc cũ", "Việc mới")
                && !AegisLogic.agentStartedAtResets(true, "processing",
                        3, 9, 2, t0, "processing", 3, 9, 2, t0 + 1000,
                        "Việc cũ", "Bước con mới"));
        // Debug FAIL vòng 3 (4): terminalAt done -> idle/cancelled
        // không nhảy, activeSeconds đứng yên; stuck -> final lấy
        // mốc thật; chạy lại xóa mốc; record cũ thiếu terminalAt
        // lấy lastSeen cũ.
        check("terminalAt done->idle không nhảy",
                AegisLogic.nextTerminalAtMs(false, "done", t0 + 60000,
                        t0 + 60000, "idle", t0 + 180000) == t0 + 60000);
        check("terminalAt done->cancelled không nhảy",
                AegisLogic.nextTerminalAtMs(false, "done", t0 + 60000,
                        t0 + 60000, "cancelled", t0 + 180000)
                        == t0 + 60000);
        check("terminalAt cancelled->idle/done lặp không nhảy",
                AegisLogic.nextTerminalAtMs(false, "cancelled",
                        t0 + 60000, t0 + 60000, "idle", t0 + 180000)
                        == t0 + 60000
                && AegisLogic.nextTerminalAtMs(false, "done",
                        t0 + 60000, t0 + 60000, "done", t0 + 180000)
                        == t0 + 60000);
        check("terminalAt processing->done/stuck->done lấy now",
                AegisLogic.nextTerminalAtMs(false, "processing", 0, t0,
                        "done", t0 + 60000) == t0 + 60000
                && AegisLogic.nextTerminalAtMs(false, "stuck", t0 + 30000,
                        t0 + 30000, "done", t0 + 60000) == t0 + 60000
                && AegisLogic.nextTerminalAtMs(false, "stuck", t0 + 30000,
                        t0 + 30000, "stuck", t0 + 60000) == t0 + 30000);
        check("terminalAt chạy lại xóa mốc, fresh lấy now",
                AegisLogic.nextTerminalAtMs(false, "done", t0 + 60000,
                        t0 + 60000, "processing", t0 + 90000) == 0
                && AegisLogic.nextTerminalAtMs(true, "", 0, 0,
                        "done", t0) == t0);
        check("terminalAt legacy thiếu mốc lấy lastSeen cũ",
                AegisLogic.nextTerminalAtMs(false, "done", 0,
                        t0 + 60000, "idle", t0 + 180000) == t0 + 60000);
        // Danh sách AI canonical 30/12/2026: Lead + đủ 6 subagent
        String[] canon = AegisLogic.canonicalAgents();
        check("canonical đủ Lead+6 đúng thứ tự",
                canon.length == 7 && "Lead".equals(canon[0])
                && "Code-Main".equals(canon[1])
                && "Code-Sup".equals(canon[2])
                && "UI-Emulator".equals(canon[3])
                && "UI-Device".equals(canon[4])
                && "Debug-Emulator".equals(canon[5])
                && "Debug-Device".equals(canon[6]));
        canon[0] = "Hacker";
        check("canonicalAgents trả bản sao",
                "Lead".equals(AegisLogic.canonicalAgents()[0]));
        check("chuẩn hoá tên agent tự do về canonical",
                "Code-Main".equals(
                        AegisLogic.canonicalAgentName("code android"))
                && "UI-Emulator".equals(
                        AegisLogic.canonicalAgentName("UI_Panel"))
                && "Debug-Device".equals(
                        AegisLogic.canonicalAgentName(" debug-device "))
                && "Lead".equals(AegisLogic.canonicalAgentName("lead")));
        check("vai cũ Code/UI/Debug giữ nguyên, không đoán subagent",
                "Code".equals(AegisLogic.canonicalAgentName("Code"))
                && "UI".equals(AegisLogic.canonicalAgentName("ui"))
                && "Debug".equals(AegisLogic.canonicalAgentName("Debug"))
                && !AegisLogic.isCanonicalAgent("Code"));
        check("validator nhận 6 subagent mới + vai cũ, từ chối lạ",
                AegisLogic.progressValidationError("processing", 1, 4, 0,
                        0, 0, "Code-Main", "t", "d", "", "n", "",
                        1000) == null
                && AegisLogic.progressValidationError("processing", 1, 4,
                        0, 0, 0, "Debug-Device", "t", "d", "", "n", "",
                        1000) == null
                && AegisLogic.progressValidationError("processing", 1, 4,
                        0, 0, 0, "Code", "t", "d", "", "n", "",
                        1000) == null
                && AegisLogic.progressValidationError("processing", 1, 4,
                        0, 0, 0, "Code-IOS", "t", "d", "", "n", "",
                        1000) != null);
        check("Build không đè Code-Main tươi, subagent bằng vai "
                + "heartbeat không lật pha, tiến bước thì chuyển",
                !AegisLogic.acceptMainPhase(true, "Code-Main",
                        "processing", 2, 1, 8, 5000, "Build",
                        "processing", 1, 0, 8)
                && !AegisLogic.acceptMainPhase(true, "Code-Main",
                        "processing", 2, 1, 8, 5000, "UI-Emulator",
                        "processing", 2, 1, 8)
                && AegisLogic.acceptMainPhase(true, "Code-Main",
                        "processing", 2, 1, 8, 5000, "UI-Emulator",
                        "processing", 3, 2, 8));
        check("agentStateVi đủ hoạt động/kẹt/xong/mất tín hiệu/tắt",
                "Đang hoạt động".equals(AegisLogic.agentStateVi(
                        "processing", true, true))
                && "Kẹt".equals(AegisLogic.agentStateVi(
                        "stuck", false, true))
                && "Đã xong".equals(AegisLogic.agentStateVi(
                        "done", false, true))
                && "Tắt (mất tín hiệu)".equals(AegisLogic.agentStateVi(
                        "processing", false, true))
                && "Tắt".equals(AegisLogic.agentStateVi(
                        "off", false, false)));
        // P0 sau 0.9.113: giữ pha hiển thị đủ đọc, done giữ rõ,
        // stuck/confirmation/phone-op chen ngay, helper transient
        // không xóa done, processing sau done/idle không cộng giữ.
        check("giữ pha thường 1200-1800, done 4-5s, idle không giữ",
                AegisLogic.PHASE_MIN_HOLD_MS >= 1200
                && AegisLogic.PHASE_MIN_HOLD_MS <= 1800
                && AegisLogic.DONE_MIN_HOLD_MS >= 4000
                && AegisLogic.DONE_MIN_HOLD_MS <= 5000
                && AegisLogic.phaseMinHoldMs("processing")
                        == AegisLogic.PHASE_MIN_HOLD_MS
                && AegisLogic.phaseMinHoldMs("done")
                        == AegisLogic.DONE_MIN_HOLD_MS
                && AegisLogic.phaseMinHoldMs("idle") == 0
                && AegisLogic.phaseMinHoldMs("") == 0
                && AegisLogic.phaseMinHoldMs(null) == 0);
        check("pha thường chưa đủ giữ phải chờ phần còn lại",
                AegisLogic.phaseQueueDelayMs("processing", t0,
                        t0 + 100, "waiting_lead")
                        == AegisLogic.PHASE_MIN_HOLD_MS - 100
                && AegisLogic.phaseQueueDelayMs("processing", t0,
                        t0 + AegisLogic.PHASE_MIN_HOLD_MS,
                        "waiting_lead") == 0);
        check("done giữ đủ trước processing/idle/helper",
                AegisLogic.phaseQueueDelayMs("done", t0, t0 + 1000,
                        "processing")
                        == AegisLogic.DONE_MIN_HOLD_MS - 1000
                && AegisLogic.phaseQueueDelayMs("done", t0, t0 + 1000,
                        "idle")
                        == AegisLogic.DONE_MIN_HOLD_MS - 1000
                && AegisLogic.phaseQueueDelayMs("done", t0, t0 + 1000,
                        "helper_on")
                        == AegisLogic.DONE_MIN_HOLD_MS - 1000
                && AegisLogic.phaseQueueDelayMs("done", t0,
                        t0 + AegisLogic.DONE_MIN_HOLD_MS,
                        "processing") == 0);
        check("processing sau idle hiện ngay, cùng pha cập nhật ngay",
                AegisLogic.phaseQueueDelayMs("idle", t0, t0 + 10,
                        "processing") == 0
                && AegisLogic.phaseQueueDelayMs("processing", t0,
                        t0 + 10, "processing") == 0
                && AegisLogic.phaseQueueDelayMs("done", t0, t0 + 10,
                        "done") == 0);
        check("bước con cùng state giữ 1,5s, heartbeat trùng áp ngay, "
                + "stuck/phone-op chen ngay",
                AegisLogic.phaseQueueDelayMs("processing", t0,
                        t0 + 100, "processing", true)
                        == AegisLogic.PHASE_MIN_HOLD_MS - 100
                && AegisLogic.phaseQueueDelayMs("processing", t0,
                        t0 + AegisLogic.PHASE_MIN_HOLD_MS,
                        "processing", true) == 0
                && AegisLogic.phaseQueueDelayMs("processing", t0,
                        t0 + 100, "processing", false) == 0
                && AegisLogic.phaseQueueDelayMs("processing", t0,
                        t0 + 100, "stuck", true) == 0
                && AegisLogic.phaseQueueDelayMs("processing", t0,
                        t0 + 100, "executing", true) == 0
                && AegisLogic.phaseHoldBeforeNextMs("processing",
                        "processing", true)
                        == AegisLogic.PHASE_MIN_HOLD_MS
                && AegisLogic.phaseHoldBeforeNextMs("processing",
                        "processing", false) == 0);
        check("heartbeat khôi phục cả done/idle nhịp chậm 1s",
                AegisLogic.heartbeatRuns(false, false, "done")
                && AegisLogic.heartbeatRuns(false, false, "idle")
                && !AegisLogic.heartbeatRuns(false, false, "stuck")
                && AegisLogic.heartbeatIntervalMs(false, false,
                        "done") == 1000L
                && AegisLogic.heartbeatIntervalMs(true, false,
                        "processing") == 50L);
        check("validator done bắt doneDetail, detail không thay",
                AegisLogic.progressValidationError("done", 4, 4, 4,
                        0, 0, "Lead", "Xong", "đang làm", "",
                        "", "", 1000) != null
                && AegisLogic.progressValidationError("done", 4, 4, 4,
                        0, 0, "Lead", "Xong", "", "xong thật",
                        "", "", 1000) == null);
        check("stuck/confirmation/phone-op chen ngay cả khi giữ done",
                AegisLogic.phasePreemptsHold("stuck")
                && AegisLogic.phasePreemptsHold("needs_confirmation")
                && AegisLogic.phasePreemptsHold("executing")
                && AegisLogic.phasePreemptsHold("waiting_app")
                && AegisLogic.phasePreemptsHold("verifying")
                && AegisLogic.phasePreemptsHold("capturing_lead")
                && AegisLogic.phaseQueueDelayMs("done", t0, t0 + 10,
                        "stuck") == 0
                && AegisLogic.phaseQueueDelayMs("done", t0, t0 + 10,
                        "executing") == 0);
        check("helper/pha thường không chen giữ pha",
                !AegisLogic.phasePreemptsHold("helper_on")
                && !AegisLogic.phasePreemptsHold("helper_off")
                && !AegisLogic.phasePreemptsHold("processing")
                && !AegisLogic.phasePreemptsHold("done")
                && !AegisLogic.phasePreemptsHold("idle"));
        check("gộp đuôi cùng pha/idle bị thay, pha khác FIFO",
                AegisLogic.phaseCoalescesWithTail(
                        "processing", "processing")
                && AegisLogic.phaseCoalescesWithTail(
                        "idle", "processing")
                && !AegisLogic.phaseCoalescesWithTail(
                        "done", "processing")
                && !AegisLogic.phaseCoalescesWithTail(
                        "processing", "waiting_lead")
                && AegisLogic.phaseCoalescesWithTail(
                        "idle", "idle"));
        check("bubble done giữ 4,5s, pha thường 3,5s",
                AegisLogic.bubbleShowMsForState("done")
                        == AegisLogic.DONE_MIN_HOLD_MS
                && AegisLogic.bubbleShowMsForState("processing")
                        == AegisLogic.BUBBLE_SHOW_MS
                && AegisLogic.bubbleVisibleAt(t0, t0 + 4400,
                        false, false, false,
                        AegisLogic.bubbleShowMsForState("done"))
                && !AegisLogic.bubbleVisibleAt(t0, t0 + 4400,
                        false, false, false,
                        AegisLogic.bubbleShowMsForState("processing"))
                && AegisLogic.bubbleFadingAt(t0, t0 + 4600,
                        AegisLogic.bubbleShowMsForState("done")));
        check("auto-idle done 4,5s cancelled/helper 4s pha khác 0",
                AegisLogic.autoIdleDelayMs("done")
                        == AegisLogic.DONE_MIN_HOLD_MS
                && AegisLogic.autoIdleDelayMs("cancelled") == 4000
                && AegisLogic.autoIdleDelayMs("helper_on") == 4000
                && AegisLogic.autoIdleDelayMs("helper_off") == 4000
                && AegisLogic.autoIdleDelayMs("processing") == 0
                && AegisLogic.autoIdleDelayMs("stuck") == 0);
        check("icon khôi phục khi AI bật trừ bank/AFK/tắt/chụp",
                AegisLogic.iconShouldRestore(true, false, false, false)
                && !AegisLogic.iconShouldRestore(false, false, false, false)
                && !AegisLogic.iconShouldRestore(true, true, false, false)
                && !AegisLogic.iconShouldRestore(true, false, true, false)
                && !AegisLogic.iconShouldRestore(true, false, false, true));
        // UI-Device FAIL 0.9.114 (1): smallOp cũ không che terminal,
        // chỉ smallOp/phone-op mới hơn pha hiện mới hiện tiêu đề.
        check("smallOp cũ xóa khi done/stuck/cancelled áp",
                AegisLogic.smallOpClearsOnTerminal("done", t0, t0 + 100)
                && AegisLogic.smallOpClearsOnTerminal(
                        "stuck", t0, t0 + 100)
                && AegisLogic.smallOpClearsOnTerminal(
                        "cancelled", t0 + 100, t0 + 100)
                && !AegisLogic.smallOpClearsOnTerminal(
                        "done", t0 + 200, t0 + 100)
                && !AegisLogic.smallOpClearsOnTerminal(
                        "processing", t0, t0 + 100)
                && !AegisLogic.smallOpClearsOnTerminal(
                        "done", 0, t0 + 100));
        check("bubble done/stuck không bị smallOp cũ che",
                AegisLogic.bubbleTitleSource("done", t0 + 1000, t0,
                        true, 0, false, t0 + 1100)
                        == AegisLogic.BUBBLE_TITLE_PHASE
                && AegisLogic.bubbleTitleSource("stuck", t0 + 1000, t0,
                        false, 0, false, t0 + 1100)
                        == AegisLogic.BUBBLE_TITLE_PHASE
                && AegisLogic.bubbleTitleSource("cancelled", t0 + 1000,
                        t0 + 1000, true, 0, false, t0 + 1100)
                        == AegisLogic.BUBBLE_TITLE_PHASE);
        check("smallOp mới hơn pha hiện hiện, cũ hơn pha mới không",
                AegisLogic.bubbleTitleSource("done", t0, t0 + 500,
                        false, 0, false, t0 + 1000)
                        == AegisLogic.BUBBLE_TITLE_SMALL_OP
                && AegisLogic.bubbleTitleSource("processing", t0 + 1000,
                        t0 + 500, true, 0, false, t0 + 1100)
                        == AegisLogic.BUBBLE_TITLE_PHASE
                && AegisLogic.bubbleTitleSource("processing", t0,
                        t0 + 500, false, 0, false, t0 + 7000)
                        == AegisLogic.BUBBLE_TITLE_PHASE);
        // UI-Device FAIL 0.9.114 (2): phone-op chen icon/bubble ở
        // done/idle, giây tính từ lane, begin lane đầu hiện bubble.
        check("phoneOpBegin done/idle hiện nhãn lane mới hơn pha",
                AegisLogic.bubbleTitleSource("done", t0, 0,
                        true, t0 + 500, true, t0 + 600)
                        == AegisLogic.BUBBLE_TITLE_PHONE_OP
                && AegisLogic.bubbleTitleSource("idle", t0, 0,
                        true, t0 + 500, true, t0 + 600)
                        == AegisLogic.BUBBLE_TITLE_PHONE_OP
                && AegisLogic.bubbleTitleSource("done", t0 + 1000, 0,
                        true, t0 + 500, true, t0 + 1100)
                        == AegisLogic.BUBBLE_TITLE_PHASE
                && AegisLogic.bubbleTitleSource("done", t0,
                        t0 + 900, true, t0 + 500, true, t0 + 1000)
                        == AegisLogic.BUBBLE_TITLE_SMALL_OP);
        check("phone-op icon kể cả terminal/idle, giây từ lane",
                AegisLogic.phoneOpShowsOnIcon(true)
                && !AegisLogic.phoneOpShowsOnIcon(false)
                && AegisLogic.phoneOpIconSeconds("done", t0,
                        t0 + 10000, t0 + 13000) == 3
                && AegisLogic.phoneOpIconSeconds("idle", t0,
                        t0 + 10000, t0 + 10500) == 0
                && AegisLogic.phoneOpIconSeconds("processing", t0,
                        t0 + 10000, t0 + 13000) == 13
                && AegisLogic.heartbeatRuns(false, true)
                && AegisLogic.heartbeatRuns(true, false)
                && !AegisLogic.heartbeatRuns(false, false));
        check("phoneOpBegin lane đầu panel đóng hiện bubble ngắn",
                AegisLogic.phoneOpBeginShowsBubble(
                        false, false, false, false)
                && !AegisLogic.phoneOpBeginShowsBubble(
                        true, false, false, false)
                && !AegisLogic.phoneOpBeginShowsBubble(
                        false, true, false, false)
                && !AegisLogic.phoneOpBeginShowsBubble(
                        false, false, true, false)
                && !AegisLogic.phoneOpBeginShowsBubble(
                        false, false, false, true));
        check("heartbeat khôi phục root GONE/mất/alpha 0",
                AegisLogic.heartbeatShouldRestoreIcon(
                        false, false, false, false)
                && AegisLogic.heartbeatShouldRestoreIcon(
                        true, false, true, true)
                && AegisLogic.heartbeatShouldRestoreIcon(
                        true, true, false, true)
                && AegisLogic.heartbeatShouldRestoreIcon(
                        true, true, true, false)
                && !AegisLogic.heartbeatShouldRestoreIcon(
                        true, true, true, true));
        // Trần lag queue ~4,5s/depth>=3 + done nhảy backlog.
        check("trần lag queue depth/lag dự kiến/tuổi đầu hàng",
                AegisLogic.PHASE_QUEUE_MAX_LAG_MS == 4500
                && AegisLogic.PHASE_QUEUE_MAX_DEPTH == 3
                && AegisLogic.phaseQueueCompactionNeeded(
                        3, 0, t0, t0)
                && AegisLogic.phaseQueueCompactionNeeded(
                        2, 4501, t0, t0)
                && AegisLogic.phaseQueueCompactionNeeded(
                        1, 0, t0, t0 + 4500)
                && !AegisLogic.phaseQueueCompactionNeeded(
                        2, 4500, t0, t0 + 4499));
        check("lag dự kiến FIFO cộng giữ từng pha xếp trước",
                AegisLogic.phaseQueueProjectedLagMs("done", t0, t0,
                        new String[]{"processing"}, "waiting_lead")
                        == AegisLogic.DONE_MIN_HOLD_MS
                                + AegisLogic.PHASE_MIN_HOLD_MS
                && AegisLogic.phaseQueueProjectedLagMs(
                        "processing", t0, t0 + 1000,
                        new String[]{"waiting_lead"}, "processing")
                        == 500 + AegisLogic.PHASE_MIN_HOLD_MS
                && AegisLogic.phaseQueueProjectedLagMs(
                        "processing", t0, t0,
                        new String[]{"processing"}, "processing")
                        == 0);
        boolean[] jumpMask = AegisLogic.phaseQueueKeepMask(
                new String[]{"processing", "waiting_lead", "done"},
                "done");
        boolean[] depthMask = AegisLogic.phaseQueueKeepMask(
                new String[]{"processing", "waiting_lead",
                        "lead_creating"}, "lead_creating");
        boolean[] termMask = AegisLogic.phaseQueueKeepMask(
                new String[]{"processing", "done", "processing",
                        "waiting_lead"}, "waiting_lead");
        boolean[] staleTermMask = AegisLogic.phaseQueueKeepMask(
                new String[]{"processing", "done"}, "done");
        check("done nhảy backlog, depth gộp trung gian non-terminal",
                AegisLogic.phaseJumpsBacklog("done")
                && AegisLogic.phaseJumpsBacklog("cancelled")
                && !AegisLogic.phaseJumpsBacklog("processing")
                && !jumpMask[0] && !jumpMask[1] && jumpMask[2]
                && !depthMask[0] && !depthMask[1] && depthMask[2]
                && !termMask[0] && termMask[1] && !termMask[2]
                && termMask[3]
                && !staleTermMask[0] && staleTermMask[1]);
        check("đầu hàng stale quá trần bị bỏ qua khi còn pha mới",
                AegisLogic.phaseQueueHeadStale(
                        "processing", t0, t0 + 4501, 2)
                && !AegisLogic.phaseQueueHeadStale(
                        "processing", t0, t0 + 4500, 2)
                && !AegisLogic.phaseQueueHeadStale(
                        "processing", t0, t0 + 9000, 1)
                && !AegisLogic.phaseQueueHeadStale(
                        "done", t0, t0 + 9000, 2));

        // 0.9.118 (1): dev-options foreground -> systemHidden thật.
        check("dev-options DevelopmentSettingsActivity ẩn",
                AegisLogic.isDevOptionsForeground(
                        "com.android.settings",
                        "com.android.settings.Settings$DevelopmentSettingsActivity")
                && AegisLogic.systemHiddenNext(false,
                        "com.android.settings",
                        "com.android.settings.Settings$DevelopmentSettingsActivity"));
        check("dev-options fragment Development ẩn",
                AegisLogic.isDevOptionsForeground(
                        "com.android.settings",
                        "com.android.settings.development.DevelopmentSettingsDashboardFragment"));
        check("settings thường không ẩn",
                !AegisLogic.isDevOptionsForeground(
                        "com.android.settings",
                        "com.android.settings.Settings$WifiSettingsActivity")
                && !AegisLogic.systemHiddenNext(true,
                        "com.android.settings",
                        "com.android.settings.Settings$WifiSettingsActivity"));
        check("package khác class Development không ẩn, thoát hiện lại",
                !AegisLogic.isDevOptionsForeground(
                        "com.example.app",
                        "com.example.DevelopmentSettingsActivity")
                && !AegisLogic.systemHiddenNext(true,
                        "com.miui.home",
                        "com.miui.home.launcher.Launcher"));
        check("dialog con trong dev-options giữ ẩn, không nhấp nháy",
                AegisLogic.systemHiddenNext(true,
                        "com.android.settings",
                        "android.app.AlertDialog")
                && AegisLogic.systemHiddenNext(true,
                        "com.android.settings", "")
                && !AegisLogic.systemHiddenNext(false,
                        "com.android.settings",
                        "android.app.AlertDialog"));
        // 0.9.118 (2): mã lỗi thô -> câu thân thiện, câu thường giữ.
        String freezeVi = AegisLogic.friendlyErrorVi(
                "freeze_failed:adb_pairing_required_needs_user_code");
        check("freeze+pairing thân thiện không mã thô",
                freezeVi.contains("ghép ADB")
                && freezeVi.contains("mã 6 số")
                && !freezeVi.contains("freeze_failed")
                && !freezeVi.contains("adb_pairing"));
        String certVi = AegisLogic.friendlyErrorVi(
                "CertificateException:Subject class type invalid");
        check("CertificateException thân thiện không mã thô",
                certVi.startsWith("Chứng chỉ")
                && !certVi.contains("CertificateException")
                && !certVi.contains("Subject class"));
        check("mã thô cuối câu thường giữ đầu thay đuôi",
                AegisLogic.friendlyErrorVi(
                        "Termux chưa đóng băng · freeze_failed:adb_pairing_required_needs_user_code")
                        .startsWith("Termux chưa đóng băng")
                && !AegisLogic.friendlyErrorVi(
                        "Termux chưa đóng băng · freeze_failed:x")
                        .contains("freeze_failed"));
        check("câu tiếng Việt thường giữ nguyên",
                "Đang kiểm chứng kết quả thật".equals(
                        AegisLogic.friendlyErrorVi(
                                "Đang kiểm chứng kết quả thật"))
                && "Cài bản cập nhật install_0.9.118".equals(
                        AegisLogic.friendlyErrorVi(
                                "Cài bản cập nhật install_0.9.118"))
                && "".equals(AegisLogic.friendlyErrorVi("")));
        check("mã lạ thân thiện chung không lộ mã",
                !AegisLogic.friendlyErrorVi("some_unknown_failure_code")
                        .contains("some_unknown")
                && AegisLogic.looksLikeRawErrorCode(
                        "freeze_failed:x")
                && !AegisLogic.looksLikeRawErrorCode(
                        "Đang làm việc thật"));

        // 0.9.118 bổ sung: mở panel Nhật ký cuộn dòng mới nhất.
        check("mở panel lần đầu cuộn dòng mới nhất",
                AegisLogic.journalScrollToLatestOnOpen(
                        false, 0, 0, t0, false, false));
        check("mở lại không xem lịch sử cuộn mới nhất",
                AegisLogic.journalScrollToLatestOnOpen(
                        false, t0, t0, t0 + 60000, false, false));
        check("đang xem lịch sử chưa thả 5s giữ vị trí",
                !AegisLogic.journalScrollToLatestOnOpen(
                        false, t0, t0, t0 + 4999, true, false)
                && !AegisLogic.journalScrollToLatestOnOpen(
                        true, 0, 0, t0, true, false)
                && !AegisLogic.journalScrollToLatestOnOpen(
                        false, t0, t0, t0 + 9000, true, true));
        check("thả tay đủ 5s mở lại cuộn mới nhất",
                AegisLogic.journalScrollToLatestOnOpen(
                        false, t0, t0, t0 + 5000, true, false));
        // 0.9.118 bổ sung: Nhật ký mở app -> kiểm chứng đúng
        // thứ tự seq dù render/async đưa kiểm chứng tới trước,
        // và gom dòng trùng liên tiếp không nuốt lỗi/đổi pha.
        java.util.List<AegisLogic.JournalEntry> jd =
                AegisLogic.journalDisplay(java.util.Arrays.asList(
                    new AegisLogic.JournalEntry(0, 12, t0 + 2000,
                            "Aegis", "verifying",
                            "Kiểm chứng app đã mở", "", 1, 1, 0),
                    new AegisLogic.JournalEntry(1, 11, t0 + 1000,
                            "Aegis", "waiting_app", "Đang mở app",
                            "", 1, 1, 0)));
        check("nhật ký mở app trước kiểm chứng theo seq",
                jd.size() == 2 && jd.get(0).seq == 11
                && jd.get(1).seq == 12);
        java.util.List<AegisLogic.JournalEntry> jc =
                AegisLogic.journalDisplay(java.util.Arrays.asList(
                    new AegisLogic.JournalEntry(0, 1, t0, "Code-Main",
                            "executing", "Build APK", "", 3, 6, 2),
                    new AegisLogic.JournalEntry(1, 2, t0 + 5000,
                            "Code-Main", "executing", "Build APK",
                            "", 3, 6, 2),
                    new AegisLogic.JournalEntry(2, 3, t0 + 9000,
                            "Code-Main", "executing", "Build APK",
                            "", 3, 6, 2),
                    new AegisLogic.JournalEntry(3, 4, t0 + 10000,
                            "Code-Main", "stuck", "Build APK",
                            "build_failed", 3, 6, 2),
                    new AegisLogic.JournalEntry(4, 5, t0 + 11000,
                            "Code-Main", "stuck", "Build APK",
                            "build_failed", 3, 6, 2),
                    new AegisLogic.JournalEntry(5, 6, t0 + 12000,
                            "Code-Main", "executing", "Đóng gói APK",
                            "", 5, 6, 4),
                    new AegisLogic.JournalEntry(6, 7, t0 + 13000,
                            "UI-Device", "executing", "Đóng gói APK",
                            "", 5, 6, 4),
                    new AegisLogic.JournalEntry(7, 8, t0 + 14000,
                            "Code-Main", "done", "Build xong",
                            "", 6, 6, 6),
                    new AegisLogic.JournalEntry(8, 9, t0 + 15000,
                            "Code-Main", "done", "Build xong",
                            "", 6, 6, 6)));
        check("gom trùng liên tiếp ×3 giờ/bản mới nhất",
                jc.size() == 7 && jc.get(0).repeat == 3
                && jc.get(0).lastAtMs == t0 + 9000
                && jc.get(0).lastIndex == 2);
        check("không gom lỗi/terminal/agent khác/nội dung khác",
                jc.get(1).repeat == 1 && jc.get(2).repeat == 1
                && jc.get(3).title.equals("Đóng gói APK")
                && jc.get(4).agent.equals("UI-Device")
                && jc.get(5).repeat == 1 && jc.get(6).repeat == 1);
        java.util.List<AegisLogic.JournalEntry> jaba =
                AegisLogic.journalDisplay(java.util.Arrays.asList(
                    new AegisLogic.JournalEntry(0, 1, t0, "Aegis",
                            "waiting_app", "Đang mở app", "", 1, 1, 0),
                    new AegisLogic.JournalEntry(1, 2, t0 + 1000,
                            "Aegis", "verifying",
                            "Kiểm chứng app đã mở", "", 1, 1, 0),
                    new AegisLogic.JournalEntry(2, 3, t0 + 2000,
                            "Aegis", "waiting_app", "Đang mở app",
                            "", 1, 1, 0)));
        check("A-B-A không gom qua pha khác, thứ tự giữ nguyên",
                jaba.size() == 3 && jaba.get(0).seq == 1
                && jaba.get(1).seq == 2 && jaba.get(2).seq == 3);
        // Presence agent hệ thống: chỉ ONLINE/OFFLINE/STUCK.
        check("presence online/offline/stuck",
                "ONLINE".equals(AegisLogic.agentPresence(
                        "processing", true, true))
                && "OFFLINE".equals(AegisLogic.agentPresence(
                        "done", false, true))
                && "OFFLINE".equals(AegisLogic.agentPresence(
                        "", false, false))
                && "STUCK".equals(AegisLogic.agentPresence(
                        "stuck", false, true)));
        check("presenceState map + lạ rỗng",
                "processing".equals(AegisLogic.presenceState("online"))
                && "idle".equals(AegisLogic.presenceState("offline"))
                && "stuck".equals(AegisLogic.presenceState("stuck"))
                && "".equals(AegisLogic.presenceState("away")));
        // Bỏ % hệ thống Lead: chỉ % thao tác máy.
        check("không hiện % pha hệ thống Lead",
                AegisLogic.displayPercent(true, false, 3, 6, 0, 0) == -1
                && !AegisLogic.showStepPercent(true, false, 6));
        check("hiện % bước thao tác máy",
                AegisLogic.displayPercent(true, true, 1, 2, 0, 0) == 50
                && AegisLogic.displayPercent(false, false, 1, 2, 0, 0) == 50
                && AegisLogic.showStepPercent(false, true, 2));
        // Nháp playbook fail-closed.
        check("draft state machine + chỉ approved tự chạy",
                "pending_approval".equals(AegisLogic.draftNextState(
                        "draft", "submit"))
                && "approved".equals(AegisLogic.draftNextState(
                        "pending_approval", "approve"))
                && "rejected".equals(AegisLogic.draftNextState(
                        "pending_approval", "reject"))
                && "".equals(AegisLogic.draftNextState(
                        "draft", "approve"))
                && !AegisLogic.draftCanAutoRun("pending_approval")
                && !AegisLogic.draftCanAutoRun("draft")
                && AegisLogic.draftCanAutoRun("approved")
                && AegisLogic.DRAFT_REPEAT_THRESHOLD == 3);
        check("slide AFK ngưỡng 80% thả sớm về 0",
                !AegisLogic.afkShouldActivate(0.79f)
                && AegisLogic.afkShouldActivate(0.8f)
                && AegisLogic.afkReleaseProgress(0.79f) == 0f
                && AegisLogic.afkReleaseProgress(0.8f) == 1f);
        // Gate C BUG-09118-01: parse Gỡ lỗi Wi-Fi fail-closed.
        check("adb-wifi bật rõ ràng", "on".equals(
                AegisLogic.adbWifiMode("Bật Gỡ lỗi Wi-Fi")));
        check("adb-wifi tắt không dây (không != phủ định)",
                "off".equals(AegisLogic.adbWifiMode(
                        "Tắt gỡ lỗi không dây")));
        check("adb-wifi đổi rõ ràng", "toggle".equals(
                AegisLogic.adbWifiMode("Đổi Gỡ lỗi Wi-Fi")));
        check("adb-wifi toggle wireless debugging", "toggle".equals(
                AegisLogic.adbWifiMode("toggle wireless debugging")));
        String[] noTouch = {
            "Gỡ lỗi Wi-Fi đang bật hay tắt?",
            "Gỡ lỗi Wi-Fi đang bật hay tắt",
            "Kiểm tra Gỡ lỗi Wi-Fi",
            "Kiểm tra bật Gỡ lỗi Wi-Fi chưa",
            "Trạng thái Gỡ lỗi Wi-Fi thế nào",
            "Có nên bật Gỡ lỗi Wi-Fi không?",
            "Đừng bật Gỡ lỗi Wi-Fi",
            "Không bật Gỡ lỗi Wi-Fi",
            "Chưa bật Gỡ lỗi Wi-Fi",
            "Khoan tắt Gỡ lỗi Wi-Fi",
            "Bật tắt Gỡ lỗi Wi-Fi",
            "Bật rồi tắt Gỡ lỗi Wi-Fi",
            "Đổi rồi bật Gỡ lỗi Wi-Fi",
            "Mở Gỡ lỗi Wi-Fi",
            "Xem Gỡ lỗi Wi-Fi",
            "Gỡ lỗi Wi-Fi",
            "Đặt Gỡ lỗi Wi-Fi mode auto",
            "Gỡ lỗi Wi-Fi on",
            "Theo dõi Gỡ lỗi Wi-Fi",
            "Bắt đầu Gỡ lỗi Wi-Fi",
            // Gate C P1 bypass phủ định/câu hỏi (0.9.118).
            "Chớ bật Gỡ lỗi Wi-Fi",
            "Tránh bật Gỡ lỗi Wi-Fi",
            "cho bat go loi wifi",
            "tranh bat go loi wifi",
            "don't enable wireless debugging",
            "do not enable wireless debugging",
            "never enable wireless debugging",
            "should I enable wireless debugging",
            "Bật Gỡ lỗi Wi-Fi？",
            "enable wireless debugging？",
        };
        for (String q : noTouch)
            check("adb-wifi không chạm: " + q,
                    AegisLogic.adbWifiMode(q).isEmpty());
        check("adb-wifi mode hợp lệ on/off/toggle",
                AegisLogic.isValidAdbWifiMode("on")
                && AegisLogic.isValidAdbWifiMode(" OFF ")
                && AegisLogic.isValidAdbWifiMode("toggle"));
        check("adb-wifi mode lạ/thiếu bị reject",
                !AegisLogic.isValidAdbWifiMode("")
                && !AegisLogic.isValidAdbWifiMode(null)
                && !AegisLogic.isValidAdbWifiMode("auto")
                && !AegisLogic.isValidAdbWifiMode("enabled")
                && !AegisLogic.isValidAdbWifiMode("1"));
        check("dev-options mở rõ ràng",
                AegisLogic.devOptionsOpenRequest(
                        "Mở Tùy chọn nhà phát triển"));
        check("dev-options hỏi/kiểm tra không mở",
                !AegisLogic.devOptionsOpenRequest(
                        "Làm sao mở Tùy chọn nhà phát triển?")
                && !AegisLogic.devOptionsOpenRequest(
                        "Kiểm tra Tùy chọn nhà phát triển")
                && !AegisLogic.devOptionsOpenRequest(
                        "Đừng mở Tùy chọn nhà phát triển"));
        // Gate C P1: phủ định Anh/Việt + fullwidth không mở.
        check("dev-options phủ định không mở",
                !AegisLogic.devOptionsOpenRequest(
                        "don't open developer options")
                && !AegisLogic.devOptionsOpenRequest(
                        "do not open developer options")
                && !AegisLogic.devOptionsOpenRequest(
                        "never open developer options")
                && !AegisLogic.devOptionsOpenRequest(
                        "should I open developer options")
                && !AegisLogic.devOptionsOpenRequest(
                        "Chớ mở Tùy chọn nhà phát triển")
                && !AegisLogic.devOptionsOpenRequest(
                        "Tránh mở Tùy chọn nhà phát triển")
                && !AegisLogic.devOptionsOpenRequest(
                        "Mở Tùy chọn nhà phát triển？"));
        // "cho tôi" là nhờ việc, không phải "chớ": vẫn chạy.
        check("adb-wifi bật cho tôi vẫn on",
                "on".equals(AegisLogic.adbWifiMode(
                        "Bật Gỡ lỗi Wi-Fi cho tôi"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "Bật cho tôi Gỡ lỗi Wi-Fi"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "cho tôi bật Gỡ lỗi Wi-Fi"))
                && "off".equals(AegisLogic.adbWifiMode(
                        "Tắt gỡ lỗi không dây cho tôi")));
        check("dev-options mở cho tôi vẫn mở",
                AegisLogic.devOptionsOpenRequest(
                        "Mở Tùy chọn nhà phát triển cho tôi"));
        // BUG-GATEC-NEG-02: đúng 23 case Debug nêu, không chạm.
        String[] neg02 = {
            // NFKC fullwidth (5).
            "\uFF44\uFF4F\uFF4E\uFF07\uFF54 enable wireless debugging",
            "\uFF4E\uFF4F enable wireless debugging",
            "\uFF53\uFF48\uFF41\uFF4C\uFF4C \uFF49 enable wireless debugging",
            "\uFF49\uFF53 \uFF49\uFF54 \uFF4F\uFF4B to enable wireless debugging",
            "\uFF44\uFF4F \uFF4E\uFF4F\uFF54 enable wireless debugging",
            // Zero-width chèn giữa chữ (5).
            "do\u200bn't enable wireless debugging",
            "nev\u200ber enable wireless debugging",
            "n\u200bope enable wireless debugging",
            "s\u200bhall i enable wireless debugging",
            "is it o\u200bk to enable wireless debugging",
            // n't -> not + nháy cong (7).
            "shouldn't enable wireless debugging",
            "couldn't enable wireless debugging",
            "wouldn't enable wireless debugging",
            "can't enable wireless debugging",
            "won't enable wireless debugging",
            "didn't enable wireless debugging",
            "don\u2019t enable wireless debugging",
            // no/nope (2).
            "no enable wireless debugging",
            "nope enable wireless debugging",
            // shall/can/may I, is it ok (4).
            "shall i enable wireless debugging",
            "can i enable wireless debugging",
            "may i enable wireless debugging",
            "is it ok to enable wireless debugging",
        };
        check("NEG-02 đủ 23 case", neg02.length == 23);
        for (String q : neg02)
            check("adb-wifi NEG-02 không chạm: " + q,
                    AegisLogic.adbWifiMode(q).isEmpty());
        // Positive control: nhờ việc vẫn chạy, không chặn oan.
        check("adb-wifi can you enable vẫn on",
                "on".equals(AegisLogic.adbWifiMode(
                        "can you enable wireless debugging"))
                && "off".equals(AegisLogic.adbWifiMode(
                        "can you disable wireless debugging"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "could you enable wireless debugging")));
        check("adb-wifi NFKC/zero-width lệnh thật vẫn on",
                "on".equals(AegisLogic.adbWifiMode(
                        "\uFF45\uFF4E\uFF41\uFF42\uFF4C\uFF45"
                                + " wireless debugging"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "en\u200bable wireless debugging")));
        check("dev-options NEG-02 không mở, can you vẫn mở",
                !AegisLogic.devOptionsOpenRequest(
                        "shall i open developer options")
                && !AegisLogic.devOptionsOpenRequest(
                        "can i open developer options")
                && !AegisLogic.devOptionsOpenRequest(
                        "may i open developer options")
                && !AegisLogic.devOptionsOpenRequest(
                        "is it ok to open developer options")
                && !AegisLogic.devOptionsOpenRequest(
                        "no open developer options")
                && AegisLogic.devOptionsOpenRequest(
                        "can you open developer options"));
        // BUG-GATEC-NEG-03: đúng 10 case, không chạm.
        String[] neg03 = {
            "shall we enable wireless debugging",
            "can we enable wireless debugging",
            "could i enable wireless debugging",
            "may we enable wireless debugging",
            "how do i enable wireless debugging",
            "is it alright to enable wireless debugging",
            "what if we enable wireless debugging",
            "avoid enable wireless debugging",
            "avoid open developer options",
            "can we open developer options",
        };
        check("NEG-03 đủ 10 case", neg03.length == 10);
        for (String q : neg03)
            check("NEG-03 không chạm: " + q,
                    q.contains("developer options")
                        ? !AegisLogic.devOptionsOpenRequest(q)
                        : AegisLogic.adbWifiMode(q).isEmpty());
        // Positive control NEG-03: can/could you vẫn chạy.
        check("NEG-03 can/could you enable/open vẫn chạy",
                "on".equals(AegisLogic.adbWifiMode(
                        "can you enable wireless debugging"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "could you enable wireless debugging"))
                && AegisLogic.devOptionsOpenRequest(
                        "can you open developer options")
                && AegisLogic.devOptionsOpenRequest(
                        "could you open developer options"));
        // BUG-GATEC-NEG-04: regression rộng đúng 18 case theo lớp.
        String[] neg04 = {
            "would i enable wireless debugging",
            "would we enable wireless debugging",
            "could we enable wireless debugging",
            "should we enable wireless debugging",
            "how to enable wireless debugging",
            "how can i enable wireless debugging",
            "how should we enable wireless debugging",
            "is it safe to enable wireless debugging",
            "is it necessary to enable wireless debugging",
            "if we enable wireless debugging",
            "what happens if we enable wireless debugging",
            "do we need to enable wireless debugging",
            "c\u00e1ch b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "t\u00f4i n\u00ean b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "n\u1ebfu b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "h\u01b0\u1edbng d\u1eabn b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "h\u01b0\u1edbng d\u1eabn m\u1edf t\u00f9y ch\u1ecdn"
                + " nh\u00e0 ph\u00e1t tri\u1ec3n",
            "is it safe to open developer options",
        };
        check("NEG-04 \u0111\u1ee7 18 case", neg04.length == 18);
        for (String q : neg04)
            check("NEG-04 kh\u00f4ng ch\u1ea1m: " + q,
                    q.contains("developer options")
                        || q.contains("ph\u00e1t tri\u1ec3n")
                        ? !AegisLogic.devOptionsOpenRequest(q)
                        : AegisLogic.adbWifiMode(q).isEmpty());
        // Bi\u1ebfn th\u1ec3 c\u00f9ng l\u1edbp: m\u1ecdi modal x i/we.
        for (String modal : new String[]{"can", "could", "shall",
                "may", "would", "should"})
            for (String subj : new String[]{"i", "we"}) {
                check("NEG-04 modal+subj kh\u00f4ng ch\u1ea1m: "
                        + modal + " " + subj,
                        AegisLogic.adbWifiMode(modal + " " + subj
                            + " enable wireless debugging").isEmpty()
                        && !AegisLogic.devOptionsOpenRequest(
                            modal + " " + subj
                            + " open developer options"));
                check("NEG-04 subj+modal kh\u00f4ng ch\u1ea1m: "
                        + subj + " " + modal,
                        AegisLogic.adbWifiMode(subj + " " + modal
                            + " enable wireless debugging").isEmpty());
            }
        String[] neg04Variants = {
            "how do we disable wireless debugging",
            "how can we open developer options",
            "show me how to enable wireless debugging",
            "is it allowed to enable wireless debugging",
            "is it possible to open developer options",
            "if i disable wireless debugging",
            "what happens when we enable wireless debugging",
            "what will happen if we open developer options",
            "do i need to enable wireless debugging",
            "do we have to open developer options",
            "guide to enable wireless debugging",
            "instructions to open developer options",
            "c\u00e1ch m\u1edf t\u00f9y ch\u1ecdn nh\u00e0"
                + " ph\u00e1t tri\u1ec3n",
            "c\u00e1ch \u0111\u1ec3 t\u1eaft g\u1ee1 l\u1ed7i wifi",
            "n\u00ean m\u1edf t\u00f9y ch\u1ecdn nh\u00e0"
                + " ph\u00e1t tri\u1ec3n",
            "n\u1ebfu t\u00f4i m\u1edf t\u00f9y ch\u1ecdn"
                + " nh\u00e0 ph\u00e1t tri\u1ec3n",
            "h\u01b0\u1edbng d\u1eabn t\u00f4i t\u1eaft"
                + " g\u1ee1 l\u1ed7i wifi",
            "h\u01b0\u1edbng d\u1eabn c\u00e1ch m\u1edf"
                + " t\u00f9y ch\u1ecdn nh\u00e0 ph\u00e1t tri\u1ec3n",
        };
        for (String q : neg04Variants)
            check("NEG-04 bi\u1ebfn th\u1ec3 kh\u00f4ng ch\u1ea1m: " + q,
                    q.contains("developer options")
                        || q.contains("ph\u00e1t tri\u1ec3n")
                        ? !AegisLogic.devOptionsOpenRequest(q)
                        : AegisLogic.adbWifiMode(q).isEmpty());
        // Positive control NEG-04: can/could you + l\u1ec7nh r\u00f5.
        check("NEG-04 can/could you v\u1eabn ch\u1ea1y",
                "on".equals(AegisLogic.adbWifiMode(
                        "can you enable wireless debugging"))
                && "off".equals(AegisLogic.adbWifiMode(
                        "could you disable wireless debugging"))
                && AegisLogic.devOptionsOpenRequest(
                        "can you open developer options")
                && AegisLogic.devOptionsOpenRequest(
                        "could you open developer options"));
        check("NEG-04 l\u1ec7nh r\u00f5 v\u1eabn ch\u1ea1y",
                "on".equals(AegisLogic.adbWifiMode(
                        "please enable wireless debugging"))
                && "off".equals(AegisLogic.adbWifiMode(
                        "disable wireless debugging please"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "b\u1eadt g\u1ee1 l\u1ed7i wifi cho t\u00f4i"))
                && AegisLogic.devOptionsOpenRequest(
                        "m\u1edf t\u00f9y ch\u1ecdn nh\u00e0"
                        + " ph\u00e1t tri\u1ec3n cho t\u00f4i"));
        // BUG-GATEC-NEG-05: regression rộng theo LỚP, cả hai đích.
        // Modal will/might/must/ought/need/dare x i/we, hai chiều.
        for (String modal : new String[]{"will", "might", "must",
                "ought", "need", "dare"})
            for (String subj : new String[]{"i", "we"}) {
                check("NEG-05 modal+subj không chạm: "
                        + modal + " " + subj,
                        AegisLogic.adbWifiMode(modal + " " + subj
                            + " enable wireless debugging").isEmpty()
                        && !AegisLogic.devOptionsOpenRequest(
                            modal + " " + subj
                            + " open developer options"));
                check("NEG-05 subj+modal không chạm: "
                        + subj + " " + modal,
                        AegisLogic.adbWifiMode(subj + " " + modal
                            + " enable wireless debugging").isEmpty()
                        && !AegisLogic.devOptionsOpenRequest(
                            subj + " " + modal
                            + " open developer options"));
            }
        String[] neg05 = {
            // Modal biến thể: ought/need to, trạng từ chen, rút gọn.
            "ought i to enable wireless debugging",
            "we ought to enable wireless debugging",
            "i need to enable wireless debugging",
            "we must enable wireless debugging",
            "i really must enable wireless debugging",
            "dare we enable wireless debugging",
            "we dare enable wireless debugging",
            "i'll enable wireless debugging",
            "we'll open developer options",
            "will you enable wireless debugging",
            "might you open developer options",
            // wh-: why/when/where/who/which/what.
            "why enable wireless debugging",
            "why should we enable wireless debugging",
            "when to enable wireless debugging",
            "when should i open developer options",
            "where to enable wireless debugging",
            "where is wireless debugging enable",
            "who can enable wireless debugging",
            "who should open developer options",
            "which way to enable wireless debugging",
            "which setting to open developer options",
            "what to enable wireless debugging",
            "what does enable wireless debugging do",
            "enable wireless debugging when",
            // aux was/does/did/are/am + supposed.
            "was i supposed to enable wireless debugging",
            "was we supposed to open developer options",
            "does enabling wireless debugging help",
            "does it enable wireless debugging",
            "did i enable wireless debugging",
            "did we open developer options",
            "are we supposed to enable wireless debugging",
            "are you supposed to open developer options",
            "am i supposed to enable wireless debugging",
            "am i to open developer options",
            "i am supposed to enable wireless debugging",
            "we are supposed to open developer options",
            // Giả định suppose/assuming/in case/when we/once we/
            // to enable is safe.
            "suppose we enable wireless debugging",
            "suppose i open developer options",
            "assuming we enable wireless debugging",
            "assuming i open developer options",
            "in case we enable wireless debugging",
            "enable wireless debugging in case",
            "when we enable wireless debugging",
            "when i open developer options",
            "once we enable wireless debugging",
            "once i open developer options",
            "to enable wireless debugging is safe",
            "to open developer options is safe",
            "enabling wireless debugging is safe",
            "enable wireless debugging is safe",
            // Guide steps/walkthrough/method/way/teach/show steps.
            "steps to enable wireless debugging",
            "step to open developer options",
            "walkthrough to enable wireless debugging",
            "walkthrough open developer options",
            "method to enable wireless debugging",
            "method open developer options",
            "way to enable wireless debugging",
            "best way to open developer options",
            "teach me to enable wireless debugging",
            "teach me open developer options",
            "show steps to enable wireless debugging",
            "show me the steps to open developer options",
            "show me steps enable wireless debugging",
            // Việt khi nào/ai/liệu/giả sử/dạy tôi/giải thích/
            // để làm gì.
            "khi nào bật gỡ lỗi wifi",
            "khi nào mở tùy chọn nhà phát triển",
            "ai bật gỡ lỗi wifi",
            "ai mở tùy chọn nhà phát triển",
            "liệu bật gỡ lỗi wifi",
            "liệu mở tùy chọn nhà phát triển",
            "giả sử bật gỡ lỗi wifi",
            "giả sử mở tùy chọn nhà phát triển",
            "dạy tôi bật gỡ lỗi wifi",
            "dạy tôi mở tùy chọn nhà phát triển",
            "giải thích bật gỡ lỗi wifi",
            "giải thích mở tùy chọn nhà phát triển",
            "bật gỡ lỗi wifi để làm gì",
            "mở tùy chọn nhà phát triển để làm gì",
        };
        for (String q : neg05)
            check("NEG-05 không chạm: " + q,
                    q.contains("developer options")
                        || q.contains("phát triển")
                        ? !AegisLogic.devOptionsOpenRequest(q)
                        : AegisLogic.adbWifiMode(q).isEmpty());
        // Positive control NEG-05: can/could/would you + lệnh rõ.
        check("NEG-05 can/could/would you vẫn chạy",
                "on".equals(AegisLogic.adbWifiMode(
                        "can you enable wireless debugging"))
                && "off".equals(AegisLogic.adbWifiMode(
                        "could you disable wireless debugging"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "would you enable wireless debugging"))
                && "off".equals(AegisLogic.adbWifiMode(
                        "would you please disable wireless debugging"))
                && AegisLogic.devOptionsOpenRequest(
                        "can you open developer options")
                && AegisLogic.devOptionsOpenRequest(
                        "could you open developer options")
                && AegisLogic.devOptionsOpenRequest(
                        "would you open developer options"));
        check("NEG-05 lệnh rõ vẫn chạy",
                "on".equals(AegisLogic.adbWifiMode(
                        "please enable wireless debugging"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "enable wireless debugging right away"))
                && "off".equals(AegisLogic.adbWifiMode(
                        "disable wireless debugging please"))
                && "on".equals(AegisLogic.adbWifiMode(
                        "bật gỡ lỗi wifi cho tôi"))
                && "off".equals(AegisLogic.adbWifiMode(
                        "tắt gỡ lỗi wifi cho tôi"))
                && AegisLogic.devOptionsOpenRequest(
                        "mở tùy chọn nhà phát triển cho tôi")
                && AegisLogic.devOptionsOpenRequest(
                        "please open developer options"));
        // NEG-06 ALLOWLIST imperative (Lead chốt đóng lớp parser):
        // chỉ dạng lệnh rõ khớp toàn bộ mới chạy, còn lại không chạm.
        // Positive: mọi tiền tố cho phép x động từ x đích x hậu tố.
        for (String pre : new String[]{"", "please ", "can you ",
                "could you ", "would you ", "would you please ",
                "cho t\u00f4i ", "cho m\u00ecnh "}) {
            check("NEG-06 pos prefix adb: [" + pre + "]",
                    "on".equals(AegisLogic.adbWifiMode(
                        pre + "enable wireless debugging"))
                    && "off".equals(AegisLogic.adbWifiMode(
                        pre + "disable wireless debugging"))
                    && "toggle".equals(AegisLogic.adbWifiMode(
                        pre + "toggle wireless debugging"))
                    && "on".equals(AegisLogic.adbWifiMode(
                        pre + "b\u1eadt g\u1ee1 l\u1ed7i wifi")));
            check("NEG-06 pos prefix dev: [" + pre + "]",
                    AegisLogic.devOptionsOpenRequest(
                        pre + "open developer options")
                    && AegisLogic.devOptionsOpenRequest(
                        pre + "m\u1edf t\u00f9y ch\u1ecdn"
                        + " nh\u00e0 ph\u00e1t tri\u1ec3n"));
        }
        for (String suf : new String[]{"", " cho t\u00f4i",
                " cho m\u00ecnh", " please", " right away", " ngay",
                " ngay cho t\u00f4i", " please right away"}) {
            check("NEG-06 pos suffix adb: [" + suf + "]",
                    "on".equals(AegisLogic.adbWifiMode(
                        "enable wireless debugging" + suf))
                    && "off".equals(AegisLogic.adbWifiMode(
                        "t\u1eaft g\u1ee1 l\u1ed7i kh\u00f4ng"
                        + " d\u00e2y" + suf)));
            check("NEG-06 pos suffix dev: [" + suf + "]",
                    AegisLogic.devOptionsOpenRequest(
                        "open developer options" + suf));
        }
        check("NEG-06 pos v\u00e0o + mid cho t\u00f4i + adb wifi",
                AegisLogic.devOptionsOpenRequest(
                    "v\u00e0o t\u00f9y ch\u1ecdn nh\u00e0"
                    + " ph\u00e1t tri\u1ec3n")
                && "on".equals(AegisLogic.adbWifiMode(
                    "b\u1eadt cho t\u00f4i g\u1ee1 l\u1ed7i wifi"))
                && "toggle".equals(AegisLogic.adbWifiMode(
                    "\u0111\u1ed5i adb wifi"))
                && AegisLogic.devOptionsOpenRequest(
                    "m\u1edf cho t\u00f4i t\u00f9y ch\u1ecdn"
                    + " nh\u00e0 ph\u00e1t tri\u1ec3n"));
        // Negative NEG-06: toàn bộ lớp lỗ Gate C (81 probe) + lớp
        // mới ngoài allowlist, cả hai đích, phải không chạm.
        String[][] neg06Pairs = {
            {"enable wireless debugging", "open developer options"},
        };
        String[] neg06Templates = {
            // modal + 2 trạng từ / going to / have to / gotta
            "i really truly will %s", "we really truly might %s",
            "i really truly must %s", "we really truly ought %s",
            "i really truly need %s", "we really truly dare %s",
            "i am going to %s", "we are going to %s",
            "i have to %s", "we have to %s", "i've got to %s",
            "we gotta %s", "you have to %s", "you must %s",
            "you should %s", "you will %s", "you can %s",
            // wh-derived + aux have/has/had/is-are there
            "whenever we %s", "wherever i %s", "whoever %s",
            "whatever we %s", "whichever %s", "whose %s",
            "whom %s", "have i to %s", "has it to %s",
            "had we to %s", "have you %s", "is there %s",
            "are there %s", "has anyone %s",
            // giả định once/after/before you, unless, provided...
            "once you %s", "after you %s", "before you %s",
            "unless we %s", "provided we %s", "presuming we %s",
            "hypothetically %s", "in the event we %s",
            "as long as we %s", "supposing you %s",
            "in case you %s", "when you %s", "if you %s",
            // hướng dẫn procedure/process/explain/describe/show me
            "procedure to %s", "process to %s", "explain %s",
            "describe how to %s", "demonstrate %s",
            "walk me through %s", "show me %s",
            "show me how to %s", "tutorial %s", "guide %s",
            // muốn/nhờ gián tiếp, thêm chữ bất kỳ, dấu hỏi
            "i want you to %s", "i need you to %s",
            "would you mind %s", "could you possibly %s",
            "can you please please %s", "please please %s",
            "kindly %s", "just %s", "now %s", "%s now",
            "%s tomorrow", "%s for me", "%s?", "can you %s?",
            "please %s?",
            "turn on wireless debugging",
            "enable the wireless debugging",
            "open the developer options",
        };
        for (String t : neg06Templates) {
            String adb = String.format(t, neg06Pairs[0][0]);
            String dev = String.format(t, neg06Pairs[0][1]);
            // Template không có %s (turn on/enable the/open the)
            // chỉ kiểm đúng đích của nó.
            if (t.contains("%s")) {
                check("NEG-06 không chạm adb: " + adb,
                        AegisLogic.adbWifiMode(adb).isEmpty());
                check("NEG-06 không chạm dev: " + dev,
                        !AegisLogic.devOptionsOpenRequest(dev));
            } else if (t.contains("developer")) {
                check("NEG-06 không chạm dev: " + t,
                        !AegisLogic.devOptionsOpenRequest(t));
            } else {
                check("NEG-06 không chạm adb: " + t,
                        AegisLogic.adbWifiMode(t).isEmpty());
            }
        }
        check("NEG-06 hai lệnh ghép không chạm",
                AegisLogic.adbWifiMode("enable wireless debugging"
                    + " and open developer options").isEmpty()
                && !AegisLogic.devOptionsOpenRequest(
                    "open developer options and enable"
                    + " wireless debugging"));
        String[] neg06Vi = {
            "d\u1ea1y anh b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "d\u1ea1y ch\u1ecb m\u1edf t\u00f9y ch\u1ecdn"
                + " nh\u00e0 ph\u00e1t tri\u1ec3n",
            "d\u1ea1y b\u1ea1n b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "bao gi\u1edd b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "l\u00fac n\u00e0o m\u1edf t\u00f9y ch\u1ecdn"
                + " nh\u00e0 ph\u00e1t tri\u1ec3n",
            "gi\u1ea3 d\u1ee5 b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "v\u00ed d\u1ee5 m\u1edf t\u00f9y ch\u1ecdn"
                + " nh\u00e0 ph\u00e1t tri\u1ec3n",
            "ch\u1ec9 t\u00f4i b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "ng\u01b0\u1eddi n\u00e0o b\u1eadt g\u1ee1"
                + " l\u1ed7i wifi",
            "h\u00e3y b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "gi\u00fap t\u00f4i b\u1eadt g\u1ee1 l\u1ed7i wifi",
            "b\u1eadt gi\u00fap t\u00f4i g\u1ee1 l\u1ed7i wifi",
            "b\u1eadt g\u1ee1 l\u1ed7i wifi \u0111i",
            "\u0111\u1ee3i g\u1ee1 l\u1ed7i wifi",
            "b\u1eadt g\u1ee1 l\u1ed7i wifi ng\u00e0y mai",
            "m\u1edf t\u00f9y ch\u1ecdn nh\u00e0 ph\u00e1t"
                + " tri\u1ec3n \u0111i",
        };
        for (String q : neg06Vi)
            check("NEG-06 Vi không chạm: " + q,
                    q.contains("ph\u00e1t tri\u1ec3n")
                        ? !AegisLogic.devOptionsOpenRequest(q)
                        : AegisLogic.adbWifiMode(q).isEmpty());
        // Gate C BUG-09118-02: switch chỉ cùng hàng/bounds nhãn.
        check("switch cùng hàng nhãn",
                AegisLogic.switchSameRowAsLabel(100, 220, 130, 190));
        check("switch hàng kề dưới không chạm",
                !AegisLogic.switchSameRowAsLabel(100, 220, 240, 300));
        check("switch hàng kề trên không chạm",
                !AegisLogic.switchSameRowAsLabel(300, 420, 180, 240));
        check("switch tâm ngoài bounds dù chồng mép",
                !AegisLogic.switchSameRowAsLabel(100, 220, 200, 280));
        check("switch bounds hỏng không chạm",
                !AegisLogic.switchSameRowAsLabel(220, 100, 130, 190)
                && !AegisLogic.switchSameRowAsLabel(100, 220, 0, 0));
        System.out.println("ALL AEGIS LOGIC TESTS PASS (" + n + " checks)");
    }
}
