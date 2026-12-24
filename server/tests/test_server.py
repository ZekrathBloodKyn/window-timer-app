"""Checks the server's rules and hooks against a throwaway PocketBase.

Run through tests/run.sh, which supplies the pinned PocketBase binary. Each check prints
PASS or FAIL; the exit status is the number of failures.
"""
import json
import os
import secrets
import shutil
import socket
import string
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request

PB, SERVER = sys.argv[1], sys.argv[2]
SUPERUSER = ("root@test.local", "root-password-123")
PASSWORD = "crew-password-123"
failures = []


# ---------------------------------------------------------------- server and calls

class Server:
    def __init__(self):
        self.dir = tempfile.mkdtemp(prefix="wt-pb-")
        self.proc = None
        self.url = None

    def start(self, superuser_ips="", **env_extra):
        self.stop()
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            port = s.getsockname()[1]
        self.url = f"http://127.0.0.1:{port}"
        common = ["--dir", f"{self.dir}/pb_data", "--migrationsDir", f"{SERVER}/pb_migrations"]
        subprocess.run([PB, "superuser", "upsert", *SUPERUSER, *common], check=True, capture_output=True)
        env = dict(os.environ, PB_SUPERUSER_IPS=superuser_ips, **env_extra)
        self.log = open(f"{self.dir}/log", "a")
        self.proc = subprocess.Popen(
            [PB, "serve", "--http", f"127.0.0.1:{port}", *common, "--hooksDir", f"{SERVER}/pb_hooks",
             "--automigrate=false", "--hooksWatch=false"],
            env=env, stdout=self.log, stderr=subprocess.STDOUT)
        for _ in range(100):
            try:
                if call("GET", "/api/health")[0] == 200:
                    return
            except OSError:
                pass
            time.sleep(0.1)
        raise RuntimeError("PocketBase didn't start; see " + self.dir)

    def stop(self):
        if self.proc:
            self.proc.terminate()
            self.proc.wait(10)
            self.proc = None

    def remove(self):
        self.stop()
        shutil.rmtree(self.dir, ignore_errors=True)


server = Server()


def call(method, path, body=None, token=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(server.url + path, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", token)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw or b"null")
        except ValueError:
            return e.code, raw.decode(errors="replace")


def new_id():
    return "".join(secrets.choice(string.ascii_lowercase + string.digits) for _ in range(15))


def now():
    return int(time.time() * 1000)


def check(name, ok, detail=""):
    print(("PASS  " if ok else "FAIL  ") + name + ("" if ok else f"\n      {detail}"))
    if not ok:
        failures.append(name)


def expect(name, result, status):
    got = result[0]
    statuses = status if isinstance(status, tuple) else (status,)
    check(name, got in statuses, f"expected {status}, got {got}: {result[1]}")
    return result


def sign_in(email, password, collection="users"):
    status, body = call("POST", f"/api/collections/{collection}/auth-with-password",
                        {"identity": email, "password": password})
    if status != 200:
        raise RuntimeError(f"sign-in failed for {email}: {status} {body}")
    return body["token"], body["record"]["id"]


def records(collection, token, path=""):
    return f"/api/collections/{collection}/records{path}"


# ---------------------------------------------------------------- the checks

def main():
    server.start()
    root, _ = sign_in(*SUPERUSER, collection="_superusers")

    # Accounts
    def make_user(email, role, token=root):
        return call("POST", records("users", token), {
            "email": email, "password": PASSWORD, "passwordConfirm": PASSWORD, "role": role}, token)

    for email, role in [("admin@test.local", "admin"), ("alice@test.local", "member"),
                        ("bob@test.local", "member")]:
        result = make_user(email, role)
        if result[0] != 200:
            raise RuntimeError(f"couldn't make {email}: {result}")
    admin, admin_id = sign_in("admin@test.local", PASSWORD)
    alice, alice_id = sign_in("alice@test.local", PASSWORD)
    bob, bob_id = sign_in("bob@test.local", PASSWORD)

    print("\n-- accounts")
    status, body = call("GET", "/api/collections/users", token=root)
    check("no login alert emails (the server has no mail set up)",
          status == 200 and body.get("authAlert", {}).get("enabled") is False, body.get("authAlert"))

    print("\n-- time")
    status, body = call("GET", "/api/time")
    check("/api/time returns server time in ms", status == 200 and abs(body["now"] - now()) < 5000, body)

    print("\n-- accounts")
    expect("nobody can sign up without an admin", make_user("guest@test.local", "member", token=None), (400, 403))
    expect("a member can't make accounts", make_user("eve@test.local", "member", token=alice), (400, 403))
    expect("an admin can make accounts", make_user("carol@test.local", "member", token=admin), 200)
    expect("a member can't make themselves admin",
           call("PATCH", records("users", alice, f"/{alice_id}"), {"role": "admin"}, alice), (400, 403, 404))
    expect("a member can't see other accounts", call("GET", records("users", alice, f"/{bob_id}"), token=alice), 404)

    print("\n-- people and paces")
    p_alice, p_bob, p_sam = new_id(), new_id(), new_id()

    def person(pid, name, user="", ip=20, ep=18, type_paces=None, at=None, **extra):
        body = {"id": pid, "name": name, "interiorPace": ip, "exteriorPace": ep,
                "typePaces": type_paces or {}, "user": user, "editedAt": at or now()}
        body.update(extra)
        return body

    expect("an admin links people to accounts",
           call("POST", records("people", admin), person(p_alice, "Alice", alice_id), admin), 200)
    call("POST", records("people", admin), person(p_bob, "Bob", bob_id), admin)
    expect("a member can add someone without an account, with paces",
           call("POST", records("people", alice), person(p_sam, "Sam", ip=15), alice), 200)
    expect("a member can't link a new person to an account",
           call("POST", records("people", alice), person(new_id(), "Dan", bob_id), alice), 403)

    def put(collection, token, body):
        return call("PATCH", records(collection, token, f"/{body['id']}"), body, token)

    expect("a member can change their own paces",
           put("people", alice, person(p_alice, "Alice", alice_id, ip=30, type_paces={"x": {"i": 5}})), 200)
    expect("a member can't change someone else's paces",
           put("people", alice, person(p_bob, "Bob", bob_id, ip=99)), 403)
    expect("a member can't change paces per window type for someone else",
           put("people", alice, person(p_bob, "Bob", bob_id, type_paces={"x": {"i": 1}})), 403)
    expect("a member can't change the paces of someone without an account",
           put("people", alice, person(p_sam, "Sam", ip=40)), 403)
    expect("a member can rename someone, sending their paces unchanged",
           put("people", alice, person(p_bob, "Bobby", bob_id)), 200)
    expect("paces per window type compare by value, not key order",
           put("people", bob, person(p_alice, "Alice", alice_id, ip=30, type_paces={"x": {"i": 5}})), 200)
    expect("an admin can change anyone's paces",
           put("people", admin, person(p_bob, "Bobby", bob_id, ip=33)), 200)
    expect("a member can't move a link to another account",
           put("people", alice, person(p_sam, "Sam", alice_id, ip=15)), 403)
    expect("a member can't delete a person who has an account",
           put("people", alice, person(p_bob, "Bobby", bob_id, ip=33, deleted=True)), 403)
    expect("one person per account",
           call("POST", records("people", admin), person(new_id(), "Alice 2", alice_id), admin), 400)
    status, body = call("GET", records("people", alice, f"/{p_bob}"), token=alice)
    check("the server records who made an edit", body.get("editedBy") == admin_id, body)

    print("\n-- window types")
    std = new_id()

    def wtype(name="Standard", ip=24, ep=22, at=None):
        return {"id": std, "name": name, "interiorPace": ip, "exteriorPace": ep, "isStandard": True,
                "editedAt": at or now()}

    expect("a member can add a window type", call("POST", records("window_types", alice), wtype(), alice), 200)
    expect("a member can't change a window type's paces", put("window_types", alice, wtype(ip=30)), 403)
    expect("a member can rename a window type", put("window_types", alice, wtype(name="Regular")), 200)
    expect("an admin can change a window type's paces", put("window_types", admin, wtype(name="Regular", ip=30)), 200)

    print("\n-- the latest edit wins")
    job = new_id()
    t0 = now()

    def jobrec(name="Smith", at=t0, **extra):
        body = {"id": job, "name": name, "interior": 10, "exterior": 5, "savedAt": t0, "address": "",
                "breakdown": None, "kind": "standard", "linkedJobId": "", "editedAt": at}
        body.update(extra)
        return body

    expect("a phone can choose the record's id", call("POST", records("jobs", alice), jobrec(), alice), 200)
    expect("an id in the wrong format is refused",
           call("POST", records("jobs", alice), dict(jobrec(name="Bad"), id="NOT-VALID"), alice), 400)
    expect("creating an id that exists is refused",
           call("POST", records("jobs", alice), jobrec(name="Other"), alice), (400, 409))
    expect("a newer edit is saved", put("jobs", bob, jobrec(name="Smith Home", at=t0 + 1000)), 200)
    status, body = expect("an older edit is refused with 409",
                          put("jobs", alice, jobrec(name="Smith Old", at=t0 + 500)), 409)
    check("the refusal says which edit is saved",
          isinstance(body, dict) and body.get("data", {}).get("editedAt") == t0 + 1000, body)
    expect("sending the same edit again is fine", put("jobs", bob, jobrec(name="Smith Home", at=t0 + 1000)), 200)
    expect("an edit without editedAt is refused",
           call("PATCH", records("jobs", bob, f"/{job}"), {"name": "No time"}, bob), 400)
    expect("an edit dated in the future is refused", put("jobs", bob, jobrec(at=now() + 3_600_000)), 400)
    status, body = call("GET", records("jobs", bob, f"/{job}"), token=bob)
    check("the refused edits changed nothing", body.get("name") == "Smith Home", body)

    print("\n-- names and deletes")
    expect("job names are unique, ignoring case",
           call("POST", records("jobs", bob), dict(jobrec(name="SMITH HOME"), id=new_id()), bob), 400)
    expect("nobody can delete through the API", call("DELETE", records("jobs", admin, f"/{job}"), token=admin), (403, 404))
    expect("deleting is a flag", put("jobs", bob, jobrec(name="Smith Home", at=t0 + 2000, deleted=True)), 200)
    expect("a deleted job's name can be used again",
           call("POST", records("jobs", bob), dict(jobrec(name="Smith Home"), id=new_id()), bob), 200)
    status, body = call("GET", records("jobs", bob, "?filter=" + urllib.request.quote("deleted=true")), token=bob)
    check("deleted records still sync to phones", status == 200 and body["totalItems"] == 1, body)

    print("\n-- pulling changes")
    status, body = call("GET", records("jobs", None), token=None)
    check("signed-out requests see nothing", status == 200 and body["totalItems"] == 0, body)
    status, body = call("GET", records("jobs", bob, "?sort=updated,id&perPage=1"), token=bob)
    check("records page by updated then id", status == 200 and body["totalPages"] == 2, body)

    print("\n-- visits")
    visit = new_id()
    expect("a sweeping visit is saved",
           call("POST", records("visits", alice), {"id": visit, "jobName": "Smith", "arrivedAt": t0,
                "departedAt": 0, "people": [], "sweeping": True, "editedAt": t0}, alice), 200)
    status, body = call("GET", records("visits", bob, f"/{visit}"), token=bob)
    check("…and reads back as one", body.get("sweeping") is True, body)

    print("\n-- saving a run with its crew in one request")
    run, run2 = new_id(), new_id()

    def runrec(rid, at, **extra):
        body = {"id": rid, "jobId": job, "jobName": "Smith Home", "startedAt": t0, "plannedMs": 3_600_000,
                "actualMs": 3_000_000, "interior": 10, "exterior": 5, "plannedInterior": 10,
                "plannedExterior": 5, "visitId": "", "breakdown": [], "plannedBreakdown": [],
                "crew": [{"personId": p_alice, "name": "Alice", "interiorPace": 30, "exteriorPace": 18,
                          "counts": [], "startMs": 0, "endMs": None, "away": []}],
                "editedAt": at}
        body.update(extra)
        return body

    def batch(token, reqs):
        return call("POST", "/api/batch", {"requests": reqs}, token)

    up = lambda body: {"method": "PUT", "url": "/api/collections/runs/records", "body": body}
    expect("a batch upsert creates records", batch(alice, [up(runrec(run, t0)), up(runrec(run2, t0))]), 200)
    expect("a batch upsert updates records", batch(alice, [up(runrec(run, t0 + 10, actualMs=1))]), 200)
    expect("one stale record fails the whole batch",
           batch(alice, [up(runrec(run2, t0 + 20, actualMs=7)), up(runrec(run, t0 + 5, actualMs=2))]), (400, 409))
    status, body = call("GET", records("runs", alice, f"/{run2}"), token=alice)
    check("a failed batch saves nothing", body.get("actualMs") == 3_000_000, body)
    # Every record in a batch counts against the create limit: a first sync must fit.
    sent = [batch(alice, [up(runrec(new_id(), t0)) for _ in range(50)]) for _ in range(3)]
    check("a first sync's batches (150 records at once) aren't rate limited",
          all(result[0] == 200 for result in sent), [result[0] for result in sent])
    status, body = call("GET", records("runs", alice, f"/{run}"), token=alice)
    check("a run's crew comes back intact", body.get("crew", [{}])[0].get("personId") == p_alice, body)

    print("\n-- the shared timer")
    def session(**extra):
        body = {"jobId": job, "jobName": "Smith Home", "status": "running", "totalMs": 3_600_000,
                "interiorMs": 0, "stopwatch": False, "plan": {}, "breakdown": [], "crew": [], "availability": {}}
        body.update(extra)
        return body

    s_status, s = expect("anyone can start a session", call("POST", records("sessions", alice), session(startedBy=bob_id), alice), 200)
    check("the starter is the signed-in user, whatever is sent", s.get("startedBy") == alice_id, s)
    check("a new session starts at version 1 and is active for its job",
          s.get("version") == 1 and s.get("active") == "job:smith home", s)
    status, body = expect("a second start on the same job is told to join",
                          call("POST", records("sessions", bob), session(jobName=" SMITH home "), bob), 409)
    check("…and is given the running session's id", isinstance(body, dict) and body.get("data", {}).get("sessionId") == s["id"], body)
    other = new_id()
    status, body = expect("another job can have its own session at the same time",
                          call("POST", records("sessions", bob), session(id=other, jobId="", jobName="Jones"), bob), 200)
    check("…with the id the phone made for it", body.get("id") == other, body)
    expect("a retried upload with the same id doesn't make a second session",
           call("POST", records("sessions", bob), session(id=other, jobId="", jobName="Jones"), bob), (400, 409))
    left = call("POST", records("sessions", bob), session(jobId="", jobName="Left Behind", startedAtServer=now() - 25 * 3600 * 1000), bob)[1]
    status, fresh = expect("a timer left running over a day doesn't block its job",
                           call("POST", records("sessions", alice), session(jobId="", jobName="Left Behind"), alice), 200)
    status, body = call("GET", records("sessions", bob, f"/{left.get('id')}"), token=bob)
    check("…it's cancelled instead", body.get("status") == "cancelled" and body.get("active") == "", body)
    call("PATCH", records("sessions", admin, f"/{fresh.get('id')}"), {"status": "cancelled", "version": 1}, admin)
    a = call("POST", records("sessions", bob), session(jobId="", jobName=""), bob)
    b = call("POST", records("sessions", alice), session(jobId="", jobName=""), alice)
    check("sessions with no job name never clash", a[0] == 200 and b[0] == 200, (a, b))
    for done in (other, a[1].get("id"), b[1].get("id")):
        call("PATCH", records("sessions", admin, f"/{done}"), {"status": "cancelled", "version": 1}, admin)
    sid = s["id"]
    upd = lambda token, **f: call("PATCH", records("sessions", token, f"/{sid}"), f, token)
    status, body = expect("anyone can pause", upd(bob, status="paused", pausedAtServer=now(), version=1), 200)
    check("each change adds 1 to the version", body.get("version") == 2 and body.get("active") == "job:smith home", body)
    status, body = expect("a change based on an old version is refused", upd(alice, status="running", version=1), 409)
    check("…and says the current version", isinstance(body, dict) and body.get("data", {}).get("version") == 2, body)
    expect("a change without a version is refused", upd(alice, status="running"), 400)
    expect("only the starter can cancel", upd(bob, status="cancelled", version=2), 403)
    expect("nobody can change who started it", upd(bob, startedBy=bob_id, version=2), 200)
    status, body = call("GET", records("sessions", bob, f"/{sid}"), token=bob)
    check("…it stays the starter", body.get("startedBy") == alice_id, body)

    results = []
    def racer(token):
        results.append(upd(token, status="running", version=3)[0])
    threads = [threading.Thread(target=racer, args=(t,)) for t in (alice, bob, admin, alice, bob, admin)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    check("of six changes sent at once on the same version, exactly one wins",
          results.count(200) == 1 and results.count(409) == 5, results)

    expect("the starter can cancel", upd(alice, status="cancelled", version=4), 200)
    status, body = call("GET", records("sessions", bob, f"/{sid}"), token=bob)
    check("a cancelled session is no longer active", body.get("active") == "", body)
    expect("an ended session can't be changed", upd(alice, status="running", version=5), 409)

    s2 = call("POST", records("sessions", bob), session(), bob)[1]
    expect("an admin can cancel anyone's session",
           call("PATCH", records("sessions", admin, f"/{s2['id']}"), {"status": "cancelled", "version": 1}, admin), 200)
    expect("a session can't start finished", call("POST", records("sessions", bob), session(status="finished"), bob), 400)

    results = []
    def starter(token):
        results.append(call("POST", records("sessions", token), session(), token)[0])
    threads = [threading.Thread(target=starter, args=(t,)) for t in (alice, bob, admin, alice, bob, admin)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    check("of six sessions started at once, exactly one starts",
          results.count(200) == 1 and results.count(409) == 5, results)
    status, body = call("GET", records("sessions", bob, "?filter=" + urllib.request.quote("active!=''")), token=bob)
    check("…and only one is active", body.get("totalItems") == 1, body)

    print("\n-- invites to the crew's timer")
    carol, carol_id = sign_in("carol@test.local", PASSWORD)

    def invite(token, to, person_id, **extra):
        body = {"to": to, "person": person_id, "jobName": "Smith Home", "status": "waiting"}
        body.update(extra)
        return call("POST", records("invites", token), body, token)

    status, inv = expect("anyone can invite someone with an account", invite(alice, bob_id, p_bob, **{"from": carol_id}), 200)
    check("…from the signed-in user, whatever is sent", inv.get("from") == alice_id, inv)
    expect("an invite goes to the account linked to that person", invite(alice, carol_id, p_bob), 400)
    expect("nobody invites themselves", invite(alice, alice_id, p_alice), 400)
    expect("an invite can't start declined", invite(alice, bob_id, p_bob, status="declined"), 400)
    status, body = call("GET", records("invites", carol, f"/{inv['id']}"), token=carol)
    check("only the two people involved see it", status == 404, status)
    status, body = call("GET", records("invites", bob, "?filter=" + urllib.request.quote(f"to='{bob_id}'")), token=bob)
    check("…the person invited sees it", body.get("totalItems") == 1, body)

    iid = inv["id"]
    patch = lambda token, **f: call("PATCH", records("invites", token, f"/{iid}"), f, token)
    expect("the person invited can't start it", patch(bob, status="started"), 403)
    expect("the sender can't decline it for them", patch(alice, status="declined"), 403)
    status, body = expect("the sender changes the job name", patch(alice, jobName="Smith House"), 200)
    status, body = expect("the sender starts it", patch(alice, status="started", sessionId=sid), 200)
    check("…with the shared timer's id", body.get("sessionId") == sid and body.get("status") == "started", body)
    expect("a started invite can't go back to waiting", patch(alice, status="waiting"), 400)
    status, body = expect("the person invited can decline", patch(bob, status="declined", jobName="Mine", to=carol_id), 200)
    check("…changing nothing else", body.get("jobName") == "Smith House" and body.get("to") == bob_id, body)
    expect("a declined invite can't be reopened", patch(alice, status="waiting"), 400)
    expect("the sender closes it", patch(alice, status="closed"), 200)
    expect("a closed invite stays closed", patch(alice, status="waiting"), 400)
    expect("…and can't be declined", patch(bob, status="declined"), 403)
    status, inv2 = invite(alice, bob_id, p_bob)
    expect("the person invited can't withdraw it", call("PATCH", records("invites", bob, f"/{inv2['id']}"),
           {"status": "closed"}, bob), 403)
    expect("nobody can delete an invite", call("DELETE", records("invites", alice, f"/{inv2['id']}"), token=alice), (403, 404))

    print("\n-- superuser sign-in limited by address")
    server.start(superuser_ips="10.9.9.9/32")
    status, _ = call("POST", "/api/collections/_superusers/auth-with-password",
                     {"identity": SUPERUSER[0], "password": SUPERUSER[1]})
    check("superusers can't sign in from outside PB_SUPERUSER_IPS", status in (401, 403), status)
    status, _ = call("POST", "/api/collections/users/auth-with-password",
                     {"identity": "alice@test.local", "password": PASSWORD})
    check("crew sign-in still works", status == 200, status)

    def superuser_sign_in(*headers):
        return call("POST", "/api/collections/_superusers/auth-with-password",
                    {"identity": SUPERUSER[0], "password": SUPERUSER[1]},
                    headers=dict(headers))[0]

    check("the caller's address is the rightmost in X-Forwarded-For, as the proxy saw it",
          superuser_sign_in(("X-Forwarded-For", "10.9.9.9")) == 200, "")
    check("…so an address the caller adds to the left is ignored",
          superuser_sign_in(("X-Forwarded-For", "10.9.9.9, 203.0.113.5")) in (401, 403), "")
    check("CF-Connecting-IP isn't trusted by default",
          superuser_sign_in(("CF-Connecting-IP", "10.9.9.9")) in (401, 403), "")
    server.start(superuser_ips="10.9.9.9/32", PB_TRUSTED_PROXY_HEADERS="CF-Connecting-IP")
    check("PB_TRUSTED_PROXY_HEADERS changes which header is trusted",
          superuser_sign_in(("CF-Connecting-IP", "10.9.9.9")) == 200
          and superuser_sign_in(("X-Forwarded-For", "10.9.9.9")) in (401, 403), "")

    server.start(superuser_ips="")
    status, _ = call("POST", "/api/collections/_superusers/auth-with-password",
                     {"identity": SUPERUSER[0], "password": SUPERUSER[1]})
    check("clearing PB_SUPERUSER_IPS lifts the limit", status == 200, status)


if __name__ == "__main__":
    try:
        main()
    except Exception as err:  # a crash is a failure, with the server log kept for reading
        failures.append(f"crashed: {err!r}")
        print(f"\nCRASH {err!r}\nServer files kept in {server.dir}")
        server.stop()
        sys.exit(1)
    print(f"\n{len(failures)} failed" if failures else "\nAll checks passed")
    if failures:
        print(f"Server files kept in {server.dir}")
        server.stop()
    else:
        server.remove()
    sys.exit(len(failures))
