// Invites to the crew's timer (see pb_migrations/1798000008_invites.js). Whoever sends an
// invite keeps it up to date: started when the run starts, closed when it's withdrawn or
// over. The person invited can only decline it.
const edits = require(`${__hooks}/lib/edits.js`)

const OPEN = ["waiting", "started"]

// The account linked to people record `personId`, or "" if there's none.
function linkedUser(app, personId) {
  try {
    return app.findRecordById("people", personId).getString("user")
  } catch (_) {
    return ""
  }
}

function create(e) {
  const me = edits.userId(e)
  if (me) e.record.set("from", me)
  if (OPEN.indexOf(e.record.getString("status")) < 0) {
    throw new BadRequestError("A new invite must be waiting or started.")
  }
  const to = e.record.getString("to")
  if (to === e.record.getString("from")) throw new BadRequestError("You can't invite yourself.")
  if (linkedUser(e.app, e.record.getString("person")) !== to) {
    throw new BadRequestError("That person isn't linked to that account.")
  }
  e.next()
}

function update(e) {
  const stored = e.app.findRecordById("invites", e.record.id)
  const me = edits.userId(e)
  const before = stored.getString("status")
  const after = e.record.getString("status")

  // Who it's from and to, and for whom, never change.
  for (const field of ["from", "to", "person"]) e.record.set(field, stored.getString(field))

  if (me && me === stored.getString("to") && me !== stored.getString("from")) {
    // The person invited: decline, nothing else.
    if (after !== "declined" || OPEN.indexOf(before) < 0) {
      throw new ForbiddenError("You can only decline an invite.")
    }
    e.record.set("jobName", stored.getString("jobName"))
    e.record.set("sessionId", stored.getString("sessionId"))
  } else {
    if (before === "closed") throw new BadRequestError("This invite is closed.")
    if (after === "declined" && before !== "declined") {
      throw new ForbiddenError("Only the person invited can decline.")
    }
    if (before === "declined" && after !== "declined" && after !== "closed") {
      throw new BadRequestError("They declined: close the invite and send a new one.")
    }
    if (before === "started" && after === "waiting") {
      throw new BadRequestError("The run has started already.")
    }
  }
  e.next()
}

module.exports = { create: create, update: update }
