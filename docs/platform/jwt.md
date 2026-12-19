# JWT

`api-jwt` issues and verifies JSON Web Tokens, and exports keys. Its path is `/jwt`, and it does not ask for a token.

It does not sign for [IAM](../iam/index.md). Realms have their own keys.

From a terminal or Slack, use [`jwt`](../cli-commands.md#tokens).

## Issue and verify a token

```bash
BASE=http://localhost:8080
EXPIRES=$(( ($(date +%s) + 600) * 1000 ))

TOKEN=$(curl -sS -H 'Content-Type: application/json' -H 'Accept: text/plain' --data @- "$BASE/jwt/issue" <<JSON
{
  "issuer": "reports",
  "passphrase": "s3cret",
  "algorithm": "ES256",
  "subject": "alice",
  "audience": ["https://reports.example.org"],
  "expiration": $EXPIRES,
  "claims": {"scope": "read"}
}
JSON
)

curl -sS -H 'Content-Type: application/json' --data @- "$BASE/jwt/verify" <<JSON
{"issuer": "reports", "passphrase": "s3cret", "algorithm": "ES256", "token": "$TOKEN"}
JSON
```

The second command returns the token's `header`, `payload` and `digest`.

**A token without `expiration` never expires.** The service adds no times of its own.

## Export a key

```bash
curl -sS -H 'Content-Type: application/json' -H 'Accept: application/x-pem-file' \
  -d '{"issuer": "reports", "passphrase": "s3cret", "algorithm": "ES256"}' "$BASE/jwt/keys"
```

This prints the public key as PEM. Set `includePrivate` to `true` to add the private key. The `HS` algorithms have
only a shared secret, so they need `includePrivate`.

## Issuers and passphrases

**The passphrase is the key.** The service derives every key from the passphrase and algorithm, and stores none. Anyone
with the passphrase can make the same key. Use a long random one.

- Without a passphrase, the passphrase is the issuer's name. Anyone can guess that key.
- The first call for an issuer claims its name for that passphrase, for 30 minutes. Until then another passphrase gets
  `401`. After that, any passphrase can claim the name. Claiming a name does not give access to another passphrase's key.
- A reserved issuer always needs its configured passphrase.

## Operations

Every field is optional. An `x-chth-jwt-*` header wins over the matching field. Query parameters are ignored.

| Request | Does |
| --- | --- |
| `POST /issue` | Returns a signed token |
| `POST /verify` | Checks a token and returns its contents |
| `POST /keys` | Returns an issuer's key as PEM |

| Field | Header | Holds |
| --- | --- | --- |
| `issuer` | `x-chth-jwt-issuer` | The `iss` claim. Default `default`. |
| `passphrase` | `x-chth-jwt-issuer-passphrase` | The issuer's passphrase |
| `algorithm` | `x-chth-jwt-algorithm` | The algorithm. Default `HS256`. |
| `subject` | `x-chth-jwt-subject` | The `sub` claim |
| `audience` | `x-chth-jwt-audience` | The `aud` claim, as a JSON list |
| `id` | `x-chth-jwt-id` | The `jti` claim |
| `issuedAt` | `x-chth-jwt-issued-at` | The `iat` claim, in milliseconds |
| `expiration` | `x-chth-jwt-expiration` | The `exp` claim, in milliseconds |
| `notBefore` | `x-chth-jwt-not-before` | The `nbf` claim, in milliseconds |
| `claims` | `x-chth-jwt-claims` | Other claims, as a JSON object |
| `content`, `contentType` | `x-chth-jwt-content`, `x-chth-jwt-content-type` | A payload to sign in place of claims. `verify` does not accept these tokens. |
| `token` | `x-chth-jwt-token` | The token to verify |
| `includePrivate` | `x-chth-jwt-include-private` | Whether `keys` returns the private key |

The algorithms are `HS256`, `HS384`, `HS512`, `RS256`, `RS384`, `RS512`, `PS256`, `PS384`, `PS512`, `ES256`, `ES384`,
`ES512` and `none`. A `none` token has no signature, so verifying one proves nothing about who issued it.

| Reply | Meaning |
| --- | --- |
| `400` | The algorithm is unknown, the token is malformed or has no claims, or the algorithm has no public key |
| `401` | The passphrase or signature is wrong, or the token uses another algorithm |
| `403` | The token has expired or is not valid yet |

## Settings

| Property | Default |
| --- | --- |
| `chthonios.service.jwt.issuer.default.ttl.seconds` | `1800`, how long a claimed issuer name lasts |
| `chthonios.service.jwt.default.clock.skew.seconds` | `30` |
| `chthonios.service.jwt.reserved.issuer.1.name` | `Chthonios` |
| `chthonios.service.jwt.reserved.issuer.1.passphrase` | `changeit` |

**Change the reserved passphrase before you deploy.**
