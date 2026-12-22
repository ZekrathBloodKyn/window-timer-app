/// <reference path="../pb_data/types.d.ts" />
// The shared timer: one active session per job, versions checked, only the starter or an admin can
// cancel. See lib/sessions.js.

onRecordCreateRequest((e) => {
  require(`${__hooks}/lib/sessions.js`).create(e)
}, "sessions")

onRecordUpdateRequest((e) => {
  require(`${__hooks}/lib/sessions.js`).update(e)
}, "sessions")
