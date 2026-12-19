# Cache stash and unstash

Status: approved 2026-12-19

## Intent

Share a secret, for example through a UI, by handing over a one-time key instead of the secret itself.
`stash` stores a value and returns a generated key. `unstash` takes the key, then removes and returns the value.

## Goals

- Two limited operations over the existing `put` and `remove`, on the bus, HTTP and the SDK.
- Callers handle only the value, an optional TTL and the key. The service supplies the namespace and its credentials.
- A key works once.

## Non-goals

- Peeking, listing or extending a stashed value.
- An idle timeout: the only read is the one that removes the value.
- Changing the cache's encryption algorithm. Stashed values are encrypted like every other entry.
- `api-cli` support.

## Approaches

1. **Thin methods in `CacheService` (chosen).** Every transport gets the same behaviour.
2. Generate the key in the SDK and call `put`. HTTP and raw bus callers would miss out, and clients would need the
   namespace passphrase.
3. A separate service. Too much machinery for two wrappers.

## Design

- **`stash(value, ttl)`** generates 256 random bits from `SecureRandom`, encoded as unpadded base64url, and calls `put`
  in the stash namespace. It returns the key. An empty value is rejected, as in `put`.
- **The value is text** and comes back character for character, including text that looks like JSON. The existing body
  helpers turn JSON-looking text into objects, which would fail a `String` read after the secret was already removed.
  HTTP therefore accepts `text/plain` only. (Added while planning.)
- **TTL** is in seconds and falls back to `chthonios.service.cache.default.ttl.seconds` (1800). Zero, negative and
  non-numeric values are bad requests, because Hazelcast treats zero as "never expires".
- **Idle** is passed as an explicit `0`. Left empty, `put` would apply the default idle timeout.
- **`unstash(key)`** calls `remove`, which is atomic in Hazelcast, so concurrent callers have one winner. Unknown,
  expired and used keys all raise the same `ResourceNotFoundException` (404 over HTTP). The message never contains
  the key.
- **Namespace:** `chthonios.service.cache.namespace.reserved.stash` (default `chthonios:stash`) and
  `chthonios.service.cache.namespace.reserved.stash.passphrase` (default `changeit`), registered in
  `ReservedNamespaceConf` like JWT and IAM.
- **Bus:** `stash` and `unstash` values for `x-chth-cache-operation`. The TTL and the key travel in the existing headers.
- **HTTP:** `POST /stash` with the value as the body and an optional `ttl`; `POST /unstash` with the key as the body.
  No GET: link previews could consume the secret, and keys would appear in access logs.
- **SDK:** `stash` and `unstash` on `org.chthonios.cache.sdk.Cache`.

## Bug fixed on the way

`CacheService.remove` by key returns `<base64 key>  <value>`, because only `get` strips the stored key prefix. `remove`
will return the plain value, and still return `null` for an absent key.

## Limits

- If the reply is lost after `unstash`, the value is gone.
- Anyone holding the stash passphrase can list the namespace through the generic operations, so deployments must
  override the default.

## Tests

Round trip over HTTP and the SDK, second `unstash` fails, expiry, invalid TTLs, one winner under concurrency, and
`remove` returning the plain value.
