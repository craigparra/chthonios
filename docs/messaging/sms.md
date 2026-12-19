# SMS

How to send SMS through Telstra Messaging v3.

## Configure the provider

Add `spi-message-provider-telstra` alongside `api-message`. It brings
`spi-message-transport-sms` and the HTTP SDK. Run [bus-http](../platform/http-adapters.md)
locally or on a trusted peer. The `deployment-all` bundle includes these
modules. This example selects the `australia` instance by default.

```yaml
chthonios.service.message:
  default-transports: [sms]
  transports:
    sms:
      default-providers: [australia]
      providers:
        australia:
          type: telstra
          adapter: telstra
          max-recipients: 500
          defaults:
            from: "${TELSTRA_SENDER}"

chthonios.adapter.http.adapters.telstra:
  base-url: https://products.api.telstra.com
  base-path: /messaging/v3
  headers:
    Telstra-api-version: "3.1.0"
    Accept: application/json
    Accept-Charset: utf-8
    Content-Language: en-au
  authentication:
    type: oauth2-client-credentials
    token-url: https://products.api.telstra.com/v2/oauth/token
    client-id: "${TELSTRA_CLIENT_ID}"
    client-secret: "${TELSTRA_CLIENT_SECRET}"
    scope: "messages:write"
    client-authentication: client-secret-post
```

Set `TELSTRA_SENDER` on the gateway. Supply the client ID and secret
from protected configuration on the adapter host. Keep both endpoints
on HTTPS with trusted certificates and protect the gateway-to-adapter
connection. Check the version header and scope for your account. The
[adapter](../platform/http-adapters.md#oauth-20-client-credentials) acquires a bearer on
demand and caches it per process and named adapter. A grant failure
prevents submission. A 401 invalidates the token without replaying the SMS.

## Send

Send JSON to `POST /message/send`. This group uses the configured sender.
Supply `from` inside `sms` or set `x-chth-message-sms-from` to override it.

```json
{
  "content": "Release \"42\"\nComplete",
  "transports": {
    "sms": {
      "to": ["0491570006", "+61491570007"],
      "tags": ["release", "operations"]
    }
  }
}
```

* Supply nonblank text and a nonempty array of destination strings.
  Use Australian mobile numbers in `04xxxxxxxx` format or international
  numbers in E.164 format with a leading `+`. Set `max-recipients` to
  **5 for trial accounts** and use registered trial numbers. Paid plans
  allow up to 500 per request. The setting accepts 1–500 and defaults to
  500. The gateway rejects an oversized group before dispatch.
* Use a provisioned virtual number in national format or an authorized
  sender name of up to 11 ASCII letters and digits on eligible plans.
  The resolved sender is required. Optional `tags` accepts up to ten
  nonblank strings. An empty array clears inherited tags.
* Each selected instance makes one `POST /messaging/v3/messages` with
  `from`, `messageContent`, optional `tags` and a scalar `to` for one
  recipient or an array for a group. See Telstra's [request model](https://pkg.go.dev/github.com/telstra/MessagingAPI-SDK-Go/v3#SendMessagesRequest),
  [destination limits](https://pkg.go.dev/github.com/telstra/MessagingAPI-SDK-Go/v3#SendMessagesRequestTo)
  and [response model](https://pkg.go.dev/github.com/telstra/MessagingAPI-SDK-Go/v3#MessageSent).

## Read the result

A group counts as one delivery. A successful HTTP response must contain
`queued`, `sent` or `delivered` in `status`, the full `to` list in request
order, one distinct `messageId` UUID per recipient and no `errors` field.
Only a single recipient's UUID becomes a report reference. A partial,
reordered or malformed success yields `unknown`, as do timeouts and server
errors. A definite HTTP refusal such as 400 or 401 yields `failed`.
Check an uncertain outcome before resending any part of the group.
