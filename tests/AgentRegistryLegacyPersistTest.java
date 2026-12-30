package vn.hao.phonecontrol;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * Test JVM thay Robolectric/emulator cho scope registry:
 * mô phỏng cài đè bằng file thật (thư mục tạm đóng vai
 * filesDir sống qua adb install -r), file v2 nhiễm legacy
 * kiểu 0.9.113 (Lead+6 + Debug/Build = 9 thẻ), migration
 * aegis-agents.json cũ, và active/off realtime qua restart.
 *
 * Vì sao không Robolectric ở đợt này (bằng chứng 30/12/2026):
 * máy không /dev/kvm (emulator x86_64 không boot), repo không
 * Gradle/Maven và không cache ~/.m2/~/.gradle; Robolectric
 * 4.14.1 có 17 dependency trực tiếp trong POM (transitive
 * nhiều hơn: guava/asm/bytebuddy/sqlite4java...) cộng
 * android-all-instrumented API 34 tải runtime 151.142.227
 * bytes, trong khi harness hiện tại chỉ javac/java thuần và
 * AgentRegistry không dùng Android API nào nên Robolectric
 * không thêm coverage cho logic này. Mạng Maven Central có
 * (HEAD 200) — giới hạn là tooling/scope, không phải mạng.
 * Robolectric chỉ đáng dựng khi test FloatingButton render
 * thật (ngoài scope đợt này, cần quyết định dependency riêng).
 *
 * Chạy: javac AegisLogic.java AgentRegistry.java
 * tests/AgentRegistryLegacyPersistTest.java rồi
 * java vn.hao.phonecontrol.AgentRegistryLegacyPersistTest
 */
public final class AgentRegistryLegacyPersistTest {
    static int n = 0;
    static void check(String name, boolean cond) {
        if (!cond) throw new AssertionError(name);
        n++; System.out.println("PASS " + name);
    }
    static AgentRegistry.Row row(List<AgentRegistry.Row> rows,
            String agent) {
        for (AgentRegistry.Row r : rows)
            if (r.agent.equals(agent)) return r;
        throw new AssertionError("thiếu hàng " + agent);
    }
    /** Dựng một record v2 đúng format length-prefix của
     *  AgentRegistry.serialize, độc lập với code hiện tại để
     *  tái tạo file cũ có legacy mà bản mới không ghi nữa. */
    static String rec(String agent, String state, String title,
            String detail, String done, String next, String error,
            int step, int total, int completed, int subCur,
            int subTotal, long startedAt, long lastSeen,
            long terminalAt, long phaseStarted) {
        String[] f = {agent, state, title, detail, done, next,
                error, Integer.toString(step),
                Integer.toString(total),
                Integer.toString(completed),
                Integer.toString(subCur), Integer.toString(subTotal),
                Long.toString(startedAt), Long.toString(lastSeen),
                Long.toString(terminalAt),
                Long.toString(phaseStarted)};
        StringBuilder b = new StringBuilder();
        for (String v : f)
            b.append(v.length()).append(':').append(v).append('|');
        return b.append('\n').toString();
    }
    /** Ghi nguyên tử tmp+rename như coordinator persistAgents. */
    static void writeAtomic(File dst, String content)
            throws Exception {
        File tmp = new File(dst.getParentFile(),
                dst.getName() + ".tmp");
        Files.write(tmp.toPath(),
                content.getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), dst.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }
    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }
    static boolean hasRecordLine(String content, String agent) {
        return content.contains("\n" + agent.length() + ":"
                + agent + "|");
    }

    public static void main(String[] args) throws Exception {
        long t = 1_800_000_000_000L;
        Path dir = Files.createTempDirectory("aegis-registry-test");
        File v2 = new File(dir.toFile(),
                AgentRegistry.PERSIST_FILE);
        try {
            // File v2 kiểu 0.9.113 trên máy: 7 canonical +
            // Debug kẹt cũ + Build đang chạy = 9 thẻ.
            String contaminated = "AEGIS-AGENTS\t2\n"
                + rec("Lead", "processing", "Hợp nhất đợt mới",
                        "Đang điều phối", "Đã giao việc",
                        "Chờ báo cáo", "", 2, 4, 1, 3, 6,
                        t - 400000, t, 0, t - 60000)
                + rec("Code-Main", "processing", "Sửa registry",
                        "Đang code", "", "Test", "", 1, 2, 0, 0, 0,
                        t - 100000, t - 5000, 0, t - 100000)
                + rec("Code-Sup", "done", "Helper xong",
                        "Đã xong", "Xong", "", "", 2, 2, 2, 0, 0,
                        t - 200000, t - 100000, t - 100000,
                        t - 100000)
                + rec("UI-Emulator", "processing", "Panel", "Đang sửa",
                        "", "Kiểm", "", 1, 2, 0, 0, 0,
                        t - 50000, t - 10000, 0, t - 50000)
                + rec("UI-Device", "done", "Icon xong", "Đã xong",
                        "Xong", "", "", 2, 2, 2, 0, 0,
                        t - 200000, t - 90000, t - 90000, t - 90000)
                + rec("Debug-Emulator", "processing", "Rà logic",
                        "Đang rà", "", "Báo", "", 1, 2, 0, 0, 0,
                        t - 30000, t - 2000, 0, t - 30000)
                + rec("Debug-Device", "processing", "Kiểm máy",
                        "Đang kiểm", "", "Báo", "", 1, 2, 0, 0, 0,
                        t - 30000, t - 3000, 0, t - 30000)
                + rec("Debug", "stuck", "Watchdog cũ", "Kẹt cũ",
                        "", "", "watchdog hết hạn", 4, 4, 3, 10, 10,
                        t - 5866000, t - 5000000, t - 5000000,
                        t - 5000000)
                + rec("Build", "processing", "Dựng APK cũ",
                        "Đang dựng", "", "Chờ", "", 6, 6, 6, 6, 6,
                        t - 80000, t - 1000, 0, t - 80000);
            writeAtomic(v2, contaminated);

            // Cài đè lần 1 (process mới, filesDir giữ nguyên):
            // restore dọn legacy, canonical giữ nguyên dữ kiện.
            AgentRegistry afterUpgrade = new AgentRegistry();
            AgentRegistry.RestoreResult rr =
                    afterUpgrade.restore(read(v2));
            List<AgentRegistry.Row> rows =
                    afterUpgrade.snapshotCanonical(t + 10000);
            check("cài đè: loaded 7 canonical, pruned 2 legacy",
                    rr.loaded == 7 && rr.pruned == 2
                    && rr.skipped == 0 && rr.error.isEmpty()
                    && afterUpgrade.size() == 7);
            check("đúng Lead+6 theo thứ tự canonical",
                    rows.size() == 7
                    && "Lead".equals(rows.get(0).agent)
                    && "Code-Main".equals(rows.get(1).agent)
                    && "Code-Sup".equals(rows.get(2).agent)
                    && "UI-Emulator".equals(rows.get(3).agent)
                    && "UI-Device".equals(rows.get(4).agent)
                    && "Debug-Emulator".equals(rows.get(5).agent)
                    && "Debug-Device".equals(rows.get(6).agent));
            check("legacy không đoán sang Debug-Emulator/Device",
                    "Rà logic".equals(
                            row(rows, "Debug-Emulator").title)
                    && "Kiểm máy".equals(
                            row(rows, "Debug-Device").title)
                    && row(rows, "Debug-Emulator").error.isEmpty());
            check("Lead giữ dữ kiện cũ + active realtime sau cài",
                    row(rows, "Lead").active
                    && row(rows, "Lead").percent == 38
                    && row(rows, "Lead").startedAtMs == t - 400000
                    && row(rows, "Lead").lastSeenMs == t);

            // Persist đầu tiên sau nâng cấp ghi file sạch;
            // cài đè lần 2 không hồi sinh legacy.
            String cleaned = afterUpgrade.serialize();
            check("serialize sau dọn không còn record legacy",
                    !hasRecordLine(cleaned, "Debug")
                    && !hasRecordLine(cleaned, "Build")
                    && !hasRecordLine(cleaned, "Code")
                    && !hasRecordLine(cleaned, "UI")
                    && hasRecordLine(cleaned, "Debug-Emulator")
                    && hasRecordLine(cleaned, "Lead"));
            writeAtomic(v2, cleaned);
            AgentRegistry secondInstall = new AgentRegistry();
            AgentRegistry.RestoreResult rr2 =
                    secondInstall.restore(read(v2));
            check("cài đè lần 2: file đã sạch, pruned=0, đủ 7",
                    rr2.loaded == 7 && rr2.pruned == 0
                    && secondInstall.snapshot(t + 10000).size()
                            == 7);

            // Active/off realtime qua restart: lastSeen giữ
            // nguyên nên không tắt oan ngay khi mở lại, quá
            // 360s không heartbeat mới mất tín hiệu, heartbeat
            // mới bật lại, replay cũ không kéo lùi.
            check("sau restart còn trong 360s: vẫn active",
                    secondInstall.rowFor("Lead", t + 360000).active);
            check("quá 360s không heartbeat: tắt mất tín hiệu",
                    !secondInstall.rowFor("Lead", t + 360001).active
                    && "Tắt (mất tín hiệu)".equals(secondInstall
                            .rowFor("Lead", t + 360001).stateVi));
            secondInstall.update("Lead", "processing",
                    "Hợp nhất đợt mới", "Heartbeat mới",
                    "Đã giao việc", "Chờ báo cáo",
                    2, 4, 1, 3, 6, "", t + 50000);
            check("heartbeat mới sau restart: active lại",
                    secondInstall.rowFor("Lead", t + 50000).active
                    && secondInstall.rowFor("Lead", t + 50000)
                            .startedAtMs == t - 400000);
            check("replay cũ sau restart không kéo lastSeen lùi",
                    !secondInstall.update("Lead", "processing",
                            "Replay", "Cũ", "", "Tiếp",
                            1, 4, 0, 0, 0, "", t + 20000)
                    && secondInstall.rowFor("Lead", t + 51000)
                            .lastSeenMs == t + 50000);

            // Event legacy phát tiếp sau nâng cấp (build.sh
            // agent=Build) không tạo lại thẻ, không ghi file.
            check("event Build/Debug/Code/UI mới không tạo thẻ",
                    !secondInstall.update("Build", "processing",
                            "Dựng APK", "Đang dựng", "", "Chờ",
                            1, 6, 0, 0, 0, "", t + 60000)
                    && !secondInstall.update("Debug", "processing",
                            "Kiểm cũ", "Đang", "", "Tiếp",
                            1, 2, 0, 0, 0, "", t + 60000)
                    && secondInstall.size() == 7
                    && !hasRecordLine(secondInstall.serialize(),
                            "Build"));

            // Migration aegis-agents.json cũ (dạng agents-
            // before 0.9.112: Lead/Code/UI/Debug/Build): chỉ
            // canonical sang được, còn lại chết tại migration.
            AgentRegistry migrated = new AgentRegistry();
            boolean leadIn = migrated.importLegacy("Lead",
                    "processing", "Việc Lead cũ", "Đang làm",
                    "", "Tiếp", 1, 4, 0, 0, 0, "",
                    t - 400000, t, 0, t - 60000);
            boolean legacyIn = false;
            for (String old : new String[]{"Code", "UI", "Debug",
                    "Build", "Helper"})
                legacyIn |= migrated.importLegacy(old,
                        "processing", "Việc cũ", "Đang cũ", "",
                        "Tiếp", 1, 2, 0, 0, 0, "",
                        t - 100000, t, 0, t - 100000);
            check("migration file cũ: chỉ Lead canonical qua",
                    leadIn && !legacyIn && migrated.size() == 1
                    && migrated.snapshotCanonical(t).size() == 7
                    && migrated.rowFor("Lead", t).active
                    && !migrated.rowFor("Code-Main", t).hasData
                    && !migrated.rowFor("UI-Emulator", t).hasData
                    && !migrated.rowFor("Debug-Emulator", t).hasData);

            // Record canonical trùng biến thể tên trong file:
            // bản lastSeen mới thắng bất kể thứ tự trong file.
            String dupNewFirst = "AEGIS-AGENTS\t2\n"
                + rec("Code-Main", "processing", "Mới",
                        "Đang mới", "", "Tiếp", "", 2, 2, 1, 0, 0,
                        t - 100000, t, 0, t)
                + rec("code android", "processing", "Cũ",
                        "Đang cũ", "", "Tiếp", "", 1, 2, 0, 0, 0,
                        t - 100000, t - 60000, 0, t - 60000);
            AgentRegistry dup = new AgentRegistry();
            dup.restore(dupNewFirst);
            check("trùng biến thể tên: bản mới thắng, cũ bị bỏ",
                    "Mới".equals(dup.rowFor("Code-Main", t).title)
                    && dup.size() == 1);
        } finally {
            Files.deleteIfExists(v2.toPath());
            Files.deleteIfExists(dir);
        }
        System.out.println("ALL LEGACY PERSIST TESTS PASS ("
                + n + " checks)");
    }
}
