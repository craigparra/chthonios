# IAM

`api-iam` signs people in, issues OAuth tokens for people, scripts and services, and looks up a user's groups.

A **realm** is a set of users, groups and rules with its own issuer and signing keys. Every IAM has a realm called
`default`.

| To | Read |
| --- | --- |
| Configure IAM for a server that others can reach | [Set up IAM](set-up.md) |
| Decide who the users are and what they may do | [Users, groups and grants](users-and-grants.md) |
| Get a token for a script or a service | [Clients and machine tokens](clients.md) |
| Make a limited, revocable token for one person's script | [Personal access tokens](personal-access-tokens.md) |
| Sign people in with a browser, or register an application | [Browser sign-in](login.md) |
| Use Microsoft Entra or another OIDC provider | [Identity providers](identity-providers.md) |
| Control who may use IAC | [IAC access](iac-access.md) |
| Check tokens in your own service | [Check tokens](check-tokens.md) |
| Administer users, replace keys, respond to a leak, upgrade | [Operate IAM](operations.md) |
| Look up a setting, endpoint, error or bus message | [Reference](reference.md) |

To sign in from a terminal, see [Command line](../cli.md).

## Try it

```sh
mvn -pl deployment-all -am clean package -DskipTests
java -jar deployment-all/target/deployment-all-*-exec.jar --spring.profiles.active=in-memory
```

The server is for development only: its credentials are public. [Set up IAM](set-up.md#run-locally) lists the other
local profiles. The development directory has one user, `chthonios`, whose password is `chthonios`. Get a token and
ask for that user's groups. `curl` asks for the password, so it stays out of your shell history. Use Bash and `jq`.
The `bearer` function gives curl the header through a pipe, keeping the token out of its argument list. Keep shell
tracing off.

```sh
BASE=http://localhost:8080
REALM=$BASE/iam/realms/default
bearer() {
  local credential=$1
  shift
  curl -fsS -H @<(printf 'Authorization: Bearer %s\n' "$credential") "$@"
}
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials $REALM/oauth2/token | jq -er .access_token)
bearer "$TOKEN" $REALM/groups
```

```json
{"subject":"chthonios","groups":["DG-Super"]}
```

Keep this Bash session for the later examples. After a server restart, repeat the block to refresh `TOKEN`. Swapping a
password for a token is a Chthonios extension to OAuth. [Directory-backed client
credentials](clients.md#exchange-a-password-for-a-token) explains it.
