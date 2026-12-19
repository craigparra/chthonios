# Encryption

`api-encryption` encrypts, decrypts and digests text. Its path is `/encryption`, and it does not ask for a token.

From a terminal or Slack, use [`encrypt`, `decrypt` and `digest`](../cli-commands.md).

## Encrypt and decrypt

```bash
BASE=http://localhost:8080
SECRET=$(curl -sS -H 'Content-Type: text/plain' -H 'Accept: text/plain' \
  -H 'x-chth-encryption-passphrase: s3cret' -d 'hi there' "$BASE/encryption/encrypt")

curl -sS -H 'Content-Type: text/plain' -H 'Accept: text/plain' \
  -H 'x-chth-encryption-passphrase: s3cret' -d "$SECRET" "$BASE/encryption/decrypt"
```

The second command prints `hi there`. Encrypting the same text twice gives different results, and both decrypt. A wrong
passphrase returns `401`.

## Digest

```bash
curl -sS -H 'Content-Type: text/plain' -H 'Accept: text/plain' \
  -H 'x-chth-encryption-salt: pepper' -H 'x-chth-encryption-iterations: 1000' \
  -H 'x-chth-encryption-algorithm: SHA-256' -d hi "$BASE/encryption/digest"
```

This prints `1JObELpH34AlWQ4eoakbKq0PKNwloU7pkvIQiZfGD7Q=`. The same text, salt, iterations and algorithm always give
the same digest.

## Operations

| Request | Does |
| --- | --- |
| `POST /encrypt` | Encrypts the body |
| `POST /decrypt` | Decrypts the body |
| `POST /digest` | Digests the body |
| `GET /algorithms` | Lists the algorithms for `encrypt` and `digest` |

| Header | Query parameter | Used by |
| --- | --- | --- |
| `x-chth-encryption-passphrase` | `passphrase` | `encrypt`, `decrypt` |
| `x-chth-encryption-algorithm` | `algorithm` | All three |
| `x-chth-encryption-salt` | `salt` | `digest` |
| `x-chth-encryption-iterations` | `iterations` | `digest` |

Headers win over query parameters. Send secrets in headers, because URLs are logged. Decrypt with the algorithm that
encrypted the text. An algorithm that the server does not have is refused with the list of those it has.

**The default algorithms are weak.** `encrypt` uses `PBEWithMD5AndDES` and `digest` uses `MD5`. For a digest, name a
stronger one such as `SHA-256`.

For `encrypt`, only the `PBEWITHMD5…` and `PBEWITHSHA1…` algorithms work. The `PBEWITHHMAC…` (AES) algorithms are
listed, but every call that names one fails with `401`.

## Settings

| Property | Default |
| --- | --- |
| `chthonios.service.encryption.default.passphrase` | `changeit` |
| `chthonios.service.encryption.default.salt` | `changeit` |
| `chthonios.service.encryption.default.iterations` | `1` |

These apply when a call sends none. **Change the passphrase and salt before you deploy.**
