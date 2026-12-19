# Slack

How to send to Slack channels, in one workspace or several, and [link people to their Slack
accounts](#link-people-to-their-slack-accounts). Sending needs two HTTP adapters and two provider instances for
two workspaces. For one workspace, leave out the second of each.

## Configure two workspaces

Add `spi-message-provider-slack` alongside `api-message`. It brings
`spi-message-transport-im` and the HTTP SDK. Run [bus-http](../platform/http-adapters.md) locally
or on a peer. The `deployment-all` bundle includes all three modules.
Give each workspace its own named adapter and keep the bearer tokens in
protected settings on the adapter host.

```yaml
chthonios.adapter.http.adapters:
  slack-engineering:
    base-url: https://slack.com
    base-path: /api
    headers:
      Authorization: "Bearer ${SLACK_ENGINEERING_TOKEN}"
  slack-corporate:
    base-url: https://slack.com
    base-path: /api
    headers:
      Authorization: "Bearer ${SLACK_CORPORATE_TOKEN}"

chthonios.service.message:
  default-transports: [im]
  transports:
    im:
      default-providers: [engineering]
      providers:
        engineering: { type: slack, adapter: slack-engineering }
        corporate: { type: slack, adapter: slack-corporate }
```

Send this JSON to `POST /message/send` to select both workspaces. Engineering
replies in a thread in the inherited channel. Corporate replaces the channel
list and receives plain text in two channels. Use a nonempty `to` array of channel strings
and nonblank `content`. Supply optional `blocks` as an array of Slack block
objects and `threadTs` as a string. Scope these fields to the provider
when they apply to only one workspace.

```json
{
  "content": "Release 42 is live",
  "transports": {
    "im": {
      "to": ["C01234"],
      "providers": {
        "engineering": {
          "threadTs": "1700000000.000001",
          "blocks": [{"type": "section", "text": {"type": "plain_text", "text": "Release 42 is live"}}]
        },
        "corporate": {"to": ["C05678", "C06789"]}
      }
    }
  }
}
```

Each channel gets one `POST /api/chat.postMessage` with `channel`, `text`
and any `blocks` and `thread_ts`. Acceptance requires a successful HTTP
response and Boolean `ok: true`. A safe Slack timestamp becomes the delivery
reference. An explicit `ok: false` fails even on HTTP 200. A lost reply or
malformed success gives `unknown`. Direct HTTP SDK calls still return the
underlying HTTP result.

## Link people to their Slack accounts

Type `slack` (module `spi-user-link-slack`) links people to their accounts in one workspace, so that notifications
reach them as direct messages. Configure one instance for each workspace. An administrator
[asserts each link](linked-accounts.md#links) with the Slack user ID, such as `U012A3CDE`.

| Setting | Meaning |
| --- | --- |
| `adapter` | Required. The [adapter](#configure-two-workspaces) for the workspace's Web API, with base path `/api`. Its bot token needs `users:read` and `users:read.email`, and `chat:write` if it also sends. |
| `message-provider` | Required. The api-message `slack` instance that sends to the same workspace. Nothing checks that the two agree: with another workspace, linked people get no messages. |

```yaml
chthonios.adapter.http.adapters.slack-engineering:
  # A profile section has PT5S: keep admission and the call inside it.
  capacity-timeout: PT1S
  response-timeout: PT4S

chthonios.service.user:
  realms:
    default:
      links: [slack]
  links:
    slack:
      type: slack
      adapter: slack-engineering
      message-provider: engineering
```

* **Suggestions.** A profile read with `user:profile` shows the account that has the person's email address, labelled
  `unverified`. It is never stored and never used as an address: an administrator has to assert it.
* **Profiles** show the account's `name`, `realName`, `displayName` and whether it is `active`.
* **Groups.** The instance also gives a group a [channel](linked-accounts.md#group-channels). The target is a channel
  ID that starts with `C` or `G`, not a `#name`. Invite the bot to the channel.
