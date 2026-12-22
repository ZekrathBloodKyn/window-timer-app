/// <reference path="../pb_data/types.d.ts" />
// Server settings. Superuser IPs and the trusted proxy headers are set from .env at start-up
// (pb_hooks/settings.pb.js).
migrate((app) => {
  const s = app.settings()
  s.meta.appName = "Window Timer"

  // A record and its children (a run and its crew) save in one request.
  s.batch.enabled = true
  s.batch.maxRequests = 50
  s.batch.timeout = 10
  s.batch.maxBodySize = 0 // default

  // Nightly at 03:00 (server time), keep 14. scripts/copy-backups.sh copies them off this disk.
  s.backups.cron = "0 3 * * *"
  s.backups.cronMaxKeep = 14

  s.rateLimits.enabled = true
  s.rateLimits.rules = [
    { label: "*:auth", audience: "", duration: 60, maxRequests: 10 },
    { label: "*:create", audience: "", duration: 5, maxRequests: 60 },
    { label: "/api/batch", audience: "", duration: 1, maxRequests: 5 },
    { label: "/api/", audience: "", duration: 10, maxRequests: 300 },
  ]

  // PocketBase is reachable only through a proxy, which sets X-Forwarded-For; the rightmost
  // address is the one the proxy saw. pb_hooks/settings.pb.js applies .env's choice at start.
  s.trustedProxy.headers = ["X-Forwarded-For"]
  s.trustedProxy.useLeftmostIP = false

  s.logs.maxDays = 14

  app.save(s)
})
