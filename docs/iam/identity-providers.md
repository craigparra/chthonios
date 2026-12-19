# Identity providers

How to sign people in through Microsoft Entra or another OpenID Connect provider.

## Configure a provider

Configure each upstream registration under
`chthonios.service.iam.realms.<realm>.providers.<key>`. Restart all replicas after edits.
For example, use the tenant's exact issuer and an application registered with callback
`https://login.example.org/iam/realms/default/callback/entra`.

```properties
chthonios.service.iam.realms.default.providers.entra.issuer-uri=${TENANT_ISSUER}
chthonios.service.iam.realms.default.providers.entra.client-id=${OIDC_CLIENT_ID}
chthonios.service.iam.realms.default.providers.entra.client-secret=${OIDC_CLIENT_SECRET}
chthonios.service.iam.realms.default.providers.entra.display-name=Corporate
chthonios.service.iam.realms.default.providers.entra.groups-from=graph
chthonios.service.iam.realms.default.providers.entra.graph.token-uri=${TENANT_TOKEN_URI}
chthonios.service.iam.realms.default.providers.entra.graph.client-id=${GRAPH_CLIENT_ID}
chthonios.service.iam.realms.default.providers.entra.graph.client-secret=${GRAPH_CLIENT_SECRET}
chthonios.service.iam.realms.default.providers.entra.admission.allowed-groups=${OPERATOR_GROUP_OBJECT_ID}
```

For Graph, use provider group object IDs in grants and bindings too. Replace the example
`operators` grant accordingly. Choose either `admission.allowed-groups` (any matching
provider membership) or `admission.allow-all=true`. Omitting both is permitted only
when every effective profile is a development profile. Review the default realm's
[shipped grants](users-and-grants.md#grants-and-scopes) and all `system:authenticated`
bindings before admitting users. Local group memberships apply only after admission.

IAM uses the OIDC authorization code flow. It requests `openid`, and from [Entra](#entra-object-ids) also `profile`,
and expects an RS256 ID token with the required claims. Check discovery for an exact issuer and query-free endpoints,
S256 support, trusted signing keys and compatible token authentication. With a secret, IAM uses `client_secret_post`
when advertised and HTTP Basic otherwise. Back-channel requests do not follow redirects. Use a tenant-specific issuer
and validate against the live tenant before enabling traffic. Check issuer, audience, nonce and clock alignment. IAM
uses no clock tolerance for the upstream ID token. Avoid colons and reserved system identities in provider group
names.

| `groups-from` | Requirements |
| --- | --- |
| `graph` | A UUID `oid` claim, tenant-specific application credentials and permission to read account status and transitive group membership. `graph.base-uri` defaults to `https://graph.microsoft.com/v1.0` and `graph.scope` to `https://graph.microsoft.com/.default`. A complete paginated result must match the first page's `@odata.count`. |
| `ldap` | A unique stable match in the realm directory. Set `ldap.claim=onprem_sid` with `ldap.attribute=objectSid`, or `employee_number` with `employeeNumber` only if immutable and never reassigned. Verify directory matching and nested membership. |
| `claim` | A complete array in `groups-claim` (default `groups`). Missing or overage results are refused. `claim-ttl` defaults to `chthonios.service.iam.groups-cache-ttl` (5m). Renew by signing in again when the snapshot expires. |

External identities are keyed by realm, exact issuer and subject. By default IAM assigns
a separate subject. An optional stable LDAP mapping with `ldap.link=true` reuses the
winning directory account, including its direct grants and RoleBindings. Email and user
names cannot establish a link. Conflicting links fail. A mapped identity can still use
Graph or claim groups. Membership evidence remains specific to the original sign-in,
including during refresh, event handling and PAT introspection.

Provider `enabled` defaults to true. Disabling a provider prevents renewal and causes
existing sessions to fail their next eligibility check. With `upstream-logout=true`,
register the realm issuer plus `/signed-out` as the return URL. IAM revokes locally first,
then uses the discovered logout endpoint with `client_id` and state. It retains no upstream
ID token hint. Check whether the provider accepts this and requires a confirmation.
If provider logout fails or the browser never returns, corporate SSO may remain active.

## When access changes

LDAP and Graph admission are rechecked during session use and refresh. Claim membership
is a server-side snapshot. Both IAM and consuming services check the evidence deadline.
IAM looks up groups on behalf of a service with `iam:groups`. No group list belongs in
a JWT or identity header. A local change can take up to six minutes to reach a group rule
with the [default cache settings](iac-access.md#when-iam-is-down).

External PATs and their children keep the original link, provider and evidence deadline.
Their effective expiry cannot exceed it. IAM checks eligibility on introspection. A revoked
PAT can still work at IAC for up to one minute, bounded by token and evidence expiry.
A signed JWT can retain its scopes until expiry (normally 30 minutes) subject to the
same evidence deadline. Review and revoke affected PATs separately after a link change.
Use dedicated service identities for long-running automation.

## Entra object IDs

A provider is a Microsoft Entra provider when its `issuer-uri` is exactly `https://login.microsoftonline.com/<tenant
ID>/v2.0`, with the tenant's GUID. Nothing else marks it, whatever `groups-from` is. Issuers of national clouds, such
as `login.microsoftonline.us`, and the shared `common` and `organizations` issuers are not treated as Entra.

At each sign-in through an Entra provider, IAM:

- refuses a token whose `tid` claim is present and names another tenant
- records the user's object ID from the `oid` claim with the link, encrypted like the rest of it. A provider with `groups-from: graph` refuses a sign-in without a valid `oid`, as before. Any other Entra provider signs the user in and records nothing when `oid` is missing or is not a GUID
- refuses a sign-in whose `oid` differs from the one already recorded for that link. A later sign-in without a valid `oid` keeps the recorded one, except through a `groups-from: graph` provider, which refuses it

IAM asks an Entra provider for the scopes `openid profile`, because Entra puts `oid` in an ID token only with
`profile`. Users may see the profile scope when they consent. Every other provider is asked for `openid` alone.

**Upgrade with every IAM replica stopped, and back up IAM's database first.** Once a new replica records an object ID, an old replica refuses that user's sign-in, deletes their browser session and revokes their refresh tokens. This hits Entra providers whose groups do not come from Graph. Stop every old replica before starting new ones. Going back needs the backup, or the Entra users stay locked out.

**Links made before IAM recorded object IDs gain one at their next sign-in.** Until then `GET /identities` leaves them out. Sign-in references issued before that keep working once every IAM replica runs the new version. Stop every old replica first, as above.

A service with IAM's audience and `iam:identities` reads them. `SERVICE` is its [token](clients.md#registered-clients).

```sh
bearer "$SERVICE" "$REALM/identities?subject=alice"
```

```json
[{"provider": "entra", "issuer": "https://login.microsoftonline.com/<tenant ID>/v2.0", "tenant": "<tenant ID>", "oid": "<object ID>"}]
```

`subject` is the realm subject exactly as tokens name it. With [`ldap.link=true`](#configure-a-provider) that is the
directory username, as here. Without it IAM gives the person a separate subject, `external-<UUID>`, which this
endpoint also answers for but which the [user directory](../messaging/users.md) lists only through its [Microsoft
Graph source](../messaging/users.md#microsoft-graph-source). Without that source the person cannot [link
Teams](../messaging/teams.md#5-link-people-to-their-teams-accounts). The list has one entry for each link through an
enabled Entra provider that has an object ID. It is empty for a user with none, and for a name the realm does not
know. A link made through an `ldap` mapping is listed only while that mapping is unchanged and the directory still
gives the same account for it, so a reused username never shows its previous holder's object ID, and the reply is a
503 while the directory cannot answer. Admission is not checked again: someone whom `admission.allowed-groups` has
since shut out is still listed, because the entry still names their own Entra account. The tenant is in lower case. A
missing, empty or repeated `subject` is a 400 `invalid_request`. IAM never logs object IDs.

To list everyone linked through one provider, name the `provider` instead of a `subject`. **This needs
`iam:directory` as well as `iam:identities`**, so a client that may look up one person cannot list them all.

```sh
bearer "$SERVICE" "$REALM/identities?provider=entra"
```

```json
[{"subject": "alice", "tenant": "<tenant ID>", "oid": "<object ID>"}]
```

The same rules decide which links are listed. A provider that is unknown, disabled or not Entra is a 400
`invalid_request`, never an empty list, and so is a request with both parameters. Through a provider with an `ldap`
mapping, each call looks up every linked person in the directory.
