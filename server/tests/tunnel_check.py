"""Checks the dev server through its Cloudflare Tunnel, from this computer.

    python3 -I server/tests/tunnel_check.py https://timer-dev.example.com [--idle SECONDS]

Needs the dev server up with its tunnel (scripts/dev.sh up tunnel). It reads the dev accounts
from .dev/accounts.env and the server's log through http://127.0.0.1:8090 (this computer
only), and checks:

1. HTTPS works with a certificate this computer trusts.
2. The dashboard and superuser sign-in are refused through the tunnel, with the superuser's
   real password.
3. PocketBase records this computer's public address for a request through the tunnel (as
   Cloudflare sees it), also when the caller sends a forged X-Forwarded-For.
4. How long a live connection (realtime) with nothing happening lasts through Cloudflare
   before it's cut, up to --idle seconds (default 330). Cut isn't a failure: the app polls
   and reconnects. This finds out when, so it can be matched against the app's behaviour.
"""
import json
import os
import socket
import ssl
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

if len(sys.argv) < 2 or not sys.argv[1].startswith("https://"):
    sys.exit(__doc__)
TUNNEL = sys.argv[1].rstrip("/")
IDLE_S = int(sys.argv[sys.argv.index("--idle") + 1]) if "--idle" in sys.argv else 330
LOCAL = "http://127.0.0.1:8090"
SERVER = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
acc = dict(l.strip().split("=", 1) for l in open(os.path.join(SERVER, ".dev", "accounts.env")) if "=" in l)
failures = []


def call(base, method, path, body=None, token=None, headers=None):
    req = urllib.request.Request(base + path, data=json.dumps(body).encode() if body is not None else None, method=method)
    req.add_header("Content-Type", "application/json")
    req.add_header("User-Agent", "window-timer-tunnel-check")
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    if token:
        req.add_header("Authorization", token)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            raw = r.read()
            return r.status, (json.loads(raw) if raw[:1] in (b"{", b"[") else raw.decode(errors="replace"))
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(errors="replace")


def check(name, ok, detail=""):
    print(f"  {'ok  ' if ok else 'FAIL'} {name}{': ' + detail if detail else ''}")
    if not ok:
        failures.append(name)


def server_log(token, since, path_part):
    """Log entries since [since] for URLs containing [path_part]. PocketBase writes its log in
    batches, so this waits up to 20 s for one to appear."""
    f = urllib.parse.quote(f"created >= '{since}' && data.url ~ '{path_part}'")
    for _ in range(20):
        time.sleep(1)
        code, body = call(LOCAL, "GET", f"/api/logs?perPage=50&sort=-created&filter={f}", token=token)
        if code == 200 and body.get("items"):
            return body["items"]
    return []


root = call(LOCAL, "POST", "/api/collections/_superusers/auth-with-password",
            {"identity": acc["SUPERUSER_EMAIL"], "password": acc["SUPERUSER_PASSWORD"]})
if root[0] != 200:
    sys.exit(f"Can't sign in to the dev server here ({LOCAL}): is it up? {root}")
root = root[1]["token"]
host = urllib.parse.urlparse(TUNNEL).hostname

print(f"1. HTTPS to {host}")
try:
    with socket.create_connection((host, 443), timeout=10) as raw:
        with ssl.create_default_context().wrap_socket(raw, server_hostname=host) as tls:
            cert = tls.getpeercert()
            issuer = dict(x[0] for x in cert["issuer"]).get("organizationName", "?")
            check("certificate trusted", True, f"{tls.version()}, issued by {issuer}, until {cert['notAfter']}")
except (ssl.SSLError, OSError) as e:
    check("certificate trusted", False, str(e))
code, _ = call(TUNNEL, "GET", "/api/health")
check("health through the tunnel", code == 200, str(code))

print("2. The dashboard is closed through the tunnel")
code, _ = call(TUNNEL, "GET", "/_/")
check("dashboard /_/ refused", code in (403, 404), str(code))
code, body = call(TUNNEL, "POST", "/api/collections/_superusers/auth-with-password",
                  {"identity": acc["SUPERUSER_EMAIL"], "password": acc["SUPERUSER_PASSWORD"]})
by = "Cloudflare's rule" if isinstance(body, str) and "cloudflare" in body.lower() else "PocketBase's address check"
check("superuser sign-in refused", code != 200, f"{code}, by {by}")

print("3. PocketBase sees the caller's real address")
code, trace = call(TUNNEL, "GET", "/cdn-cgi/trace")
public_ip = dict(l.split("=", 1) for l in trace.splitlines() if "=" in l).get("ip") if code == 200 else None
check("public address from Cloudflare", bool(public_ip), str(public_ip))
since = time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(time.time() - 2))
code, member = call(TUNNEL, "POST", "/api/collections/users/auth-with-password",
                    {"identity": acc["MEMBER_EMAIL"], "password": acc["MEMBER_PASSWORD"]},
                    headers={"X-Forwarded-For": "203.0.113.7"})
check("member sign-in through the tunnel", code == 200, str(code))
seen = [i["data"].get("userIP") for i in server_log(root, since, "/api/collections/users/auth-with-password")]
check("recorded address is the real one", public_ip in seen, f"recorded {seen or 'nothing'}")
check("forged X-Forwarded-For ignored", "203.0.113.7" not in seen)

print(f"4. A live connection with nothing happening (up to {IDLE_S} s)")
token = member["token"] if code == 200 else None
result = {}


def listen():
    req = urllib.request.Request(TUNNEL + "/api/realtime", headers={"Accept": "text/event-stream",
                                                                    "User-Agent": "window-timer-tunnel-check"})
    started = time.time()
    try:
        with urllib.request.urlopen(req, timeout=IDLE_S + 30) as r:
            event = None
            for raw in r:
                line = raw.decode().strip()
                if line.startswith("event:"):
                    event = line[6:].strip()
                elif line.startswith("data:") and event == "PB_CONNECT":
                    result["client"] = json.loads(line[5:])["clientId"]
                    result["connected"] = time.time()
        result["closed"] = time.time() - started
    except (OSError, socket.timeout) as e:
        result["closed"] = time.time() - started
        result["error"] = str(e)


if token:
    t = threading.Thread(target=listen, daemon=True)
    t.start()
    for _ in range(100):
        if "client" in result:
            break
        time.sleep(0.1)
    if "client" not in result:
        check("realtime connects", False, "no PB_CONNECT")
    else:
        code, _ = call(TUNNEL, "POST", "/api/realtime", {"clientId": result["client"], "subscriptions": ["sessions"]}, token)
        check("realtime connects and subscribes", code == 204, str(code))
        t.join(IDLE_S)
        if t.is_alive():
            print(f"  ok   still open after {IDLE_S} s idle")
        else:
            print(f"  note cut after {result['closed']:.0f} s idle{' (' + result['error'] + ')' if 'error' in result else ''}")

print("\nAll checks passed." if not failures else f"\nFailed: {', '.join(failures)}")
sys.exit(1 if failures else 0)
