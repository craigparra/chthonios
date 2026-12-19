# Messaging

Four services send messages and find the people to send them to. Each runs alone or inside `deployment-all`.

```text
your service ──> api-notify ──> api-user      who they are, and their addresses
                      │
                      └───────> api-message ──> mail, Slack, Teams, SMS or inbox
```

- Call **api-notify** with a type, a severity and people or groups. It picks the channels.
- Call **api-message** with a transport and an address. It picks nothing.

| To | Read |
| --- | --- |
| Set up a channel | [Mail](mail.md), [Slack](slack.md), [Teams](teams.md), [SMS](sms.md), [Inbox](inbox.md#send-to-the-inbox-from-the-gateway) |
| Send to an address | [Message gateway](message.md) |
| Notify people and groups | [Notifications](notify.md) |
| Look up people, or turn them into addresses | [User directory](users.md) |
| Tie people to their chat, GitLab or Jira accounts | [Linked accounts](linked-accounts.md), [GitLab](gitlab-links.md), [Teams](teams.md#5-link-people-to-their-teams-accounts), [Slack](slack.md#link-people-to-their-slack-accounts), [Jira](jira-links.md) |
| Use every channel at once, or run each service alone | [Run the messaging services](deploy.md) |
| Add a channel of your own | [Write a provider](write-a-provider.md) |

No profile enables a provider, so a new server rejects every send until you set one up.
