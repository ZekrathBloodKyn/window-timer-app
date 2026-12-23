/// <reference path="../pb_data/types.d.ts" />
// No email when someone signs in from a new device. The server has no mail set up, so each
// alert only logged a failed send, and crew sign in on their own phones anyway. Set up SMTP
// first if this is ever turned back on.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  users.authAlert.enabled = false
  app.save(users)
}, (app) => {
  const users = app.findCollectionByNameOrId("users")
  users.authAlert.enabled = true
  app.save(users)
})
