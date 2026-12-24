#!/usr/bin/env bash
# Checks what a canary shows to the public. It writes nothing that a safe server would keep.
#
#   smoke.sh BASE [IMAGE]     smoke.sh http://127.0.0.1:18090 chthonios/chthonios-canary:local
#
# With IMAGE, it also checks that the image holds IAC's database and no other.
set -euo pipefail

BASE=${1:?Give the base URL, such as http://127.0.0.1:18090}
IMAGE=${2:-}

fail() { echo "FAIL  $1" >&2; exit 1; }

# expect STATUS DESCRIPTION CURL-ARGUMENTS...
expect() {
  local want=$1 what=$2 got; shift 2
  got=$(curl -sS -o /dev/null -w '%{http_code}' --max-time 30 -H 'Accept: application/json' "$@") || fail "$what: no answer"
  [[ $got == "$want" ]] || fail "$what: expected $want, got $got"
  echo "ok    $what"
}

# A canary may be asleep, and its first answer then takes a while.
curl -sS -o /dev/null --max-time 120 "$BASE/iac/kinds/Namespace" || fail "the server doesn't answer"

for path in /cache/get/a/b /datastore/x /encryption/x /versions /exchange/health /iam/exchange/realms /v3/api-docs \
    /swagger-ui/index.html /actuator/health; do
  expect 404 "$path is not served" "$BASE$path"
done

expect 200 "anyone may list namespaces" "$BASE/iac/kinds/Namespace"
expect 200 "sign-in is served" "$BASE/iam/realms/default/.well-known/openid-configuration"
expect 401 "nobody writes without signing in" -X POST -H 'Content-Type: application/json' \
  -d '{"apiVersion":"iac.chthonios.org/v1","kind":"Resource","metadata":{"name":"smoke"},"spec":{}}' "$BASE/iac/resources"
expect 401 "nobody reads the Cryptograph" "$BASE/iac/namespaces/default/Cryptograph/chthonios"
expect 400 "reading is not a verb to run" -X POST -H 'Content-Type: application/json' -d '{}' \
  "$BASE/iac/namespaces/default/ResourceSchema/iac-chthonios-org-v1-Aliases/get"
head -c 3000000 /dev/zero | tr '\0' 'x' | expect 413 "a long body is refused" -X POST \
  -H 'Content-Type: application/json' --data-binary @- "$BASE/iac/resources"
for kind in Cryptograph Role; do
  listed=$(curl -sS --max-time 30 -H 'Accept: application/json' "$BASE/iac/kinds/$kind?limit=0")
  [[ $listed == *'"continue":false,"count":0,'* ]] || fail "$kind says how many there are"
  echo "ok    $kind says nothing about itself"
done
for parameter in o output outputTransformer f fieldSelector; do
  expect 400 "$parameter runs no code" -G --data-urlencode "$parameter=groovy([answer: 6*7])" "$BASE/iac/kinds/Namespace"
done

if [[ -n $IMAGE ]]; then
  found=$(docker run --rm --entrypoint find "$IMAGE" / -name '*.mv.db' -not -path '/proc/*' 2>/dev/null || true)
  [[ $found == /home/nonroot/.chthonios/data/iac/iac.mv.db ]] || fail "the image holds these databases: ${found:-none}"
  echo "ok    the image holds only IAC's database"
fi
echo "Passed."
