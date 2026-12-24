# The `ctl` commands

`ctl` manages resources from Slack, the terminal (`chth`) and the web console. IAC checks the caller's permissions
for every command. The CLI also has [commands for other services](../cli-commands.md).

| Command | Does | Slack | Terminal | Web |
|---|---|---|---|---|
| `ctl get KIND`, `KIND NAME...` or `KIND/NAME...` | Show resources | yes | yes | yes |
| `ctl get all -n NS` | Show everything in a namespace | yes | yes | yes |
| `ctl history KIND/NAME` (or `revisions`) | Show revisions, newest first | yes | yes | yes |
| `ctl children KIND/NAME KIND` | List children of a kind | yes | yes | yes |
| `ctl parent KIND/NAME` | Show the parent | yes | yes | yes |
| `ctl label KIND/NAME KEY=VALUE...` | Add or replace labels | yes | yes | no |
| `ctl annotate KIND/NAME KEY=VALUE...` | Add or replace annotations | yes | yes | no |
| `ctl move KIND/NAME [NS/]NAME` | Rename, or move to another namespace | yes | yes | no |
| `ctl delete ...` | Delete resources, a kind or a namespace | yes | yes | no |
| `ctl run KIND/NAME VERB` (or `execute`) | Run an action the kind defines | yes | yes | no |
| `ctl transform KIND/NAME EXPRESSION` | Rewrite with an expression and save | yes | yes | no |
| `ctl apply -f FILE` | Create or update resources | no | yes | no |

The web console is read only because another site could submit its form with the browser's saved credentials.

## Options

- `-n NS` selects the namespace, and `--api-version GROUP/VERSION` a kind defined in several API groups.
- `--field-selector` and `ctl transform` need a server that
  [accepts expressions](declarative-model.md#selectors). They are off by default.
- `get` takes `-A` for every namespace, `-l` and `--field-selector` to filter, and `--sort FIELD[:desc]`.
- `get`, `history` and `children` take `--limit` and `--offset`.
- `history` takes `--from-revision`, `--to-revision`, `--since` and `--until`. Times are ISO 8601, a duration ago such as
  `2h`, or epoch milliseconds.
- `apply` takes `--parent KIND/NAME` and `--parent-namespace NS` to create resources under a parent.
- `apply`, `label`, `annotate`, `transform` and `run` take `--dry-run`.
- On the terminal, `-o json` or `-o yaml` returns the whole resource. `-f -` reads standard input, and `-i yaml` or
  `-i json` says how to read it.

`get all` can't be filtered or sorted. `history` has revisions only where a `ResourceLogPolicyBinding` applies.

## Deleting

Named resources are deleted at once. Deleting a whole kind or namespace first shows what would go, and needs `--yes`:

```
ctl delete Document/report -n lab
ctl delete Document -n lab -l team=a
ctl delete Document -n lab -l team=a --yes
ctl delete all -n lab --yes
```

Deleting a resource also deletes its children. `delete all` also deletes the namespace, and takes no selectors.

## Running an action

```
ctl run RuleSet/prices fire -n lab --data '{"amount": 5}'
ctl run CloudEventDestination/orders publish -n lab --type orders.ready --data '{"id": 7}'
```

The terminal can read the input from a file with `-f` instead of `--data`.

## Rewriting a resource

The expression returns the new resource. The server refuses it unless it
[accepts expressions](declarative-model.md#selectors):

```
ctl transform Resource/one 'groovy(body.spec.width = 9; body)' -n lab --dry-run
```

## Errors and version

On the terminal, a failed command returns an HTTP error, so `chth` exits with 1. Slack and the web console show the
message as an ordinary reply. Refused credentials and unavailable services return an HTTP error everywhere.

`--version` on any command reports the running build.
