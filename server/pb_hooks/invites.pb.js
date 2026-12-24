/// <reference path="../pb_data/types.d.ts" />
// Invites to the crew's timer: who may send them and what each side may change. See
// lib/invites.js.

onRecordCreateRequest((e) => {
  require(`${__hooks}/lib/invites.js`).create(e)
}, "invites")

onRecordUpdateRequest((e) => {
  require(`${__hooks}/lib/invites.js`).update(e)
}, "invites")
