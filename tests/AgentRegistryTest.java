package vn.hao.phonecontrol;

import java.util.List;

/** Test registry Danh sách AI (Lead + 6 subagent): fake clock,
 *  persist/restore roundtrip, fault injection record hỏng.
 *  Chạy: javac AegisLogic.java AgentRegistry.java
 *  tests/AgentRegistryTest.java rồi java vn.hao.phonecontrol
 *  .AgentRegistryTest (coordinator nối vào run_tests.sh). */
public final class AgentRegistryTest {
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
    public static void main(String[] args) {
        long t0 = 1_000_000L;
        // Registry rỗng: vẫn đủ 7 hàng canonical, Tắt, không bịa
        AgentRegistry reg = new AgentRegistry();
        List<AgentRegistry.Row> rows = reg.snapshot(t0);
        check("rỗng vẫn đủ Lead+6 hàng", rows.size() == 7
                && "Lead".equals(rows.get(0).agent)
                && "Debug-Device".equals(rows.get(6).agent));
        check("chưa dữ kiện: tắt/hasData=false/%=-1/giây 0",
                !rows.get(1).active && !rows.get(1).hasData
                && "Tắt".equals(rows.get(1).stateVi)
                && rows.get(1).percent == -1
                && rows.get(1).activeSeconds == 0
                && rows.get(1).phaseSeconds == 0
                && rows.get(1).lastSeenAgeMs == -1);

        // Cập nhật đủ 7 agent, mỗi agent đủ trường hiển thị
        String[] agents = AegisLogic.canonicalAgents();
        for (int i = 0; i < agents.length; i++)
            check("update " + agents[i], reg.update(agents[i],
                    "processing", "Nhiệm vụ " + agents[i],
                    "Đang làm bước " + (i + 1), "Đã xong phần đầu",
                    "Tiếp phần sau", 2, 4, 1, 1, 2, "", t0 + i * 1000));
        rows = reg.snapshot(t0 + 10000);
        AgentRegistry.Row ca = row(rows, "Code-Main");
        check("hàng đủ nhiệm vụ/đang làm/bước/% bước con",
                ca.active && ca.hasData
                && "Đang hoạt động".equals(ca.stateVi)
                && "Nhiệm vụ Code-Main".equals(ca.title)
                && "Đang làm bước 2".equals(ca.detail)
                && ca.stepCurrent == 2 && ca.stepTotal == 4
                && ca.completedSteps == 1 && ca.subCurrent == 1
                && ca.subTotal == 2 && ca.percent == 38);
        check("giây tổng/pha theo fake clock",
                ca.activeSeconds == 9 && ca.phaseSeconds == 9
                && ca.lastSeenAgeMs == 9000);

        // Heartbeat trùng hệt: không reset giây pha/tổng
        reg.update("Code-Main", "processing",
                "Nhiệm vụ Code-Main", "Đang làm bước 2",
                "Đã xong phần đầu", "Tiếp phần sau",
                2, 4, 1, 1, 2, "", t0 + 20000);
        ca = reg.rowFor("Code-Main", t0 + 20000);
        check("heartbeat trùng không reset pha, tổng giữ mốc đầu",
                ca.phaseSeconds == 19 && ca.activeSeconds == 19
                && ca.startedAtMs == t0 + 1000);
        // Đổi detail/bước con: giây pha reset, giây tổng giữ
        reg.update("Code-Main", "processing",
                "Nhiệm vụ Code-Main", "Đang làm bước con mới",
                "Đã xong phần đầu", "Tiếp phần sau",
                2, 4, 1, 2, 2, "", t0 + 30000);
        ca = reg.rowFor("Code-Main", t0 + 35000);
        check("đổi bước con reset giây pha, tổng không reset, % tăng",
                ca.phaseSeconds == 5 && ca.activeSeconds == 34
                && ca.percent == 50);

        // Tên tự do chuẩn hoá; vai cũ legacy bị dọn, không đoán
        reg.update("ui icon", "processing", "Vẽ icon", "Đang vẽ",
                "", "Tiếp", 1, 2, 0, 0, 0, "", t0 + 36000);
        boolean legacyAccepted = false;
        for (String legacy : new String[]{"Code", "UI", "Debug",
                "Build", "Helper", "Aegis", "Chờ", "Nghiên cứu",
                " build ", "DEBUG", "Agent-Lạ"})
            legacyAccepted |= reg.update(legacy, "processing",
                    "Việc cũ", "Đang làm cũ", "", "Tiếp",
                    1, 2, 0, 0, 0, "", t0 + 36000);
        rows = reg.snapshot(t0 + 36000);
        check("ui icon -> UI-Device, legacy mọi biến thể bị từ chối",
                row(rows, "UI-Device").active && !legacyAccepted
                && rows.size() == 7 && reg.size() == 7);
        check("agent rỗng bị từ chối",
                !reg.update("  ", "processing", "t", "d", "", "n",
                        1, 2, 0, 0, 0, "", t0));

        // Kẹt: lỗi hiện, giây đóng băng ở mốc kẹt
        reg.update("Debug-Emulator", "stuck", "Rà logic", "Đang rà",
                "", "Sửa", 3, 4, 2, 0, 0, "NullPointer ở registry",
                t0 + 40000);
        AgentRegistry.Row dl = reg.rowFor("Debug-Emulator", t0 + 90000);
        check("kẹt: stateVi/lỗi/giây đóng băng",
                !dl.active && "Kẹt".equals(dl.stateVi)
                && "NullPointer ở registry".equals(dl.error)
                && dl.activeSeconds == 35 && dl.phaseSeconds == 0);
        // Xong: giây đứng yên dù hỏi muộn hơn nhiều (restart)
        reg.update("Lead", "done", "Chốt đợt", "Đã chốt",
                "Toàn luồng xong", "", 4, 4, 4, 0, 0, "",
                t0 + 60000);
        AgentRegistry.Row lead = reg.rowFor("Lead", t0 + 3600000);
        check("done: đã xong/100%/giây đóng băng",
                !lead.active && "Đã xong".equals(lead.stateVi)
                && lead.percent == 100 && lead.activeSeconds == 60);
        // Mất heartbeat >360s: tắt mất tín hiệu, giây đóng băng
        AgentRegistry.Row ch = reg.rowFor("Code-Sup", t0 + 500000);
        check("mất tín hiệu: tắt, giây theo lastSeen thật",
                !ch.active
                && "Tắt (mất tín hiệu)".equals(ch.stateVi)
                && ch.activeSeconds == 0);

        // Persist/restore roundtrip: ký tự phá format + Unicode
        reg.update("UI-Emulator", "processing", "Panel | lệch: trái",
                "Dòng 1\nDòng 2 | 3:4 — Danh sách AI", "Đã xong: a|b",
                "Tiếp\ntheo", 3, 8, 2, 5, 10, "", t0 + 70000);
        String saved = reg.serialize();
        AgentRegistry restored = new AgentRegistry();
        AgentRegistry.RestoreResult rr = restored.restore(saved);
        AgentRegistry.Row up = restored.rowFor("UI-Emulator", t0 + 75000);
        check("restore roundtrip đủ record/ký tự đặc biệt",
                rr.loaded == reg.size() && rr.skipped == 0
                && rr.error.isEmpty()
                && "Panel | lệch: trái".equals(up.title)
                && up.detail.contains("Dòng 1\nDòng 2")
                && up.percent == 31 && up.activeSeconds == 5
                && up.phaseSeconds == 5);
        check("restore giữ đúng 7 hàng Lead+6, pruned=0",
                restored.snapshot(t0 + 75000).size() == 7
                && rr.pruned == 0);
        // Restore đè lên RAM tươi hơn: bản cũ không thắng
        restored.update("UI-Emulator", "processing", "Mới hơn",
                "Đang làm mới", "", "Tiếp", 4, 8, 3, 0, 0, "",
                t0 + 80000);
        restored.restore(saved);
        check("restore cũ không đè record tươi hơn",
                "Mới hơn".equals(
                        restored.rowFor("UI-Emulator", t0 + 80000).title));

        // Fault injection: header sai / record hỏng lẻ / rỗng
        AgentRegistry bad = new AgentRegistry();
        check("header sai từ chối toàn bộ, không bịa",
                "bad_header".equals(bad.restore("hello\n1:a|").error)
                && bad.size() == 0);
        check("rỗng/null không lỗi, đủ 7 hàng tắt",
                bad.restore("").error.isEmpty()
                && bad.restore(null).error.isEmpty()
                && bad.snapshot(t0).size() == 7);
        String corrupt = saved.replaceFirst("4:Lead\\|", "x:Lead|");
        AgentRegistry partial = new AgentRegistry();
        AgentRegistry.RestoreResult pr = partial.restore(corrupt);
        check("record hỏng lẻ bị skipped, còn lại vẫn load đủ 7",
                pr.skipped >= 1 && pr.loaded >= 6
                && partial.snapshot(t0).size() == 7);

        // Migration legacy: thẻ cũ bị dọn, không đoán sang vai
        // mới; canonical trong file cũ giữ nguyên mốc, pha
        // không bịa.
        AgentRegistry legacy = new AgentRegistry();
        boolean legacyImported = false;
        for (String old : new String[]{"Code", "UI", "Debug",
                "Build"})
            legacyImported |= legacy.importLegacy(old, "done",
                    "Việc cũ", "Đã xong", "Xong", "",
                    4, 4, 4, 0, 0, "", t0, t0 + 50000,
                    t0 + 50000, 0);
        legacy.importLegacy("Debug-Emulator", "done", "Việc thật",
                "Đã xong", "Xong", "", 4, 4, 4, 0, 0, "",
                t0, t0 + 50000, t0 + 50000, 0);
        AgentRegistry.Row lg = legacy.rowFor("Debug-Emulator",
                t0 + 999000);
        check("legacy import bị từ chối, canonical giữ mốc cũ",
                !legacyImported && legacy.size() == 1
                && legacy.snapshot(t0).size() == 7
                && lg.activeSeconds == 50 && lg.phaseSeconds == 0
                && lg.percent == 100
                && !legacy.rowFor("Debug-Device", t0).hasData);

        // Trần record = roster: agent lạ/legacy nhiều không
        // phình registry/file, đúng 7 canonical.
        AgentRegistry many = new AgentRegistry();
        for (String a : agents)
            many.update(a, "processing", "t", "d", "", "n",
                    1, 2, 0, 0, 0, "", t0);
        for (int i = 0; i < 60; i++)
            many.update("Lạ-" + i, "processing", "t", "d", "", "n",
                    1, 2, 0, 0, 0, "", t0 + i);
        check("trần = Lead+6, agent lạ không tạo record",
                AgentRegistry.MAX_RECORDS == 7
                && many.size() == 7
                && many.snapshot(t0).size() == 7
                && many.snapshotCanonical(t0).size() == 7
                && many.rowFor("Lead", t0).hasData);

        // Nhiệm vụ mới sau done reset tuổi; heartbeat thưa cùng
        // nhiệm vụ không reset
        AgentRegistry task = new AgentRegistry();
        task.update("Code-Sup", "processing", "Việc A", "Đang A",
                "", "Tiếp", 3, 9, 2, 0, 0, "", t0);
        task.update("Code-Sup", "processing", "Việc A", "Đang A",
                "", "Tiếp", 3, 9, 2, 0, 0, "", t0 + 120000);
        check("heartbeat thưa cùng nhiệm vụ không reset tuổi",
                task.rowFor("Code-Sup", t0 + 120000).startedAtMs
                        == t0);
        task.update("Code-Sup", "done", "Việc A", "Xong A",
                "Xong", "", 9, 9, 9, 0, 0, "", t0 + 130000);
        task.update("Code-Sup", "processing", "Việc B", "Đang B",
                "", "Tiếp", 1, 5, 0, 0, 0, "", t0 + 140000);
        check("nhiệm vụ mới sau done reset tuổi + pha",
                task.rowFor("Code-Sup", t0 + 145000).startedAtMs
                        == t0 + 140000
                && task.rowFor("Code-Sup", t0 + 145000)
                        .activeSeconds == 5);

        // Sort Danh sách AI: active trước off, phoneOp owner đầu
        // nhóm active, rồi % cao, rồi lastSeen mới; sortKey khớp
        AgentRegistry sort = new AgentRegistry();
        sort.update("Lead", "processing", "t", "d", "", "n",
                2, 4, 1, 0, 0, "", t0);            // 25%
        sort.update("Code-Main", "processing", "t", "d", "", "n",
                4, 4, 3, 0, 0, "", t0);            // 75%
        sort.update("UI-Device", "processing", "t", "d", "", "n",
                2, 4, 1, 0, 0, "", t0 + 5000);     // 25%, mới hơn Lead
        sort.update("Debug-Device", "done", "t", "Xong", "Xong", "",
                4, 4, 4, 0, 0, "", t0 + 6000);     // off dù 100%
        List<AgentRegistry.Row> sr = sort.snapshot(t0 + 10000);
        check("sort active trước off, % cao trước, lastSeen mới trước",
                "Code-Main".equals(sr.get(0).agent)
                && "UI-Device".equals(sr.get(1).agent)
                && "Lead".equals(sr.get(2).agent)
                && sr.get(2).sortGroup == 1
                && row(sr, "Debug-Device").sortGroup == 2
                && sr.indexOf(row(sr, "Debug-Device")) > 2);
        sort.setPhoneOpOwner("Lead");
        sr = sort.snapshot(t0 + 10000);
        check("phoneOp owner đầu nhóm active dù % thấp hơn",
                "Lead".equals(sr.get(0).agent)
                && sr.get(0).phoneOpOwner && sr.get(0).sortGroup == 0);
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (AgentRegistry.Row r : sr) keys.add(r.sortKey);
        java.util.List<String> sortedKeys =
                new java.util.ArrayList<>(keys);
        java.util.Collections.sort(sortedKeys);
        check("sortKey tăng dần = thứ tự snapshot", keys.equals(sortedKeys));
        sort.setPhoneOpOwner("Debug-Device");
        sr = sort.snapshot(t0 + 10000);
        check("owner đã off không nhảy đầu",
                !"Debug-Device".equals(sr.get(0).agent)
                && row(sr, "Debug-Device").sortGroup == 2);
        sort.setPhoneOpOwner("");
        check("xoá owner về rỗng", sort.phoneOpOwner().isEmpty()
                && !sort.snapshot(t0 + 10000).get(0).phoneOpOwner);
        check("snapshotCanonical giữ thứ tự Lead+6 gốc",
                "Lead".equals(sort.snapshotCanonical(t0).get(0).agent)
                && "Debug-Device".equals(
                        sort.snapshotCanonical(t0).get(6).agent));
        check("metaLine gọn bước/%/pha-tổng, chưa dữ kiện ghi rõ",
                row(sr, "Code-Main").metaLine().startsWith(
                        "Bước 4/4 · 75% · pha ")
                && row(sr, "Code-Sup").metaLine().equals(
                        "Chưa có dữ kiện progress"));

        // Realtime active/off: biên 360s, heartbeat làm tươi lại,
        // replay cũ không kéo lastSeen lùi (mất tín hiệu oan),
        // cùng mili-giây vẫn nhận, clock lệch không tuổi âm.
        AgentRegistry rt = new AgentRegistry();
        rt.update("UI-Emulator", "processing", "Panel", "Đang sửa",
                "", "Tiếp", 1, 2, 0, 0, 0, "", t0);
        check("active tới đúng biên 360s, quá biên mới tắt",
                rt.rowFor("UI-Emulator", t0 + 360000).active
                && !rt.rowFor("UI-Emulator", t0 + 360001).active
                && "Tắt (mất tín hiệu)".equals(
                        rt.rowFor("UI-Emulator", t0 + 360001).stateVi));
        rt.update("UI-Emulator", "processing", "Panel", "Đang sửa",
                "", "Tiếp", 1, 2, 0, 0, 0, "", t0 + 60000);
        check("heartbeat sau khoảng lặng: active lại ngay",
                rt.rowFor("UI-Emulator", t0 + 60000).active
                && rt.rowFor("UI-Emulator", t0 + 60000).lastSeenMs
                        == t0 + 60000);
        boolean staleAccepted = rt.update("UI-Emulator", "processing",
                "Replay cũ", "Bước cũ", "", "Tiếp",
                1, 2, 0, 0, 0, "", t0 + 30000);
        check("replay cũ hơn lastSeen bị từ chối, không mất oan",
                !staleAccepted
                && "Panel".equals(
                        rt.rowFor("UI-Emulator", t0 + 61000).title)
                && rt.rowFor("UI-Emulator", t0 + 61000).active);
        check("event cùng mili-giây vẫn nhận theo thứ tự",
                rt.update("UI-Emulator", "done", "Panel", "Xong",
                        "Xong", "", 2, 2, 2, 0, 0, "", t0 + 60000)
                && "Đã xong".equals(
                        rt.rowFor("UI-Emulator", t0 + 60000).stateVi));
        check("import cùng lastSeen không đè bản RAM live",
                !rt.importLegacy("UI-Emulator", "processing", "Cũ",
                        "Đang cũ", "", "Tiếp", 1, 2, 0, 0, 0, "",
                        t0, t0 + 60000, 0, t0)
                && "Đã xong".equals(
                        rt.rowFor("UI-Emulator", t0 + 60000).stateVi));
        rt.update("Code-Sup", "processing", "Helper", "Đang",
                "", "Tiếp", 1, 2, 0, 0, 0, "", t0 + 120000);
        AgentRegistry.Row skew = rt.rowFor("Code-Sup",
                t0 + 90000);
        check("clock lệch lastSeen tương lai: active, tuổi kẹp 0",
                skew.active && skew.lastSeenAgeMs == 0);
        check("timestamp không hợp lệ bị từ chối",
                !rt.update("Lead", "processing", "t", "d", "", "n",
                        1, 2, 0, 0, 0, "", 0)
                && !rt.rowFor("Lead", t0).hasData);
        rt.setPhoneOpOwner("Code-Sup");
        rt.setPhoneOpOwner("Build");
        check("owner legacy xoá badge, không giữ owner stale",
                rt.phoneOpOwner().isEmpty()
                && !rt.rowFor("Code-Sup", t0 + 120000)
                        .phoneOpOwner);

        System.out.println("ALL AGENT REGISTRY TESTS PASS ("
                + n + " checks)");
    }
}
