/// <reference path="../pb_data/types.d.ts" />
// Rate limits sized for syncing. Every record inside a batch counts as its own request, and a
// phone's first sync sends hundreds of records in batches of 50: the first settings turned that
// away. Signed-in crew get room for that; guests, who can't read or write any records, keep
// tight limits. Sign-ins stay at 10 a minute for everyone.
const rules = [
  { label: "*:auth", audience: "", duration: 60, maxRequests: 10 },
  { label: "*:create", audience: "@guest", duration: 5, maxRequests: 20 },
  { label: "*:create", audience: "@auth", duration: 10, maxRequests: 600 },
  { label: "/api/batch", audience: "", duration: 10, maxRequests: 60 },
  { label: "/api/", audience: "@guest", duration: 10, maxRequests: 300 },
  { label: "/api/", audience: "@auth", duration: 10, maxRequests: 1200 },
]

migrate((app) => {
  const s = app.settings()
  s.rateLimits.rules = rules
  app.save(s)
}, (app) => {
  const s = app.settings()
  s.rateLimits.rules = [
    { label: "*:auth", audience: "", duration: 60, maxRequests: 10 },
    { label: "*:create", audience: "", duration: 5, maxRequests: 60 },
    { label: "/api/batch", audience: "", duration: 1, maxRequests: 5 },
    { label: "/api/", audience: "", duration: 10, maxRequests: 300 },
  ]
  app.save(s)
})
