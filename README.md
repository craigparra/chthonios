<img src="docs/images/tentacles.jpeg" alt="Chthonios" width="300"/>

# Chthonios

Chthonios is a set of Java services built on Spring Boot and Apache Camel: identity, messaging, notifications, caching,
storage, encryption and declared integrations. They answer HTTP requests and messages. The same modules run together in
one JVM or as separate processes.

It is idiosyncratic. [Design](docs/design.md) describes how it works.

## Start

With Docker installed, run the whole application on your own machine.

```bash
docker run --rm -p 127.0.0.1:8080:8080 \
  -e SPRING_PROFILES_ACTIVE=standalone chthonios/chthonios:latest
```

Then store a value and read it back.

```bash
curl -sS -H 'Content-Type: text/plain' -d hello http://localhost:8080/cache/put/quickstart/greeting
curl -sS -H 'Accept: text/plain' http://localhost:8080/cache/get/quickstart/greeting
```

The second command prints `hello`. **This setup is for development only.** Its passwords are public.

[First run](docs/first-run.md) continues from here. [Build and run](docs/build-and-run.md) covers building from
source, the profiles, the IDE setup and the tests.

## Services

Each service has its own path under the base URL when it runs in `deployment-all`.

| Service | Path | Does | Token |
|---------|------|------|-------|
| Bill of materials | `versions` | Reports the version, commit and checksums of running containers | No |
| Cache | `cache` | [Stores encrypted values that expire](docs/platform/cache.md) | No |
| Data store | `datastore` | [Stores keys and values, and generates sequences](docs/platform/data-store.md) | No |
| Encryption | `encryption` | [Encrypts, decrypts and digests](docs/platform/encryption.md) | No |
| JWT | `jwt` | [Issues and verifies JSON Web Tokens](docs/platform/jwt.md) | No |
| IAM | `iam` | Signs people in and issues tokens for [realms](docs/iam/index.md) | Yes |
| IAC | `iac` | Stores and runs [declared resources](docs/iac/index.md) | Set by roles |
| Message | `message` | [Sends mail, instant messages, SMS and inbox items](docs/messaging/message.md) | Yes |
| Notify | `notify` | [Chooses channels and delivers notifications](docs/messaging/notify.md) | Yes |
| Inbox | `inbox` | [Keeps personal and shared inboxes](docs/messaging/inbox.md) | Yes |
| User | `user` | [Looks up people and their linked accounts](docs/messaging/users.md) | Yes |

The services that need no token rely on the network and the broker to limit who reaches them. A new IAC store has no
roles, so anyone who can reach it can change it. [Secure it](docs/iac/rbac.md#secure-a-new-server) before you expose it.

Swagger UI is at `/swagger-ui.html`, and the OpenAPI description is at `/v3/api-docs`.

Requests and replies carry `x-chth-*` headers. `x-chth-correlation-id` identifies a request across services. Send your
own value or let the first service create one.

## Documentation

| Section | Start with | Then |
|---------|------------|------|
| Start | [First run](docs/first-run.md) | [Build and run](docs/build-and-run.md) |
| Design | [Design](docs/design.md) | [Modules](docs/modules.md) |
| Identity and access | [IAM](docs/iam/index.md) | [Set up a realm](docs/iam/set-up.md), [reference](docs/iam/reference.md) |
| Integration as Code | [IAC](docs/iac/index.md) | [Build a workflow](docs/iac/worked-example.md), [how-to guide](docs/iac/how-to.md), [reference](docs/iac/resource-reference.md) |
| Messaging | [Messaging](docs/messaging/index.md) | [Messages](docs/messaging/message.md), [notifications](docs/messaging/notify.md) |
| Platform services | [Platform services](docs/platform/index.md) | [Cache](docs/platform/cache.md), [HTTP adapters](docs/platform/http-adapters.md) |
| Command line | [Command line](docs/cli.md) | [Commands](docs/cli-commands.md), [`ctl` commands](docs/iac/cli.md) |

The [changelog](CHANGELOG.md) lists what changed.

## License

MIT
