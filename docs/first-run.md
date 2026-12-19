# Tutorial: first run

You will start Chthonios on your own machine, store a value, get an access token, and add a route while the server
runs. It takes one terminal for the server and one for the commands.

You need Docker, `curl` and `jq`.

> **Development only.** This setup has public passwords. Do not expose it.

## 1. Start the server

```bash
docker run --rm -p 127.0.0.1:8080:8080 \
  -e SPRING_PROFILES_ACTIVE=standalone chthonios/chthonios:latest
```

Wait for the line that starts with `Started Application`. Leave it running and open a second terminal.

If you have built the project, you can [run the jar](build-and-run.md#standalone-from-source) instead.

## 2. Store a value

```bash
BASE=http://localhost:8080
curl -sS -H 'Content-Type: text/plain' -d 'Hello, Chthonios!' "$BASE/cache/put/quickstart/greeting"
curl -sS -H 'Accept: text/plain' "$BASE/cache/get/quickstart/greeting"
```

The second command prints `Hello, Chthonios!`. The cache does not ask for a token.

## 3. Get an access token

Ask IAM's `default` realm for a token. The password is `chthonios`.

```bash
REALM="$BASE/iam/realms/default"
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials "$REALM/oauth2/token" | jq -er .access_token)
curl -sS -H "Authorization: Bearer $TOKEN" "$REALM/groups"
```

IAM returns your name and groups.

```json
{"subject":"chthonios","groups":["DG-Super"]}
```

## 4. Add a route

This stores a Camel route that writes a line to the log every five seconds.

```bash
curl -sS -X POST "$BASE/iac/resources" -H 'Content-Type: application/yaml' --data-binary @- <<'YAML'
apiVersion: iac.chthonios.org/v1
kind: Route
metadata:
  namespace: quickstart
  name: heartbeat
spec:
  id: heartbeat
  dsl: yaml
  definition:
    - route:
        id: heartbeat
        from:
          uri: timer:heartbeat?period=5000
          steps:
            - log:
                message: still here
YAML
```

The first terminal starts to show `still here`. The server loaded the route without a restart.

Remove it.

```bash
curl -sS -X DELETE "$BASE/iac/namespaces/quickstart/routes/heartbeat"
```

The lines stop.

## 5. Stop the server

Press Ctrl+C in the first terminal. `--rm` deletes the container and its data.

## Next

- [Build a workflow](iac/worked-example.md) from a new kind and some rules.
- [Send a message](messaging/index.md) by mail, chat or SMS.
- [Set up a realm](iam/set-up.md).
- [Read how it is designed](design.md).
