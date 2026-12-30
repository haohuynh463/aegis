#!/usr/bin/env python3
"""Deploy relay Worker lên Cloudflare qua connector CLI. Secret đọc từ
relay-config.json (quyền 600), không in ra màn hình."""
import json, os, subprocess, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
cfg = json.load(open(os.path.join(ROOT, "relay-config.json")))
code = open(os.path.join(HERE, "worker.js")).read()
deploy_js = """
async () => {
  const code = %s;
  const metadata = {
    main_module: "worker.js",
    compatibility_date: "2025-01-01",
    bindings: [
      { type: "durable_object_namespace", name: "RELAY", class_name: "Relay", script_name: "hao-phone-relay" },
      { type: "secret_text", name: "PHONE_SECRET", text: %s },
      { type: "secret_text", name: "LEAD_SECRET", text: %s }
    ],
    %s
  };
  const form = new FormData();
  form.append("metadata", new Blob([JSON.stringify(metadata)], {type:"application/json"}));
  form.append("worker.js", new Blob([code], {type:"application/javascript+module"}), "worker.js");
  const put = await cloudflare.request({method:"PUT",
    path:`/accounts/${accountId}/workers/scripts/hao-phone-relay`, body: form});
  const sub = await cloudflare.request({method:"POST",
    path:`/accounts/${accountId}/workers/scripts/hao-phone-relay/subdomain`,
    body:{enabled:true}});
  return {deployed: put.success, subdomainEnabled: sub.success,
          id: put.result && put.result.id};
}
""" % (json.dumps(code), json.dumps(cfg["phoneSecret"]), json.dumps(cfg["leadSecret"]),
       "" if "--no-migrations" in sys.argv else ', migrations: { new_tag: "v1", steps: [{ new_sqlite_classes: ["Relay"] }] }')
r = subprocess.run(["/opt/hatch/bin/cloudflare", "execute", "--arguments-json",
                    json.dumps({"code": deploy_js})],
                   capture_output=True, text=True, timeout=180)
print(r.stdout[-2000:])
print(r.stderr[-2000:], file=sys.stderr)
sys.exit(r.returncode)
