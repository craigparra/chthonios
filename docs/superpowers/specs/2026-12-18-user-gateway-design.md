# User gateway and notifications in Chthonios

18 December 2026 · Draft server design for review

## Intent

Give authenticated callers one place to ask about the principals an IAM realm
knows: who they are, where they sit in the organisation, which accounts they
hold in other systems and how they want to be reached. Let services notify a
person or a group without knowing transports, providers or addresses.

The upstream `esb-api-user` assumed one Active Directory, matched accounts in
Slack, Jira and Azure by email, and fanned out through Camel routes with
mutable exchanges. Realm-based IAM breaks the first assumption, contradicts the
second ("email and user names cannot establish a link") and the third resists
plugins. Keep the useful behaviour: the cached directory, the organisation
tree, profiles for service and privileged accounts, preferences and
send-to-user. Replace the shape, in the same way the messaging design replaced
the upstream message gateway. Leave the upstream tree untouched. There is no
requirement to migrate its database, queue names or preference blobs.

**Top-tier target: the hybrid corporate network.** Entra ID provides SSO. AD DS,
reached through `bus-ldap`, remains the source of authority for people,
groups and organisational attributes and is synced to Entra. Exchange is
hybrid or on premises. AD FS, where present, sits behind Entra and is
invisible to Chthonios, which talks only OIDC to Entra. IAM already joins the
two: an `entra` provider with `ldap.claim=onprem_sid`, `ldap.attribute=objectSid`
and `ldap.link=true` makes the AD account the realm subject. Other realms
(`file` and `db` users, partner realms, cloud-only and guest accounts) work
with thinner profiles.

## Goals, non-goals and anti-goals

Goals

* Directory search, cards and the organisation tree, per realm.
* Profiles for every known principal: people, service accounts and privileged
  accounts, keyed by `(realm, subject)`.
* Linked accounts in other systems through a plugin SPI with named instances,
  in the shape of `spi-message`.
* Preferences, one record per principal.
* Notifications to users and groups, routed by preferences under type policy,
  delivered through api-message.
* A Microsoft Teams provider for api-message (bolt-on).

Non-goals

* Elevation (promote, demote, expiry reminders) and incident creation.
* Cross-realm reads.
* Writing to AD, Entra or any linked system.
* Exchange out-of-office and working-hours routing (a later hook, see
  "Later").
* Durable notification jobs, retries beyond the single fallback rule,
  scheduling or delivery receipts. api-message excludes them and so does this.
* Templates. Content is supplied by the caller, as in api-message.

Anti-goals: what makes this a failure even if it works

* A link or delivery address established by matching email or username.
* A notification delivered to an unverified account.
* One slow or failing source failing a whole profile or notification.
* A sev-1 notification silently swallowed by a user's opt-out.
* Partner realms seeing the corporate directory.
* Camel exchanges or routing slips in the domain model.

## Constraints

* Java 25, Maven, Spring Boot. Camel only at service and bus boundaries.
* IAM tokens and grants, checked in each service (ADR 0065).
* One shared directory for all realms (`bus-ldap`, `chthonios.adapter.ldap`),
  as IAM has today. Graph and linked systems go through named `bus-http`
  adapters, which own endpoints and credentials.
* Service-owned relational storage with Flyway migrations: H2 standalone,
  Postgres or CockroachDB in deployment, as api-inbox does.
* Usernames can be reused in the directory, and IAM keeps state for the earlier
  person. Anything stored per subject must detect reuse.
* api-message plans at most 100 delivery units per request and reports
  `accepted`, `failed` or `unknown`. A lost reply can mean the message was sent.

## Approaches

Every option shares Java orchestration, a `spi-user` module with plugin
contracts for directory sources and link providers, provider modules with
named instances bound to adapters, and service-owned storage.

1. **One gateway, `api-user`, for everything.** One service and a local
   preference read, but the read-mostly identity service also owns the
   catalog, policy, group fan-out and delivery reporting, and grows into the
   upstream tangle.
2. **`api-user` plus a separate `api-notify`. Chosen.** `api-user` owns
   everything tied 1:1 to an identity: directory, profiles, links and
   preferences. It offers one bulk "resolve recipients" call. `api-notify`
   owns the type catalog, floor policy, group limits, batching, fallback and
   the per-recipient report, and calls api-message. This repeats the
   api-message / api-inbox separation. It costs one service and one hop per
   notification.
3. **Notify as an addressing mode inside api-message.** Rejected. api-message
   is deliberately free of identity and IAC. Delivery would come to depend on
   the directory.

Craig chose approach 2, option C for links (stored, verified links are
authoritative; email matches are labelled `unverified`), option B for
visibility (per-realm grants), option C for link verification (pluggable per
provider), option C for groups (sender chooses expansion or the group's own
channel) and option B for channel authority (type defaults and floors, user
choice above the floor). Craig also asked for the Teams message provider.

## Components

| Component | Responsibility |
| --- | --- |
| `core` | Wire models and SDKs for the user gateway and notify, with no gateway or plugin dependency |
| `spi-user` | Contracts for directory sources and link providers, verification, outcomes |
| `api-user` | Directory, profiles, links, preferences, recipient resolution, authorisation |
| `spi-user-directory-ldap` | Directory source over `bus-ldap` |
| `spi-user-directory-graph` | Directory source over Microsoft Graph through `bus-http` |
| `spi-user-directory-iam` | Directory source for the realm's `file` and `db` users |
| `spi-user-link-{gitlab,slack,jira,teams}` | Link providers, one module each |
| `api-notify` | Notification types, policy, recipient fan-out, dispatch through api-message, reports |
| `spi-message-provider-teams` | api-message provider for Teams under transport `im` |

Proposed order: the directory and profile path with the LDAP source; links
with admin assertion and one OAuth connect provider (GitLab); preferences and
the resolve call; `api-notify`; the Teams message provider and link provider;
then Graph, Slack and Jira. Verify composition in `deployment-all` and in
separate processes.

## Directory and profiles

**Directory sources.** A `DirectorySourceFactory` has a `type` and creates
named instances. A realm lists the instances it reads, in order, under
`chthonios.service.user.realms.<realm>.directory`. The first source that knows
a subject supplies the card. A later source only fills principals that no
earlier source knows; it never overrides an earlier source's attributes. The
typical hybrid realm lists `ldap` then `graph`, so AD is authoritative and
Graph adds cloud-only and guest accounts. A partner realm might list only `iam`.

Each source returns:

* cards: `subject`, `displayName`, `email`, `title`, `department`, `division`,
  `company`, `location`, `phone`, `mobile`, `manager` (a subject),
  `kind` (`person`, `service`, `privileged`), and a stable `anchor`
  (AD `objectGUID`, Entra `oid`, or the IAM user ID);
* groups and their members, transitively, with each group's own `mail` where
  it has one.

Only `person` cards appear in search and the organisation tree. Service and
privileged accounts have profiles but no card in the directory.

**Cache.** Each realm's directory is snapshotted into `api-cache` with a
configurable TTL, as upstream cached its AD list. Search, the facet lists
(departments, divisions, companies, locations) and the organisation tree are
computed from the snapshot. A failed refresh keeps serving the last snapshot
and reports its age. A source with no manager attribute yields a flat tree.

**Profile.** `GET /user/profiles/{subject}` (and `/user/me`) returns the card
or principal summary, its groups, its verified links with each provider's
summary, any `unverified` matches (only for `user:profile` holders) and, for a
service or privileged account, its owner link. Fan-out is ordinary Java with
bounded concurrency and a per-source timeout. Each source contributes an entry
with `ok`, `failed` or `unknown`. A failure never fails the profile.

## Linked accounts

**Link record.** `(realm, subject, anchor) → (provider instance, external ID)`
with `method` (`admin`, `oauth`, `attribute`), `verifiedAt`, `assertedBy` for
admin links, and `status` (`verified`, `suspended`, `revoked`). Stored in
`api-user`. Never derived from email.

**Owner links.** A privileged or service account links to the person who owns
it. Owner links use the same record and verification rules, with the person's
subject as the external ID and an internal provider `owner`.

**Reuse guard.** Each read compares the stored anchor with the current
directory anchor. A mismatch suspends the link and reports it; an admin can
re-verify or revoke.

**Link providers.** A `LinkProviderFactory` has a `type` and creates named
instances bound to adapters, for example two Slack workspaces. Each provider
declares:

* the verification methods it supports;
* `summary(externalId)`, a safe display summary;
* optionally `match(card)`, returning candidates labelled `unverified`, never
  stored;
* optionally a delivery address for an api-message transport and provider
  instance, for example a Slack user ID as an `im` DM target.

Admin assertion is always available. `oauth` runs a connect flow: the gateway
redirects to the provider's authorization endpoint and stores the external ID
proved by the callback. `attribute` lets a provider verify a stable identifier
the IdP vouches for, not email: the Teams provider verifies a person's Entra
`oid` from the IAM external identity of an Entra sign-in. Proposed first
delivery: admin, GitLab OAuth connect and Teams attribute.

## Preferences

One record per `(realm, subject, anchor)`, stored in `api-user`, readable and
writable by the principal (`user:self`) and readable by `api-notify`.
For each notification type, or a wildcard per service, a preference lists
channels in order of preference: a transport and, optionally, a provider
instance. A principal can opt out of a type where policy allows. The reuse
guard applies: a different anchor starts from defaults.

## Notifications

**Types.** A type is `service/event`, registered with `api-notify` by the
producing service or by configuration, per realm, with:

* default channels per severity;
* an optional floor per severity, for example "`critical` must reach at least
  one of `sms`, `im`".

A realm administrator can override defaults and floors. Severities are
`info`, `warning`, `critical`.

**Request.** `POST /notify` with `type`, `severity`, `content` (text, with the
same optional typed extensions api-message accepts), `users[]` and
`groups[{name, expand}]`.

**Processing.**

1. Validate the type and caller (`user:notify`).
2. Resolve recipients through one bulk `api-user` call. Users become
   principals. An expanded group becomes its transitive members, refused before
   any send if it exceeds the configured member limit. An unexpanded group
   becomes its own channel: its `mail`, or a group-level link such as a Slack
   or Teams channel. A group with no channel is refused before any send.
3. Choose channels per recipient. The user's preference applies above the
   floor. If the preference does not satisfy the floor, the floor's channels
   are added. Opt-out is not allowed where a floor exists.
4. Find addresses: mail and mobile from the directory, IM from verified links,
   the inbox from the subject. Unverified matches are never addresses.
5. Build api-message requests, split under its unit limit, and send.
6. Fallback: after `failed`, try the recipient's next channel once. Never
   after `unknown`.

**Report.** Per recipient: each delivery's outcome from api-message, plus
`skipped` with a reason (`no-address`, `opted-out`, `no-verified-link`). A
recipient whose floor could not be met is flagged `floor-unmet`. The overall
result is successful only if every recipient has an accepted delivery. A lost
reply leaves the caller uncertain, as with api-message.

## Teams message provider

`spi-message-provider-teams` under transport `im`, type `teams`, sending through
the Bot Framework with an Azure Bot registration (single tenant) and a
`bus-http` adapter using OAuth 2.0 client credentials. Targets: a channel in a
team where the app is installed, or a user's personal chat. A personal chat
needs the app installed for the user; installing it through Graph
(`TeamsAppInstallation.ReadWriteSelfForUser.All`) and keeping the conversation
reference is the provider's adapter-side concern. Graph app-only sends are not
used, and Office 365 connector webhooks were retired in 2026. Outcomes follow
api-message: HTTP acceptance with an activity ID is `accepted`, a definite
refusal `failed`, a lost reply `unknown`.

## Access

A new user-gateway audience with these scopes, granted through realm grants:

| Scope | Allows |
| --- | --- |
| `user:self` | Own profile, links and preferences. Default grant to `system:authenticated` |
| `user:directory` | Search, cards and the organisation tree for the caller's realm |
| `user:profile` | Other principals' full profiles, linked accounts and unverified matches |
| `user:links:admin` | Asserting, suspending and revoking links for others, including owner links |
| `user:notify` | Sending notifications |

`api-notify` calls `api-user` with its own client and a scope for bulk
resolution (proposed `user:resolve`). Every query is confined to the caller's
realm.

## Later

* Exchange out-of-office and working hours as delivery context (needs Graph
  mailbox permissions and deferred sending).
* Cross-realm lookups.
* Named LDAP adapters, if realms need different directories.
* Graph group-level links to Teams channels from M365 groups.

## Calls made in writing this up

These settle builder questions without changing what is built. Each is a
proposal Craig can overturn.

* Notification types come from configuration at startup plus an admin
  endpoint for the realm administrator. Producing services do not register
  types at runtime.
* Recipients are named by realm subject only. Callers holding an email or
  handle resolve it through the directory first.
* Group-level links (a group's Slack or Teams channel) are admin-asserted only.
* `api-notify` keeps no notification history beyond logs and the report.
  The inbox, where selected, is the person's record.
* `api-user` and `api-notify` expose HTTP and a bus SDK, following api-message
  conventions for authentication, correlation and reply header allowlists.

## Left to the builder

Exact endpoint paths, wire names, limits (cache TTL, member limit, concurrency,
timeouts), error conventions, table layout, the OAuth connect callback
mechanics and the Graph attribute mapping are engineering proposals for
review. Keep transport resolution and provider preparation free of external
effects, as `spi-message` requires.
