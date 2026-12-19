# Data store

`api-datastore` keeps keys and values in a database, and generates sequences. Its path is `/datastore`, and it does not
ask for a token.

**Values are not encrypted.** The passphrase controls access through the service. Anyone who can read the database can
read the values.

From a terminal or Slack, use [`datastore`](../cli-commands.md#cache-and-datastore).

## Store and read a value

```bash
BASE=http://localhost:8080
curl -sS -H 'Content-Type: text/plain' -H 'x-chth-encryption-passphrase: s3cret' \
  -d v1 "$BASE/datastore/put/demo/version"

curl -sS -H 'Accept: text/plain' -H 'x-chth-encryption-passphrase: s3cret' "$BASE/datastore/get/demo/version"
```

The second command prints `v1`. A key that does not exist returns `200` with an empty body.

The first call to use a namespace fixes its passphrase, salt and iterations. They do not expire, and `clear` does not
reset them. A call that sends different ones gets `401` and `Datastore namespace secret is invalid.` Without a
passphrase, the passphrase and salt are the namespace's name.

## Generate a sequence

```bash
curl -sS -H 'Accept: text/plain' "$BASE/datastore/sequence/orders/numeric"
curl -sS -H 'Accept: text/plain' "$BASE/datastore/sequence/orders/numeric"
```

This prints `0`, then `1`. A namespace has one sequence of each type.

| Type | Digits |
| --- | --- |
| `numeric` | `0` to `9` |
| `base48` | Letters and digits, without vowels or `y` |
| `base64` | Lower-case letters, upper-case letters, digits, `+` and `/`. This is a counter, not Base64 encoding. |

Add `?mnemonic=true` to put two words in front, such as `amazing-security-1`. The words depend on the value. Add
`randomise=true` as well for random words.

`GET /datastore/random/mnemonic` returns two random words. With `?salt=`, the same salt always gives the same words.

## Operations

| Request | Does |
| --- | --- |
| `POST /put/{ns}/{key}` | Stores the body, replacing any earlier value, and returns it |
| `GET /get/{ns}/{key}` | Returns a value |
| `GET /remove/{ns}/{key}` | Removes a value and returns it |
| `GET /map/{ns}` | Returns every key and value |
| `GET /clear/{ns}` | Removes every value **and sequence** in the namespace |
| `GET /sequence/{ns}/{type}` | Returns the next value of a sequence |
| `GET /random/mnemonic` | Returns two words |

`remove`, `clear` and `sequence` change data although they are `GET` requests. Do not let a proxy cache or prefetch
them.

## Parameters

| Header | Query parameter |
| --- | --- |
| `x-chth-encryption-passphrase` | `passphrase` |
| `x-chth-encryption-salt` | `salt` |
| `x-chth-encryption-iterations` | `iterations` |
| `x-chth-datastore-sequence-mnemonic` | `mnemonic` |
| `x-chth-datastore-sequence-mnemonic-random` | `randomise` |
| `x-chth-datastore-sequence-mnemonic-salt` | `salt`, on `/random/mnemonic` |

Headers win over query parameters. Send secrets in headers, because URLs are logged.

## Settings

| Property | Sets |
| --- | --- |
| `chthonios.service.datastore.db.jdbc-url`, `….username`, `….password` | The database. PostgreSQL by default, H2 in the embedded profiles. |
| `chthonios.service.datastore.default.iterations` | Iterations when a call sends none. Default `1`. |
