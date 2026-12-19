# Commands

The CLI wraps the Chthonios clients. The same commands work from Slack, the terminal (`chth`) and the web console.
`--help` on any command lists its options. For resources, see [the `ctl` commands](iac/cli.md).

| Command | Operations |
|---|---|
| `cache` | `put`, `get`, `remove`, `evict`, `clear`, `map`, `add`, `push`, `pop`, `enqueue`, `dequeue`, `first`, `last`, `size`, `list`, `stash`, `unstash` |
| `datastore` | `put`, `get`, `remove`, `clear`, `map`, `sequence`, `mnemonic` |
| `jwt` | `issue`, `verify`, `keys` |
| `encrypt`, `decrypt`, `digest` | `--algorithm` takes a name that `algorithms` lists |
| `health`, `versions` | Whether the bus answers, and what each replica runs |

Only the terminal has `-f FILE`, where `-` is standard input, and `-o json` or `-o yaml`.

## Share a secret once

```
ctl cache stash 'the secret' --ttl 600
ctl cache unstash -k KEY
```

`stash` prints the key. The first `unstash` returns the secret and removes it.

## Cache and datastore

```
ctl cache put -n lab -p PASSPHRASE -k colour blue --ttl 60
ctl cache get -n lab -p PASSPHRASE -k colour
ctl cache push -n lab -p PASSPHRASE 'next job'
ctl cache get -n lab -p PASSPHRASE -i 0
ctl datastore sequence -n lab -p PASSPHRASE -t base48 --mnemonic
```

The first use of a namespace reserves it with that passphrase. Without one, the passphrase is the namespace's name,
which anyone can guess. The cache forgets values and namespaces after a while. The datastore keeps them.

`datastore clear` shows how much would go and needs `--yes`. `cache clear` acts at once.

## Tokens

```
ctl jwt issue -i lab -p PASSPHRASE -s ann --audience reports --expiration 1h --claim team=a
ctl jwt verify -i lab -p PASSPHRASE TOKEN
ctl jwt keys -i lab -p PASSPHRASE -a RS256
```

- Times are ISO 8601, a duration from now such as `1h30m`, or epoch milliseconds. Without `--expiration` a token never
  expires.
- `--claims` takes a JSON object. `--claim KEY=VALUE` adds text, and wins when both name a claim.
- `--content` with `--content-type` signs text instead of claims. `verify` reads only tokens with claims.
- `keys` exports the public key, and `--private` the private one. HS algorithms have only a secret, so they need
  `--private`.

A token that fails `verify` is an HTTP error on the terminal and an ordinary reply in Slack and the web console.

## What isn't here

- The user, inbox, notification and message services each need a token for that service, which the CLI can't get yet.
- The LDAP client doesn't check who is asking, so a command would open the directory to anyone who can reach the CLI.

The web console can't change resources, because another site could submit its form with the browser's saved
credentials. The commands here don't use those credentials, so the web console has all of them.
