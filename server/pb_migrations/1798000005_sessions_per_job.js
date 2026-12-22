/// <reference path="../pb_data/types.d.ts" />
// One running or paused session per job, not one overall: two crews on two jobs each have
// their own. `active` now holds the job's key (see pb_hooks/lib/sessions.js) instead of
// "active", so it needs room for a job name. The unique index on it stays as it was.
migrate((app) => {
  const c = app.findCollectionByNameOrId("sessions")
  c.fields.getByName("active").max = 220
  app.save(c)
}, (app) => {
  const c = app.findCollectionByNameOrId("sessions")
  c.fields.getByName("active").max = 10
  app.save(c)
})
