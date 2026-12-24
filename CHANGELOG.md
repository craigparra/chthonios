# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/2.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

Chthonios now supports HTTP, JMS and in-process request/reply transports. Kubernetes probes move
to a dedicated management port. Builds and deployments require Java 25 and Spring Boot 4.2,
and every push to `main` publishes an `unstable` Docker image.

### Added

- A public canary. `deployment-chth` composes IAC and IAM without the internal services' controllers and starts with
  roles that let the public only read. `deployment-chth-canary` builds its image. See
  [public canary](docs/build-and-run.md#public-canary).
- **Breaking, security:** requests may no longer carry expressions in `fieldSelector` and `outputTransformer`, over HTTP
  or the bus. They run code in the server for anyone who may read. `ctl transform` and `--field-selector` are refused too.
  Where you trust every caller, set `chthonios.service.iac.request-expressions=true`. See
  [selectors](docs/iac/declarative-model.md#selectors).
- Settings for public servers, off by default and on in `deployment-chth`. `chthonios.service.api.hide-errors=true` keeps the
  text of internal errors in the log. `chthonios.service.iac.document.sandbox=true` stops served documents running scripts.
- `chthonios.service.iac.primed=true` starts IAC on a database that already holds its core resources and roles.
- IAM realms. Each realm is an OAuth provider under `/realms/{realm}`, with its own issuer, signing keys, users, groups,
  grants and clients. It issues, checks and describes tokens, looks up groups, manages personal access tokens (PATs) and
  has an administration API. The same operations work over the bus, with the `org.chthonios.core.sdk.Iam` client. See
  [IAM realms](docs/iam/index.md) and the [upgrade notes](#upgrade-notes).
- A user or service account can swap a directory password for an access token with a standard OAuth request.
  `chthonios.service.iam.password-for-token` decides who may: `nobody`, `service-accounts` (the default) or `everyone`.
  See [directory-backed client credentials](docs/iam/clients.md#exchange-a-password-for-a-token).
- The local development profiles `standalone`, `in-memory`, `compose` and `ide-to-compose` register an `iac` client
  for group lookups. Its published secret gives it access to anyone's groups. It cannot act for users.
- `api-cache` can stash a secret for a one-time key. `POST /stash` takes text and returns the key, and `POST /unstash`
  takes the key, then removes and returns the text. The bus and the `Cache` SDK have the same `stash` and `unstash`
  operations. Set `chthonios.service.cache.namespace.reserved.stash.passphrase` in every deployment.
- `ctl` covers more of IAC. Every client gets `history`, `children`, `parent` and `get all`, and `get` takes `--limit`,
  `--offset`, `--sort` and `--api-version`. Slack and the terminal also get `delete`, `label`, `annotate`, `move` and
  `run`. The web console stays read only. See [the `ctl` commands](docs/iac/cli.md).
- The CLI now covers the cache, datastore and JWT clients with `cache`, `datastore` and `jwt`, on every channel. It also
  gets `health`, `versions` and `algorithms`, and `encrypt`, `decrypt` and `digest` take `--algorithm`. `ctl history`
  takes revision and time ranges, `ctl apply` takes `--parent`, and `ctl transform` rewrites a resource. See
  [the commands](docs/cli-commands.md).

- The JWT service can issue and verify unsigned tokens with the `none` algorithm, only when a request
  asks for it by name. IAM never issues an unsigned token or accepts one as a credential.

- The `http` Spring profile lets SDK clients send request/reply messages over HTTP. Cache,
  datastore, encryption, IAC, IAM and JWT accept peer POSTs at their service base paths.
  Set `chthonios.service.http.url` for a shared host (default `http://localhost:8080`) or
  override the individual service URL. Topics, IAC event queues and cache recycling still use JMS
  under this profile. Peer POSTs carry a JSON body and `x-chth-*` message headers, including the
  correlation ID. A handled route error can return HTTP 200 with an `x-chth-exception` header.
- Added dedicated Spring Boot Actuator endpoints for Kubernetes startup, readiness and liveness
  probes on the management port (default `9091`, configurable with `management.server.port`).

  | Kubernetes probe | Legacy application path | Management path (HTTP GET) |
  | --- | --- | --- |
  | `startupProbe` | `/startupz` | `/actuator/health/startup` |
  | `readinessProbe` | `/readyz` | `/actuator/health/readiness` |
  | `livenessProbe` | `/livez` | `/actuator/health/liveness` |

  If both probes already point to `/actuator/health/readiness`, change only `startupProbe` to
  `/actuator/health/startup`. Both return HTTP 503 until Spring accepts traffic and Chthonios
  completes its local startup checks. A solo HTTP instance can pass all three probes without a broker or peer.
- To migrate an existing deployment, enable the `health-api` Spring profile alongside its current
  profiles to retain `/startupz`, `/readyz` and `/livez` under the configured application API path.
  Remove `health-api` once callers use the management port. Keep that port off public ingress.

- The `health-transport` Spring profile enables `/actuator/health/transport` on the management
  port. It checks a round trip over the configured transport. With `http`, the peer receives an
  authenticated `POST /exchange/health` on the application port. Neither profile requires
  `health-api`.
- IAC supports the same resource kind in multiple API groups. Cross-namespace clients can select
  the version on `GET /kinds/{kind}` and `GET /kinds/{kind}/{name}` with the `apiVersion` query
  parameter or `x-chth-iac-api-version` header. Role rules validate the kind in the named API
  groups, and `ResourceIndexPolicy.spec.apiVersion` scopes indexing and reindexing to one version.
- `.github/workflows/publish-unstable.yml`: on every push to `main` (or a manual run), builds and tests
  the project, then pushes `deployment-all` to Docker Hub as `docker.io/chthonios/chthonios` for
  `linux/amd64` and `linux/arm64`, tagged `unstable`, `latest` and `sha-<commit>`. It needs the
  `DOCKERHUB_USERNAME` Actions variable and the `DOCKERHUB_TOKEN` secret.
- `.docker/publish-unstable.sh` pushes the same image by hand (`--build` packages `deployment-all`
  first; `--local` loads it into the local Docker for this machine's platform instead of pushing).
  `CHTHONIOS_IMAGE` and `CHTHONIOS_PLATFORMS` override the repository and platforms.

- `amq` Spring profile, in `core` `application-amq.properties`, stating the default JMS request/reply
  URIs with Camel temporary reply queues.
- `amq-exclusive-reply-to` Spring profile, in `core` `application-amq-exclusive-reply-to.properties`,
  with named exclusive reply queues per service instance (the previous defaults). When both AMQ
  profiles are active, the one listed last in `spring.profiles.active` wins.
- `standalone` Spring profile for `deployment-all`, in `application-standalone.properties`, for a single
  instance with no ActiveMQ or ZooKeeper. Every JMS queue maps to an in-VM `direct:` endpoint (`seda:` for
  the one-way cache recycle queue), and every JMS topic to a `disruptor:` endpoint with
  `multipleConsumers=true`. `master:` leader election is switched off and the ZooKeeper cluster service
  bean isn't created. Publishing large IAC payloads that raise many resource events no longer goes
  through the broker.
- `camel-disruptor-starter` dependency in `deployment-all`.
- `chthonios.camel.master.enabled` (default `true`). When `false`, the IAC leader-elected event watchers
  and the resource log purge schedule consume without the `master:` wrapper.
- `ResourceInitialiser` in `api-iac` primes an empty IAC database on startup. If there is no global
  `chthonios` Cryptograph, it creates one whose key is `chthonios.passphrase` (environment
  `CHTHONIOS_PASSPHRASE`), then loads the core resources from `org/chthonios/iac/<kind>/*.yaml`: API
  groups, resource schemas, namespaces, aliases, resource log policies and resource index policies, in
  that order and alphabetically within a kind. Without a configured passphrase it generates one from four
  datastore mnemonics and logs it once. If the Cryptograph exists, the primer does nothing.
- `standalone` keeps its stores under `chthonios.home` (default `~/.chthonios`, environment
  `CHTHONIOS_HOME`): H2 files at `data/datastore`, `data/iac` and `data/iam`, and the LDAP directory's
  seed data at `data/ldif/1/chthonios.ldif`, the path the compose directory reads. On first start the
  bundled default (`bus-ldap` `ldap/chthonios.ldif`, a copy of the compose seed) is copied there
  (`LdifInitialiser`). An existing file is left as it is.
- `in-memory` Spring profile, in `core` `application-in-memory.properties`: in-memory H2 databases, an
  embedded LDAP directory loaded from the bundled seed data, and an embedded Hazelcast member, so an
  instance needs nothing outside its JVM and leaves nothing behind. In `deployment-all` it also
  activates `standalone` (`spring.profiles.group.in-memory`) for the in-VM messaging.
- Hazelcast and LDAP run embedded under `standalone` and `in-memory`: `HazelcastEmbeddedConf` in
  `api-cache` (a single member with discovery switched off, listening only on loopback on an ephemeral
  port) replaces the remote client, and Spring
  Boot's embedded UnboundID directory listens on port 8389, with the adapters bound as
  `cn=admin,dc=dev,dc=chthonios,dc=org`. IAM finds a user's groups by group search
  (`uniqueMember`) instead of Active Directory's `memberOf`.
- `unboundid-ldapsdk` is a compile dependency of `api-iam`.

#### Follow indexed relationships from a resource search

An IAC list request can now start with **every resource matching a search**, follow a named
relationship for up to three steps, and return the union of the starting and reached resources.
For example, one request can find all statements about an ontology and then find statements about
each resource those statements point to. A team hierarchy can use the same feature to list the
teams matching a search along with their children and grandchildren.

A database-backed kind opts in through `ResourceIndexPolicy.spec.expansions`. For a `Statement`
policy that already indexes `object`, `subject`, and `boundedObject`, add this alongside `items`:

```yaml
expansions:
  - name: outgoing
    from: object
    to: subject
    when: boundedObject
```

With that policy in place, this request selects all statements whose subject is `skos:core` and
follows their outgoing references once:

```http
GET /iac/kinds/Statement?apiVersion=context.chthonios.org/v1&where=subject%3Dowl.chthonios.org/v1/skos/Ontology/core&expand=outgoing&depth=1
```

The seed statement `skos:core → rdf:type → owl:Ontology` brings in statements whose subject is
`owl:Ontology`, including its label and class. The title statement
`skos:core → dcterms:title → "SKOS Vocabulary"` also appears in the result. Its literal object
ends that branch because `boundedObject` is false.

- **Depth and paging.** `depth=0` returns the seeds. The default is one step, and the maximum is
  three. The database looks up each hop as a set. Each resource ID counts once, even when paths
  converge or cycle. Sorting, offset, and limit apply to the combined result.
- **Scope and visibility.** Each hop stays within the selected API version and kind.
  A namespaced list stays in its namespace. A cross-namespace kind list can follow references
  across namespaces and checks list permission before using a resource to reach another.
- **Seed filters.** Use `where` (or `w`) for database-evaluated filters. Combining `expand` with
  a label or field selector returns HTTP 400, including at depth zero, because those selectors
  run after SQL pagination. [Policy examples and list semantics](docs/iac/list-expansion.md)

- User directory (`api-user`): search, facets, cards, an organisation tree and profiles for the people of the
  caller's realm, over HTTP under `/user` and the bus with the `org.chthonios.core.sdk.Users` client. It merges
  ordered directory sources per realm into a snapshot shared through `api-cache`, and never writes to a directory.
  The `ldap` source (`spi-user-directory-ldap`) reads the shared directory. The `iam` source (`spi-user-directory-iam`) lists
  a realm's own file and database users through IAM's new `GET /realms/{realm}/directory`, which needs IAM's audience
  and the new scope `iam:directory`. Scopes `user:self`, `user:directory` and `user:profile` control access.
  `deployment-all` includes it, with realm `default` reading `[iam, ldap]`, the order IAM signs users in. See [User directory](docs/messaging/users.md).
- IAM database users get a stable `user_id`. Migration `V1.0.0.009` adds and backfills it.
- The development profiles register a second client, `user-directory`, with the published secret
  `user-directory-dev-secret`, IAM's audience and `iam:directory`. It can list the file and database users of
  `default`. The development profiles also encrypt directory snapshots with synthetic cache settings.
- Linked accounts in the user directory. A link ties a realm subject, under its directory anchor, to one account at a
  link instance; a username reused by a new person suspends the earlier holder's links instead of showing them.
  Holders of the new scope `user:links:admin` assert, suspend and revoke links over `PUT`, `POST .../suspend` and
  `DELETE /user/links/{subject}/{instance}` and the bus; the built-in `owner` instance names the person who owns a
  service or privileged account. People read their own links with `GET /user/me/links`, and profiles show each
  instance's summary. People connect their own GitLab account in a browser at `/user/connect/<realm>/gitlab`
  after an IAM sign-in as browser application `user`. The `gitlab` link type (`spi-user-link-gitlab`) reaches GitLab through two `bus-http` adapters,
  which must use HTTPS. `deployment-all` includes it, with no instance configured. See
  [Linked accounts](docs/messaging/linked-accounts.md) and [GitLab links](docs/messaging/gitlab-links.md#1-configure-the-adapters).
- IAM browser applications other than IAC: an application registration can declare `scopes`, the most its browser
  sign-ins carry (default `iac:read,iac:write`). Declaring only non-IAC applications keeps the implicit `iac` one.
  The development profiles register the user gateway as application `user` with `user:self`, its browser client
  `iac-browser-user` and the machine client `user-gateway` with the published secret `user-gateway-dev-secret`. See
  [Applications other than IAC](docs/iam/login.md#applications-other-than-iac).
- Linked accounts keep their own database, the `user` datasource. `db-schemas` creates the PostgreSQL databases
  `inbox` and `user` with roles `inbox_blue`/`inbox_green` and `user_blue`/`user_green`; the Compose profiles use the
  published development passwords `inbox` and `user`.
- Notification preferences, group channels and recipient resolution in the user directory. People read, replace and
  reset their own preferences, per notification type, at `/user/me/preferences` with `ETag` and `If-Match`. Holders
  of `user:links:admin` give a group a channel at a link instance with `PUT /user/groups/{name}/links/{instance}`.
  `POST /user/resolve` turns users and groups into people with addresses and preferences, group channels and
  refusals; it needs the new scope `user:resolve`, which only a client may use. The development profiles register
  the client `user-notify` with the published secret `user-notify-dev-secret` and `user:resolve`. Migration
  `V1.0.0.003` adds the tables to the `user` datasource. See [Preferences](docs/messaging/users.md#preferences),
  [Group channels](docs/messaging/linked-accounts.md#group-channels) and [Resolving recipients](docs/messaging/users.md#resolving-recipients).
- Notifications (`api-notify`). A service sends a notification of a named type (`<service>/<event>`) and severity
  (`info`, `warning` or `critical`) to users and groups in its realm with `POST /notify` and the new scope
  `user:notify`. api-notify resolves the recipients through the user directory, chooses each person's channels from
  their preference or the type's defaults, adds the type's floor, which an opt-out cannot remove, sends through
  api-message, tries the next channel once after a failed delivery, and answers with a report per recipient. Types
  come from configuration per realm; holders of the new scope `user:notify:admin` override them with
  `PUT` and `DELETE /notify/types/{service}/{event}`. The core `Notifications` SDK and the bus carry the same
  operations. **A lost reply can mean the notification was sent.** `deployment-all` includes it. The development
  profiles register the client `notify-message` with the published secret `notify-message-dev-secret` and
  `message:send`, resolve as `user-notify`, and configure an example type, `deploy/failed`. Overrides keep their own
  database, the `notify` datasource; `db-schemas` creates the PostgreSQL database `notify` with roles
  `notify_blue`/`notify_green`, and the Compose profiles use the published development password `notify`. See
  [Notifications](docs/messaging/notify.md).
- Microsoft Teams. The `teams` message provider (`spi-message-provider-teams`) posts to a channel or to a person's own
  chat as a single-tenant Azure Bot, through two `bus-http` adapters, and installs the app for a person when needed.
  The `teams` link type (`spi-user-link-teams`) links people to Teams by Entra object ID. People link themselves with
  the new `POST /user/me/links/{instance}/attribute`, which uses the account they signed in to IAM with, never an email
  address. `deployment-all` includes both, with no instance configured; the development profiles carry the settings
  commented out. See [Microsoft Teams](docs/messaging/teams.md) and
  [Teams links](docs/messaging/teams.md#5-link-people-to-their-teams-accounts).
- IAM records the Microsoft Entra object ID (`oid`) of people who sign in through an Entra provider. Services read it
  with `GET /realms/{realm}/identities`, which needs IAM's audience and the new scope `iam:identities`. With
  `?provider=` it lists everyone linked through one Entra provider, which also needs `iam:directory`. See
  [Entra object IDs](docs/iam/identity-providers.md#entra-object-ids).
- A Microsoft Graph directory source, type `graph` (`spi-user-directory-graph`), adds the cloud-only and guest accounts
  of an Entra tenant, and its cloud groups, to the user directory once each person has signed in to IAM. List it after
  `ldap`. Its Entra provider must have no `ldap` mapping, so people in Active Directory sign in with their directory
  account. `deployment-all` includes it, with no instance configured. See
  [Microsoft Graph source](docs/messaging/users.md#microsoft-graph-source).
- Slack and Jira links. The `slack` link type (`spi-user-link-slack`) delivers notifications to people as direct
  messages and to groups in channels, and suggests accounts by email to administrators without ever using them. The
  `jira` link type (`spi-user-link-jira`) shows a person's Jira Cloud account on their profile. An administrator asserts
  both. `deployment-all` includes them, with no instance configured. See
  [Slack](docs/messaging/slack.md#link-people-to-their-slack-accounts) and [Jira](docs/messaging/jira-links.md).

### Changed

- The OpenAPI description at `/v3/api-docs` now covers the user, message, inbox and notification services, resource scopes
  and IAM application sessions. It gives the parameters, bodies, replies and refusals of every public operation, and leaves
  out browser pages and the endpoints that only cluster peers use. Operations that shared a method name have new
  `operationId` values, such as `cachePut` for `postPut`, so generated clients must be regenerated.
- A failed `ctl` command on the terminal now returns an HTTP error, so `chth` exits with 1. Slack and the web console
  still show the message as an ordinary reply.
- `--version` on any CLI command reports the running build, as the startup banner does, instead of a number per command.
- `ctl get KIND NAME NAME` now gets several named resources. Use commas for several kinds, as in `ctl get KIND,KIND`.
- Plugin modules sit under `spi-*`, beside `api-*` and `bus-*`. Each directory and artifact ID gains the prefix:
  `message-spi` is `spi-message`, `user-spi` is `spi-user`, and the providers, transports, directory sources and link
  providers become `spi-message-provider-*`, `spi-message-transport-*`, `spi-user-directory-*` and
  `spi-user-link-*`. Java packages, settings and queue names do not change. Update the artifact IDs in your
  dependencies.
- **Name `resource` when you request a token for IAC.** A `default` realm with no grants of its own now also grants
  every user `user:self` on the user directory's audience. A token requested without `resource` therefore also
  carries that audience, and IAC refuses tokens with audiences other than its own and IAM's. The `chth` CLI already
  names `resource`. See [Grants and scopes](docs/iam/users-and-grants.md#grants-and-scopes).
- IAC checks realm access tokens and PATs over HTTP and the bus. `get` and `list` need `iac:read` or `iac:write`.
  All other verbs need `iac:write`, even without a RoleBinding. Write previews also require this scope on a token.
  Anonymous and passphrase requests still use RoleBindings. See [Service authentication](docs/iam/iac-access.md).
- Basic sign-in at IAC and the CLI is off by default. The four development profiles enable it and set IAM's
  `password-for-token` to `everyone`.
- **Nested directory groups now count in RoleBindings.** A binding to a parent group may give more users access.
- The CLI form returns the command result directly on POST. Read the body instead of following a redirect.
  CLI clients now receive IAC errors as HTTP errors.

- **Breaking JWT API change.** Parameters move from the query string to a JSON body, and query
  parameters are now ignored. `x-chth-jwt-*` headers still work and override the body.

  | Before | Now |
  | --- | --- |
  | `GET /signed/token` | `POST /issue` |
  | `GET /signed/claims` | `POST /verify` |
  | `GET /issuer/keys`, `GET /issuer/keys.pem` | `POST /keys`, with `Accept: application/x-pem-file` for a PEM file |

  `audience` is now a JSON list, `claims` a JSON object, and times are numbers in epoch milliseconds.
  Message clients must send `x-chth-jwt-operation: issue`, `verify` or `keys`. Java callers of the
  `Jwt` SDK use `issue`, `verify` and `keys`.
- The JWT service keeps the 100 most recently used RSA and elliptic curve key pairs in memory, in place
  of building them again for every request. An RS512 key took about half a second to build.
- JWT key export returns only the public key. To include the private key, set `includePrivate` and
  give the issuer's passphrase. HMAC algorithms have no public key, so exporting one without
  `includePrivate` returns HTTP 400.

- **Breaking IAC API change.** Replace `POST /apply` with `POST /resources` under the configured
  IAC base path. For children, replace `/-/apply` with `/-/resources` under the parent resource.
  JSON, YAML and `dryRun` use the same request format. Message clients must send
  `x-chth-iac-verb: insert-or-update` and replace `VERB_APPLY` with `VERB_INSERT_OR_UPDATE`.
- Java callers of the `Resources` SDK and `ResourceService` now use `insertOrUpdate` for the
  former `applyResource` and `applyResources` overloads. Other methods ending in `Resource`
  or `Resources` drop that suffix, for example `getResource` becomes `get`,
  `listKindredResources` becomes `listKindred` and `deleteResources` becomes `delete`.
  The CLI command remains `ctl apply`.

- Datastore HTTP endpoints call `DatastoreService` directly for key-value operations, namespace maps,
  sequences and mnemonics. Large values and map results avoid the SDK and Camel request/reply round trip.

- JWT HTTP endpoints call `TokenIssuerService` directly to issue signed tokens, verify claims and
  export issuer keys. This removes the JWT bus round trip and keeps issuer passphrase checks in the
  service. Content tokens issued over HTTP now sign the supplied payload. SDK and HTTP callers
  use the same signing defaults when the issuer or algorithm is empty.

- Cache HTTP endpoints call `CacheService` directly for map, list, stack and queue operations. This
  removes the SDK and Camel request/reply round trip for cache values and collection results.

- The Spring HTTP endpoints for encrypt, decrypt, digest and algorithm listing call `EncryptionService`
  directly. Large plaintext and ciphertext bodies avoid the extra JSON encoding and decoding on the
  Camel request/reply route. SDK clients can still use the route.

- The Spring HTTP controllers now call `ResourceService` directly for IAC resource reads, updates,
  deletes and custom verbs handled by `AbstractResourceApi`. The controllers pass Java objects to
  the service and receive results directly. This removes the extra JSON marshalling and unmarshalling
  on both legs of the SDK's Camel request/reply route, which was a performance bottleneck for very
  large request and response bodies. Resource upserts still use the SDK route.

- The ready banner and log line show the Maven build's version with its git commit, for example
  `v0.0.0-RC+57e0b06` (`.dirty` for a build with uncommitted changes). Every `*-exec.jar` (through the `bus`
  parent pom) carries Spring Boot's `META-INF/build-info.properties` and a `git.properties` from
  `git-commit-id-maven-plugin`. The library jars don't. Without them, as when running from IDE-compiled
  classes, the version falls back to the deployed image's tag (`X_CHTH_VERSION_DEPLOY_IMAGE`), which
  was previously the only source, and then to `development`.

- **Breaking:** Java 25 is required to build and run (`jdk.version` in the root pom; `api-iam` no longer
  pins release 21). The Docker image is based on `azul-zulu:25-jdk-alpine3.23`.
- Dependency upgrades: Spring Boot 4.2.0, Spring Framework 7.1.0, Spring Security 7.2.0, springdoc
  3.2.1, Camel 4.24.0, Artemis 2.57.0 and Hazelcast 5.7.0. `compose.yml` uses ZooKeeper 3.9.7,
  `apache/artemis:2.57.0-alpine` (renamed from `apache/activemq-artemis`), Hazelcast 5.7.0 and
  Management Center 5.7.1. The Artemis profile in `.docker/configs/activemq` follows the image's new
  `/opt/artemis` home and `HAWTIO_ROLES` setting.
- **Breaking:** `camel.component.master.service` names its class with a `#type:` prefix, for example
  `#type:org.apache.camel.component.zookeeper.cluster.ZooKeeperClusterService`. Overrides without the
  prefix need it added.
- **Breaking:** IAC no longer publishes resource events for reads (`get` and `list`, including resource
  logs and the parent lookup), as in Kubernetes. Only changes raise events. Watchers that relied on read
  events no longer receive them.
- The Docker image splits the Spring Boot jar into layers, so a rebuild only resends the layers that
  changed. `java` runs as PID 1 (`exec`), so `docker stop` shuts it down gracefully, and container
  arguments are passed to the application. The image no longer sets `-Dspring.profiles.active` from
  `SPRING_PROFILES_ACTIVE`; Spring Boot reads the variable itself, and without it the default
  (`standalone`) profile runs.
- Quieter logs in dev runs (`in-memory`, `standalone` and `compose`), as in the tests: per-message
  correlation logging is off, and Camel, Quartz, Hazelcast and the ActiveMQ audit log show warnings and
  errors only. `ResourceInitialiser`'s start-up log lines begin `Initialiser:` instead of `Primer:`.
- **Breaking:** `deployment-all` runs `standalone` when no profile is set: its `Application` makes
  `standalone` Spring's default profile (`spring.profiles.default`) in place of `default`, so the embedded
  Hazelcast, LDAP and leader-election conditions match as well as the properties. Activate the new `compose`
  profile (`application-compose.properties`) for the services in `compose.yml` on localhost: ZooKeeper,
  Artemis, Hazelcast, Postgres and OpenLDAP. `SPRING_PROFILES_DEFAULT` overrides the default profile.
- `standalone`'s H2 file URLs set `DB_CLOSE_ON_EXIT=FALSE`, so H2's shutdown hook no longer closes a
  database under a query still running when the JVM stops; Spring closes the pools.
- **Breaking:** The `unit-test` Spring profile is replaced by `in-memory`, and
  `Properties.PROFILE_UNIT_TEST` and `PROFILE_NOT_UNIT_TEST` by `PROFILE_IN_MEMORY`, `PROFILE_STANDALONE`,
  `PROFILE_EMBEDDED` and `PROFILE_NOT_EMBEDDED`. Tests activate `in-memory`. Their overrides of the shared
  settings are in `src/test/resources/config/application-in-memory.properties`, which Spring Boot ranks
  above `core`'s file. `core-test` no longer has the embedded Hazelcast configuration or the
  `test-common-ldap.properties` and `test-common-iam-db.properties` imports.
- The default document upload limit increased from 50,000 to 20,000,000 bytes. Override it with
  `chthonios.service.iac.document.stores.default.max.size`.
- `DocumentsApi` takes a document's content type from the multipart part's own `Content-Type` when the
  `x-chth-content-type` header and the `content-type` query parameter are both absent. It falls back to
  the file extension only when the part's type is missing or `application/octet-stream`. Previously
  the part's type was ignored.

- **Breaking:** JMS request/reply producer URIs in `org.chthonios.core.conf.Properties` default to
  Camel temporary reply queues instead of named exclusive reply queues (`replyToType=Exclusive`).
  Activate the `amq-exclusive-reply-to` profile to keep the previous queues. Brokers must allow
  temporary queue creation for deployments that don't use it.
- **Breaking:** Request/reply call sites that appended to a shared URI have their own URI properties,
  as appending broke when the URI had no exclusive `replyTo`:
  - `chthonios.service.cache.queue.uri.fwd.versions.{size,list,clear,push}` replace
    `chthonios.service.cache.queue.uri.fwd` and `chthonios.service.cache.queue.sdk.params.versions`
    for the versions cache calls. Overrides of the old properties are ignored.
- Each upload to a file or MinIO store is stored under its own key, the old location plus `.content-` and a
  UUID. The Document records it in `spec.contentId`, and the content's SHA-256 in `spec.sha256`. Content that was
  replaced, refused or deleted is removed after `chthonios.service.iac.document.replaced.retention` (default `60s`),
  unless the document points to it then. Documents already stored stay where they are. When a download finds its
  content just replaced, it reads the document again, and returns 404 if the content is still missing. The name of
  a document uploaded to a file store can have up to 210 bytes in UTF-8, which leaves room for the UUID. A longer
  one is refused with HTTP 400.

  Stop uploads to file and MinIO stores during a rolling upgrade, until every node of the cluster is upgraded. A
  server older than this change can't read documents uploaded by a newer one. If it saves such a document, for example
  to label it, apply its YAML again or re-index it, the document loses its `spec.contentId`, and downloads return 404
  even after upgrading again. The same happens after going back to an older version.

  To repair such a document, first upgrade every node. Find its stored file, which is named
  `<namespace>/<path><name>.content-<uuid>` in the store's folder or bucket; if there are several, the newest is
  normally the last upload. Export the document's current YAML, add that UUID to it as `spec.contentId`, and add
  `spec.store`, `spec.path` and `spec.contentType` if they are gone. Then apply the whole document: labels and the size
  that the YAML leaves out are lost. The older version also dropped `spec.sha256`, which the repair doesn't restore
  unless you add it, as the SHA-256 of the stored file in lower-case hex. If the document still has content at its old
  location, the YAML doesn't change it: upload the stored file again instead.

  A document whose own name ends in `.content-` and a UUID, uploaded to a file or MinIO store before this change,
  can't be read. Before upgrading, download it and upload it again under another name. Renaming it isn't enough, as
  a renamed document loses sight of its content. In MinIO, a hand-written `spec.path` without a trailing `/` now means
  a folder, as it already did in a file store.

  File stores used to decode names, so `C++ notes.txt` was stored as `C   notes.txt`, and `a%20b.txt` as `a b.txt`.
  Such documents are still read there, but that file is never deleted when they are replaced or deleted, because
  another document may use it. The same goes for a document whose path starts with `/` or contains `./`.

  Some files in a store can be left unused: when the server restarts before a removal is due, when a removal fails
  (the log gives the document, store and path), when uploads of one document overlap, and when YAML that holds its
  content inline replaces stored content. An unused file has a name ending in `.content-<uuid>`, is older than an
  hour, and has a UUID that is in no Document's `spec.contentId`, in any namespace. Repair documents that an older
  version saved, as described above, before deleting such files. A document from before this change whose own name
  ends in `.content-<uuid>` looks like an unused file too, so handle those documents first, also as described above.

### Removed

- IAC no longer exposes LDAP-backed `User` or `Group` resources or supplies their aliases.
  These names remain valid [RoleBinding subjects](docs/iam/iac-access.md#scopes-and-rolebindings).
  IAM resolves group membership. Custom resources with either name use the database.

- The policy gateway (`bus-policy`), IAM's `/auth/*` paths, UUID session tokens and the trusted IAM queue.
  Use [IAM realms](docs/iam/index.md) over HTTP or the bus. There is no compatibility endpoint.
- The `x-chth-iam-auth-roles` header. Events and custom advice calls no longer carry group memberships.

- Custom resource advice rules can no longer reference the Drools `knative` global. Update rules
  that used it before upgrading.

### Fixed

- A server with more than 1,000 `ResourceSchema`s, or any other list it reads in full, no longer hangs or fails with a 500.
  It read such a list in pages of `query.limit.default` but never recognised the last page.
- A verb whose advice calls a URI or a Route no longer fails with a 500 when the service it calls uses the server before
  it replies. Chthonios held a database lock during the call, so both sides waited until the lock timed out. It now makes
  the call with no transaction open. Nothing rolls back the changes such a service makes if the verb then fails.
- Creating, updating and deleting resources is fast again on a server with many `ResourceSchema`s, custom kinds and
  `Aliases`. Each write used to load all of them from the database several times, and to compile the schema it checked.
  Requests now share what one of them loaded until a schema, kind or alias changes. Each of the three lists has a
  revision in the new `type_revision` table, which a change raises in its own transaction.
- A cache list index outside the list, and an attachment or document upload without its file, now return 400 instead
  of 500.
- `api-encryption` encrypts and decrypts with the AES algorithms it lists (`PBEWITHHMACSHA…ANDAES_…`). Every call that
  named one used to fail. The default algorithm and values already encrypted are unchanged.
- `pop`, `dequeue`, `first` and `last` on an empty cache list return an empty body instead of a 500.
- The `count` and `size` of an IAC list leave out resources on the page that the caller may not read.
- `ctl get KIND NAME` no longer looks up NAME as a kind as well, and `ctl apply -i yaml` reads text as YAML.
- Long Slack replies from `ctl` are split into sections Slack accepts, and resource text can no longer alter the message.
- `chth encrypt`, `decrypt` and `digest` with a `.json` or `.yaml` file use its content as JSON. They used Java's own
  text for it.
- Removing or evicting a missing cache key over the bus or the SDK returns an empty value instead of an error.
- The `Versions` SDK without an audience gets every replica's version. It used to get none.
- Sorting a resource list by an unknown field returns 400 instead of a database error.
- Removing a cache entry by key returns its value alone. It used to have the encoded key in front.
- JWT algorithms now use the key and signature they name. RS256, RS384, RS512, PS256, PS384, PS512,
  ES256, ES384, ES512 and HS512 were all signed with HS256. **Tokens issued under those names no
  longer verify and must be issued again.** HS256 and HS384 tokens are unaffected. Unknown algorithm
  names return HTTP 400 in place of a token signed with RSA, and so does a malformed token.
- IAC annotation and label previews respect `dryRun` and leave the stored resource unchanged.
- HTTP endpoints return HTTP 400 for a request body they cannot read and HTTP 415 for an unsupported
  content type, in place of HTTP 500.
- Issuing a content token through the JWT message API or SDK signs the supplied content. It used to
  sign the text `null`.

- A resource created, changed or deleted through IAC now takes effect on that instance before the request returns.
  Using a new CustomResourceDefinition straight away could fail with `Could not find Resource subclass or CRD` or a
  `NullPointerException`, and a new ResourceIndexPolicy could index with the version it replaced. Other instances
  still follow the event topic, and now check the database before rejecting a custom kind they don't know.
- Events for annotate, label, link, move and transform are sent once the change is committed, and not at all if it
  rolls back.
- Role bindings now apply to every level of nested namespaces. Creating a namespace whose parent also had
  a parent failed with an `UnsupportedOperationException` when IAC worked out its ancestors, so bindings
  above the immediate parent weren't inherited and authorised users were refused. Changing a namespace's
  parent now also applies to its descendants, namespaces created before the namespace cache has loaded no longer
  hide the stored ones, and a cycle of parents no longer overflows the stack.
- The `compose` profile uses the full OpenLDAP administrator bind DN. This fixes LDAP error 34
  from the IAM and LDAP adapter checks in Actuator health.
- Deleting a Document removes its content from the backing store using the stored document's
  store name and path.
- Encryption reads the default iteration count from `chthonios.service.encryption.default.iterations`
  (default `1`). Configuring the default passphrase independently now works.
- Chthonios `BadRequestException` responses use HTTP 400.

- A module built on its own against installed artifacts (`mvn -pl deployment-all spring-boot:run`)
  failed to resolve its dependencies, for two reasons:
  - Installed poms kept `${revision}${changelist}${sha1}` as their parent version. `flatten-maven-plugin`
    (`resolveCiFriendliesOnly`) now installs them with the resolved version.
  - The pom-packaged modules `bus`, `api` and `deployment` installed a jar in place of their `.pom`.
    `bus` bound the jar plugin's `default-jar` execution to `package`, which also ran it in pom-packaged
    modules.

- `DELETE /namespaces/<ns>` deleted the namespace's resources but then returned 404 and left the
  `Namespace` resource behind. It looked the `Namespace` up in `<ns>` rather than in the default
  namespace, where namespaces are stored. It now removes both and returns 200.
- The guard that stops the default namespace from being deleted never fired: it compared the
  normalised name with `default`, which normalises to the empty string.
- Deleting a CustomResourceDefinition with a schema answered 500, though the CRD was deleted: removing
  its ResourceSchema passed null selectors. The clean-up after it never ran, so the kind's ApiGroup and
  Aliases were left behind. That clean-up was broken too:
  - Removing the kind from its ApiGroup added the group's other kinds to the list it was iterating,
    which failed when the group had more than one kind and never dropped the deleted kind. The ApiGroup
    now loses the kind and is deleted when no kinds remain.
  - A CRD's Aliases were looked up as `<apiVersion>/<kind>` instead of by their name,
    `<apiVersion>-<kind>` with `.` and `/` as `-`, so deleting a CRD, or removing all its aliases on
    update, left them behind.
- Updating a CRD whose aliases include its own kind in another case (`widget` for `Widget`) answered 400
  ("alias already exists as a resource kind"). The check now ignores the CRD's own kind.
- A RoleBinding without a namespace authorised a Cryptograph subject by looking up the Cryptograph
  named after the bound Role instead of the subject. It worked only while both were named the same.
- `MimeUtils.getMimeType` knows RDF and data formats, which previously fell back to
  `application/octet-stream`: `.ttl` (`text/turtle`), `.nt`, `.nq`, `.trig`, `.n3`, `.jsonld`, `.rdf` and
  `.owl` (`application/rdf+xml`), and `.yaml`/`.yml` (`application/yaml`). Its `.jpg`/`.jpeg` and
  `.png` entries are `image/jpeg` and `image/png`, instead of `image/x-citrix-jpeg` and
  `image/image/x-png`.

- A refused or failed upload to a file or MinIO store no longer destroys or hides the existing document.
  Re-applying the YAML of a document that has content keeps that content: only an upload, or YAML that holds the
  content inline, changes it. If no content is found for the document, YAML can still point it to another location.
  A refused delete, for example of a document with a child that the user may not delete, no longer removes the
  document's content. Re-indexing no longer overwrites changes made while it runs. A YAML path or name can no longer
  reach another document's stored content.

### Security

- A dry run that would create a resource now needs a role that allows `create`, as dry-run updates already did. Before,
  it stored nothing, but told a caller without access which names exist. Servers without roles behave as before.
- Roles now hide what a caller may not list. A list's `count` and `continue` no longer include kinds hidden from the
  caller, and a namespace's list of a hidden kind is refused even when it is empty. Creating a child needs a role that
  allows `get` on its parent. A refusal says `create or update` instead of which one applied.
- `POST /namespaces/{namespace}/{kind}/{name}/get` and `/list` answer `400`. They published an event for anyone who may
  read. Use a `GET` request.
- The JWT key export labelled `PUBLIC KEY` contained the private key. If an RS, PS or ES export was
  given to anyone, treat that issuer's keys as exposed and change its passphrase.

- Role and RoleBinding changes now reach every instance. The operators that refresh the RBAC cache listened for the
  wrong API version, so other instances kept the old permissions, including deleted bindings, until they restarted.
- A request that arrived while role bindings were loading could be checked against only some of them.
- **Breaking:** A role binding now protects the descendants of its namespace. When a kind's only bindings were
  in a parent namespace, its child namespaces skipped the RBAC check, so anyone could read and change their
  resources. Grant access in the parent, or in the child, to callers who relied on this.
- RBAC matches namespace names case-insensitively, as resource lookups do. Requesting `My-Team` for a
  restricted `my-team` skipped the check.
- HTTP peer-message bindings require the `x-chth-cluster-passphrase` header and return HTTP 401
  for missing, invalid or duplicate credentials. Configure `chthonios.cluster.passphrase` on
  peers. For rolling rotation, deploy `old,new` everywhere, then `new,old`, then `new`.
  Clients send the first key and receivers accept any configured key. The binding consumes the
  credential before forwarding the message to Camel. Use HTTPS between hosts.
- The cache SDK's client-side Hazelcast member (`Cache.hazelcastInstance`) listened on every interface
  from port 5900 with Hazelcast's default discovery, so it could be reached from, and join, other
  members on the network. It is now private to the JVM: discovery is off and it listens only on
  loopback on an ephemeral port (`LoopbackHazelcast`).

### Upgrade notes

- For an existing development database, remove the old `iac-chthonios-org-v1-User` and
  `iac-chthonios-org-v1-Group` aliases and the two directory entries in the
  [RBAC ApiGroup](api-iac/src/main/resources/org/chthonios/iac/api-group/rbac.yaml).
  Startup only seeds a new database. Keep `User` and `Group` subjects in RoleBindings with
  `apiGroup: rbac.chthonios.org`. Missing or incorrect subject API groups no longer grant access.

**Breaking change for development databases.** IAM now installs one schema on an empty H2 or PostgreSQL
database. The old proof-of-concept migrations cannot be upgraded in place. Use a fresh IAM database or a new
standalone home. Back up any data you need before a reset.

Follow these steps in order for IAM and IAC.

1. **If you use Entra tokens, wait for stage 4 before upgrading.** This release removes the gateway that accepted
   them. Complete the [IAM first-start checks](docs/iam/set-up.md#before-others-can-reach-it) before starting any new
   instance. Set `chthonios.service.iam.base-url` on both services and the same `chthonios.service.iam.keys.passphrase`
   on all IAM instances. Check LDAP search bases and set `chthonios.adapter.ldap.active-directory=false` for
   OpenLDAP. Keep the development profiles private.
   `deployment-all` defaults to `standalone`.
2. [Register IAC's client](docs/iam/iac-access.md#configure-iac) in every trusted realm with IAM's audience
   and `iam:groups`. Set `chthonios.service.iac.client.id` and `chthonios.service.iac.client.secret` on every IAC
   instance. Both are required at startup.
3. If people need new tokens before the stage 4 sign-in page, set `chthonios.service.iam.password-for-token=everyone`
   in IAM. Check realm overrides too. The default, `service-accounts`, prevents people from exchanging passwords for tokens.
4. Check custom grants for IAC's audience and `iac:read` or `iac:write`. Keep `iac:write` for callers that change
   resources. Replacing a realm's grant list also replaces its defaults.
5. Enable Basic where you use it with `chthonios.service.iac.basic-auth=true` for IAC or
   `chthonios.service.cli.basic-auth=true` for the CLI. Check that the first trusted realm allows password
   exchange for those users.
6. Update [advice and event handlers](docs/iam/iac-access.md#events-and-custom-advice) that read roles.
   Look up groups only when needed and honour PAT limits. External advice gets an empty limit for restricted PATs.
7. Review RoleBindings naming parent directory groups before nested membership takes effect. Check
   `system:authenticated` too if you add trusted realms. Match [client subjects](docs/iam/iac-access.md#scopes-and-rolebindings)
   exactly, including capitals. IAC ignores memberships in `default` groups whose names contain `:`. Rename those
   groups, update RoleBindings and grants, and replace PATs limited to the old names.
8. **Upgrade IAC instances together.** An old instance refuses group-based access for an event written by a new
   one. New realm tokens fail on old instances and old sessions fail on new ones. IAM creates its schema at startup.
   An old instance also changes schemas, kinds and aliases without raising their revision, so a new one can check a
   write against the old list until the event arrives. Restart every IAC instance if you edit these rows with SQL.
9. **Sign in again.** Old sessions end at the upgrade. Issue new PATs after resetting IAM.
   The top-level `./chth login` still uses the removed UUID endpoint. Use the
   [credential file](docs/iam/operations.md#upgrade) with a realm token or PAT until stage 4.
10. **Configure the user directory before starting `deployment-all` outside the development profiles.** Supply
   `USER_CACHE_SECRET`, `USER_CACHE_SALT` and `USER_CACHE_ITERATIONS` through protected settings, the same on every
   replica; the bundle does not start without them. Also register a `user-directory`
   client in each realm with IAM's audience and `iam:directory`, and supply its secret as
   `USER_DIRECTORY_IAM_SECRET`. See [User directory](docs/messaging/users.md#in-deployment-all).
11. **Give the user directory its database outside the development profiles.** Linked accounts read
   `spring.datasource.user.*`, by default `jdbc:postgresql://127.0.0.1:5432/user` as `user_blue`; supply the password
   through protected settings. Run `db-schemas` (migration `V1.0.0.005`) or create the database yourself; its name
   `user` is reserved in PostgreSQL, so quote it in SQL (`CREATE DATABASE "user"`).
12. **Give notifications their database and clients outside the development profiles.** api-notify reads
   `spring.datasource.notify.*`, by default `jdbc:postgresql://127.0.0.1:5432/notify` as `notify_blue`; supply the
   password through protected settings. Run `db-schemas` (migration `V1.0.0.006`) or create the database yourself.
   Register the clients `user-notify` (the user directory's audience, `user:resolve`) and `notify-message`
   (api-message's audience, `message:send`) in every realm that sends notifications, and supply their secrets as
   `NOTIFY_USER_SECRET` and `NOTIFY_MESSAGE_SECRET`. Until then every notification is refused with 503. See
   [In deployment-all](docs/messaging/notify.md#in-deployment-all).
13. **Expect Entra providers to ask for the `profile` scope.** IAM now requests `openid profile` from a provider whose
   issuer is `https://login.microsoftonline.com/<tenant ID>/v2.0`, because Entra sends `oid` only with `profile`.
   People may see it at consent, and a tenant that restricts user consent may need an administrator to grant it. This
   also repairs providers with `groups-from=graph`, which refused every sign-in without `oid`. Other providers are
   still asked for `openid` alone. Existing links gain their object ID at the person's next sign-in.
   **Stop every old IAM replica before starting new ones, and back up IAM's database first.** Once a new replica
   records an object ID, an old replica refuses that user's sign-in, deletes their browser session and revokes their
   refresh tokens. This affects Entra providers whose groups do not come from Graph. Going back needs the backup;
   without it those users stay locked out. Sign-in references issued earlier keep working once every replica is
   upgraded.
14. **To offer Teams links, register a client with `iam:identities`** and IAM's audience in each realm that offers
   them. It can read the Entra object ID of anyone in the realm, so grant the scope only to services. Teams links also
   need the Entra provider to use `ldap.link=true`, and the Entra app to send the `employee_number` claim, or every
   sign-in through that provider is denied. See [Teams links](docs/messaging/teams.md#5-link-people-to-their-teams-accounts).

[Unreleased]: https://github.com/craigparra/chthonios/commits/HEAD
