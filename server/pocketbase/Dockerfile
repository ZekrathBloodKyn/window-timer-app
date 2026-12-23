# PocketBase, pinned. To upgrade: read the changelog, set the version and both checksums
# (from the release's checksums.txt), run tests/run.sh, then rebuild.
FROM alpine:3.25.1

ARG PB_VERSION=0.40.6
ARG PB_SHA256_AMD64=0e1f609158ed945f809f8a02ae012aa0427129c66ebb63c1aee76f2c0309373f
ARG PB_SHA256_ARM64=d22c66ceb67ca92b7d767f36d826e848a276bcfa3c197ead20bf87c42208984f
# Set by BuildKit (docker buildx); the classic builder leaves it empty, so the machine's own
# architecture is used instead.
ARG TARGETARCH

RUN apk add --no-cache ca-certificates tzdata \
 && apk add --no-cache --virtual .fetch unzip wget \
 && case "${TARGETARCH:-$(uname -m)}" in \
      amd64|x86_64) arch=amd64; sum="$PB_SHA256_AMD64" ;; \
      arm64|aarch64) arch=arm64; sum="$PB_SHA256_ARM64" ;; \
      *) echo "Unsupported architecture: ${TARGETARCH:-$(uname -m)}" >&2; exit 1 ;; \
    esac \
 && zip="pocketbase_${PB_VERSION}_linux_${arch}.zip" \
 && wget -q "https://github.com/pocketbase/pocketbase/releases/download/v${PB_VERSION}/${zip}" \
 && echo "${sum}  ${zip}" | sha256sum -c - \
 && unzip -q "$zip" pocketbase -d /pb \
 && rm "$zip" \
 && apk del .fetch \
 && adduser -D -H -u 10001 pocketbase \
 && mkdir -p /pb/pb_data \
 && chown pocketbase /pb/pb_data

COPY --chown=root:root pb_migrations /pb/pb_migrations
COPY --chown=root:root pb_hooks /pb/pb_hooks

USER pocketbase
WORKDIR /pb
EXPOSE 8090

# --automigrate=false: collections change only through files in pb_migrations, never by
# editing them in the dashboard. --hooksWatch=false: hooks are baked into the image.
CMD ["/pb/pocketbase", "serve", "--http=0.0.0.0:8090", "--dir=/pb/pb_data", \
     "--migrationsDir=/pb/pb_migrations", "--hooksDir=/pb/pb_hooks", \
     "--automigrate=false", "--hooksWatch=false"]
