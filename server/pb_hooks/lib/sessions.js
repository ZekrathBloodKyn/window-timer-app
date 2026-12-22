// The shared timer's rules. See SYNC_PLAN.md, step 4.
const edits = require(`${__hooks}/lib/edits.js`)

const ACTIVE = ["running", "paused"]
const ENDED = ["finished", "cancelled"]

function activeSession(app) {
  try {
    return app.findFirstRecordByFilter("sessions", "active = 'active'")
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
  e.record.set("active", "active")
  e.record.set("version", 1)
  if (!e.record.getInt("startedAtServer")) e.record.set("startedAtServer", Date.now())

  return edits.inTransaction(e, (txApp, refuse) => {
    const existing = activeSession(txApp)
    if (existing) {
      refuse(409, "A session is already running. Join it instead.", { sessionId: existing.id })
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
    e.record.set("active", ACTIVE.indexOf(status) >= 0 ? "active" : "")
    e.record.set("version", current + 1)
    e.app = txApp
    e.next()
  })
}

module.exports = { create: create, update: update }
