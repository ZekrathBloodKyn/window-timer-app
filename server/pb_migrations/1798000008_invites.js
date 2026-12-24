/// <reference path="../pb_data/types.d.ts" />
// Invites to the crew's timer: someone with an account, put on a crew on another phone
// before the run starts, so their phone can show it and join when it starts. Only the two
// accounts involved see an invite. Who may change what is in pb_hooks/lib/invites.js.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const either = "from = @request.auth.id || to = @request.auth.id"

  const c = new Collection({
    type: "base",
    name: "invites",
    listRule: either,
    viewRule: either,
    createRule: '@request.auth.id != ""',
    updateRule: either,
    deleteRule: null,
    indexes: [
      "CREATE INDEX idx_invites_to ON invites (`to`, status)",
      "CREATE INDEX idx_invites_from ON invites (`from`, status)",
    ],
  })
  c.fields.add(new RelationField({ name: "from", collectionId: users.id, maxSelect: 1 }))
  c.fields.add(new RelationField({ name: "to", collectionId: users.id, maxSelect: 1, required: true }))
  // The person on the crew, linked to `to`.
  c.fields.add(new TextField({ name: "person", max: 15, pattern: "^[a-z0-9]{15}$", required: true }))
  c.fields.add(new TextField({ name: "jobName", max: 200 }))
  // The shared timer, once the run has started; empty before.
  c.fields.add(new TextField({ name: "sessionId", max: 15, pattern: "^([a-z0-9]{15})?$" }))
  c.fields.add(new SelectField({
    name: "status", values: ["waiting", "started", "declined", "closed"], maxSelect: 1, required: true,
  }))
  c.fields.add(new AutodateField({ name: "created", onCreate: true, onUpdate: false }))
  c.fields.add(new AutodateField({ name: "updated", onCreate: true, onUpdate: true }))
  app.save(c)
}, (app) => {
  app.delete(app.findCollectionByNameOrId("invites"))
})
