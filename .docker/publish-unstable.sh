#!/usr/bin/env bash
# Publish deployment-all's executable jar to Docker Hub as <repo>:unstable and <repo>:latest.
# (latest tracks unstable until CI publishes releases.)
#
# Usage: .docker/publish-unstable.sh [--build] [--local]
#   --build  run `mvn clean package -DskipTests` for deployment-all (and the modules it needs) first
#   --local  build for this machine's platform and load it into the local Docker only; don't push
#
# Environment:
#   CHTHONIOS_IMAGE      image repository (default: craigparra/chthonios)
#   CHTHONIOS_PLATFORMS  platforms to push (default: linux/amd64,linux/arm64)
#
# Run it standalone (the default profile, everything in one JVM):
#   docker run --rm -p 8080:8080 craigparra/chthonios
set -euo pipefail

REPO="${CHTHONIOS_IMAGE:-craigparra/chthonios}"
TAGS=(-t "$REPO:unstable" -t "$REPO:latest")
PLATFORMS="${CHTHONIOS_PLATFORMS:-linux/amd64,linux/arm64}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CONTEXT="$ROOT/deployment-all"

build=false
local=false
for arg in "$@"; do
  case "$arg" in
    --build) build=true ;;
    --local) local=true ;;
    -h|--help) sed -n '2,14p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

if $build; then
  (cd "$ROOT" && mvn -B -q clean package -DskipTests -pl deployment-all -am)
fi

jars=("$CONTEXT"/target/*-exec.jar)
if [ ! -f "${jars[0]}" ]; then
  echo "No executable jar in $CONTEXT/target. Build first, or pass --build." >&2
  exit 1
fi
if [ "${#jars[@]}" -ne 1 ]; then
  echo "Expected one *-exec.jar in $CONTEXT/target, found ${#jars[@]}." >&2
  exit 1
fi

revision="$(git -C "$ROOT" rev-parse --short HEAD)"
git -C "$ROOT" diff --quiet HEAD -- . ':!*/target' 2>/dev/null || revision="$revision-dirty"
labels=(
  --label "org.opencontainers.image.revision=$revision"
  --label "org.opencontainers.image.created=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  --label "org.opencontainers.image.source=https://github.com/craigparra/chthonios"
)

echo "Jar:      ${jars[0]#$ROOT/} ($(du -h "${jars[0]}" | cut -f1 | tr -d ' '))"
echo "Image:    $REPO:unstable, $REPO:latest (revision $revision)"

if $local; then
  docker buildx build --load "${labels[@]}" -f "$ROOT/Dockerfile" "${TAGS[@]}" "$CONTEXT"
  echo "Loaded $REPO:unstable and :latest locally (not pushed)."
else
  echo "Platform: $PLATFORMS"
  docker buildx build --push --platform "$PLATFORMS" "${labels[@]}" -f "$ROOT/Dockerfile" "${TAGS[@]}" "$CONTEXT"
  echo "Pushed $REPO:unstable and :latest."
fi
