# Caddy with a DNS provider module, so certificates come from the DNS challenge and work on
# every route (Tailscale, WireGuard, public) without opening port 80.
# DNS_MODULE: the caddy-dns module for your DNS host (https://github.com/caddy-dns).
ARG CADDY_VERSION=2.11.9

FROM caddy:${CADDY_VERSION}-builder-alpine AS build
ARG DNS_MODULE=github.com/caddy-dns/cloudflare
RUN xcaddy build --with ${DNS_MODULE}

FROM caddy:${CADDY_VERSION}-alpine
COPY --from=build /usr/bin/caddy /usr/bin/caddy
COPY Caddyfile /etc/caddy/Caddyfile
