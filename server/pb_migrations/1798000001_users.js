/// <reference path="../pb_data/types.d.ts" />
// Crew accounts: a role, no public sign-up, and nobody can promote themselves.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")

  users.fields.add(new SelectField({
    name: "role",
    values: ["admin", "member"],
    maxSelect: 1,
    required: true,
  }))

  const admin = '@request.auth.role = "admin"'
  users.listRule = `id = @request.auth.id || ${admin}`
  users.viewRule = `id = @request.auth.id || ${admin}`
  users.createRule = admin // no public sign-up: an admin (or a superuser) makes accounts
  users.updateRule = `${admin} || (id = @request.auth.id && @request.body.role:isset = false)`
  users.deleteRule = admin

  // Password sign-in only.
  users.oauth2.enabled = false
  users.otp.enabled = false
  users.mfa.enabled = false

  app.save(users)
}, (app) => {
  const users = app.findCollectionByNameOrId("users")
  users.fields.removeByName("role")
  app.save(users)
})
