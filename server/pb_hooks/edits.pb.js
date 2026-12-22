/// <reference path="../pb_data/types.d.ts" />
// The shared collections: the latest edit wins, who edited is recorded, and pace and
// account-link changes are limited (see lib/edits.js).

onRecordCreateRequest((e) => {
  require(`${__hooks}/lib/edits.js`).save(e, true)
}, "people", "window_types", "jobs", "job_notes", "visits", "runs", "crews")

onRecordUpdateRequest((e) => {
  require(`${__hooks}/lib/edits.js`).save(e, false)
}, "people", "window_types", "jobs", "job_notes", "visits", "runs", "crews")
