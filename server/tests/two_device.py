"""Runs TwoDeviceTest across an emulator (the admin's phone) and a real phone (the member's).

Run through tests/two-device.sh. The server runs inside the emulator, on its loopback, as in
app_sync.py. The phone reaches it through two adb hops: `adb reverse` sends the phone's port
18090 to this computer, and `adb forward` sends this computer's port 18090 into the emulator.
Both devices then use http://127.0.0.1:18090, which debug builds allow.

With --dev, it uses the dev server on this computer (scripts/dev.sh) and its accounts
instead: the emulator reaches it through `adb reverse`, and the phone too, or with
--member-url https://<dev tunnel hostname> through the Cloudflare Tunnel, over the internet.

Both sides run at once; each waits for what the other does, as a crew's phones would. The
phone is woken, unlocked (a swipe-only lock screen) and kept awake while plugged in for the
run, then put back. The app is removed from the phone afterwards; on the emulator its data
is cleared. The exit status is 0 only if both sides pass.
"""
import json
import os
import secrets
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

PB, SERVER, ROOT = sys.argv[1], sys.argv[2], sys.argv[3]
if len(sys.argv) < 5:
    sys.exit("Usage: server/tests/two-device.sh <phone serial> [--dev [--member-url https://...]] [--quiet SECONDS]")
PHONE = sys.argv[4]
DEV = "--dev" in sys.argv
MEMBER_URL = sys.argv[sys.argv.index("--member-url") + 1] if "--member-url" in sys.argv else None
# Step 10: leave the timer untouched this long, then check a change still arrives.
QUIET_S = sys.argv[sys.argv.index("--quiet") + 1] if "--quiet" in sys.argv else "0"
if not QUIET_S.isdigit():
    sys.exit("--quiet takes a number of seconds.")
if MEMBER_URL and not DEV:
    sys.exit("--member-url needs --dev: the throwaway server is only on this computer.")
if DEV:
    with open(f"{SERVER}/.dev/accounts.env") as f:
        ACCOUNTS = dict(l.strip().split("=", 1) for l in f if "=" in l)
    SUPERUSER = (ACCOUNTS["SUPERUSER_EMAIL"], ACCOUNTS["SUPERUSER_PASSWORD"])
    EMAILS = {"admin": ACCOUNTS["ADMIN_EMAIL"], "member": ACCOUNTS["MEMBER_EMAIL"]}
    PASSWORDS = {"admin": ACCOUNTS["ADMIN_PASSWORD"], "member": ACCOUNTS["MEMBER_PASSWORD"]}
else:
    SUPERUSER = ("root@test.local", "root-password-123")
    EMAILS = {"admin": "admin@test.local", "member": "member@test.local"}
    PASSWORDS = {"admin": "crew-password-123", "member": "crew-password-123"}
APP = "dev.wolsey.windowtimer"
APK = f"{ROOT}/app/build/outputs/apk/debug/app-debug.apk"
TEST_APK = f"{ROOT}/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
RUNNER = f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"
REMOTE = f"/data/local/tmp/wt-two-device-{secrets.token_hex(4)}"
PORT = 8090 if DEV else 18090
URL = f"http://127.0.0.1:{PORT}"
TAG = secrets.token_hex(3)
TIMEOUT_S = 15 * 60


def adb(serial, *args, **kw):
    kw.setdefault("stdin", subprocess.DEVNULL)
    return subprocess.run(["adb", "-s", serial, *args], **kw)


def shell(serial, command):
    return adb(serial, "shell", command, capture_output=True, text=True).stdout.strip()


def call(method, path, body=None, token=None):
    req = urllib.request.Request(URL + path, data=json.dumps(body).encode() if body is not None else None, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", token)
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(errors="replace")


def print_server_log(token, everything):
    """The server's refusals, with their reasons, or with [everything] its requests to
    timers and batches too, with their times."""
    time.sleep(3)  # PocketBase writes its log in batches
    wanted = "data.url ~ '/sessions/' || data.url ~ '/batch' || level > 0" if everything else "level > 0"
    code, body = call("GET", "/api/logs?perPage=500&sort=created&filter=" + urllib.parse.quote(wanted), token=token)
    if code != 200:
        print(f"Couldn't read the server log: {code} {body}")
        return
    print("Server log (timers, batches and errors):" if everything else "Server errors:")
    for item in body.get("items", []):
        d = item.get("data", {})
        line = f"  {item['created'][11:23]} {d.get('method', '')} {d.get('url', item.get('message', ''))} {d.get('status', '')} by {d.get('auth', '')}:{d.get('userIP', '')}"
        if d.get("error") or d.get("details"):
            line += f"\n      {d.get('error', '')} {d.get('details', '')}"
        print(line)


# ---------------------------------------------------------------- which devices

devices = [l.split()[0] for l in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()[1:]
           if l.strip().endswith("device")]
emulators = [d for d in devices if d.startswith("emulator-")]
if not emulators:
    sys.exit("No emulator running. Start one first.")
EMU = emulators[0]
if PHONE not in devices:
    sys.exit(f"{PHONE} isn't connected (adb devices lists: {', '.join(devices)}).")
if PHONE.startswith("emulator-") or shell(PHONE, "getprop ro.kernel.qemu") == "1":
    sys.exit(f"{PHONE} is an emulator; give the real phone's serial.")
if f"package:{APP}" in shell(PHONE, f"pm list packages {APP}").split():
    sys.exit(f"{PHONE} already has the app. This test would replace it and lose its data, so it stops here.")
abi = shell(EMU, "getprop ro.product.cpu.abi")
pb_arch = PB.rstrip("/").split("/")[-2].rsplit("-", 1)[-1]
if abi != {"amd64": "x86_64", "arm64": "arm64-v8a"}.get(pb_arch):
    sys.exit(f"The emulator is {abi}; this needs one matching this computer's PocketBase build.")
for apk in (APK, TEST_APK):
    try:
        open(apk).close()
    except OSError:
        sys.exit(f"Missing {apk}. Build first: ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest")
try:
    urllib.request.urlopen(URL + "/api/health", timeout=1)
    if not DEV:
        sys.exit(f"Something on this computer already answers on port {PORT}; stop it first.")
except (urllib.error.URLError, OSError):
    if DEV:
        sys.exit(f"The dev server isn't answering on {URL}: server/scripts/dev.sh up")

print(f"Admin: {EMU} ({shell(EMU, 'getprop ro.product.model')}, Android {shell(EMU, 'getprop ro.build.version.release')})")
print(f"Member: {PHONE} ({shell(PHONE, 'getprop ro.product.model')}, Android {shell(PHONE, 'getprop ro.build.version.release')})")
print(f"Server: {'the dev server, ' + URL if DEV else 'a throwaway one in the emulator'}"
      + (f"; the member through {MEMBER_URL}" if MEMBER_URL else ""))
print(f"Run tag: {TAG}\n")

def use_dev_server():
    """The dev server on this computer, reached by adb reverse (or the phone through the
    tunnel), with its own accounts. Returns the superuser's token."""
    adb(EMU, "reverse", f"tcp:{PORT}", f"tcp:{PORT}", check=True, capture_output=True)
    if not MEMBER_URL:
        adb(PHONE, "reverse", f"tcp:{PORT}", f"tcp:{PORT}", check=True, capture_output=True)
    code, body = call("POST", "/api/collections/_superusers/auth-with-password",
                      {"identity": SUPERUSER[0], "password": SUPERUSER[1]})
    if code != 200:
        sys.exit(f"Superuser sign-in to the dev server refused: {code} {body}")
    return body["token"]


def start_throwaway_server():
    """PocketBase inside the emulator, reached from here by adb forward and from the phone by
    adb reverse, with fresh accounts. Returns the superuser's token."""
    shell(EMU, f"mkdir -p {REMOTE}")
    for path in (PB, f"{SERVER}/pb_migrations", f"{SERVER}/pb_hooks"):
        adb(EMU, "push", path, f"{REMOTE}/", check=True, capture_output=True)
    common = f"--dir {REMOTE}/pb_data --migrationsDir {REMOTE}/pb_migrations"
    shell(EMU, f"chmod 755 {REMOTE}/pocketbase && {REMOTE}/pocketbase superuser upsert {SUPERUSER[0]} {SUPERUSER[1]} {common}")
    shell(EMU, f"({REMOTE}/pocketbase serve --http 127.0.0.1:{PORT} {common} --hooksDir {REMOTE}/pb_hooks "
               f"--automigrate=false --hooksWatch=false > {REMOTE}/log 2>&1 &)")
    adb(EMU, "forward", f"tcp:{PORT}", f"tcp:{PORT}", check=True, capture_output=True)
    adb(PHONE, "reverse", f"tcp:{PORT}", f"tcp:{PORT}", check=True, capture_output=True)
    for _ in range(100):
        try:
            if call("GET", "/api/health")[0] == 200:
                break
        except OSError:
            pass
        time.sleep(0.2)
    else:
        sys.exit("PocketBase didn't start in the emulator:\n" + shell(EMU, f"cat {REMOTE}/log"))
    root = call("POST", "/api/collections/_superusers/auth-with-password",
                {"identity": SUPERUSER[0], "password": SUPERUSER[1]})[1]["token"]
    for role, email in EMAILS.items():
        result = call("POST", "/api/collections/users/records",
                      {"email": email, "password": PASSWORDS[role], "passwordConfirm": PASSWORDS[role], "role": role}, root)
        if result[0] != 200:
            sys.exit(f"Couldn't make {email}: {result}")
    return root


stay_on = shell(PHONE, "settings get global stay_on_while_plugged_in")
status = 1
try:
    # ------------------------------------------------------------ the server
    root = use_dev_server() if DEV else start_throwaway_server()
    # ------------------------------------------------------------ the app on both
    for serial in (EMU, PHONE):
        adb(serial, "install", "-r", "-t", APK, check=True, capture_output=True)
        adb(serial, "install", "-r", "-t", TEST_APK, check=True, capture_output=True)
        shell(serial, f"pm clear {APP}")
        if int(shell(serial, "getprop ro.build.version.sdk") or 0) >= 33:
            shell(serial, f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
    # Awake and unlocked (the phone's lock screen is a swipe), and kept awake while plugged in.
    shell(PHONE, "svc power stayon usb; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
    shell(EMU, "input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")

    # ------------------------------------------------------------ both sides at once
    def side(serial, role, results):
        cmd = ["adb", "-s", serial, "shell", "am", "instrument", "-w",
               "-e", "class", f"{APP}.TwoDeviceTest#{role}Side",
               "-e", "role", role, "-e", "server", MEMBER_URL if role == "member" and MEMBER_URL else URL,
               "-e", "tag", TAG, "-e", f"{role}Email", EMAILS[role], "-e", "password", PASSWORDS[role],
               "-e", "quietSeconds", QUIET_S, RUNNER]
        out = []
        proc = subprocess.Popen(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        for line in proc.stdout:
            out.append(line)
            mark = line.find(f"[{role}]")
            if mark >= 0:
                print(time.strftime("%H:%M:%S ") + line[mark:].rstrip(), flush=True)
        proc.wait()
        results[role] = "".join(out)

    results = {}
    started = time.time()
    threads = [threading.Thread(target=side, args=(EMU, "admin", results), daemon=True),
               threading.Thread(target=side, args=(PHONE, "member", results), daemon=True)]
    for t in threads:
        t.start()
    for t in threads:
        t.join(max(1, TIMEOUT_S + int(QUIET_S) - (time.time() - started)))
    if any(t.is_alive() for t in threads):
        print(f"\nStopped after {(TIMEOUT_S + int(QUIET_S)) // 60} minutes.")
        for serial in (EMU, PHONE):
            shell(serial, f"am force-stop {APP}")
        for t in threads:
            t.join(10)

    passed = {role: "\nOK (1 test)" in results.get(role, "") for role in ("admin", "member")}
    print()
    for role in ("admin", "member"):
        print(f"{role}: {'passed' if passed[role] else 'FAILED'}")
        if not passed[role]:
            out = results.get(role, "(no output)")
            print("".join(l for l in out.splitlines(True) if f"[{role}]" not in l and not l.startswith("\tat androidx")))
    print(f"Took {int(time.time() - started)} s")
    status = 0 if all(passed.values()) else 1
    print_server_log(root, everything=bool(status) or os.environ.get("TWO_DEVICE_FULL_LOG") == "1")
finally:
    # ------------------------------------------------------------ put everything back
    adb(PHONE, "reverse", "--remove", f"tcp:{PORT}", capture_output=True)
    adb(EMU, "reverse" if DEV else "forward", "--remove", f"tcp:{PORT}", capture_output=True)
    for package in (f"{APP}.test", APP):
        adb(PHONE, "uninstall", package, capture_output=True)
    shell(PHONE, f"settings put global stay_on_while_plugged_in {stay_on if stay_on.isdigit() else 0}")
    adb(EMU, "uninstall", f"{APP}.test", capture_output=True)
    shell(EMU, f"pm clear {APP}")
    if not DEV:
        shell(EMU, f"for p in $(pidof pocketbase); do grep -q {REMOTE} /proc/$p/cmdline && kill $p; done; sleep 1; rm -rf {REMOTE}")
sys.exit(status)
