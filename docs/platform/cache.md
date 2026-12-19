# Cache

`api-cache` holds encrypted values in Hazelcast until they expire. Its path is `/cache`, and it does not ask for a
token.

From a terminal or Slack, use [`cache`](../cli-commands.md#cache-and-datastore).

## Store and read a value

```bash
BASE=http://localhost:8080
curl -sS -H 'Content-Type: text/plain' -H 'x-chth-encryption-passphrase: s3cret' -H 'x-chth-cache-ttl: 60' \
  -d hello "$BASE/cache/put/demo/greeting"

curl -sS -H 'Accept: text/plain' -H 'x-chth-encryption-passphrase: s3cret' "$BASE/cache/get/demo/greeting"
```

The second command prints `hello`. A key that does not exist, or has expired, returns `200` with an empty body.

## Namespaces and passphrases

The first call to use a namespace leases it to that call's passphrase. Until the lease ends, a call with another
passphrase gets `401` and `Cache namespace secret is invalid.`

- The lease lasts 30 minutes, and ends sooner after 30 idle minutes. If the first call is a `put`, the lease takes that
  call's time to live and idle time instead.
- After the lease ends, any passphrase can lease the namespace. It cannot decrypt values stored under the old one.
- Without a passphrase, the passphrase and salt are the namespace's name. Anyone who knows the name can read the values.

The namespaces that Chthonios uses itself are reserved, and need their configured passphrase.

## Pass a secret once

`stash` stores a value under a generated key. `unstash` returns the value and removes it.

```bash
KEY=$(curl -sS -H 'Content-Type: text/plain' -H 'Accept: text/plain' -d 'one time' "$BASE/cache/stash")
curl -sS -H 'Content-Type: text/plain' -H 'Accept: text/plain' -d "$KEY" "$BASE/cache/unstash"
```

This prints `one time`. The same key returns `404` the second time, and after it expires.

## Operations

`{ns}` is the namespace. The body of a `POST` is the value.

| Request | Does |
| --- | --- |
| `POST /put/{ns}/{key}` | Stores a value and returns it |
| `GET /get/{ns}/{key}` | Returns a value |
| `GET /remove/{ns}/{key}` | Removes a value and returns it |
| `GET /evict/{ns}/{key}` | Removes a value and returns it **still encrypted** |
| `GET /map/{ns}` | Returns every key and value |
| `GET /clear/{ns}` | Removes everything in the namespace |
| `POST /stash` | Stores a value and returns a one-time key |
| `POST /unstash` | Takes a one-time key, removes the value and returns it |

A namespace also holds one list, separate from its keys.

| Request | Does |
| --- | --- |
| `POST /push/{ns}`, `POST /enqueue/{ns}` | Adds a value at the end |
| `GET /pop/{ns}` | Removes and returns the last value |
| `GET /dequeue/{ns}` | Removes and returns the first value |
| `GET /first/{ns}`, `GET /last/{ns}` | Returns a value and leaves it in place |
| `POST /add/{ns}/index/{i}` | Inserts a value at an index, counted from 0 |
| `GET /get/{ns}/index/{i}`, `GET /remove/{ns}/index/{i}` | Returns, or removes and returns, the value at an index |
| `GET /size/{ns}` | Returns the number of values |
| `GET /list/{ns}` | Returns every value |

Reading from an empty list returns `200` with an empty body. An index that does not exist is an error.

**List values do not expire.** A time to live sent with `push` has no effect. Use `clear` to remove them.

`remove`, `evict`, `clear`, `pop` and `dequeue` change data although they are `GET` requests. Do not let a proxy cache
or prefetch them.

## Parameters

| Header | Query parameter | Default |
| --- | --- | --- |
| `x-chth-encryption-passphrase` | `passphrase` | The namespace's name |
| `x-chth-encryption-salt` | `salt` | The namespace's name |
| `x-chth-encryption-iterations` | `iterations` | `1` |
| `x-chth-cache-ttl` | `ttl` | `1800` seconds |
| `x-chth-cache-idle` | `idle` | `1800` seconds |

Headers win over query parameters. Send secrets in headers, because URLs are logged. A time of `0` means the value does
not expire.

## Settings

| Property | Default |
| --- | --- |
| `chthonios.service.cache.default.ttl.seconds` | `1800` |
| `chthonios.service.cache.default.idle.seconds` | `1800` |
| `chthonios.service.cache.namespace.ttl.seconds`, `….namespace.idle.seconds` | `1800`, for a lease |
| `chthonios.service.cache.namespace.passphrase` | `changeit` |
| `chthonios.service.cache.namespace.reserved.jwt.passphrase` | `changeit` |
| `chthonios.service.cache.namespace.reserved.iam.passphrase` | `changeit` |
| `chthonios.service.cache.namespace.reserved.stash.passphrase` | `changeit` |

**Change every `changeit` before you deploy.**
