#!/usr/bin/env python3
"""Client phía Lead để điều khiển điện thoại của Hào qua app companion.

Cấu hình (không ghi secret vào repo):
  - Biến môi trường PHONE_CONTROL_IP (IP Tailscale của điện thoại, 100.x.y.z)
    và PHONE_CONTROL_TOKEN (token hiện trong app), hoặc
  - file config.json cạnh script này (xem config.example.json).

Đường truyền: mặc định đi qua proxy Tailscale của Muse — lấy host từ
HTTPS_PROXY và đổi cổng thành 3130, mở CONNECT tunnel tới <ip>:8765 rồi
gửi HTTP thường trong tunnel. Thêm --direct để nối thẳng (chỉ khi cùng LAN
đáng tin cậy, để test).

Ví dụ:
  python3 client.py status
  python3 client.py ui-tree
  python3 client.py tap --text "Áp dụng"
  python3 client.py tap --x 540 --y 1200
  python3 client.py swipe 540 1800 540 600
  python3 client.py type "XUHUONGGIANGSINH"
  python3 client.py global back
  python3 client.py screenshot /tmp/phone.jpg --jpeg --width 720
  python3 client.py batch batch.json        # hoặc: cat batch.json | python3 client.py batch -
  python3 client.py open com.zhiliaoapp.musically
  python3 client.py log
"""
import argparse
import fcntl
import hashlib
import time
import base64
import json
import os
import socket
import sys
import urllib.request
import uuid
from urllib.parse import parse_qsl, urlparse

PORT = 8765
HERE = os.path.dirname(os.path.abspath(__file__))


def load_config():
    ip = os.environ.get("PHONE_CONTROL_IP", "")
    token = os.environ.get("PHONE_CONTROL_TOKEN", "")
    cfg_path = os.path.join(HERE, "config.json")
    if (not ip or not token) and os.path.exists(cfg_path):
        with open(cfg_path, encoding="utf-8") as f:
            cfg = json.load(f)
        ip = ip or cfg.get("ip", "")
        token = token or cfg.get("token", "")
    if not ip or not token or "PLACEHOLDER" in token:
        sys.exit("Thiếu PHONE_CONTROL_IP / PHONE_CONTROL_TOKEN "
                 "(hoặc config.json — xem config.example.json).")
    return ip, token


def open_connection(ip, direct):
    if direct:
        return socket.create_connection((ip, PORT), timeout=20)
    proxy_env = os.environ.get("HTTPS_PROXY") or os.environ.get("https_proxy") or ""
    if not proxy_env:
        sys.exit("Không thấy HTTPS_PROXY để đi qua proxy Tailscale của Muse; "
                 "dùng --direct nếu đang cùng mạng LAN.")
    host = urlparse(proxy_env).hostname
    if not host:
        sys.exit(f"Không đọc được host từ HTTPS_PROXY={proxy_env!r}")
    sock = socket.create_connection((host, 3130), timeout=20)
    req = (f"CONNECT {ip}:{PORT} HTTP/1.1\r\nHost: {ip}:{PORT}\r\n\r\n").encode()
    sock.sendall(req)
    buf = b""
    while b"\r\n\r\n" not in buf:
        chunk = sock.recv(4096)
        if not chunk:
            break
        buf += chunk
    status_line = buf.split(b"\r\n", 1)[0].decode("utf-8", "replace")
    if " 200" not in status_line:
        sock.close()
        sys.exit(f"Proxy Tailscale từ chối CONNECT tới {ip}:{PORT}: {status_line}\n"
                 "Kiểm tra: VM đã join tailnet chưa, điện thoại có online trong "
                 "Tailscale không, phiên điều khiển trong app đã bật chưa.")
    return sock


def idempotency_key():
    # Một khóa cho một lệnh logic; phone.sh export khóa chung cho
    # mọi retry của cùng invocation nên retry không lặp thao tác.
    return os.environ.get("PHONE_IDEMPOTENCY_KEY") or uuid.uuid4().hex


def with_idem(method, path, payload):
    # Progress cũng qua idem: payload aegis_progress đã có _idem
    # riêng từng emit, retry giữ nguyên khóa nên không phát lại;
    # chỉ floating (thao tác UI kiểm tra) là ngoại lệ.
    if method != "POST" or path.split("?")[0] in ("/local/floating",):
        return payload
    body = dict(payload or {})
    body.setdefault("_idem", idempotency_key())
    return body


def request(ip, token, direct, method, path, payload=None):
    payload = with_idem(method, path, payload)
    body = b"" if payload is None else json.dumps(payload).encode("utf-8")
    head = (f"{method} {path} HTTP/1.1\r\n"
            f"Host: {ip}:{PORT}\r\n"
            f"Authorization: Bearer {token}\r\n"
            f"Content-Type: application/json\r\n"
            f"Content-Length: {len(body)}\r\n"
            f"Connection: close\r\n\r\n").encode("utf-8")
    sock = open_connection(ip, direct)
    try:
        sock.sendall(head + body)
        chunks = []
        while True:
            chunk = sock.recv(65536)
            if not chunk:
                break
            chunks.append(chunk)
    finally:
        sock.close()
    raw = b"".join(chunks)
    header, _, resp_body = raw.partition(b"\r\n\r\n")
    status = header.split(b"\r\n", 1)[0].decode("utf-8", "replace")
    return status, header.decode("utf-8", "replace").lower(), resp_body


def print_json(status, body):
    try:
        print(json.dumps(json.loads(body.decode("utf-8")), ensure_ascii=False, indent=2))
    except Exception:
        print(status)
        print(body.decode("utf-8", "replace"))


def relay_cmd_id(method, path_only, raw_idem):
    """Relay id từ hash(method+path+_idem): retry cùng lệnh logic
    giữ nguyên id; _idem raw dài/dạng sha256:/cùng khóa khác route
    không trùng namespace relay (Debug FAIL vòng 3)."""
    return "cmd-" + hashlib.sha256(
        f"{method} {path_only}\0{raw_idem}".encode("utf-8")
    ).hexdigest()


def load_relay_config():
    path = os.path.join(HERE, "relay-config.json")
    if not os.path.exists(path):
        return None
    with open(path, encoding="utf-8") as f:
        cfg = json.load(f)
    if cfg.get("url") and cfg.get("leadSecret"):
        return cfg
    return None


def relay_request(cfg, method, path, payload=None, timeout_s=120):
    """Gửi lệnh qua relay Cloudflare; điện thoại thực thi và trả kết quả.
    Trả (status_line, headers_lower, body_bytes) giống request() để phần
    hiển thị phía dưới dùng chung. Screenshot qua relay trả JSON base64,
    client tự giải mã thành bytes ảnh."""
    path_only, _, qs = path.partition("?")
    payload = with_idem(method, path, payload)
    # Cmd id = hash(method+path+_idem): retry cùng lệnh logic giữ
    # nguyên id, relay dedupe pending + điện thoại dedupe _idem,
    # không chạy lại. Không dùng _idem raw làm relay id (Debug FAIL
    # vòng 3): _idem dài >128 bị relay từ chối, _idem raw dạng
    # "sha256:..." hoặc cùng _idem khác route trùng namespace relay
    # trả kết quả lệnh khác; hash luôn 64 ký tự, tách theo route.
    _raw_idem = (payload or {}).get("_idem") or idempotency_key()
    cmd_id = relay_cmd_id(method, path_only, _raw_idem)
    cmd = {"id": cmd_id, "method": method, "path": path_only,
           "query": dict(parse_qsl(qs)), "body": payload,
           "timeoutMs": int(timeout_s * 1000)}
    # Lệnh nhỏ dùng requests Session giữ kết nối TLS/proxy: đo thật giảm
    # p50 playbook list 683ms -> 392ms. Screenshot/batch lớn giữ curl.
    if path_only not in ("/screenshot", "/batch"):
        try:
            import requests
            global _RELAY_SESSION
            try:
                session = _RELAY_SESSION
            except NameError:
                session = requests.Session()
                session.trust_env = True
                _RELAY_SESSION = session
            resp = session.post(
                cfg["url"].rstrip("/") + "/command", json=cmd,
                headers={"Authorization": "Bearer " + cfg["leadSecret"],
                         "User-Agent": "hao-phone-control-client/0.9"},
                timeout=timeout_s + 15)
            raw = resp.content
        except Exception:
            raw = b""
        if not raw:
            # Timeout không chứng minh lệnh chưa chạy: poll kết quả
            # theo cmd id trước, có kết quả thì không gửi lại.
            polled = relay_poll_result(cfg, cmd["id"], wait_s=10)
            if polled is not None:
                raw = json.dumps(polled).encode("utf-8")
        if raw:
            try:
                envelope = json.loads(raw.decode("utf-8"))
            except Exception:
                envelope = {}
            if envelope and envelope.get("error") not in (
                    "phone_timeout", "phone_disconnected", "phone_send_failed"):
                if envelope.get("_relayMs") is not None or envelope.get("_diag"):
                    print(f"[relay] relayMs={envelope.get('_relayMs')} "
                          f"diag={json.dumps(envelope.get('_diag'), ensure_ascii=False)}",
                          file=sys.stderr)
                result = envelope.get("result", envelope)
                return "HTTP 200 OK", "application/json", json.dumps(
                    result, ensure_ascii=False).encode("utf-8")
    # Dùng curl: urllib qua proxy egress của VM bị cắt response lớn
    # (IncompleteRead với ảnh base64). Secret truyền qua stdin config,
    # không nằm trong argv.
    import subprocess
    curl_cfg = ("header = \"Authorization: Bearer " + cfg["leadSecret"] + "\"\n"
                "header = \"Content-Type: application/json\"\n")
    try:
        proc = subprocess.run(
            ["curl", "-sS", "-m", str(int(timeout_s + 15)), "--compressed",
             "--config", "-", "--data-binary", json.dumps(cmd),
             cfg["url"].rstrip("/") + "/command"],
            input=curl_cfg.encode("utf-8"), capture_output=True,
            timeout=timeout_s + 30)
        raw = proc.stdout
        if proc.returncode != 0 and not raw:
            return ("HTTP relay", "",
                    ("relay_curl_failed: " + proc.stderr.decode("utf-8", "replace")
                     ).encode("utf-8"))
    except FileNotFoundError:
        req = urllib.request.Request(
            cfg["url"].rstrip("/") + "/command",
            data=json.dumps(cmd).encode("utf-8"),
            headers={"Authorization": "Bearer " + cfg["leadSecret"],
                     "Content-Type": "application/json",
                     "User-Agent": "hao-phone-control-client/0.4"},
            method="POST")
        proxy = os.environ.get("HTTPS_PROXY") or os.environ.get("https_proxy")
        opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({"https": proxy, "http": proxy} if proxy else {}))
        try:
            with opener.open(req, timeout=timeout_s + 15) as resp:
                raw = resp.read()
        except urllib.error.HTTPError as e:
            raw = e.read()
    try:
        envelope = json.loads(raw.decode("utf-8"))
    except Exception:
        envelope = {}
    # /command ngắt/timeout nhưng điện thoại có thể đã upload kết quả vào
    # storage của relay: poll GET /result?id= một lúc trước khi bỏ cuộc.
    if not envelope or envelope.get("error") in (
            "phone_timeout", "phone_disconnected", "phone_send_failed"):
        polled = relay_poll_result(cfg, cmd["id"], wait_s=30)
        if polled is not None:
            envelope = polled
        elif not envelope:
            return "HTTP relay", "", raw
    if envelope.get("_relayMs") is not None or envelope.get("_diag"):
        print(f"[relay] relayMs={envelope.get('_relayMs')} "
              f"diag={json.dumps(envelope.get('_diag'), ensure_ascii=False)}",
              file=sys.stderr)
    result = envelope.get("result", envelope)
    if isinstance(result, dict) and result.get("base64") and path_only == "/screenshot":
        fmt = result.get("format", "png")
        return ("HTTP 200 OK", "image/" + fmt,
                base64.b64decode(result["base64"]))
    return "HTTP 200 OK", "application/json", json.dumps(
        result, ensure_ascii=False).encode("utf-8")


def relay_poll_result(cfg, cmd_id, wait_s=30):
    """Lấy kết quả đã lưu ở relay bằng GET /result?id= (poll tới wait_s)."""
    import subprocess
    import time
    curl_cfg = ("header = \"Authorization: Bearer " + cfg["leadSecret"]
                + "\"\n")
    deadline = time.time() + wait_s
    while time.time() < deadline:
        try:
            proc = subprocess.run(
                ["curl", "-sS", "-m", "10", "--compressed",
                 "--config", "-",
                 cfg["url"].rstrip("/") + "/result?id=" + cmd_id],
                input=curl_cfg.encode("utf-8"), capture_output=True,
                timeout=15)
            if proc.stdout:
                env = json.loads(proc.stdout.decode("utf-8"))
                if env.get("error") != "pending":
                    return env
        except Exception:
            pass
        time.sleep(0.5)
    return None


def main_inner():
    ap = argparse.ArgumentParser(description="Điều khiển điện thoại qua app companion")
    ap.add_argument("--direct", action="store_true",
                    help="nối thẳng không qua proxy Tailscale (test LAN)")
    ap.add_argument("--tailscale", action="store_true",
                    help="ép đi đường Tailscale cũ thay vì relay (dự phòng)")
    ap.add_argument("--relay", action="store_true",
                    help="ép đi qua relay Cloudflare (mặc định khi có relay-config.json)")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("status")
    sub.add_parser("ui-tree")
    p_tap = sub.add_parser("tap")
    p_tap.add_argument("--x", type=int)
    p_tap.add_argument("--y", type=int)
    p_tap.add_argument("--text")
    p_swipe = sub.add_parser("swipe")
    p_swipe.add_argument("x1", type=int); p_swipe.add_argument("y1", type=int)
    p_swipe.add_argument("x2", type=int); p_swipe.add_argument("y2", type=int)
    p_swipe.add_argument("--duration", type=int, default=300)
    p_type = sub.add_parser("type")
    p_type.add_argument("text")
    p_global = sub.add_parser("global")
    p_global.add_argument("action", choices=["back", "home", "recents", "notifications"])
    p_shot = sub.add_parser("screenshot")
    p_shot.add_argument("out", nargs="?", default="/tmp/phone.png")
    p_shot.add_argument("--jpeg", action="store_true",
                        help="JPEG thu nhỏ (nhanh/nhẹ hơn PNG gốc)")
    p_shot.add_argument("--webp", action="store_true",
                        help="WebP thu nhỏ (nhẹ hơn JPEG)")
    p_shot.add_argument("--width", type=int, default=720,
                        help="chiều ngang tối đa khi --jpeg (mặc định 720)")
    p_shot.add_argument("--quality", type=int, default=70)
    p_batch = sub.add_parser("batch", help="chạy chuỗi bước trong một request")
    p_batch.add_argument("file", nargs="?", default="-",
                         help="file JSON {\"steps\":[...]}; '-' = đọc stdin")
    p_batch.add_argument("--out-dir", default="/tmp",
                         help="nơi lưu ảnh screenshot trong batch")
    p_open = sub.add_parser("open")
    p_open.add_argument("package")
    p_idle = sub.add_parser("idle", help="bật/tắt màn hình treo máy idle")
    p_idle.add_argument("state", choices=["on", "off"])
    p_idle.add_argument("--reshow-delay-ms", type=int, default=None,
                        help="idle hiện lại sau lệnh điều khiển (ms)")
    p_mode = sub.add_parser("mode", help="chế độ normal/performance (cũ, giữ tương thích)")
    p_mode.add_argument("mode", choices=["normal", "performance"])
    p_local = sub.add_parser("local", help="tầng 1 AI trên máy (kiến trúc hai tầng)")
    p_local.add_argument("action", choices=["on", "off", "status", "do", "watch", "dismiss", "llm", "command", "playbook", "floating", "near-root", "privileges", "bank-mode", "vlm", "idle-auto", "download-models", "confirm-card", "confirm-card/choice"])
    p_local.add_argument("payload", nargs="?", default=None,
                         help="JSON cho do/watch/dismiss, vd '{\"action\":\"tap_text\",\"text\":\"Áp dụng\"}'")
    sub.add_parser("log")
    args = ap.parse_args()

    relay_cfg = None if (args.tailscale or args.direct) else load_relay_config()
    if args.relay and not relay_cfg:
        sys.exit("Chưa có relay-config.json cạnh client.py.")
    if relay_cfg:
        # Chế độ relay: không cần IP/token Tailscale.
        def request_fn(_ip, _token, _direct, method, path, payload=None):
            return relay_request(relay_cfg, method, path, payload)
        ip, token = "relay", ""
    else:
        request_fn = request
        ip, token = load_config()

    if args.cmd == "status":
        status, _, body = request_fn(ip, token, args.direct, "GET", "/status")
        print_json(status, body)
    elif args.cmd == "ui-tree":
        status, _, body = request_fn(ip, token, args.direct, "GET", "/ui-tree")
        print_json(status, body)
    elif args.cmd == "tap":
        if args.text:
            payload = {"text": args.text}
        elif args.x is not None and args.y is not None:
            payload = {"x": args.x, "y": args.y}
        else:
            sys.exit("tap cần --text hoặc cả --x và --y")
        status, _, body = request_fn(ip, token, args.direct, "POST", "/tap", payload)
        print_json(status, body)
    elif args.cmd == "swipe":
        payload = {"x1": args.x1, "y1": args.y1, "x2": args.x2, "y2": args.y2,
                   "durationMs": args.duration}
        status, _, body = request_fn(ip, token, args.direct, "POST", "/swipe", payload)
        print_json(status, body)
    elif args.cmd == "type":
        status, _, body = request_fn(ip, token, args.direct, "POST", "/type",
                                  {"text": args.text})
        print_json(status, body)
    elif args.cmd == "global":
        status, _, body = request_fn(ip, token, args.direct, "POST", "/global",
                                  {"action": args.action})
        print_json(status, body)
    elif args.cmd == "screenshot":
        if args.webp or not args.jpeg:
            # Mặc định WebP: nhẹ hơn JPEG rõ rệt trên chặng relay.
            path = f"/screenshot?format=webp&maxWidth={args.width}&quality={args.quality}"
            want = "image/webp"
        elif args.jpeg:
            path = f"/screenshot?format=jpeg&maxWidth={args.width}&quality={args.quality}"
            want = "image/jpeg"
        else:
            path, want = "/screenshot", "image/png"
        status, headers, body = request_fn(ip, token, args.direct, "GET", path)
        if want not in headers:
            print_json(status, body)
            sys.exit(1)
        with open(args.out, "wb") as f:
            f.write(body)
        print(f"Đã lưu ảnh chụp màn hình: {args.out} ({len(body)} bytes)")
    elif args.cmd == "batch":
        raw = sys.stdin.read() if args.file == "-" else open(
            args.file, encoding="utf-8").read()
        try:
            payload = json.loads(raw)
        except Exception as e:
            sys.exit(f"JSON batch không hợp lệ: {e}")
        if isinstance(payload, list):
            payload = {"steps": payload}
        status, _, body = request_fn(ip, token, args.direct, "POST", "/batch", payload)
        try:
            result = json.loads(body.decode("utf-8"))
        except Exception:
            print_json(status, body)
            sys.exit(1)
        # Ảnh base64 trong kết quả -> lưu thành file, thay bằng đường dẫn.
        for step in result.get("steps", []):
            r = step.get("result", {})
            if r.get("base64"):
                ext = "jpg" if r.get("format") == "jpeg" else "png"
                out = os.path.join(args.out_dir,
                                   f"batch-step{step.get('index', 0)}.{ext}")
                with open(out, "wb") as f:
                    f.write(base64.b64decode(r.pop("base64")))
                r["savedTo"] = out
        print(json.dumps(result, ensure_ascii=False, indent=2))
        if not result.get("ok"):
            sys.exit(2)
    elif args.cmd == "open":
        status, _, body = request_fn(ip, token, args.direct, "POST", "/open-app",
                                  {"package": args.package})
        print_json(status, body)
    elif args.cmd == "idle":
        payload = {"on": args.state == "on"}
        if args.reshow_delay_ms is not None:
            payload["reshowDelayMs"] = args.reshow_delay_ms
        status, _, body = request_fn(ip, token, args.direct, "POST", "/idle", payload)
        print_json(status, body)
    elif args.cmd == "mode":
        status, _, body = request_fn(ip, token, args.direct, "POST", "/mode",
                                     {"mode": args.mode})
        print_json(status, body)
    elif args.cmd == "local":
        if args.action in ("on", "off"):
            status, _, body = request_fn(ip, token, args.direct, "POST",
                                         "/local/enable", {"on": args.action == "on"})
        elif args.action == "download-models":
            status, _, body = request_fn(ip, token, args.direct, "POST",
                                         "/local/download-models", {})
        elif args.action == "status":
            status, _, body = request_fn(ip, token, args.direct, "GET", "/local/status")
        else:
            if not args.payload:
                sys.exit(f"local {args.action} cần payload JSON")
            payload = json.loads(args.payload)
            status, _, body = request_fn(ip, token, args.direct, "POST",
                                         f"/local/{args.action}", payload)
        print_json(status, body)
    elif args.cmd == "log":
        status, _, body = request_fn(ip, token, args.direct, "GET", "/log")
        try:
            print(json.loads(body.decode("utf-8")).get("log", ""))
        except Exception:
            print_json(status, body)


def main():
    # Khóa một đầu mối thao tác máy: mọi lệnh client xếp hàng qua một file lock,
    # chống nhiều luồng cùng chạm màn hình. Lệnh chỉ đọc trạng thái cũng xếp hàng
    # ngắn để số đo không trộn với thao tác đang chạy.
    lock_path = "/tmp/phone-control-one-operator.lock"
    with open(lock_path, "w") as lock:
        deadline = time.time() + 180
        while True:
            try:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                break
            except BlockingIOError:
                if time.time() >= deadline:
                    sys.exit("phone_operator_lock_timeout")
                time.sleep(0.1)
        main_inner()


if __name__ == "__main__":
    main()
