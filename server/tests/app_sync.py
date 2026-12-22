"""Runs the app's sync test against a throwaway PocketBase inside the emulator.

Run through tests/app-sync.sh. The server runs in the emulator, on its loopback: Android
keeps a test run's network off (it counts as a background app), but loopback is always
open. This computer reaches it through `adb forward` to create the two accounts. The exit
status is the test run's.
"""
import json
import os
import secrets
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.request

PB, SERVER, ROOT = sys.argv[1], sys.argv[2], sys.argv[3]
SUPERUSER = ("root@test.local", "root-password-123")
PASSWORD = "crew-password-123"
APK = f"{ROOT}/app/build/outputs/apk/debug/app-debug.apk"
TEST_APK = f"{ROOT}/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
RUNNER = "dev.wolsey.windowtimer.test/androidx.test.runner.AndroidJUnitRunner"
REMOTE = f"/data/local/tmp/wt-sync-test-{secrets.token_hex(4)}"
PORT = 18090


def adb(*args, **kw):
    kw.setdefault("stdin", subprocess.DEVNULL)
    return subprocess.run(["adb", "-s", serial, *args], **kw)


def shell(command, **kw):
    return adb("shell", command, capture_output=True, text=True, **kw)


def call(url, method, path, body=None, token=None):
    req = urllib.request.Request(url + path, data=json.dumps(body).encode() if body is not None else None, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", token)
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(errors="replace")


devices = [l.split()[0] for l in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()[1:]
           if l.strip().endswith("device")]
emulators = [d for d in devices if d.startswith("emulator-")]
if not emulators:
    sys.exit("No emulator running. Start one first (only emulators: this replaces the installed app).")
serial = os.environ.get("ANDROID_SERIAL", emulators[0])
if not serial.startswith("emulator-"):
    sys.exit(f"{serial} isn't an emulator; refusing to replace the app on it.")
abi = shell("getprop ro.product.cpu.abi").stdout.strip()
# The binary sits in .cache/pocketbase-<version>-<arch>/ (see app-sync.sh).
pb_arch = os.path.basename(os.path.dirname(PB)).rsplit("-", 1)[-1]
if abi != {"amd64": "x86_64", "arm64": "arm64-v8a"}.get(pb_arch):
    sys.exit(f"The emulator is {abi}; this needs one matching this computer's PocketBase build.")
for apk in (APK, TEST_APK):
    if not os.path.exists(apk):
        sys.exit(f"Missing {apk}. Build first: ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest")

with socket.socket() as s:
    s.bind(("127.0.0.1", 0))
    host_port = s.getsockname()[1]
url = f"http://127.0.0.1:{host_port}"
status = 1
try:
    shell(f"mkdir -p {REMOTE}")
    for path in (PB, f"{SERVER}/pb_migrations", f"{SERVER}/pb_hooks"):
        adb("push", path, f"{REMOTE}/", check=True, capture_output=True)
    common = f"--dir {REMOTE}/pb_data --migrationsDir {REMOTE}/pb_migrations"
    shell(f"chmod 755 {REMOTE}/pocketbase && {REMOTE}/pocketbase superuser upsert {SUPERUSER[0]} {SUPERUSER[1]} {common}")
    shell(f"({REMOTE}/pocketbase serve --http 127.0.0.1:{PORT} {common} --hooksDir {REMOTE}/pb_hooks "
          f"--automigrate=false --hooksWatch=false > {REMOTE}/log 2>&1 &)")
    adb("forward", f"tcp:{host_port}", f"tcp:{PORT}", check=True, capture_output=True)
    for _ in range(100):
        try:
            if call(url, "GET", "/api/health")[0] == 200:
                break
        except OSError:
            pass
        time.sleep(0.2)
    else:
        sys.exit("PocketBase didn't start in the emulator:\n" + shell(f"cat {REMOTE}/log").stdout)
    root = call(url, "POST", "/api/collections/_superusers/auth-with-password",
                {"identity": SUPERUSER[0], "password": SUPERUSER[1]})[1]["token"]
    for email, role in (("admin@test.local", "admin"), ("member@test.local", "member")):
        result = call(url, "POST", "/api/collections/users/records",
                      {"email": email, "password": PASSWORD, "passwordConfirm": PASSWORD, "role": role}, root)
        if result[0] != 200:
            sys.exit(f"Couldn't make {email}: {result}")

    adb("install", "-r", "-t", APK, check=True, capture_output=True)
    adb("install", "-r", "-t", TEST_APK, check=True, capture_output=True)
    out = adb("shell", "am", "instrument", "-w",
              "-e", "class", "dev.wolsey.windowtimer.SyncServerTest,dev.wolsey.windowtimer.SessionServerTest",
              "-e", "server", f"http://127.0.0.1:{PORT}",
              "-e", "adminEmail", "admin@test.local",
              "-e", "memberEmail", "member@test.local",
              "-e", "password", PASSWORD,
              RUNNER, capture_output=True, text=True).stdout
    print(out)
    status = 0 if "\nOK (" in out else 1
    if status:
        print("Server log (errors):\n" + shell(f"grep -A3 ERROR {REMOTE}/log | tail -40").stdout)
finally:
    adb("forward", "--remove", f"tcp:{host_port}", capture_output=True)
    adb("uninstall", "dev.wolsey.windowtimer.test", capture_output=True)
    # Stop the server (by its own pid, not a name match) and remove everything pushed.
    shell(f"for p in $(pidof pocketbase); do grep -q {REMOTE} /proc/$p/cmdline && kill $p; done; sleep 1; rm -rf {REMOTE}")
sys.exit(status)
