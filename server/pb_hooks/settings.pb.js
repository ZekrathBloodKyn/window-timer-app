/// <reference path="../pb_data/types.d.ts" />
// Superuser sign-in is allowed only from PB_SUPERUSER_IPS (comma-separated IPs or subnets),
// applied at every start so changing .env and restarting is enough. Empty = no limit.
onBootstrap((e) => {
  e.next()
  const raw = ($os.getenv("PB_SUPERUSER_IPS") || "").trim()
  const ips = raw ? raw.split(",").map((s) => s.trim()).filter((s) => s) : []
  const settings = e.app.settings()
  if (JSON.stringify(settings.superuserIPs || []) !== JSON.stringify(ips)) {
    settings.superuserIPs = ips
    e.app.save(settings)
  }
})
