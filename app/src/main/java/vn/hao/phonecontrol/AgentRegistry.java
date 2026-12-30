package vn.hao.phonecontrol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Registry Danh sách AI: ĐÚNG Lead + 6 subagent canonical
 * (AegisLogic.canonicalAgents), bền qua cài đè/restart. Thẻ
 * legacy ngoài roster (Code/UI/Debug/Build/Helper/Aegis/Chờ/
 * Nghiên cứu/agent lạ) bị dọn ở mọi đường vào (update/
 * importLegacy/restore) và không bao giờ serialize lại, nên
 * file v2 cũ còn 9 thẻ (0.9.113: Lead+6 + Debug/Build) tự
 * sạch ngay lần persist đầu sau nâng cấp, cài đè tiếp không
 * hồi sinh. KHÔNG đoán map legacy sang vai mới (Debug cũ
 * không rõ Debug-Emulator hay Debug-Device, Code/UI/Build cũng
 * vậy): thẻ canonical chưa có event thật thì Tắt/chưa dữ
 * kiện, không bịa attribution. Event legacy vẫn lái pha
 * chính icon/bubble ở coordinator như cũ, chỉ không có thẻ.
 *
 * Logic thuần, không Android/org.json: test được trên JVM thường.
 * FloatingButton (coordinator) chỉ nối dây:
 *
 *   // Load một lần lúc ensureJournalLoaded (file trong filesDir
 *   // sống qua adb install -r/cài đè, chỉ mất khi gỡ app/xoá data):
 *   AgentRegistry registry = new AgentRegistry();
 *   registry.restore(readUtf8(new File(filesDir,
 *           AgentRegistry.PERSIST_FILE)));   // vắng file: bỏ qua
 *   // Migration một lần từ aegis-agents.json cũ (nếu file mới
 *   // chưa có): parse JSONArray rồi registry.importLegacy(...) từng
 *   // record, giữ nguyên startedAt/lastSeen/terminalAt cũ.
 *
 *   // Mỗi progress event thật (kể cả khi không nhận vào pha chính):
 *   registry.update(agent, state, title, detail, doneDetail,
 *           nextDetail, step, total, completed, subCurrent,
 *           subTotal, error, System.currentTimeMillis());
 *   writeFileAtomic(tmp, new File(filesDir,
 *           AgentRegistry.PERSIST_FILE),
 *           registry.serialize().getBytes(UTF_8));
 *
 *   // Tab Danh sách AI + status agents: luôn đúng 7 hàng
 *   // canonical, không hàng phụ; chưa có
 *   // dữ kiện thì hasData=false, không bịa. snapshot() đã xếp
 *   // thứ tự hiển thị: active trước off, trong active AI đang
 *   // thao tác máy (phoneOp owner) trước, rồi % cao trước, rồi
 *   // lastSeen mới trước, hoà thì thứ tự canonical. Row.sortKey
 *   // xếp tăng dần theo chuỗi cho đúng thứ tự đó để UI không tự
 *   // suy lại; snapshotCanonical() giữ thứ tự canonical gốc.
 *   registry.setPhoneOpOwner(smallOpAgent); // "" khi hết thao tác
 *   for (AgentRegistry.Row r : registry.snapshot(nowMs)) { ... }
 *
 * Một chủ sở hữu trạng thái: registry giữ record + mốc thời gian;
 * %/active/stateVi/giây pha-tổng đều suy ra tại snapshot(nowMs)
 * bằng AegisLogic, không lưu % cứng dễ stale. Heartbeat trùng hệt
 * không reset giây pha; đổi state/bước/bước con/detail/lỗi là pha
 * mới. Xong/kẹt/mất tín hiệu thì giây pha + giây tổng đóng băng ở
 * mốc kết thúc/lastSeen thật, không tăng tiếp sau restart.
 */
final class AgentRegistry {
    /** File persist trong filesDir (coordinator ghi nguyên tử
     *  tmp+fsync+rename như journal; format v2 riêng, không đè
     *  aegis-agents.json cũ để migration/rollback còn đường). */
    static final String PERSIST_FILE = "aegis-agents-v2.txt";
    private static final String HEADER = "AEGIS-AGENTS\t2";
    /** Trần record = đúng roster Lead+6: ngoài roster không
     *  được nhận nên file/registry không phình vì agent lạ,
     *  legacy hay replay. */
    static final int MAX_RECORDS =
            AegisLogic.canonicalAgents().length;
    private static final int MAX_FIELD_CHARS = 4000;
    private static final int MAX_INPUT_CHARS = 4_000_000;
    private static final int FIELD_COUNT = 16;

    private final LinkedHashMap<String, Record> records =
            new LinkedHashMap<>();
    /** AI đang giữ thao tác máy (phoneOp owner), transient: không
     *  persist, restart/cài đè thì hết thao tác thật nên không
     *  khôi phục owner cũ. Coordinator set theo token phoneOp. */
    private String phoneOpOwner = "";

    private static final class Record {
        String agent = "", state = "", title = "", detail = "";
        String doneDetail = "", nextDetail = "", error = "";
        int step, total, completed, subCurrent, subTotal;
        long startedAtMs, lastSeenMs, terminalAtMs, phaseStartedAtMs;
    }

    /** Một hàng Danh sách AI tại mốc nowMs (bất biến, đủ trường
     *  Hào chốt: hoạt động/tắt, thời gian hoạt động, nhiệm vụ,
     *  đang làm, bước, %, giây pha/tổng, lỗi). */
    static final class Row {
        final String agent, state, stateVi, presence, title, detail;
        final String doneDetail, nextDetail, error;
        final boolean active, hasData, phoneOpOwner;
        /** Nhóm xếp hiển thị: 0 active+thao tác máy, 1 active,
         *  2 không active (off/kẹt/xong/mất tín hiệu/chưa dữ kiện). */
        final int sortGroup, canonicalIndex;
        /** Khóa xếp tăng dần theo chuỗi = thứ tự snapshot(). */
        final String sortKey;
        final int stepCurrent, stepTotal, completedSteps;
        final int subCurrent, subTotal, percent;
        final long startedAtMs, lastSeenMs, terminalAtMs;
        final long phaseStartedAtMs, activeSeconds, phaseSeconds;
        final long lastSeenAgeMs;
        Row(String agent, String state, String stateVi, boolean active,
                boolean hasData, String title, String detail,
                String doneDetail, String nextDetail, String error,
                int step, int total, int completed, int subCurrent,
                int subTotal, int percent, long startedAtMs,
                long lastSeenMs, long terminalAtMs,
                long phaseStartedAtMs, long activeSeconds,
                long phaseSeconds, long lastSeenAgeMs,
                boolean phoneOpOwner) {
            this.agent = agent; this.state = state;
            this.stateVi = stateVi; this.active = active;
            this.presence = AegisLogic.agentPresence(state,
                    active, hasData);
            this.hasData = hasData; this.title = title;
            this.detail = detail; this.doneDetail = doneDetail;
            this.nextDetail = nextDetail; this.error = error;
            this.stepCurrent = step; this.stepTotal = total;
            this.completedSteps = completed;
            this.subCurrent = subCurrent; this.subTotal = subTotal;
            this.percent = percent; this.startedAtMs = startedAtMs;
            this.lastSeenMs = lastSeenMs;
            this.terminalAtMs = terminalAtMs;
            this.phaseStartedAtMs = phaseStartedAtMs;
            this.activeSeconds = activeSeconds;
            this.phaseSeconds = phaseSeconds;
            this.lastSeenAgeMs = lastSeenAgeMs;
            this.phoneOpOwner = phoneOpOwner;
            this.sortGroup = active ? (phoneOpOwner ? 0 : 1) : 2;
            this.canonicalIndex = canonicalIndexOf(agent);
            int pctKey = percent < 0 ? 101 : 100 - percent;
            this.sortKey = String.format(java.util.Locale.ROOT,
                    "%d|%03d|%020d|%02d|%s", sortGroup, pctKey,
                    Long.MAX_VALUE - Math.max(0, lastSeenMs),
                    canonicalIndex < 0 ? 99 : canonicalIndex, agent);
        }
        /** Dòng meta gọn cho thẻ Danh sách AI (UI wrap, không cắt
         *  chữ): bước/%/giây pha-tổng; chưa dữ kiện ghi rõ. */
        String metaLine() {
            if (!hasData) return "Chưa có dữ kiện progress";
            StringBuilder b = new StringBuilder();
            if (stepTotal > 0)
                b.append("Bước ").append(stepCurrent).append('/')
                 .append(stepTotal).append(" · ")
                 .append(Math.max(0, percent)).append('%');
            if (subTotal > 0)
                b.append(b.length() > 0 ? " · " : "")
                 .append("bước con ").append(subCurrent).append('/')
                 .append(subTotal);
            b.append(b.length() > 0 ? " · " : "")
             .append("pha ").append(phaseSeconds)
             .append("s/tổng ").append(activeSeconds).append('s');
            return b.toString();
        }
    }

    private static int canonicalIndexOf(String agent) {
        String[] canon = AegisLogic.canonicalAgents();
        for (int i = 0; i < canon.length; i++)
            if (canon[i].equals(agent)) return i;
        return -1;
    }

    /** Kết quả restore: loaded record canonical nhận vào,
     *  pruned record legacy/ngoài roster bị dọn (không phải lỗi,
     *  không serialize lại), skipped record hỏng/cũ hơn bản RAM
     *  bị bỏ (phần còn lại vẫn load, không mất cả registry vì
     *  một record hỏng), error rỗng nếu header/format đúng. */
    static final class RestoreResult {
        final int loaded, skipped, pruned;
        final String error;
        RestoreResult(int loaded, int skipped, int pruned,
                String error) {
            this.loaded = loaded; this.skipped = skipped;
            this.pruned = pruned; this.error = error;
        }
    }

    /** Chỉ roster Lead+6 mới có thẻ/record; tên đã chuẩn hoá
     *  qua AegisLogic.canonicalAgentName trước khi hỏi. */
    private static boolean isRosterAgent(String canonicalName) {
        return AegisLogic.isCanonicalAgent(canonicalName);
    }

    /**
     * Cập nhật từ một progress event thật. Tên agent chuẩn hoá qua
     * AegisLogic.canonicalAgentName (tương thích chuỗi tự do cũ);
     * subCurrent/subTotal là của chính event này, không lấy biến
     * toàn cục của pha chính. Trả false nếu agent rỗng, ngoài
     * roster Lead+6 (legacy Build/Code/UI/Debug... không tạo
     * thẻ), timestamp không hợp lệ, hoặc event cũ hơn lastSeen
     * đã ghi (replay/clock lùi không được kéo lastSeen lùi làm
     * thẻ mất tín hiệu oan hay hồi sinh state cũ đè state mới;
     * event cùng mili-giây vẫn nhận theo thứ tự gọi).
     */
    synchronized boolean update(String agent, String state,
            String title, String detail, String doneDetail,
            String nextDetail, int step, int total, int completed,
            int subCurrent, int subTotal, String error, long nowMs) {
        String name = AegisLogic.canonicalAgentName(agent);
        if (!isRosterAgent(name) || nowMs <= 0) return false;
        Record existing = records.get(name);
        if (existing != null && nowMs < existing.lastSeenMs)
            return false;
        String st = cap(state), ti = cap(title), de = cap(detail);
        String done = cap(doneDetail), next = cap(nextDetail);
        String err = cap(error);
        int s = clampStep(step), t = clampStep(total);
        int c = clampStep(completed), sc = clampStep(subCurrent);
        int stot = clampStep(subTotal);
        Record r = records.get(name);
        boolean fresh = r == null || AegisLogic.agentStartedAtResets(
                true, r.state, r.step, r.total, r.completed,
                r.lastSeenMs, st, s, t, c, nowMs, r.title, ti);
        if (r == null) {
            r = new Record();
            r.agent = name;
            records.put(name, r);
        }
        // Giây pha reset chỉ khi pha thật đổi; heartbeat trùng hệt
        // mọi trường hiển thị giữ nguyên phaseStartedAtMs.
        boolean phaseChanged = fresh || !st.equals(r.state)
                || s != r.step || t != r.total || c != r.completed
                || sc != r.subCurrent || stot != r.subTotal
                || !ti.equals(r.title) || !de.equals(r.detail)
                || !done.equals(r.doneDetail)
                || !next.equals(r.nextDetail) || !err.equals(r.error);
        long prevTerminalAtMs = r.terminalAtMs;
        long prevLastSeenMs = r.lastSeenMs;
        String prevState = r.state;
        r.state = st; r.title = ti; r.detail = de;
        r.doneDetail = done; r.nextDetail = next; r.error = err;
        r.step = s; r.total = t; r.completed = c;
        r.subCurrent = sc; r.subTotal = stot;
        r.lastSeenMs = nowMs;
        if (fresh || r.startedAtMs <= 0) r.startedAtMs = nowMs;
        if (phaseChanged || r.phaseStartedAtMs <= 0)
            r.phaseStartedAtMs = nowMs;
        r.terminalAtMs = AegisLogic.nextTerminalAtMs(fresh,
                prevState, prevTerminalAtMs, prevLastSeenMs, st, nowMs);
        return true;
    }

    /**
     * Nạp một record đã persist (migration aegis-agents.json cũ
     * hoặc restore): giữ nguyên mốc thời gian, bản trong RAM
     * thắng khi lastSeen bằng hoặc mới hơn (restore/migration
     * chạy lại không đè dữ kiện live cùng mốc, không kéo
     * lastSeen lùi gây mất tín hiệu oan). Record legacy/ngoài
     * roster bị từ chối: migration file cũ chỉ mang canonical
     * sang, thẻ Code/UI/Debug/Build cũ chết tại đây. phaseStarted
     * <= 0 (record cũ không có) lấy lastSeen: giây pha không bịa
     * dài hơn dữ kiện thật. Trả true nếu record được nhận.
     */
    synchronized boolean importLegacy(String agent, String state,
            String title, String detail, String doneDetail,
            String nextDetail, int step, int total, int completed,
            int subCurrent, int subTotal, String error,
            long startedAtMs, long lastSeenMs, long terminalAtMs,
            long phaseStartedAtMs) {
        String name = AegisLogic.canonicalAgentName(agent);
        if (!isRosterAgent(name)) return false;
        Record cur = records.get(name);
        if (cur != null && cur.lastSeenMs >= lastSeenMs)
            return false;
        if (cur == null) {
            cur = new Record();
            cur.agent = name;
            records.put(name, cur);
        }
        cur.state = cap(state); cur.title = cap(title);
        cur.detail = cap(detail); cur.doneDetail = cap(doneDetail);
        cur.nextDetail = cap(nextDetail); cur.error = cap(error);
        cur.step = clampStep(step); cur.total = clampStep(total);
        cur.completed = clampStep(completed);
        cur.subCurrent = clampStep(subCurrent);
        cur.subTotal = clampStep(subTotal);
        cur.startedAtMs = Math.max(0, startedAtMs);
        cur.lastSeenMs = Math.max(0, lastSeenMs);
        cur.terminalAtMs = Math.max(0, terminalAtMs);
        cur.phaseStartedAtMs = phaseStartedAtMs > 0
                ? phaseStartedAtMs : cur.lastSeenMs;
        return true;
    }

    /** Ghi AI đang thao tác máy (phoneOp owner) để xếp đầu nhóm
     *  active; ""/null khi hết thao tác. Chỉ có tác dụng xếp hạng
     *  khi agent đó đang active thật, owner tắt/mất tín hiệu không
     *  nhảy lên đầu. Owner legacy/ngoài roster (Build/Debug cũ
     *  đang thao tác máy) không có thẻ nên xoá owner, không giữ
     *  badge stale cho thẻ canonical trước đó. Trả true nếu đổi. */
    synchronized boolean setPhoneOpOwner(String agent) {
        String name = AegisLogic.canonicalAgentName(agent);
        if (!isRosterAgent(name)) name = "";
        if (name.equals(phoneOpOwner)) return false;
        phoneOpOwner = name;
        return true;
    }

    synchronized String phoneOpOwner() { return phoneOpOwner; }

    /** Thứ tự hiển thị Danh sách AI: active trước off; trong
     *  active, phoneOp owner trước; rồi % cao trước (% chưa biết
     *  -1 xếp cuối nhóm), lastSeen mới trước, hoà thì thứ tự
     *  canonical rồi tên. Đúng 7 hàng Lead+6, không hàng phụ;
     *  canonical chưa có dữ kiện vẫn có hàng Tắt/hasData=false. */
    synchronized List<Row> snapshot(long nowMs) {
        List<Row> out = snapshotCanonicalLocked(nowMs);
        out.sort((a, b) -> a.sortKey.compareTo(b.sortKey));
        return out;
    }

    /** Thứ tự canonical gốc (đúng Lead + 6 subagent) cho
     *  status/debug cần thứ tự ổn định. */
    synchronized List<Row> snapshotCanonical(long nowMs) {
        return snapshotCanonicalLocked(nowMs);
    }

    private List<Row> snapshotCanonicalLocked(long nowMs) {
        List<Row> out = new ArrayList<>();
        for (String name : AegisLogic.canonicalAgents())
            out.add(rowForLocked(name, nowMs));
        return out;
    }

    synchronized Row rowFor(String agent, long nowMs) {
        return rowForLocked(AegisLogic.canonicalAgentName(agent),
                nowMs);
    }

    synchronized int size() { return records.size(); }

    private Row rowForLocked(String name, long nowMs) {
        Record r = records.get(name);
        if (r == null) return new Row(name, "off",
                AegisLogic.agentStateVi("off", false, false),
                false, false, "", "Chưa có dữ kiện progress",
                "", "", "", 0, 0, 0, 0, 0, -1,
                0, 0, 0, 0, 0, 0, -1, false);
        return toRow(r, nowMs);
    }

    private Row toRow(Record r, long nowMs) {
        boolean active = AegisLogic.agentActive(r.state,
                r.lastSeenMs, nowMs);
        // Đang chạy: giây tính tới now. Đã xong/kẹt/mất tín hiệu:
        // đóng băng ở mốc kết thúc đầu tiên (hoặc lastSeen), kể cả
        // sau restart/cài đè, không cộng thời gian process chết.
        long endMs = active ? nowMs
                : r.terminalAtMs > 0 ? r.terminalAtMs : r.lastSeenMs;
        long activeSeconds = r.startedAtMs > 0
                ? Math.max(0, (endMs - r.startedAtMs) / 1000) : 0;
        long phaseSeconds = r.phaseStartedAtMs > 0
                ? Math.max(0, (endMs - r.phaseStartedAtMs) / 1000) : 0;
        return new Row(r.agent, r.state,
                AegisLogic.agentStateVi(r.state, active, true),
                active, true, r.title, r.detail, r.doneDetail,
                r.nextDetail, r.error, r.step, r.total, r.completed,
                r.subCurrent, r.subTotal,
                AegisLogic.progressPercent(r.completed, r.total,
                        r.subCurrent, r.subTotal),
                r.startedAtMs, r.lastSeenMs, r.terminalAtMs,
                r.phaseStartedAtMs, activeSeconds, phaseSeconds,
                // Clock lệch (lastSeen ở tương lai): tuổi tín
                // hiệu kẹp 0, active vẫn đúng qua agentActive.
                r.lastSeenMs > 0
                        ? Math.max(0, nowMs - r.lastSeenMs) : -1,
                r.agent.equals(phoneOpOwner));
    }

    /**
     * Serialize toàn registry để coordinator ghi nguyên tử vào
     * filesDir/PERSIST_FILE. Trường chuỗi ghi length-prefix
     * (len:value) nên newline/pipe/dấu hai chấm/Unicode trong
     * title/detail/error không phá format; % không lưu (suy ra).
     */
    synchronized String serialize() {
        StringBuilder b = new StringBuilder(HEADER).append('\n');
        for (Record r : records.values()) {
            // Phòng thủ tầng cuối: record ngoài roster (nếu lọt
            // bằng đường nào khác) không ghi lại xuống file.
            if (!isRosterAgent(r.agent)) continue;
            field(b, r.agent); field(b, r.state); field(b, r.title);
            field(b, r.detail); field(b, r.doneDetail);
            field(b, r.nextDetail); field(b, r.error);
            field(b, Integer.toString(r.step));
            field(b, Integer.toString(r.total));
            field(b, Integer.toString(r.completed));
            field(b, Integer.toString(r.subCurrent));
            field(b, Integer.toString(r.subTotal));
            field(b, Long.toString(r.startedAtMs));
            field(b, Long.toString(r.lastSeenMs));
            field(b, Long.toString(r.terminalAtMs));
            field(b, Long.toString(r.phaseStartedAtMs));
            b.append('\n');
        }
        return b.toString();
    }

    /**
     * Khôi phục từ nội dung PERSIST_FILE, merge vào registry hiện
     * tại (record RAM bằng/mới hơn thắng). Rỗng/null = chưa có
     * dữ kiện, không lỗi. Header sai = error, không nhận record
     * nào (coordinator cách ly file hỏng như journal). Record
     * legacy/ngoài roster bị pruned (dọn thẻ cũ bền qua cài đè:
     * serialize sau restore không còn chúng), record hỏng lẻ
     * bị skipped, record canonical tốt còn lại vẫn load.
     */
    synchronized RestoreResult restore(String content) {
        if (content == null || content.trim().isEmpty())
            return new RestoreResult(0, 0, 0, "");
        if (content.length() > MAX_INPUT_CHARS)
            return new RestoreResult(0, 0, 0, "input_too_large");
        int nl = content.indexOf('\n');
        String header = (nl < 0 ? content : content.substring(0, nl))
                .trim();
        if (!HEADER.equals(header))
            return new RestoreResult(0, 0, 0, "bad_header");
        int pos = nl < 0 ? content.length() : nl + 1;
        int loaded = 0, skipped = 0, pruned = 0;
        while (pos < content.length()) {
            // Bỏ newline phân cách record/rỗng cuối file.
            while (pos < content.length()
                    && (content.charAt(pos) == '\n'
                            || content.charAt(pos) == '\r'))
                pos++;
            if (pos >= content.length()) break;
            String[] f = new String[FIELD_COUNT];
            int p = pos;
            boolean ok = true;
            for (int i = 0; i < FIELD_COUNT && ok; i++) {
                int colon = content.indexOf(':', p);
                if (colon < 0 || colon - p > 7) { ok = false; break; }
                int len;
                try {
                    len = Integer.parseInt(
                            content.substring(p, colon));
                } catch (NumberFormatException e) {
                    ok = false; break;
                }
                int start = colon + 1;
                if (len < 0 || len > MAX_FIELD_CHARS * 2
                        || start + len > content.length()) {
                    ok = false; break;
                }
                f[i] = content.substring(start, start + len);
                p = start + len;
                if (p >= content.length()
                        || content.charAt(p) != '|') {
                    ok = false; break;
                }
                p++;
            }
            if (!ok) {
                // Record hỏng: bỏ tới cuối dòng, load tiếp record sau.
                skipped++;
                int eol = content.indexOf('\n', pos);
                if (eol < 0) break;
                pos = eol + 1;
                continue;
            }
            pos = p;
            String recName = AegisLogic.canonicalAgentName(f[0]);
            if (recName.isEmpty()) { skipped++; continue; }
            if (!isRosterAgent(recName)) { pruned++; continue; }
            try {
                boolean accepted = importLegacy(f[0], f[1], f[2], f[3],
                        f[4], f[5], Integer.parseInt(f[7]),
                        Integer.parseInt(f[8]),
                        Integer.parseInt(f[9]),
                        Integer.parseInt(f[10]),
                        Integer.parseInt(f[11]), f[6],
                        Long.parseLong(f[12]), Long.parseLong(f[13]),
                        Long.parseLong(f[14]), Long.parseLong(f[15]));
                if (accepted) loaded++; else skipped++;
            } catch (NumberFormatException e) {
                skipped++;
            }
        }
        return new RestoreResult(loaded, skipped, pruned, "");
    }

    private static void field(StringBuilder b, String v) {
        String s = v == null ? "" : v;
        b.append(s.length()).append(':').append(s).append('|');
    }

    private static String cap(String s) {
        if (s == null) return "";
        return s.length() <= MAX_FIELD_CHARS ? s
                : s.substring(0, MAX_FIELD_CHARS);
    }

    private static int clampStep(int v) {
        return Math.max(0, Math.min(AegisLogic.PROGRESS_STEP_MAX, v));
    }
}
