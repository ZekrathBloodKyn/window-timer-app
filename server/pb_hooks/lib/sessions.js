// The shared timer's rules: one running or paused session per job. See docs/sync-decisions.md.
const edits = require(`${__hooks}/lib/edits.js`)

const ACTIVE = ["running", "paused"]
// A timer started longer ago than this was left behind (a phone that died mid-run): starting
// the job again cancels it instead of joining it.
const STALE_MS = 24 * 60 * 60 * 1000
const ENDED = ["finished", "cancelled"]

// What makes two sessions the same job: its name, ignoring case and spaces at the ends (job
// names are unique that way). A session with no job name never clashes with another.
function jobKey(record) {
  const name = record.getString("jobName").trim().toLowerCase()
  return name ? "job:" + name : "own:" + record.id
}

function activeSession(app, key) {
  try {
    return app.findFirstRecordByFilter("sessions", "active = {:key}", { key: key })
  } catch (_) {
    return null
  }
}

function create(e) {
  const status = e.record.getString("status")
  if (ACTIVE.indexOf(status) < 0) {
    throw new BadRequestError("A new session must be running or paused.")
  }
  e.record.set("startedBy", edits.userId(e))
  // The phone sends the id it made when the timer started, so a retried upload can't make
  // a second session.
  if (!e.record.id) e.record.id = $security.randomStringWithAlphabet(15, "abcdefghijklmnopqrstuvwxyz0123456789")
  const key = jobKey(e.record)
  e.record.set("active", key)
  e.record.set("version", 1)
  if (!e.record.getInt("startedAtServer")) e.record.set("startedAtServer", Date.now())

  return edits.inTransaction(e, (txApp, refuse) => {
    let existing = activeSession(txApp, key)
    if (existing && Date.now() - existing.getInt("startedAtServer") > STALE_MS) {
      existing.set("status", "cancelled")
      existing.set("active", "")
      existing.set("version", existing.getInt("version") + 1)
      txApp.save(existing)
      existing = null
    }
    if (existing) {
      refuse(409, "This job's timer is already running. Join it instead.", { sessionId: existing.id })
    }
    e.app = txApp
    e.next()
  })
}

function update(e) {
  const sent = e.requestInfo().body.version
  if (sent === undefined) throw new BadRequestError("version is required.")

  return edits.inTransaction(e, (txApp, refuse) => {
    const stored = txApp.findRecordById("sessions", e.record.id)
    const current = stored.getInt("version")
    if (ENDED.indexOf(stored.getString("status")) >= 0) {
      refuse(409, "This session has ended.", { status: stored.getString("status"), version: current })
    }
    if (Number(sent) !== current) {
      refuse(409, "The session changed. Reload it and try again.", { version: current })
    }

    const status = e.record.getString("status")
    const startedBy = stored.getString("startedBy")
    if (status === "cancelled" && !edits.isAdmin(e) && edits.userId(e) !== startedBy) {
      throw new ForbiddenError("Only the person who started this session can cancel it.")
    }

    e.record.set("startedBy", startedBy)
    e.record.set("startedAtServer", stored.getInt("startedAtServer"))
    e.record.set("active", ACTIVE.indexOf(status) >= 0 ? jobKey(e.record) : "")
    e.record.set("version", current + 1)
    e.app = txApp
    e.next()
  })
}

module.exports = { create: create, update: update }
