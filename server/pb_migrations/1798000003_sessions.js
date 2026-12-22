/// <reference path="../pb_data/types.d.ts" />
// The shared timer. Status changes, versions and the one-active-session rule are enforced in
// pb_hooks/sessions.pb.js; the unique index on `active` backs up that rule.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const signedIn = '@request.auth.id != ""'
  const int = (name) => new NumberField({ name: name, onlyInt: true })

  const c = new Collection({
    type: "base",
    name: "sessions",
    listRule: signedIn,
    viewRule: signedIn,
    createRule: signedIn,
    updateRule: signedIn,
    deleteRule: null,
    indexes: [
      "CREATE UNIQUE INDEX idx_sessions_active ON sessions (active) WHERE active != ''",
      "CREATE INDEX idx_sessions_updated ON sessions (updated, id)",
    ],
  })
  c.fields.add(new TextField({ name: "jobId", max: 15, pattern: "^([a-z0-9]{15})?$" }))
  c.fields.add(new TextField({ name: "jobName", max: 200 }))
  c.fields.add(new RelationField({ name: "startedBy", collectionId: users.id, maxSelect: 1 }))
  c.fields.add(new SelectField({
    name: "status", values: ["running", "paused", "finished", "cancelled"], maxSelect: 1, required: true,
  }))
  c.fields.add(new TextField({ name: "active", max: 10 })) // "active" while running or paused
  c.fields.add(int("startedAtServer"))
  c.fields.add(int("pausedAtServer")) // 0 = not paused
  c.fields.add(int("pausedTotalMs"))
  c.fields.add(int("totalMs"))
  c.fields.add(int("interiorMs"))
  c.fields.add(new BoolField({ name: "stopwatch" }))
  c.fields.add(new JSONField({ name: "plan", maxSize: 200000 }))
  c.fields.add(new JSONField({ name: "breakdown", maxSize: 200000 }))
  c.fields.add(new JSONField({ name: "crew", maxSize: 200000 }))
  c.fields.add(new JSONField({ name: "availability", maxSize: 200000 }))
  c.fields.add(int("version"))
  c.fields.add(new AutodateField({ name: "created", onCreate: true, onUpdate: false }))
  c.fields.add(new AutodateField({ name: "updated", onCreate: true, onUpdate: true }))
  app.save(c)
}, (app) => {
  app.delete(app.findCollectionByNameOrId("sessions"))
})
