/// <reference path="../pb_data/types.d.ts" />
// The collections every phone shares. Each mirrors a Room table, plus the sync fields:
//   id        15 characters [a-z0-9], chosen by the phone (PocketBase's default id field)
//   created, updated   autodate; `updated` is the phones' pull cursor
//   editedAt  when the change was made on the phone (ms, server time); the latest edit wins
//   editedBy  who made it (set by the server)
//   deleted   soft delete: records are never removed, so deletes reach every phone
//
// Links between records (jobId, visitId, ...) are plain text ids, not relations, so a push
// never fails over the order records arrive in; the phone's database keeps them consistent.
// Pace and link permissions are checked in pb_hooks/edits.pb.js, because a phone sends whole
// records, so a rule can't tell "sent unchanged" from "changed".
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const signedIn = '@request.auth.id != ""'

  const text = (name, opts) => new TextField(Object.assign({ name: name, max: 2000 }, opts || {}))
  const id = (name) => new TextField({ name: name, max: 15, pattern: "^([a-z0-9]{15})?$" })
  const int = (name) => new NumberField({ name: name, onlyInt: true })
  const bool = (name) => new BoolField({ name: name })
  const json = (name) => new JSONField({ name: name, maxSize: 200000 })

  function shared(name, fields, indexes) {
    const c = new Collection({
      type: "base",
      name: name,
      listRule: signedIn,
      viewRule: signedIn,
      createRule: signedIn,
      updateRule: signedIn,
      deleteRule: null, // nobody deletes through the API; deletes are the `deleted` flag
      indexes: (indexes || []).concat([
        `CREATE INDEX idx_${name}_updated ON ${name} (updated, id)`,
      ]),
    })
    fields.forEach((f) => c.fields.add(f))
    c.fields.add(new NumberField({ name: "editedAt", onlyInt: true, required: true }))
    c.fields.add(new RelationField({ name: "editedBy", collectionId: users.id, maxSelect: 1 }))
    c.fields.add(bool("deleted"))
    c.fields.add(new AutodateField({ name: "created", onCreate: true, onUpdate: false }))
    c.fields.add(new AutodateField({ name: "updated", onCreate: true, onUpdate: true }))
    app.save(c)
  }

  // Names are unique ignoring case among records that aren't deleted.
  const uniqueName = (t) =>
    `CREATE UNIQUE INDEX idx_${t}_name ON ${t} (name COLLATE NOCASE) WHERE deleted = FALSE`

  shared("people", [
    text("name", { required: true, max: 100 }),
    int("interiorPace"),
    int("exteriorPace"),
    json("typePaces"), // {"<window type id>": {"i": n, "e": n}}
    new RelationField({ name: "user", collectionId: users.id, maxSelect: 1 }),
  ], [uniqueName("people"), "CREATE UNIQUE INDEX idx_people_user ON people (user) WHERE user != ''"])

  shared("window_types", [
    text("name", { required: true, max: 100 }),
    int("interiorPace"),
    int("exteriorPace"),
    bool("isStandard"),
  ], [uniqueName("window_types")])

  shared("jobs", [
    text("name", { required: true, max: 200 }),
    int("interior"),
    int("exterior"),
    int("savedAt"),
    text("address", { max: 500 }),
    json("breakdown"),
    text("kind", { max: 30 }),
    id("linkedJobId"),
  ], [uniqueName("jobs")])

  shared("job_notes", [
    id("jobId"),
    text("text", { max: 5000 }),
    int("createdAt"),
    bool("isReminder"),
    bool("done"),
  ], ["CREATE INDEX idx_job_notes_jobId ON job_notes (jobId)"])

  shared("visits", [
    id("jobId"),
    text("jobName", { max: 200 }),
    int("arrivedAt"),
    int("departedAt"), // 0 = still there
    json("people"), // [{"personId": "<id or empty>", "name": "..."}], in order
  ], ["CREATE INDEX idx_visits_arrivedAt ON visits (arrivedAt)"])

  shared("runs", [
    id("jobId"),
    text("jobName", { max: 200 }),
    int("startedAt"),
    int("plannedMs"),
    int("actualMs"),
    int("interior"),
    int("exterior"),
    int("plannedInterior"),
    int("plannedExterior"),
    id("visitId"),
    json("breakdown"),
    json("plannedBreakdown"),
    json("crew"), // one entry per run_crew row, in order
  ], ["CREATE INDEX idx_runs_startedAt ON runs (startedAt)"])

  shared("crews", [
    text("name", { required: true, max: 100 }),
    json("members"), // ["<person id>", ...], in order
  ], [uniqueName("crews")])
}, (app) => {
  for (const name of ["crews", "runs", "visits", "job_notes", "jobs", "window_types", "people"]) {
    app.delete(app.findCollectionByNameOrId(name))
  }
})
