# Modules

Every Maven module in the repository. [Design](design.md) describes how they fit together.

Each `api-*` and `bus-*` module builds a library jar and an executable `*-exec.jar`.

- [Core](#core)
- [Services](#services)
- [Adapters](#adapters)
- [Message transports and providers](#message-transports-and-providers)
- [User directories](#user-directories)
- [Deployment](#deployment)
- [Command line](#command-line)

## Core

| Module | Contains |
| --- | --- |
| `core` | `AbstractProcessor`, `AbstractClient`, `RemoteExchange<T>`, correlation, exception handling, shared types |
| `core-api` | `AbstractApi`, content negotiation, HTTP error mapping |
| `core-test` | Embedded Hazelcast and ZooKeeper, H2 settings, base test classes |

`api` and `bus` are the Maven parents of the modules below.

## Services

**Uses** lists the other Chthonios modules a service depends on, apart from core.

| Module | Does | Uses |
| --- | --- | --- |
| `api-bom` | Reports the version, commit and checksums of running containers | |
| `api-cache` | [Stores encrypted values](platform/cache.md) in Hazelcast | `api-encryption` |
| `api-cli` | Runs [commands](cli-commands.md) sent from a terminal, Slack or the web | `api-cache`, `api-datastore`, `api-encryption`, `api-iac`, `api-jwt` |
| `api-datastore` | [Stores keys and values](platform/data-store.md) in a database, and generates sequences and mnemonics | `api-encryption` |
| `api-encryption` | [Encrypts, decrypts and digests](platform/encryption.md) | |
| `api-iac` | Stores and runs [declared resources](iac/index.md): routes, rules, schemas, roles | `api-cache`, `api-encryption`, `api-datastore`, `bus-knative` |
| `api-iam` | Holds [realms](iam/index.md), signs people in and issues tokens | `api-cache`, `api-encryption`, `bus-ldap` |
| `api-inbox` | Keeps [personal and shared notification inboxes](messaging/inbox.md) | |
| `api-jwt` | [Issues and verifies JSON Web Tokens](platform/jwt.md), and exports keys | `api-cache`, `api-encryption` |
| `api-message` | [Sends messages](messaging/message.md) through the installed transports | `spi-message` |
| `api-notify` | Holds [notification types, chooses channels and delivers](messaging/notify.md) | |
| `api-user` | Serves the [user directory](messaging/users.md) | `spi-user`, `api-cache` |

## Adapters

| Module | Connects to |
| --- | --- |
| `bus-http` | [HTTP servers](platform/http-adapters.md) |
| `bus-knative` | [CloudEvents](iac/knative.md) over HTTP, in binary mode |
| `bus-ldap` | [LDAP and Active Directory](platform/ldap.md) |
| `bus-mail` | [SMTP servers](messaging/mail.md) |

## Message transports and providers

A transport defines a kind of message. A provider delivers it.

| Transport | Provider | Delivers through |
| --- | --- | --- |
| `spi-message-transport-mail` | `spi-message-provider-smtp` | SMTP |
| `spi-message-transport-im` | `spi-message-provider-slack` | Slack |
| `spi-message-transport-im` | `spi-message-provider-teams` | Microsoft Teams |
| `spi-message-transport-sms` | `spi-message-provider-telstra` | Telstra |
| `spi-message-transport-inbox` | `spi-message-provider-inbox` | `api-inbox` |

`spi-message` holds the contracts they implement.

## User directories

| Module | Does |
| --- | --- |
| `spi-user` | Holds the contracts for directory sources and account links |
| `spi-user-directory-iam` | Reads users from the file and database users of an IAM realm |
| `spi-user-directory-ldap` | Reads users from LDAP or Active Directory |
| `spi-user-directory-graph` | Reads the cloud-only and guest accounts of a Microsoft Entra tenant |
| `spi-user-link-gitlab` | Links users to GitLab accounts, by administrator assertion or OAuth sign-in |
| `spi-user-link-teams` | Links users to Microsoft Teams by the Entra object ID that IAM vouches for |
| `spi-user-link-slack` | Links users to Slack accounts by administrator assertion, and groups to Slack channels |
| `spi-user-link-jira` | Links users to Jira Cloud accounts by administrator assertion |

## Deployment

| Module | Does |
| --- | --- |
| `deployment` | Is the Maven parent of deployable applications |
| `deployment-all` | Runs every service in one JVM. Its default profile is `standalone`. |
| `deployment-chth` | Composes IAC and IAM in one JVM, without the internal services' controllers, and starts with roles that let the public only read |
| `deployment-chth-canary` | Packages `deployment-chth` with H2 files, and [builds the public canary's image](build-and-run.md#public-canary) |
| `db-schemas` | Creates the `datastore`, `iac`, `iam`, `inbox`, `notify` and `user` PostgreSQL databases and their roles |

## Command line

[`chth`](cli.md) at the root of the repository is a Bash script, not a Maven module. Its Python helpers are in
`.chth/cli/`. It signs in to a realm and sends commands to `api-cli`.
