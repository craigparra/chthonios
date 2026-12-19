# Personal access tokens

A personal access token (PAT) is a token that a user makes for a script. It can be limited and revoked. The examples
use `BASE`, `REALM`, `TOKEN` and the `bearer` function from [Try it](index.md#try-it).

## Make, use and revoke one

An external sign-in binds a PAT and its children to [the same provider and membership
evidence](identity-providers.md#when-access-changes). Check the returned expiry, particularly for short-lived claim
snapshots. A PAT can never do more than the token that made it, nor more than its owner is granted at the moment it is
used. If it is limited to some groups, only those groups count. It stops working while its owner cannot be found.

```sh
PAT_REPLY=$(bearer "$TOKEN" -H 'Content-Type: application/json' $REALM/tokens -d '{
  "name": "nightly build",
  "audience": ["https://service-iac-v1.dev.chthonios.org"],
  "scope": ["iac:read"],
  "groups": [],
  "expires": '$(( ($(date +%s) + 30 * 86400) * 1000 ))'
}')
PAT=$(printf %s "$PAT_REPLY" | jq -er .token)
bearer "$PAT" "$BASE/iac/kinds/Namespace"
bearer "$PAT" $REALM/groups
bearer "$TOKEN" $REALM/tokens
bearer "$TOKEN" -X DELETE "$REALM/tokens/$(printf %s "$PAT_REPLY" | jq -er .id)"
```

Only the creation response includes the token. The example reads namespaces in IAC without any group memberships, then
revokes the PAT. IAC can remember a successful check for [one minute](iac-access.md#when-iam-is-down).

| Field | Needed | When left out |
| --- | --- | --- |
| `name` | Yes | |
| `audience` | Yes | |
| `scope` | No | All the scopes the calling token holds for those audiences, as far as `groups` allows |
| `groups` | No | No limit beyond the calling token's own. An empty list means no groups |
| `expires` | No | `access-token-ttl` from now. It is in epoch milliseconds, at most a year ahead. A PAT made with another PAT ends no later than that one |

- **`groups` limits what the PAT can do, not only what `GET /groups` shows.** Grants to groups outside the list do not count, neither when the PAT is made nor when it is used. Grants to the owner, and to `system:authenticated`, always count. So if you hold `iam:admin` only through `DG-Super`, a PAT without `DG-Super` in its list cannot have it. Asking for it is a 403.
- If the owner leaves a group in the list, the PAT loses what that group gave it.
- For PATs made before realms, a group limit restricts `GET /groups` and IAC RoleBindings. IAM starts with the shipped scopes for the original audiences and checks the owner's grants without applying the group limit to them. A new PAT made with an old one follows the rule above.
- **A PAT made with a PAT cannot outlive it.** Asking for a later `expires` is a 403. To renew a PAT, sign in again and make a new one.
- `groups` may name only groups you are in. If you make the PAT with another PAT that has a limit, they must be within that limit too. Any other name is a 403.
- A misspelt field is refused, so it cannot quietly make a wider PAT.
- A client cannot have PATs. A token that acts for a user cannot manage them.

## Find and revoke another user's

With an [administrator's token](operations.md#administer-a-realm), list one user's PATs in the realm. Give `user`
once, in any capitals. You can still do this after the user has left the directory. To try both calls locally, repeat
the example above without its final delete command.

```sh
bearer "$TOKEN" --get --data-urlencode user=chthonios "$REALM/admin/tokens"
```

The list includes expired PATs and, in `default`, PATs made before realms. It leaves out revoked PATs. Each entry
gives the `id`, `name`, `audience`, `scope`, `expires` in epoch milliseconds and, where limited, `groups`. IAM never
returns the token or its digest here.

To revoke one, use its ID from the list.

```sh
ID='the ID from the list'
bearer "$TOKEN" -i -X DELETE "$REALM/admin/tokens/$ID"
```

A 204 means IAM now refuses the PAT. IAC can keep a cached result for one more minute. A 404 means the ID is unknown,
already revoked or belongs to another realm. Over the bus, call `admin.tokens.list` with `user` and
`admin.tokens.revoke` with `id`.
