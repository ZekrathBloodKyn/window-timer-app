/// <reference path="../pb_data/types.d.ts" />
// Server time in milliseconds, for each phone's clock offset. The HTTP Date header is only
// accurate to a second.
routerAdd("GET", "/api/time", (e) => {
  return e.json(200, { now: Date.now() })
})
