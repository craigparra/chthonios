# Jira links

How to link people to their Jira Cloud accounts, so that their profile shows the account. It needs one HTTP adapter
and one link instance for each site.

Type `jira` (module `spi-user-link-jira`) has one setting, `adapter`, which is required.

```yaml
chthonios.adapter.http.adapters.jira-links:
  base-url: https://your-domain.atlassian.net
  base-path: /rest/api/3
  headers:
    Authorization: "Basic ${JIRA_BASIC}"
  # A profile section has PT5S: keep admission and the call inside it.
  capacity-timeout: PT1S
  response-timeout: PT4S

chthonios.service.user:
  realms:
    default:
      links: [jira]
  links:
    jira:
      type: jira
      adapter: jira-links
```

`JIRA_BASIC` is the Base64 of `<email>:<API token>` for an account with the global permission *Browse users and
groups*.

An administrator [asserts each link](linked-accounts.md#links) with the Atlassian account ID, such as
`5b10ac8d82e05b22cc7d4ef5`. Profiles show the account's `displayName` and whether it is `active`. An inactive account
still shows. When Jira does not know the account or cannot answer, the profile section fails and the link keeps its
status.

Jira links give no address, so notifications never use them, and no unverified matches.
