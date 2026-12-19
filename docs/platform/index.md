# Platform services

Services and adapters that the rest of Chthonios uses. You can call them directly.

| Page | Covers |
| --- | --- |
| [Cache](cache.md) | Encrypted values that expire, lists, stacks, queues and one-time values |
| [Data store](data-store.md) | Keys and values in a database, sequences and mnemonics |
| [Encryption](encryption.md) | Encrypt, decrypt and digest |
| [JWT](jwt.md) | Issue and verify JSON Web Tokens, and export keys |
| [LDAP adapter](ldap.md) | Search and update a directory |
| [HTTP adapters](http-adapters.md) | Call other systems' HTTP APIs |

The [mail adapter](../messaging/mail.md) is with the messaging pages.

**The cache, data store, encryption and JWT services do not ask for a token.** Limit who can reach them over the network
and the broker.

In the examples, `BASE` is the server's base URL.

```bash
BASE=http://localhost:8080
```

`GET /versions` reports the version, commit and checksums of the running containers.
