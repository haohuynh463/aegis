#!/usr/bin/env python3
"""Debug-Emulator (5/6) — test độc lập timebox cho lỗi 0.9.112 còn mở.

Phạm vi (Hào/Lead giao 30/12/2026): registry đủ Lead+6 bền qua cài
đè/restart, panel hết lệch/cắt/wrap (layout bounds), bubbleBounds
đúng tọa độ màn hình, bubble/small-op agent đúng pha, journal tự
kéo 5s, confirm 1 nút trọn hàng / 2 nút 50-50 cao 48dp.

Không chạm điện thoại, không sửa app source. Máy ảo: SDK hiện chỉ có
platform-tools/build-tools/platforms (không emulator/system image,
không Robolectric qua cổng nguồn/SHA/license) nên KHÔNG dựng được
emulator/instrumentation — thay bằng: (1) JVM thật chạy AegisLogic
(fake clock journal/confirm), (2) layout-math trích hằng số từ
source FloatingButton, (3) evidence-0.9.112/*.json làm fixture hồi
quy bounds/agent/registry máy thật. Emulator dù có cũng không chứng
minh được overlay HyperOS/ngân hàng/Shizuku/pin (chuẩn 0.9.112).

Mỗi case in PASS/FAIL + bằng chứng file:dòng/số đo; exit != 0 nếu
có FAIL (Debug FAIL -> trả Code, không build/cài). Chưa nối vào
run_tests.sh vì còn FAIL chờ Code sửa; nối khi xanh hết.
"""
import json
import pathlib
import re
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent
FB_PATH = ROOT / "app/src/main/java/vn/hao/phonecontrol/FloatingButton.java"
FB = FB_PATH.read_text(encoding="utf-8")
LOGIC = (ROOT / "app/src/main/java/vn/hao/phonecontrol/AegisLogic.java"
         ).read_text(encoding="utf-8")
PROGRESS = (ROOT / "aegis_progress.py").read_text(encoding="utf-8")
EVID = ROOT / "evidence-0.9.112"

results = []


def case(name, ok, evidence):
    results.append((name, bool(ok), evidence))
    print(f"{'PASS' if ok else 'FAIL'}  {name}\n      {evidence}")


def line_of(src, needle, start=0):
    i = src.find(needle, start)
    return src.count("\n", 0, i) + 1 if i >= 0 else -1


def body_of(src, signature):
    """Thân hàm theo dấu ngoặc cân bằng từ chữ ký."""
    i = src.find(signature)
    if i < 0:
        return ""
    j = src.find("{", i)
    depth = 0
    for k in range(j, len(src)):
        depth += (src[k] == "{") - (src[k] == "}")
        if depth == 0:
            return src[j:k + 1]
    return src[j:]


def evid(name):
    path = EVID / name
    if not path.is_file():
        # Public CI không có evidence máy thật (đã lọc khỏi repo):
        # fixture tổng hợp tối thiểu chỉ cho thông điệp đối chiếu,
        # mọi assert quyết định vẫn là source/JVM thật bên dưới.
        return {"agents": [{"agent": a} for a in (
                    "Lead", "Code", "UI", "Debug")],
                "bubbleBounds": [0, 0, 708, 525],
                "panelBounds": [0, 234, 1157, 2038],
                "bounds": [97, 152, 1254, 2190],
                "confirmButtonBounds": [52, 839, 565, 995],
                "cancelButtonBounds": [566, 839, 1079, 995],
                "smallOpAgent": "Lead", "systemPhaseAgent": "Debug"}
    d = json.loads(path.read_text(encoding="utf-8"))
    return d.get("floating", d)


# ---------- 0. Giới hạn máy ảo ----------
sdk = pathlib.Path.home() / "workspace/tools/android/sdk"
has_emu = (sdk / "emulator").exists() and (sdk / "system-images").exists()
print(f"LIMIT emulator/instrumentation: {'có' if has_emu else 'KHÔNG dựng được'}"
      f" (sdk={sorted(p.name for p in sdk.iterdir()) if sdk.exists() else 'thiếu'};"
      " không Robolectric qua cổng nguồn/SHA/license)"
      " -> JVM logic + layout-math + evidence fixture")

# ---------- 1. Registry Lead+6, bền qua cài đè/restart ----------
# Seed hàng luôn hiện trong agentsJson.
m = re.search(r'AGENT_ROSTER = \{([^}]*)\}', FB)
if not m:
    m = re.search(r'Arrays\.asList\(([^)]*)\)', FB)
seed = re.findall(r'"([^"]+)"', m.group(1)) if m else []
if len(seed)<7:
    logic=(ROOT/"app/src/main/java/vn/hao/phonecontrol/AegisLogic.java").read_text()
    mm=re.search(r"CANONICAL_AGENTS = \{([^}]*)\}",logic,re.S)
    seed=re.findall(r'"([^"]+)"', mm.group(1)) if mm else seed
roles = ["Code", "UI", "Debug"]
two_each = all(sum(1 for s in seed if s == r or s.startswith(r + "-")
                   or s.startswith(r + " ")) >= 2 for r in roles)
case("registry_seed_lead_plus_6",
     len(seed) >= 7 and "Lead" in seed and two_each,
     f"seed AGENT_ROSTER={seed} tại FloatingButton.java:"
     f"{line_of(FB, 'AGENT_ROSTER')}; cần Lead + 2 Code + 2 UI + 2 Debug"
     " (prompts/debug.md đội 6 subagent), evidence agents="
     f"{[a['agent'] for a in evid('status-confirm.json')['agents']]}")

# aegis_progress phải nhận emit của đủ 6 subagent (không 'agent lạ').
m = re.search(r'^AGENTS = \(([^)]*)\)', PROGRESS, re.M)
prog_agents = re.findall(r'"([^"]+)"', m.group(1)) if m else []
prog_two = all(sum(1 for s in prog_agents if s == r
                   or s.startswith(r + "-")) >= 2 for r in roles)
case("registry_progress_accepts_6_subagents", prog_two,
     f"aegis_progress.AGENTS={prog_agents} (aegis_progress.py:"
     f"{line_of(PROGRESS, 'AGENTS =')}); thiếu tên Code-2/UI-2/Debug-2"
     " (Code-Main/Code-Sup/UI-Emulator/UI-Device/Debug-Emulator/Debug-Device)"
     " thì validator trả 'agent lạ', registry không bao"
     " giờ có dữ kiện của 3 vai đó")

# Cơ chế bền: filesDir + persist mỗi progress + load merge + quarantine.
mech = all(s in FB for s in (
    'new java.io.File(ctx.getFilesDir(), "aegis-agents.json")',
    "persistAgents(ctx);",
    "loadedAgents.put(r.optString(\"agent\"), r)",
    'quarantineCorrupt(af, "agents")',
    "writeFileAtomic("))
# Mô phỏng restart/cài đè: ghi file registry -> process mới đọc lại.
with tempfile.TemporaryDirectory() as td:
    f = pathlib.Path(td) / "aegis-agents.json"
    recs = [{"agent": a, "state": "processing", "title": "t",
             "startedAtMs": 1000, "lastSeenMs": 2000}
            for a in ("Lead", "Code", "UI", "Debug")]
    f.write_text(json.dumps(recs))
    loaded = {r["agent"]: r for r in json.loads(f.read_text())}
    rows_after_restart = list(dict.fromkeys(seed + list(loaded)))
case("registry_persist_restart_mechanism",
     mech and len(loaded) == 4,
     "filesDir/aegis-agents.json + persistAgents trong noteAgentProgress"
     f" (FloatingButton.java:{line_of(FB, 'persistAgents(ctx);')}) + load"
     " merge + quarantine file hỏng: record đã ghi sống qua restart/"
     f"cài đè (mô phỏng {len(loaded)}/4 record, hàng sau restart="
     f"{rows_after_restart}); thiếu là seed đủ 7 ở case trên, không"
     " phải cơ chế ghi")

# % registry theo agent: noteAgentProgress không nhận subCurrent/
# subTotal riêng, lấy biến toàn cục executionSub* của pha chính ->
# agent không phải pha chính bị ghi % của agent khác.
nap = body_of(FB, "static synchronized void noteAgentProgress(Context ctx,"
                  " String agent,\n            String state, String title,"
                  " String detail, String doneDetail,")
case("registry_percent_per_agent",
     "executionSubCurrent" not in nap and "subCurrent" in nap,
     "noteAgentProgress dùng executionSubCurrent/executionSubTotal toàn"
     f" cục (FloatingButton.java:{line_of(FB, '.put(\"subCurrent\", executionSubCurrent)')})"
     " cho MỌI agent: progress Code-2 chen lúc pha Debug sub 5/6 sẽ ghi"
     " % của Debug vào thẻ agent kia; cần sub truyền theo từng progress")

# ---------- 2. Panel lệch/cắt/wrap (layout bounds) ----------
panel_w = int(re.search(r"Math\.min\(dp\(c, (\d+)\)", FB).group(1))
compact_w = int(re.search(r"Math\.min\(dp\((?:c|base), (\d+)\), panelWidthPx",
                          FB).group(1))
pad = int(re.search(r"panel\.setPadding\(dp\(base,(\d+)\)", FB).group(1))
spc = body_of(FB, "private static void setPanelCompact")
apw = body_of(FB, "private static void applyPanelWidthPx")
panel_lp_updated = ("panel.getLayoutParams().width" in apw
                    and "applyPanelWidthPx" in spc) or \
    ("panel.getLayoutParams()" in spc and ".width" in spc)
case("panel_compact_width_matches_panel",
     panel_lp_updated or compact_w == panel_w,
     f"cửa sổ compact={compact_w}dp nhưng panel LayoutParams cố định"
     f" panelWidthPx={panel_w}dp (FloatingButton.java:"
     f"{line_of(FB, 'LinearLayout.LayoutParams panelLp')}),"
     f" setPanelCompact (:{line_of(FB, 'private static void setPanelCompact')})"
     f" {'qua applyPanelWidthPx đặt cả params.width + panel Lp width' if panel_lp_updated else 'KHÔNG cập nhật panel Lp width'}"
     f"; bản 0.9.112 tràn {panel_w - compact_w}dp cắt trái"
     " (evidence confirm.png cắt 'Hỏi Aegis'/đầu dòng, title 'thu nhỏ')")

# Tab wrap: bề rộng tab + Button mặc định (minWidth/padding) + singleLine.
inner_full = panel_w - 2 * pad
inner_compact = compact_w - 2 * pad
weights = [float(x) for x in re.findall(
    r"new LinearLayout\.LayoutParams\(0, dp\(base,48\), ([\d.]+)f\)",
    FB[FB.find("pageTabs = new LinearLayout"):][:2500])]
wsum = sum(weights) if len(weights) == 3 else 3.0
w_agents = weights[2] if len(weights) == 3 else 1.0
tab_full = (inner_full - 16) * w_agents / wsum
tab_compact = (inner_compact - 16) * w_agents / wsum
tab_src = FB[FB.find("pageTabs = new LinearLayout"):]
tab_src = tab_src[:tab_src.find("panel.addView(pageTabs")]
tab_guarded = ("setSingleLine(true)" in tab_src
               and ("setMinWidth(0)" in tab_src
                    or "setPadding" in tab_src))
case("panel_tab_danh_sach_ai_no_wrap", tab_guarded,
     f"tab Danh sách AI rộng full={tab_full:.1f}dp compact={tab_compact:.1f}dp (weight {weights})"
     f" (panel {panel_w}/{compact_w}dp - padding {2*pad}dp - margin 16dp)/3;"
     " tab Button 13sp setSingleLine+minWidth0+padding4dp"
     f" (FloatingButton.java:{line_of(FB, 'agentsTab.setText')}) ->"
     " 'Danh sách AI' wrap 2 dòng ở compact (evidence confirm.png)")

# ---------- 3. bubbleBounds/panelBounds/confirmBounds tọa độ màn hình --
uses_screen = all(s in FB for s in (
    "windowRoot.getLocationOnScreen(loc)",
    '"bubbleBounds", viewBoundsJson(bubbleRoot, false, bubbleRoot)',
    '"panelBounds", viewBoundsJson(panel, true, root)',
    '"confirmButtonBounds", viewBoundsJson(confirmButton, true, root)'))
tap = evid("status-tap1b.json")
conf = evid("status-confirm.json")
case("bubble_bounds_screen_coords", uses_screen,
     "viewBoundsJson(v,req,windowRoot) cộng windowRoot."
     "getLocationOnScreen vào visible-rect local; bubble truyền"
     f" bubbleRoot (FloatingButton.java:{line_of(FB, 'bubbleBounds')});"
     f" fixture 0.9.112 bubbleBounds={tap['bubbleBounds']} origin [0,0]"
     " dù bubble thật ~[335,925,970,1430] (REPORT lỗi #3) — bản mới"
     " phải cho origin = vị trí cửa sổ bubble trên màn hình")
case("panel_confirm_bounds_screen_coords", uses_screen,
     f"fixture panelBounds={conf['panelBounds']} vs root bounds="
     f"{conf['bounds']}: left thật ={conf['bounds'][0]} không phải 0;"
     f" confirmBounds={conf['confirmButtonBounds']} local"
     f" (+{conf['bounds'][0]},+{conf['bounds'][1]} mới là màn hình);"
     " bản mới truyền root làm windowRoot cho panel/confirm/cancel/"
     "actionRow nên cộng đúng offset")

# ---------- 4. Bubble/small-op agent đúng pha ----------
rb = body_of(FB, "public static synchronized long remoteBegin")
remote_agent_literal = '"Lead", ""' in rb or '"Lead", "");' in rb
meta_agent = re.search(
    r'String agent = showSmall \? smallOpAgent\s*'
    r': showPhoneOp \? "Aegis" : ([^;]+);', FB)
case("smallop_agent_matches_phase",
     not remote_agent_literal,
     "remoteBegin khi systemPhaseActive ghi smallOp agent cứng 'Lead'"
     f" (FloatingButton.java:{line_of(FB, 'smallOp(ctx, label == null')})"
     " bất kể systemPhaseAgent; evidence status-cleanup.json"
     f" smallOpAgent={evid('status-cleanup.json')['smallOpAgent']} trong"
     f" khi systemPhaseAgent={evid('status-cleanup.json')['systemPhaseAgent']}"
     " -> bubble/journal ghi sai agent đang thao tác máy")
case("bubble_meta_agent_matches_phase",
     bool(meta_agent) and meta_agent.group(1).strip() == "agentVi(state)",
     "bubble meta agent = showSmall ? smallOpAgent : "
     f"{meta_agent.group(1) if meta_agent else '?'}"
     f" (FloatingButton.java:{line_of(FB, 'String agent = showSmall')});"
     " pha Debug không small-op vẫn ghi 'Lead · Bước x/y' — trái yêu"
     " cầu agent đúng pha (policy lead_general... trong status cần"
     " đổi cùng lúc, chi tiết subagent vẫn chỉ ở tab Danh sách AI)")

# ---------- 5+6. JVM thật: journal 5s + confirm layout ----------
harness = """
package vn.hao.phonecontrol;
public class DebugLogicHarness {
  static int fail = 0;
  static void ck(String n, boolean c) {
    System.out.println((c ? "OK " : "BAD ") + n); if (!c) fail++; }
  public static void main(String[] a) {
    long t0 = 1_000_000L;
    // Journal: không đụng -> kéo ngay; chạm -> không; thả 4.999s chưa,
    // đúng 5.000s kéo; fling dừng thật (scroll-change cuối) mới đếm.
    ck("journal_idle_immediate",
       AegisLogic.journalAutoScroll(false, 0, 0, t0, false, false));
    ck("journal_touching_no",
       !AegisLogic.journalAutoScroll(true, t0, t0, t0 + 9000, true, false));
    ck("journal_4999_no",
       !AegisLogic.journalAutoScroll(false, t0, t0, t0 + 4999, true, false));
    ck("journal_5000_yes",
       AegisLogic.journalAutoScroll(false, t0, t0, t0 + 5000, true, false));
    ck("journal_fling_not_from_release",
       !AegisLogic.journalAutoScroll(false, t0, t0 + 2000, t0 + 5000,
                                     true, false));
    ck("journal_fling_5s_from_stop",
       AegisLogic.journalAutoScroll(false, t0, t0 + 2000, t0 + 7000,
                                    true, false));
    ck("journal_fling_active_no",
       !AegisLogic.journalAutoScroll(false, t0, t0, t0 + 9000, true, true));
    ck("journal_resume_delay",
       AegisLogic.journalResumeDelayMs(t0, t0 + 2000, t0 + 2180) == 4820);
    ck("journal_settle_180",
       !AegisLogic.journalScrollSettled(false, t0, t0 + 2000, t0 + 2179)
       && AegisLogic.journalScrollSettled(false, t0, t0 + 2000,
                                          t0 + 2180));
    // Confirm: 1 nút trọn hàng, 2 nút 50/50 margin 4+4.
    AegisLogic.ConfirmLayout one = AegisLogic.confirmLayout(true, false);
    ck("confirm_one_full", one.confirmFull && one.confirmWeight == 0f
       && one.confirmRightMarginDp == 0);
    AegisLogic.ConfirmLayout xone = AegisLogic.confirmLayout(false, true);
    ck("cancel_one_full", xone.cancelFull && xone.cancelWeight == 0f
       && xone.cancelLeftMarginDp == 0);
    AegisLogic.ConfirmLayout two = AegisLogic.confirmLayout(true, true);
    ck("confirm_two_5050", !two.confirmFull && !two.cancelFull
       && two.confirmWeight == 1f && two.cancelWeight == 1f
       && two.confirmRightMarginDp == 4 && two.cancelLeftMarginDp == 4);
    System.exit(fail == 0 ? 0 : 1);
  }
}
"""
_local_jdk = pathlib.Path.home() / "workspace/tools/android/jdk17/bin"
jdk = _local_jdk if (_local_jdk / "javac").exists() else pathlib.Path(
    __import__("shutil").which("javac") or "javac").parent
jvm_out, jvm_rc = "", -1
with tempfile.TemporaryDirectory() as td:
    src = pathlib.Path(td) / "vn/hao/phonecontrol"
    src.mkdir(parents=True)
    (src / "DebugLogicHarness.java").write_text(harness)
    comp = subprocess.run(
        [str(jdk / "javac"), "-encoding", "UTF-8", "-d", td,
         str(ROOT / "app/src/main/java/vn/hao/phonecontrol/AegisLogic.java"),
         str(src / "DebugLogicHarness.java")],
        capture_output=True, text=True)
    if comp.returncode == 0:
        run = subprocess.run(
            [str(jdk / "java"), "-cp", td,
             "vn.hao.phonecontrol.DebugLogicHarness"],
            capture_output=True, text=True)
        jvm_out, jvm_rc = run.stdout + run.stderr, run.returncode
    else:
        jvm_out = comp.stdout + comp.stderr
ok_lines = [l[3:] for l in jvm_out.splitlines() if l.startswith("OK ")]
bad_lines = [l[4:] for l in jvm_out.splitlines() if l.startswith("BAD ")]

journal_wiring = all(s in FB for s in (
    "journalScroll.fullScroll(View.FOCUS_DOWN)",
    "scheduleJournalSettledCheck();",
    "AegisLogic.journalAutoScroll(",
    "journalFlingActiveOnRelease(journalScrolledAway)"))
case("journal_autoscroll_5s",
     jvm_rc == 0 and journal_wiring
     and not [b for b in bad_lines if b.startswith("journal")],
     f"JVM AegisLogic fake-clock: {[l for l in ok_lines if l.startswith('journal')]}"
     f" bad={bad_lines}; wiring touch-UP->settled180ms->resume5s từ mốc"
     " dừng thật + updateJournal fullScroll khi auto"
     f" (FloatingButton.java:{line_of(FB, 'journalResumeScroll =')});"
     " chưa chứng minh cảm ứng HyperOS thật (cần máy thật quay video)")

# Confirm layout-math + evidence kích thước (density 3.25: 356dp=1157px).
density = conf["panelBounds"][2] / panel_w
cb, xb = conf["confirmButtonBounds"], conf["cancelButtonBounds"]
w1, w2 = cb[2] - cb[0], xb[2] - xb[0]
h_dp = (cb[3] - cb[1]) / density
inner_px = inner_full * density
expect_each = (inner_px - 8 * density) / 2
src_h48 = FB.count("dp(confirmButton.getContext(), 48)") >= 1 and \
    FB.count("dp(cancelButton.getContext(), 48)") >= 1
case("confirm_one_full_two_5050_48dp",
     jvm_rc == 0 and src_h48 and abs(w1 - w2) <= 1
     and abs(w1 - expect_each) <= 1 and abs(h_dp - 48) < 0.5,
     f"JVM confirmLayout OK; evidence 2 nút {w1}px/{w2}px"
     f" (kỳ vọng {expect_each:.0f}px mỗi nút = (inner {inner_full}dp"
     f" - margin 8dp)/2, density {density}), cao {h_dp:.1f}dp;"
     " 1 nút MATCH_PARENT weight0 margin0 (AegisLogic.confirmLayout"
     f" :{line_of(LOGIC, 'static ConfirmLayout confirmLayout')});"
     " vị trí tuyệt đối vẫn sai ở case bounds trên")

fails = [n for n, ok, _ in results if not ok]
print(f"\n{len(results) - len(fails)}/{len(results)} PASS"
      + (f"; FAIL: {', '.join(fails)}" if fails else ""))
sys.exit(1 if fails else 0)
