// Checks for the shared collections. Loaded with require() inside each hook handler
// (PocketBase runs handlers in their own context, so top-level variables aren't visible).

const FUTURE_SLACK_MS = 5 * 60 * 1000

// Fields only some people may change, per collection.
const PACE_FIELDS = {
  people: ["interiorPace", "exteriorPace", "typePaces"],
  window_types: ["interiorPace", "exteriorPace"],
}

function isAdmin(e) {
  return e.hasSuperuserAuth() || (!!e.auth && e.auth.getString("role") === "admin")
}

function userId(e) {
  return e.auth && !e.hasSuperuserAuth() ? e.auth.id : ""
}

// JSON with sorted keys, so {"a":1,"b":2} and {"b":2,"a":1} compare equal.
function canonical(value) {
  if (Array.isArray(value)) return "[" + value.map(canonical).join(",") + "]"
  if (value !== null && typeof value === "object") {
    return "{" + Object.keys(value).sort().map((k) => JSON.stringify(k) + ":" + canonical(value[k])).join(",") + "}"
  }
  return JSON.stringify(value === undefined ? null : value)
}

function jsonOf(record, field) {
  const raw = record.getString(field)
  if (!raw) return null
  try { return JSON.parse(raw) } catch (_) { return raw }
}

function changed(before, after, field) {
  return canonical(jsonOf(before, field)) !== canonical(jsonOf(after, field))
}

function requireEditedAt(e) {
  if (e.requestInfo().body.editedAt === undefined) {
    throw new BadRequestError("editedAt is required.")
  }
  if (e.record.getInt("editedAt") > Date.now() + FUTURE_SLACK_MS) {
    throw new BadRequestError("editedAt is in the future. Check the phone's clock offset.")
  }
}

// Who may change what, given the record as stored (null when new) and as sent.
function checkPermissions(e, before) {
  const name = e.collection.name
  const admin = isAdmin(e)
  const me = userId(e)

  if (name === "people") {
    const linkBefore = before ? before.getString("user") : ""
    if (e.record.getString("user") !== linkBefore && !admin) {
      throw new ForbiddenError("Only an admin can link a person to an account.")
    }
    if (before && linkBefore && !admin && e.record.getBool("deleted") && !before.getBool("deleted")) {
      throw new ForbiddenError("Only an admin can delete a person who has an account.")
    }
  }

  const paces = PACE_FIELDS[name]
  if (!paces || !before || admin) return // new records may set their paces
  if (name === "people" && before.getString("user") && before.getString("user") === me) return
  for (const field of paces) {
    if (changed(before, e.record, field)) {
      throw new ForbiddenError(
        name === "people"
          ? "Only this person or an admin can change their paces."
          : "Only an admin can change a window type's paces.",
        { field: field },
      )
    }
  }
}

// Runs fn(txApp) in a transaction. fn calls refuse(status, message, data) to roll back and
// answer with that JSON (PocketBase would rewrite an error's data into its validation
// format, losing values such as the saved editedAt or a session's id).
// Inside a batch (already a transaction) the refusal must stay an error, so the whole batch
// rolls back; the phone then sends those records one at a time to see which was refused.
function inTransaction(e, fn) {
  let refusal = null
  const inBatch = e.app.isTransactional()
  const refuse = (status, message, data) => {
    if (inBatch) throw new ApiError(status, message)
    refusal = { status: status, message: message, data: data || {} }
    throw new Error(message)
  }
  try {
    e.app.runInTransaction((txApp) => fn(txApp, refuse))
  } catch (err) {
    if (refusal) return e.json(refusal.status, refusal)
    throw err
  }
}

// Runs the save inside a transaction after re-reading the stored record, so two phones
// can't both pass the checks against the same old copy.
function save(e, isCreate) {
  requireEditedAt(e)
  e.record.set("editedBy", userId(e))
  return inTransaction(e, (txApp, refuse) => {
    let stored = null
    try {
      stored = txApp.findRecordById(e.collection.id, e.record.id)
    } catch (_) {
      stored = null
    }
    if (stored && isCreate) {
      refuse(409, "A record with this id already exists.", { id: e.record.id })
    }
    if (stored) {
      const storedAt = stored.getInt("editedAt")
      if (e.record.getInt("editedAt") < storedAt) {
        refuse(409, "A newer edit of this record is already saved.", { editedAt: storedAt })
      }
    }
    checkPermissions(e, stored)
    e.app = txApp
    e.next()
  })
}

module.exports = { save: save, inTransaction: inTransaction, isAdmin: isAdmin, userId: userId }
