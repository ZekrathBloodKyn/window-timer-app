/// <reference path="../pb_data/types.d.ts" />
// Settings that depend on how the server is set up, applied at every start so changing .env
// and restarting is enough:
//
//   PB_SUPERUSER_IPS           where superusers may sign in from (comma-separated IPs or
//                              subnets). Empty = no limit.
//   PB_TRUSTED_PROXY_HEADERS   the headers that carry the caller's address, in the order to
//                              try them. Default X-Forwarded-For, which every supported front
//                              end (Cloudflare Tunnel, Nginx Proxy Manager, Caddy) sets.
//   PB_TRUSTED_PROXY_LEFTMOST  "true" to take the leftmost address in X-Forwarded-For.
//                              Default false: the rightmost, the one the last proxy saw,
//                              which a caller can't forge.
onBootstrap((e) => {
  e.next()
  const list = (name, fallback) => {
    const raw = ($os.getenv(name) || fallback).trim()
    return raw ? raw.split(",").map((s) => s.trim()).filter((s) => s) : []
  }
  const ips = list("PB_SUPERUSER_IPS", "")
  const headers = list("PB_TRUSTED_PROXY_HEADERS", "X-Forwarded-For")
  const leftmost = ($os.getenv("PB_TRUSTED_PROXY_LEFTMOST") || "").trim().toLowerCase() === "true"

  const settings = e.app.settings()
  const same = (a, b) => JSON.stringify(a || []) === JSON.stringify(b)
  if (!same(settings.superuserIPs, ips) || !same(settings.trustedProxy.headers, headers) ||
      settings.trustedProxy.useLeftmostIP !== leftmost) {
    settings.superuserIPs = ips
    settings.trustedProxy.headers = headers
    settings.trustedProxy.useLeftmostIP = leftmost
    e.app.save(settings)
  }
})
