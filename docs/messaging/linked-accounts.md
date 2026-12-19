# Linked accounts

How `api-user` ties people and groups to accounts in other systems. [GitLab](gitlab-links.md),
[Teams](teams.md#5-link-people-to-their-teams-accounts), [Slack](slack.md#link-people-to-their-slack-accounts) and
[Jira](jira-links.md) have their own setup sections.

- [Links](#links)
- [Group channels](#group-channels)
- [Connecting an account](#connecting-an-account)
- [Linking the account you signed in with](#linking-the-account-you-signed-in-with)
- [Anchors](#anchors)

## Links

A link ties a realm subject, under its current directory anchor, to one account at a link instance. Each realm has
the built-in `owner` instance and the instances its settings list. A subject has at most one link per instance.

* **Assert.** `PUT /user/links/{subject}/{instance}` records an administrator link with status `verified`, or
  re-verifies the subject's existing link under the subject's current anchor. The subject must be in the caller's
  realm directory and the instance must accept administrator links; otherwise the reply is 404 or 400. The body holds
  exactly one non-blank string, `externalId`, within 64 KiB. Anything else gives 400.
* **External IDs.** Each instance stores one spelling of an account's ID, so that two spellings cannot link one
  account to two subjects. By default an ID may not have leading or trailing whitespace or control characters, and may
  be at most 255 characters. A provider can be stricter: GitLab accepts only its own user IDs, with no sign or leading
  zeros. An ID the instance refuses gives 400 and stores nothing.
* **Conflicts.** An external account belongs to one subject per instance and realm. If another subject's link to it is
  `verified` or `suspended`, the assertion gives 409 and changes nothing. If that link is `revoked`, the new link
  replaces it, and the audit trail records a `released` event for the previous holder.
* **Suspend.** `POST /user/links/{subject}/{instance}/suspend` suspends a verified or suspended link. A revoked link
  gives 400.
* **Revoke.** `DELETE /user/links/{subject}/{instance}` revokes the link and frees its external account. Suspend and
  revoke also work for a subject who has left the directory, so that leavers' links can be revoked.
* **Owner links.** A service or privileged account links to the person who owns it through the `owner` instance, with
  that person's subject as `externalId`. A person cannot have an owner, and an owner must be a person in the same
  realm; either gives 400. A person may own many accounts.
* **Reuse.** Each read compares a link's stored anchor with the subject's current anchor. A mismatch suspends the link.
  `GET /user/me/links` and profiles show only the caller's links under their current anchor, so a person who receives
  a reused username never sees the earlier holder's links. An administrator can re-verify by asserting again, or
  revoke. The subject can also link again through OAuth or [attribute linking](#linking-the-account-you-signed-in-with),
  which clears a suspension.

Each link change replies with the link's `instance`, `method` (`admin`, `oauth` or `attribute`), `status` and
`verifiedAt`. `GET /user/me/links` returns a list of the same, leaving out revoked links. No link reply carries an
external ID, an anchor or a provider summary; profiles show provider summaries. Every change is recorded in an audit
trail that holds a SHA-256 digest of the external ID, never the ID itself, and the actor's subject. External IDs are
never logged.

## Group channels

A group's `mail` from the directory is its implicit `mail` channel. An administrator can give it more: `PUT
/user/groups/{name}/links/{instance}` stores the provider's own identifier for a place it can post to, such as a chat
room. The group must be in the caller's realm directory (else 404), the instance must be in the realm's catalog (else
404) and must give an address for the target (else 400), and the target must not be blank, padded, longer than 255
characters or hold control characters. The built-in `owner` instance never does. A group link is not tied to an
anchor: a group deleted and recreated under the same name inherits its channels, and a channel whose group has left
the directory is never used. A channel whose provider fails when asked for its address is left out of resolve replies,
with a warning that names only the instance. `DELETE` of a channel that is not stored is 404. The reply is the link's
`instance`, `method` `admin`, `status` and `verifiedAt` and never carries the target, which is also never logged.

## Connecting an account

A person connects their own account at an OAuth link instance, such as GitLab, in a browser. These pages take no
bearer token: the gateway signs the person in through IAM as browser application `user`, with scope `user:self` (see
[applications other than IAC](../iam/login.md#applications-other-than-iac)).

| Browser path | Effect |
| --- | --- |
| `GET /user/connect/{realm}/{instance}` | Starts a connect in the realm, signing in through IAM first if needed. It takes no query. |
| `GET /user/login/callback` | IAM's return from that sign-in, which goes back to the connect. |
| `GET /user/connect/{realm}/{instance}/callback` | The provider's return. Register `<root>/connect/<realm>/<instance>/callback` with the provider. |

A connect lasts ten minutes and its state works once. The callback links the account only for the realm and instance
the connect started in, in the browser that started it, while that browser is still signed in as the same person.
Otherwise the state is spent and nothing is linked. A callback that does not carry a live state of this browser's
leaves the browser's pending connect alone, so a cross-site link to the callback cannot cancel it. Pages show one
word. An outage at IAM, the provider or the store answers 503 and logs one fixed-text warning, with at most the
failure's class name: never a state, code, cookie, token, subject or external ID.
The `<root>` is `chthonios.service.user.base-url`, or `chthonios.base-url` followed by `/user`. Its path must be exactly
`/user`, where the gateway serves these pages; any other path stops the service at startup. Without a root, or without
the gateway's IAM client (`chthonios.service.user.client.id`), connecting answers 503.

The page says only `Linked`, `Expired` or `Failed`, never provider text or identifiers. Another subject's `verified`
or `suspended` link to the same account gives 409. Every cookie is `__Host-` prefixed, `Secure`, `HttpOnly` and
`SameSite=Lax`, so serve the gateway over HTTPS; browsers accept `Secure` cookies over plain HTTP only on loopback.

## Linking the account you signed in with

`POST /user/me/links/{instance}/attribute` links the account that IAM recorded when the caller signed in through the
instance's identity provider. The caller names no account and sends no body. The [`teams`
type](teams.md#5-link-people-to-their-teams-accounts) offers it.

```bash
printf 'Authorization: Bearer %s\n' "$TOKEN" |
  curl -sS -H @- -X POST https://chthonios.example.org/user/me/links/teams/attribute
```

| Reply | Meaning |
| --- | --- |
| 200 | Linked. The body is the link, with `method` `attribute` and `status` `verified`. |
| 400 | The instance does not link this way. |
| 404 | The realm has no such instance, or its directory does not list the caller. |
| 409 `{"code":"no-vouched-identity"}` | IAM vouches for no account, or for more than one. Sign in through the provider first. |
| 409 `{}` | Another subject's `verified` or `suspended` link holds the account. |
| 503 | IAM could not answer. Nothing is stored. |

Calling it again re-verifies the link under the caller's current anchor. **This includes a suspended link, whoever
suspended it**, as connecting again does for OAuth. A suspension or revocation therefore does not stop a person from
linking their own account again, even if they can no longer sign in at the identity provider. To prevent that, remove
them from the directory.

## Anchors

Each subject has a stable anchor: the AD `objectGUID`, or the IAM user ID for a `db` user. A `file` user has the anchor
`file:<username>`. That anchor **cannot detect reuse**: a new account with a retired username gets the same anchor. It
also changes if the username's capitalisation changes in the realm settings. Do not reuse `file` usernames, and prefer
`db` or LDAP accounts for people. Anchors never appear in a reply.

A link stores the anchor qualified by the directory source that supplied the subject, as `<source>:<anchor>`. So
some directory changes **suspend links in bulk**, because every affected subject's anchor no longer matches:

* renaming a directory source in the realm settings;
* reordering a realm's sources, or adding one, so that a different source now supplies a subject;
* a scan that succeeds but returns nobody, or fewer people than it should, for example after a mistyped base DN or
  search filter: every missing subject counts as having left, and the guard suspends their verified links.

Suspension does not delete anything. Once the directory is right again, people who connected through OAuth can connect
again, people who linked through their sign-in can link again, and an administrator must re-assert administrator and
`owner` links.
