# Microsoft Teams

How to send to Teams channels and to people's own chats, and how to link people to their Teams accounts so that
notifications reach them. Do the steps in order. The last is needed only if you notify people by name.

- [What you need](#what-you-need)
- [1. Register the bot](#1-register-the-bot)
- [2. Configure the adapters](#2-configure-the-adapters)
- [3. Configure the provider](#3-configure-the-provider)
- [4. Send a message](#4-send-a-message)
- [5. Link people to their Teams accounts](#5-link-people-to-their-teams-accounts)
- [Diagnosing a setup mistake](#diagnosing-a-setup-mistake)

## What you need

Add `spi-message-provider-teams` alongside `api-message`. It sends plain text through the Bot Framework connector to
a channel of a team that has the app, or to a person's own chat with the bot. `deployment-all` includes it, with no
instance configured.

## 1. Register the bot

1. In Microsoft Entra, register an application as **single tenant** and create a client secret. Its application
   (client) ID is the bot's app ID.
2. In Azure, create an **Azure Bot** resource of type *Single Tenant* with that app ID and tenant ID, and add the
   *Microsoft Teams* channel. The bot only sends, so the gateway serves no messaging endpoint.
3. On the Entra application, add these Microsoft Graph **application** permissions and grant admin consent.

   | Permission | For |
   | --- | --- |
   | [`TeamsAppInstallation.ReadWriteSelfForUser.All`](https://learn.microsoft.com/graph/api/userteamwork-post-installedapps) | Finding this app's installation for a person, installing it, and reading the chat it opens |
   | [`User.Read.All`](https://learn.microsoft.com/graph/api/user-get) | Only the [link type](#5-link-people-to-their-teams-accounts): showing a linked account's name in a profile with `GET /users/{id}` |

   The connector needs no Graph permission.
4. Build the Teams app manifest with a `bots` entry for the app ID and the scopes `personal` and `team`, and a
   `webApplicationInfo` with a `resource` URL. **`webApplicationInfo.id` must be the bot's app ID.** If it is missing
   or differs, Graph [lists no installation](https://learn.microsoft.com/graph/api/userteamwork-list-installedapps)
   even for people who have the app, so every personal message fails with `rejected` (see [diagnosing](#diagnosing-a-setup-mistake)).
5. Publish the app to the organisation's app catalog and allow it for the people it should reach. Graph can install
   only a published app. Take `app-catalog-id` from the catalog: it is the `id` that
   `GET /appCatalogs/teamsApps?$filter=externalId eq '<manifest ID>'` returns, not the manifest's own ID. That lookup
   needs `AppCatalog.Read.All`, which the gateway itself does not.
6. For channel messages, add the app to the team.

## 2. Configure the adapters

The `teams` message provider and the [`teams` link type](#5-link-people-to-their-teams-accounts)
use two adapters with the bot's own app ID and secret. They differ in origin and token scope.

```yaml
chthonios.adapter.http.adapters.teams-connector:
  base-url: https://smba.trafficmanager.net
  capacity-timeout: PT1S
  response-timeout: PT4S
  authentication:
    type: oauth2-client-credentials
    token-url: https://login.microsoftonline.com/${TEAMS_TENANT_ID}/oauth2/v2.0/token
    client-id: ${TEAMS_BOT_ID}
    client-secret: ${TEAMS_BOT_SECRET}
    scope: https://api.botframework.com/.default
chthonios.adapter.http.adapters.teams-graph:
  base-url: https://graph.microsoft.com
  base-path: /v1.0
  capacity-timeout: PT1S
  response-timeout: PT4S
  authentication:
    type: oauth2-client-credentials
    token-url: https://login.microsoftonline.com/${TEAMS_TENANT_ID}/oauth2/v2.0/token
    client-id: ${TEAMS_BOT_ID}
    client-secret: ${TEAMS_BOT_SECRET}
    scope: https://graph.microsoft.com/.default
```

* **The connector's `base-url` must be the origin of the provider's `service-url`**, here
  `https://smba.trafficmanager.net` for `https://smba.trafficmanager.net/teams/`. The provider adds the path itself,
  so set no `base-path`. Nothing checks that the two agree: a different origin receives the message and the bot's
  token.
* **Graph needs `base-path: /v1.0`.** The provider and the link type name paths without the version.
* A single-tenant bot gets its tokens from its own tenant, not from `botframework.com`.
* The short timeouts keep a Graph call inside a profile section's `PT5S` and a first personal message inside the
  gateway's `unit-timeout-ms` (30 seconds). `bus-http`'s defaults allow 60 seconds for the Graph lookup alone, which
  api-message ends as `unknown`. See [timing](#the-first-message-to-a-person).

## 3. Configure the provider

All settings are required.

```yaml
chthonios.service.message.transports.im.providers:
  teams:
    type: teams
    adapter: teams-connector
    graph-adapter: teams-graph
    service-url: https://smba.trafficmanager.net/teams/
    bot-id: ${TEAMS_BOT_ID}
    tenant-id: ${TEAMS_TENANT_ID}
    app-catalog-id: ${TEAMS_APP_CATALOG_ID}
```

| Setting | Meaning |
| --- | --- |
| `adapter` | The connector adapter. Its `base-url` must be the origin of `service-url`. |
| `graph-adapter` | The Microsoft Graph adapter, with base path `/v1.0`. |
| `service-url` | The connector's base URL for the tenant. HTTPS. Prefer the `serviceUrl` of an activity Teams sent the bot. Without one, Microsoft's [public endpoint](https://learn.microsoft.com/microsoftteams/platform/bots/how-to/conversations/send-proactive-messages) is `https://smba.trafficmanager.net/teams/`. |
| `bot-id` | The bot's app ID. |
| `tenant-id` | The Entra tenant's GUID. A [Teams link](#5-link-people-to-their-teams-accounts) that delivers here must name the same tenant. |
| `app-catalog-id` | The app's ID in the organisation's catalog. |

## 4. Send a message

Address each message to `channel:<channel ID>`, such as `channel:19:abc@thread.tacv2`, or `user:<Entra object ID>`.
Anything else fails preflight. Each target is one delivery.

A 2xx reply with an activity ID is `accepted` and the ID becomes the reference. The reference can be absent on an
accepted delivery: api-message drops an activity ID its reference pattern refuses, for example one with a colon. A
refusal such as 401, 403 or 404 is `failed` with `rejected`. A timeout, a lost reply, a 408 or a server error is
`unknown`, and the gateway never sends again.

Callers never see `no-chat`. When Graph gives no chat for a person, the provider posts nothing and reports `failed`
with a provider code that api-message replaces with `rejected`, the same as a refusal by the connector. To tell them
apart, [read the log](#diagnosing-a-setup-mistake).

### The first message to a person

The first message to a person looks for the app's installation, installs the app if it is absent, looks again and
reads the chat. The chat is then remembered for 24 hours on that replica.

* **The first delivery right after an install can fail with `rejected` and work the next time**, when Graph does not
  list the new installation yet. The provider does not wait for it.
* Deliveries to one person at the same time share one lookup. One that waits for another's lookup gives up after 20
  seconds and fails without posting, which callers also see as `rejected`.
* **Keep the Graph adapter's timeouts at the [example](#2-configure-the-adapters) values** (`capacity-timeout`
  `PT1S`, `response-timeout` `PT4S`). A lookup makes up to four Graph calls (list, install, list, chat). `bus-http`'s
  defaults allow 60 seconds for those alone, and the gateway's `unit-timeout-ms` (30 seconds) then ends the delivery
  as `unknown`, with no fallback to another provider. The 30 seconds cover the whole delivery: the lookup, the post,
  and when the cached chat is stale (the connector answers 404) a second lookup and post. With 5 second calls the
  lookup is at most 20 seconds, and the wait of 20 seconds matches it. With slower timeouts a waiter can give up
  while the first lookup still runs.

## 5. Link people to their Teams accounts

Type `teams` (module `spi-user-link-teams`) links people to their Microsoft Teams account by Entra object ID, so that
notifications reach their personal chat. People [link
themselves](linked-accounts.md#linking-the-account-you-signed-in-with) with the object ID IAM recorded when they
signed in through Entra, never by email address. An administrator can also assert one. Profiles show the account's
`displayName` and `userPrincipalName`.

| Setting | Meaning |
| --- | --- |
| `iam-provider` | Required. The name of the realm's [Entra provider](../iam/identity-providers.md#entra-object-ids) in IAM. |
| `tenant-id` | Required. The Entra tenant's GUID. **It must be the tenant of `message-provider`.** Nothing checks that; with another tenant, linked people get no messages. |
| `graph-adapter` | Required. The [`bus-http` adapter](#2-configure-the-adapters) for Microsoft Graph. Reading the account for a profile needs the application permission `User.Read.All`. |
| `message-provider` | Required. The api-message [`teams` instance](teams.md) that delivers to linked people. |
| `client-id`, `client-secret` | Required. A confidential client registered in each realm that offers the instance, with IAM's audience and the scope `iam:identities`. Supply the secret through protected settings. |

```yaml
chthonios.service.user:
  realms:
    default:
      links: [teams]
  links:
    teams:
      type: teams
      iam-provider: entra
      tenant-id: ${TEAMS_TENANT_ID}
      graph-adapter: teams-graph
      message-provider: teams
      client-id: user-identities
      client-secret: ${USER_IDENTITIES_SECRET}
```

**The Entra app must send the claim that maps people to the directory.** The example provider uses
`ldap.claim=employee_number`. Configure the Entra application registration to send `employee_number` in its ID
token, or every sign-in through the provider is denied.

**Only people the realm's directory lists can link.** In a realm with the
[Microsoft Graph source](users.md#microsoft-graph-source), those are its cloud-only people and guests, and the
provider must stay unmapped. Otherwise map the Entra provider to the directory with
[`ldap.link=true`](../iam/identity-providers.md#configure-a-provider), so that an Entra sign-in has the person's
directory username as its subject. Without it IAM gives them an `external-…` subject, which only the Graph source
lists, and linking replies 404.

* **No object ID yet.** Someone who last signed in through Entra before IAM recorded object IDs gets 409 until they
  sign in through it again.
* **A recreated Entra account.** When a person's Entra account is deleted and created again, IAM holds two object IDs
  for them and cannot tell which is current, so linking gives 409. An administrator can assert the new object ID with
  `PUT /user/links/{subject}/{instance}`.
* **Admission is not checked again.** A person whom the provider's admission rule now refuses, but who can still sign
  in another way, can link their own Entra account.

## Diagnosing a setup mistake

When a lookup fails, the provider logs one `WARN` from `PersonalChats`: `Teams chat lookup failed at step <step>
(HTTP status <status>)`, where the step is `list`, `install` or `chat`, and the status is the HTTP status Graph
answered, or `no HTTP status` for a timeout or a lost reply. Deliveries that wait on that lookup log nothing. The
line never holds an object ID, a chat or installation ID, a body, a token or an exception message. A 403 at `list`
or `install` means the Graph permission or its admin consent is missing, and a `list` or `chat` failure with a 200
means the manifest's `webApplicationInfo.id` is not the bot's app ID or the app is not in the catalog. Expect one
line per failed lookup, so a Graph outage logs often.
