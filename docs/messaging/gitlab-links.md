# GitLab links

How to link people to their GitLab accounts. It needs two HTTP adapters and one link instance.

## 1. Configure the adapters

The `gitlab` link type uses two adapters: one for the API with an admin token that can
read users, and one for GitLab's OAuth token endpoint, which carries the GitLab application's credentials as HTTP
Basic (`client_secret_basic`). `GITLAB_LINK_BASIC` is the Base64 of `<client-id>:<client-secret>`.

```yaml
chthonios.adapter.http.adapters.gitlab-api:
  base-url: https://gitlab.example.org
  base-path: /api/v4
  headers:
    PRIVATE-TOKEN: "${GITLAB_READ_USERS_TOKEN}"
  # A profile section has PT5S: keep admission and the call inside it.
  capacity-timeout: PT1S
  response-timeout: PT4S
chthonios.adapter.http.adapters.gitlab-oauth:
  base-url: https://gitlab.example.org
  headers:
    Authorization: "Basic ${GITLAB_LINK_BASIC}"
```

**Both `base-url`s must be HTTPS.** The link provider trusts GitLab's ID token without checking its signature,
because it fetched the token itself over TLS. When `bus-http` runs in the same process, the provider refuses to start
unless both origins are HTTPS, or HTTP on a loopback host for local fixtures. When `bus-http` runs in another service,
the provider cannot see their origins and cannot refuse plain HTTP, so the deployment must declare HTTPS.
A plain HTTP origin lets anyone on the path forge a person's GitLab account.

Each GitLab call must finish inside the user profile section's `PT5S` deadline. With `capacity-timeout` at most
`PT1S` and `response-timeout` at most `PT4S`, a slow GitLab leaves the section `unknown` rather than holding the
profile, and the adapter abandons the call. Over JMS, also keep the producer's request timeout near these values.

## 2. Configure the link

Type `gitlab` (module `spi-user-link-gitlab`) links people to GitLab accounts by user ID, through an administrator or
through the person's own connect. Profiles show the account's `username`, `name`, `webUrl` and `state`. GitLab is
reached only through two [`bus-http` adapters](#1-configure-the-adapters).

| Setting | Meaning |
| --- | --- |
| `adapter` | Required. The adapter for GitLab's API, with base path `/api/v4` and an admin token that can read users. |
| `oauth-adapter` | Required. The adapter for GitLab's `/oauth/token`, which authenticates the client with HTTP Basic (`client_secret_basic`). |
| `client-id` | Required. The GitLab application's ID, registered with scopes `openid read_user` and the redirect URI `<base-url>/connect/<realm>/<instance>/callback` for each realm that offers the instance. |
| `authorize-url` | Required. GitLab's `/oauth/authorize` URL, as browsers reach it. HTTPS. |
| `issuer` | Required. GitLab's issuer, which ID tokens must carry, such as `https://gitlab.example.org`. |

**Give both adapters an HTTPS `base-url`.** The provider does not check the ID token's signature: it trusts the token
because it fetched it itself from the token endpoint over TLS. A plain HTTP token endpoint would let anyone on the path
forge a person's GitLab identity. When `bus-http` runs in the same process, as in `deployment-all`, the provider reads
each adapter's `chthonios.adapter.http.adapters.<name>.base-url` and refuses to start unless it is HTTPS, or HTTP on a
loopback host; the error names the setting. When `bus-http` runs as another service, the provider cannot see the
adapters' origins and cannot refuse plain HTTP, so the deployment must declare HTTPS itself.

Each GitLab call must fit inside the profile section's `PT5S` deadline, so set the API adapter's `response-timeout` to
at most `PT4S` and its `capacity-timeout` to at most `PT1S`. A slower answer leaves the section `unknown`, and never
changes the link.

```yaml
chthonios.service.user:
  realms:
    default:
      links: [gitlab]
  links:
    gitlab:
      type: gitlab
      adapter: gitlab-api
      oauth-adapter: gitlab-oauth
      client-id: ${GITLAB_LINK_CLIENT_ID}
      authorize-url: https://gitlab.example.org/oauth/authorize
      issuer: https://gitlab.example.org
```
