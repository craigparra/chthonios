# Users, groups and grants

Where a realm's users and groups come from, and how grants turn them into audiences and scopes. To add them, use
[settings](set-up.md#describe-realms-in-a-file) or the [administration endpoints](operations.md#administer-a-realm).

## Users

IAM asks a realm's sources in order. **The first source that knows a name wins.** A wrong password stops there. A
later source is never tried.

| Source | Holds |
| --- | --- |
| `file` | The realm's `users` setting |
| `db` | Users made with the administration endpoints |
| `ldap` | The directory. In Active Directory only people count: computers, contacts, managed service accounts and disabled accounts are unknown |

- **Whoever can add a user to a source that comes before LDAP can take over a directory username.** The default order puts `db` first, so this includes everyone with `iam:admin`. The new user's password counts instead of the directory's, and the directory's groups no longer do.
- **`sources: [file, ldap, db]` stops a database password from replacing an account that the directory finds, and nothing more.** Database users then need the directory to be up. If the directory account is deleted, or is disabled in Active Directory, the directory does not know the name and IAM goes on to the database. A database user of that name then becomes that person, with the grants and groups that list the name. The order also does not limit `iam:admin`, which [can act as any user](#grants-and-scopes).
- A source that cannot answer gives a 503, not "unknown user". Users in an earlier source are unaffected, so a `file` account still works while the directory is down.
- **A directory username that is used again inherits what IAM keeps for the earlier person**: the grants that name the user, the memberships of file and database groups, and the PATs that have not expired. IAM is not told when a directory account is deleted. Before you give a username to someone else, remove those grants and memberships and [revoke the PATs](personal-access-tokens.md#find-and-revoke-another-users).
- Usernames ignore capitals. Tokens use the source's own spelling.
- A name with `:`, a control character, or a space at either end is never found.
- **A name that several directory entries have stops there**: nobody can use it, and IAM does not go on to a later source. Signing in is a 401, the owner's PATs are inactive, a group lookup is a 404, and the log has a warning with the entries. An earlier source that knows the name still wins.

A service account is a user marked `service-account` in the file or database. In the directory it is one whose closest
search base is `user.searchbase.service.accounts`. If that base is also a base for people, nobody in the directory is
a service account.

## Groups

A user's groups are those of the source that knows the user, plus the realm's file and database groups that list the
user. File and database groups can list users from any source, and they apply whatever `sources` says.

- Groups inside other directory groups are followed.
- Active Directory's primary group, usually `Domain Users`, is not returned.
- Groups are never in a token, because a user can have thousands. Look them up with `GET /groups`.
- **A change to a group can take up to `groups-cache-ttl` to show.** This is also true of scopes held through a group, for new tokens and for PATs. A change made through administration shows at once on the instance that made it, but not on the others.

## Grants and scopes

A grant gives a user or a group an audience and scopes for it. An audience is the service a token is for. All the
grants that match a user are added together, from the file and the database. The group `system:authenticated` means
every user of the realm. IAM never lists it as a group. IAC also recognises it in RoleBindings across all trusted
realms. Group names in grants must match exactly, capitals included.

| Scope | Allows | Granted at first |
| --- | --- | --- |
| `iam:tokens` | Managing your own PATs | Yes |
| `iam:admin` | Administration. **It can act as any user of the realm and grant anything to anyone** | No |
| `iam:groups` | Looking up another user's groups | No. Meant for services |
| `iam:directory` | Listing the realm's own file and database users with `GET /directory`. The [user directory](../messaging/users.md) uses it | No. Meant for services |
| `iam:identities` | Reading the Microsoft Entra object IDs a user signed in with, with `GET /identities`. Together with `iam:directory`, reading those of everyone who signed in through a provider | No. Meant for services |
| `iac:read`, `iac:write` | IAC `get` and `list` accept either scope. Other verbs require `iac:write`. RoleBindings still apply | Yes |
| `user:self` | Reading your own profile and links in the [user directory](../messaging/users.md#identity-and-scopes), and connecting your own accounts | Yes |
| `user:directory` | Searching people and reading their cards and the organisation tree in the user directory | No |
| `user:profile` | Reading anyone's profile in the user directory, including service and privileged accounts | No |
| `user:links:admin` | Asserting, suspending and revoking anyone's [linked accounts](../messaging/linked-accounts.md), including the owners of service and privileged accounts. A client may hold it | No |
| `user:resolve` | [Resolving](../messaging/users.md#resolving-recipients) users and groups into people's addresses and preferences. Only a client may use it. Grant it only to notification services | No. Meant for services |
| `user:notify` | [Sending a notification](../messaging/notify.md#sending-a-notification) to people and groups in your realm. Grant it to producing services. A person may hold it | No |
| `user:notify:admin` | Reading, overriding and clearing your realm's [notification types](../messaging/notify.md#types). A client may hold it | No |

**Give `iam:admin` only to people you trust with every account in the realm.** Its holder can register a client that acts for users, and then get a token for any user without a password, as often as they like.

Only `default` has grants at first. In another realm no user gets a token until you add some. A client needs no grant:
it gets the `audiences` and `scopes` it was registered with.

**Name `resource` when you ask for a token for IAC.** A token requested without `resource` carries every audience the caller is granted. In a `default` realm with no grants of its own, that now includes the user directory's audience as well as IAM's and IAC's. IAC refuses any token that has an audience other than its own and IAM's, so it refuses such a token. The `chth` CLI already names `resource`. A token you use only with IAM, such as the one in [Try it](index.md#try-it), still works.

**Put the service's name in every scope, such as `iac:read`.** A token has one list of scopes for all its audiences, so a plain `read` meant for one service would also count at another.

A client credentials request can ask for less with `scope` (space-separated) and `resource`
(an audience, repeated for several). IAM returns the intersection with the grants and refuses
an empty result. A request spanning two distinct IAC audiences fails with `invalid_target`,
even when omitting `resource` would select both. Select one application explicitly.
IAM's own audience can accompany it.

With `grant_type=client_credentials`, send `token_lifetime=10` for a token that lasts 10 seconds. The value must be a
whole number of seconds from 1 up to `access-token-ttl`. An invalid value, a repeated field or a lifetime on a token
exchange gives a 400 `invalid_request`. An exchange always gives a 10-second token.
