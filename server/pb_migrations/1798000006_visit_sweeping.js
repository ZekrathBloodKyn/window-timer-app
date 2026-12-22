/// <reference path="../pb_data/types.d.ts" />
// A sweeping visit: time on site spent sweeping rather than on windows, left out of the
// on-site pace. Phones that don't send it leave it false.
migrate((app) => {
  const c = app.findCollectionByNameOrId("visits")
  c.fields.add(new BoolField({ name: "sweeping" }))
  app.save(c)
}, (app) => {
  const c = app.findCollectionByNameOrId("visits")
  c.fields.removeByName("sweeping")
  app.save(c)
})
