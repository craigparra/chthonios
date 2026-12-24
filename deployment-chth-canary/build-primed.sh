#!/usr/bin/env bash
# Builds a canary image whose IAC database is already filled, so that it starts quickly and needs no setup.
#
#   build-primed.sh [--hook COMMAND] [--platform PLATFORM] IMAGE
#
# Build the jar first: mvn package -DskipTests -pl deployment-chth-canary -am
#
# COMMAND runs while the server is up, with BASE and CHTHONIOS_PASSPHRASE set, to load anything else the image should
# hold. PLATFORM, such as linux/amd64, is Docker's own unless given. Another one is emulated here, and slow. The secrets used here are random, and none stays in the image.
set -euo pipefail

HOOK=
while [[ ${1:-} == --* ]]; do
  case $1 in
    --hook) HOOK=${2:?Give a command after --hook} ;;
    # Every docker build and docker run below reads this variable.
    --platform) export DOCKER_DEFAULT_PLATFORM=${2:?Give a platform after --platform, such as linux/amd64} ;;
    *) echo "Unknown option $1" >&2; exit 2 ;;
  esac
  shift 2
done
IMAGE=${1:?Give the image to build, such as chthonios/chthonios-canary:local}

HERE=$(cd "$(dirname "$0")" && pwd)
RUN="chthonios-primed-$$"
BUNDLE="$RUN:bundle"
PRIMED="$RUN:primed"
WORK=$(mktemp -d)
DATA=/home/nonroot/.chthonios/data

cleanup() {
  docker rm -f "$RUN-fill" "$RUN-record" >/dev/null 2>&1 || true
  docker image rm "$PRIMED" "$BUNDLE" >/dev/null 2>&1 || true
  rm -rf "$WORK"
}
trap cleanup EXIT

step() { echo "==> $1"; }

ready() { # CONTAINER
  for _ in $(seq 1 240); do
    if docker exec "$1" wget -q -O /dev/null http://127.0.0.1:9091/actuator/health/readiness 2>/dev/null; then return; fi
    [[ $(docker inspect -f '{{.State.Running}}' "$1") == true ]] || break
    sleep 0.5
  done
  docker logs --tail 40 "$1" >&2
  echo "$1 did not become ready." >&2
  exit 1
}

# A server that a signal stopped exits with 143. Anything else means it did not close its database.
stop() { # CONTAINER
  docker stop -t 180 "$1" >/dev/null
  local code; code=$(docker inspect -f '{{.State.ExitCode}}' "$1")
  [[ $code == 143 || $code == 0 ]] || { docker logs --tail 40 "$1" >&2; echo "$1 stopped with $code." >&2; exit 1; }
}

export CHTHONIOS_BASE_URL=http://localhost:8080
CHTHONIOS_PASSPHRASE=$(openssl rand -hex 24); export CHTHONIOS_PASSPHRASE
CHTHONIOS_IAM_KEYS_PASSPHRASE=$(openssl rand -hex 24); export CHTHONIOS_IAM_KEYS_PASSPHRASE
CHTHONIOS_IAC_CLIENT_SECRET=$(openssl rand -hex 24); export CHTHONIOS_IAC_CLIENT_SECRET
CHTHONIOS_IAC_CLIENT_SECRET_HASH="{bcrypt}$(htpasswd -niB x <<<"$CHTHONIOS_IAC_CLIENT_SECRET" | cut -d: -f2 | tr -d '\n')"
export CHTHONIOS_IAC_CLIENT_SECRET_HASH
# Named without values, so that no secret is on a command line.
SETTINGS=(-e CHTHONIOS_BASE_URL -e CHTHONIOS_PASSPHRASE -e CHTHONIOS_IAM_KEYS_PASSPHRASE
  -e CHTHONIOS_IAC_CLIENT_SECRET -e CHTHONIOS_IAC_CLIENT_SECRET_HASH)

step "Building the bundle's image"
docker build -q -t "$BUNDLE" -f "$HERE/../Dockerfile" "$HERE" >/dev/null

step "Filling the database"
docker run -d --name "$RUN-fill" -p 127.0.0.1::8080 "${SETTINGS[@]}" "$BUNDLE" >/dev/null
ready "$RUN-fill"
BASE="http://$(docker port "$RUN-fill" 8080/tcp | head -1)"; export BASE
if [[ -n $HOOK ]]; then bash -c "$HOOK"; fi
code=$(printf 'header = "x-chth-iam-passphrase: %s"\n' "$CHTHONIOS_PASSPHRASE" | curl -sS -K - -o /dev/null -w '%{http_code}' \
  -X DELETE "$BASE/iac/namespaces/default/Cryptograph/chthonios")
[[ $code == 200 ]] || { echo "Deleting the Cryptograph returned $code." >&2; exit 1; }
stop "$RUN-fill"
docker cp -q "$RUN-fill:$DATA/iac" "$WORK/iac"

step "Recording the startup cache"
docker build -q -t "$PRIMED" --target primed --build-arg BUNDLE="$BUNDLE" -f "$HERE/primed.Dockerfile" "$WORK" >/dev/null
docker run -d --name "$RUN-record" --cpus 2 -m 4g -p 127.0.0.1::8080 "${SETTINGS[@]}" \
  -e JAVA_OPTS="-XX:+UseSerialGC -XX:AOTCacheOutput=/home/nonroot/app.aot" "$PRIMED" >/dev/null
ready "$RUN-record"
curl -sSf -o /dev/null -H 'Accept: application/json' "http://$(docker port "$RUN-record" 8080/tcp | head -1)/iac/kinds/Namespace"
stop "$RUN-record"
docker cp -q "$RUN-record:/home/nonroot/app.aot" "$WORK/app.aot"
chmod 644 "$WORK/app.aot"

step "Building $IMAGE"
docker build -q -t "$IMAGE" --build-arg BUNDLE="$BUNDLE" -f "$HERE/primed.Dockerfile" "$WORK" >/dev/null
docker image ls --format '{{.Repository}}:{{.Tag}}  {{.Size}}' "$IMAGE"
