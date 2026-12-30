#!/usr/bin/env python3
"""Machine-enforced Aegis assignment, ownership lock and gate handoff."""
import argparse, hashlib, json, os, pathlib, sys, tempfile, time
AGENTS={"lead","code-main","code-sup","ui-emulator","ui-device","debug-emulator","debug-device"}
ROOT=pathlib.Path(__file__).resolve().parent.parent
STATE=pathlib.Path(os.environ.get("AEGIS_WORKFLOW_DIR",ROOT/"workflow"))
def fail(m): print(f"WORKFLOW REJECTED: {m}",file=sys.stderr); return 2
def atomic(path,data):
 path.parent.mkdir(parents=True,exist_ok=True); fd,tmp=tempfile.mkstemp(dir=path.parent,prefix=".tmp-")
 try:
  with os.fdopen(fd,"w",encoding="utf-8") as f: json.dump(data,f,ensure_ascii=False,indent=2);f.flush();os.fsync(f.fileno())
  os.replace(tmp,path)
 finally:
  if os.path.exists(tmp):os.unlink(tmp)
def load(p):
 try:return json.loads(p.read_text(encoding="utf-8"))
 except Exception:return None
def assign(a):
 if a.owner not in AGENTS or a.next_agent not in AGENTS:return fail("unknown agent")
 files=[x.strip() for x in a.files.split(",") if x.strip()]
 if not files:return fail("files required")
 locks={}
 for f in files:
  key=hashlib.sha256(f.encode()).hexdigest()[:16]; p=STATE/"locks"/f"{key}.json"; old=load(p)
  if old and old.get("owner")!=a.owner and time.time()-old.get("at",0)<a.lock_ttl:
   return fail(f"file locked by {old.get('owner')}: {f}")
  locks[f]=(p,{"file":f,"owner":a.owner,"task":a.task,"at":time.time()})
 data={"task":a.task,"owner":a.owner,"gate":a.gate,"files":files,"input":a.input,"expected":a.expected,"next_agent":a.next_agent,"next_gate":a.next_gate,"at":time.time()}
 for p,v in locks.values():atomic(p,v)
 atomic(STATE/"assignment.json",data);print(json.dumps(data,ensure_ascii=False));return 0
def handoff(a):
 if a.agent not in AGENTS or a.next_agent not in AGENTS:return fail("unknown agent")
 if a.verdict not in {"PASS","FAIL","BLOCKED"}:return fail("verdict")
 if len(a.head)<7 or len(a.apk_sha)!=64:return fail("exact head and 64-char APK SHA required")
 try:int(a.apk_sha,16)
 except Exception:return fail("APK SHA must be hex")
 data={"agent":a.agent,"verdict":a.verdict,"gate":a.gate,"head":a.head,"apk_sha":a.apk_sha,"evidence":a.evidence,"defects":a.defects,"next_agent":a.next_agent,"next_gate":a.next_gate,"at":time.time()}
 atomic(STATE/"handoff.json",data);print(json.dumps(data,ensure_ascii=False));return 0
def check(a):
 assign_data=load(STATE/"assignment.json"); hand=load(STATE/"handoff.json"); violations=[]
 if not assign_data:violations.append("missing assignment")
 if hand:
  if assign_data and hand.get("next_agent")!=assign_data.get("next_agent"):violations.append("handoff next_agent differs from preassigned next_agent")
  if hand.get("verdict")=="PASS" and hand.get("defects").strip().lower() not in {"","none","no","không"}:violations.append("PASS handoff contains defects")
 print(json.dumps({"ok":not violations,"assignment":assign_data,"handoff":hand,"violations":violations},ensure_ascii=False))
 return 0 if not violations else 2
def metrics(a):
 assign_data=load(STATE/"assignment.json");hand=load(STATE/"handoff.json")
 duration=round(hand["at"]-assign_data["at"],1) if assign_data and hand else None
 print(json.dumps({"gate":hand.get("gate") if hand else None,"duration_s":duration,"verdict":hand.get("verdict") if hand else None,"next_agent":hand.get("next_agent") if hand else None},ensure_ascii=False));return 0
def main():
 ap=argparse.ArgumentParser();s=ap.add_subparsers(dest="cmd",required=True)
 a=s.add_parser("assign")
 for k in ["task","owner","gate","files","input","expected","next-agent","next-gate"]:a.add_argument("--"+k,required=True)
 a.add_argument("--lock-ttl",type=float,default=1800)
 h=s.add_parser("handoff")
 for k in ["agent","verdict","gate","head","apk-sha","evidence","defects","next-agent","next-gate"]:h.add_argument("--"+k,required=True)
 s.add_parser("check");s.add_parser("metrics");x=ap.parse_args()
 return assign(x) if x.cmd=="assign" else handoff(x) if x.cmd=="handoff" else metrics(x) if x.cmd=="metrics" else check(x)
if __name__=="__main__":raise SystemExit(main())
