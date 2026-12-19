# Design

Chthonios is a set of Java modules. Each service module is a Spring Boot application, a Camel route and a library at
the same time. This page describes how a module is put together, how modules call each other, and how the same
modules run as one process or several.

- [Spring and Camel](#spring-and-camel)
- [The shape of a module](#the-shape-of-a-module)
- [How a call travels](#how-a-call-travels)
- [Composing an application](#composing-an-application)
- [One application, four deployments](#one-application-four-deployments)
- [Identity](#identity)
- [Other fixed choices](#other-fixed-choices)

## Spring and Camel

Spring Boot supplies the beans, configuration, HTTP controllers and security. Apache Camel supplies the routes.
They meet in one class. `AbstractProcessor` extends Camel's `RouteBuilder`, implements Camel's `Processor` and is
a Spring component, so a service's route class is all three.

This is the cache service's, shortened.

```java
@Component(value = CACHE_ROUTES)
public class CacheRoutes extends AbstractProcessor {

    @Value(CACHE_QUEUE_URI) private String uri;
    private CacheService cacheService;              // injected by Spring

    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .process(EXCEPTION_PROCESSOR)
                .continued(true);

        from(uri)
                .process(CORRELATION_PROCESSOR)
                .process(this);                     // the route calls its own class
    }

    @Override
    public void process(Exchange exchange) throws Exception {
        switch ((String) exchange.getMessage().getHeader(CACHE_OPERATION)) {
            case CACHE_OPERATION_PUT:
                cacheService.put(/* values from the headers and body */);
                break;
            // one case per operation
        }
    }
}
```

The route has one address. The `x-chth-cache-operation` header selects the method.

Some routes are not written in Java. IAC loads Camel routes, Drools rules and expressions from its database while it
runs. See [Integration as Code](iac/index.md).

## The shape of a module

Most service modules use the same packages. In `api-cache`:

| Package | Class | Does |
| --- | --- | --- |
| `api` | `CacheApi` | Answers HTTP requests |
| `bus` | `CacheRoutes` | Answers messages |
| `service` | `CacheService` | Does the work. Both of the above call it. |
| `sdk` | `Cache` | Is what other modules inject to call the service |
| `conf` | `HazelcastConf`, `HazelcastEmbeddedConf` | Chooses a remote or embedded store by profile |
| (root) | `Application` | Starts the module on its own |

Modules with their own data types add a `model` package. Types shared between modules are in `core`.

The prefix says what kind of module it is.

| Prefix | Kind |
| --- | --- |
| `core*` | Base classes, shared types, test fixtures |
| `api-*` | Services with an HTTP API |
| `bus-*` | Adapters to other systems: LDAP, SMTP, HTTP, CloudEvents |
| `spi-*` | Contracts, and the providers that implement them |
| `deployment*` | Applications assembled from the others |

[Modules](modules.md) lists them all.

## How a call travels

```text
caller ──> Cache (SDK) ──> Camel URI ──> CacheRoutes ──> CacheService
                           from config
```

1. The caller injects an SDK class, such as `Cache`, and calls a method on it.
2. The SDK writes the body as JSON. Everything else, including the operation, goes in string headers that start
   with `x-chth-`.
3. The SDK sends the message to the Camel URI in its configuration, for example
   `jms:queue:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1` or `direct:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1`.
4. The route listening at that address runs the operation and replies.
5. The SDK returns a `RemoteExchange<T>` holding the reply's headers and body.

The sending and listening addresses are separate settings. For the cache they are
`chthonios.service.cache.queue.uri.sdk` and `chthonios.service.cache.queue.uri`. The calling code never names a
transport.

`x-chth-correlation-id` identifies a request and is passed from one call to the next. `CorrelationProcessor` creates
one when it is missing.

A failed route still replies. It puts the exception's class, message and stack trace in `x-chth-exception`,
`x-chth-exception-message` and `x-chth-exception-trace`, and the SDK throws a `RemoteException` built from them.
Anyone who can read a reply queue can read those traces.

Events use topics in place of queues, and every subscriber gets its own copy.

## Composing an application

Each `api-*` and `bus-*` module builds two jars.

- `api-cache-<version>.jar` is a library. It leaves out the module's `application.properties`.
- `api-cache-<version>-exec.jar` starts the module on its own.

An application is a Maven module that depends on the libraries it wants and has a Spring Boot `Application` class that
scans their packages. `deployment-all` is the one in this repository. It scans `org.chthonios`, so every module on its
class path starts. To leave a service out, leave out the dependency.

An application that only *calls* a service scans that service's `sdk` package and not its `bus` package. `api-iac`
does this with the cache and the data store.

Message providers and user directories are `spi-*` modules. They register through Spring Boot's auto-configuration, so
adding the dependency and its settings installs them. No scan is needed.

## One application, four deployments

This example is a small application called `reports`. It reads a report from the cache and mails it. The class below
is the same in all four deployments.

```java
package org.example.reports;

@Component
public class ReportSender {

    private static final TypeReference<String> TEXT = new TypeReference<>() {};

    private final Cache cache;
    private final MailAdapters mail;

    public ReportSender(Cache cache, MailAdapters mail) {
        this.cache = cache;
        this.mail = mail;
    }

    public String send(String id, String to) throws Exception {
        String report = cache.get("reports", "passphrase", "salt", "1", id, TEXT).getBody();
        return mail.send("corporate", report, Map.of(
                "x-chth-message-to", to,
                "x-chth-message-mail-subject", "Report " + id)).getBody().status();
    }
}
```

`corporate` is a mail adapter declared in settings. [bus-mail](messaging/mail.md) covers the rest of its options. The
declaration goes wherever `bus-mail` runs.

```properties
chthonios.adapter.mail.adapters.corporate.host=smtp.example.org
chthonios.adapter.mail.adapters.corporate.from=reports@example.org
```

| | Processes | Requests | Topics | Needs |
| --- | --- | --- | --- | --- |
| [1. Everything in one JVM](#1-everything-in-one-jvm) | 1 | `direct:` | `disruptor:` | Nothing else |
| [2. One JVM, outside infrastructure](#2-one-jvm-outside-infrastructure) | 1 or more copies | `jms:` | `jms:` | Artemis, Hazelcast, ZooKeeper |
| [3. Mail moved out](#3-mail-moved-out) | 2 | `jms:` | `jms:` | The same |
| [4. A process per service](#4-a-process-per-service) | 3 | `jms:` | `jms:` | The same |

A module brings its own needs. Adding `api-iam` to any of these adds a database, and `bus-ldap` adds a directory.

### 1. Everything in one JVM

```text
┌──────────────── one JVM ────────────────┐
│ reports ──direct:──> api-cache          │
│    │                 (and its Hazelcast)│
│    └─────direct:───> bus-mail ──────────┼──> SMTP server
└─────────────────────────────────────────┘
```

The application depends on `api-cache`, `bus-mail` and `camel-disruptor-starter`, and scans `org.chthonios` as well as
its own package.

```properties
spring.profiles.active=standalone
chthonios.service.cache.api.path=cache
chthonios.service.encryption.api.path=encryption
chthonios.service.cache.queue.uri=direct:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1
chthonios.service.cache.queue.uri.sdk=direct:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1
```

`api-cache` brings `api-encryption` with it, and modules answer at `/` by default. Modules that share a server each need
a path, as above. `deployment-all` sets them in its `application.properties`.

Every other address needs the same treatment. `deployment-all` has the full list in
[`application-standalone.properties`](../deployment-all/src/main/resources/application-standalone.properties). Library
jars leave settings files out, so copy that file into your own application. It also contains published development
credentials. Replace them on any server that others can reach.

In this profile:

- There must be **one instance only**. A second one has its own queues, topics and schedules, and the two do not see
  each other's events.
- A request has no timeout. It runs on the caller's thread until it finishes.
- Messages are passed by reference. If a route changes a header, the caller sees the change.
- A topic publisher waits when the topic's buffer is full.
- Leader election is off.

`in-memory` is the same arrangement with nothing kept after the JVM stops.

### 2. One JVM, outside infrastructure

```text
┌─────── one JVM, or several copies ──────┐
│ reports      api-cache      bus-mail ───┼──> SMTP server
└────┼─────────────┼─────────────┼────────┘
     └────jms:─────┴─────jms:────┘
                Artemis          Hazelcast   ZooKeeper
```

The modules and the scan are the same as in the first deployment. The settings differ.

```properties
spring.profiles.active=amq
chthonios.service.cache.api.path=cache
chthonios.service.encryption.api.path=encryption
spring.artemis.broker-url=tcp://broker.internal:61616
spring.artemis.user=${BROKER_USER}
spring.artemis.password=${BROKER_PASSWORD}
camel.component.hazelcast.cluster.name=hazelcast
camel.component.hazelcast.cluster.address.1=hazelcast.internal:5701
camel.component.zookeeper.cluster.service.nodes=zookeeper.internal:2181
camel.component.zookeeper.cluster.service.base-path=/camel/cluster
camel.component.master.enabled=true
```

Calls between modules go to the broker and back, even inside one process. With several copies, whichever copy takes the
message answers it. ZooKeeper elects the copy that runs scheduled jobs.

Where the broker does not allow temporary queues, use the `amq-exclusive-reply-to` profile. It needs a
`chthonios.service.replyto.suffix` that is different in every instance.

### 3. Mail moved out

```text
┌────────── JVM ──────────┐          ┌── JVM ───┐
│ reports      api-cache  │          │ bus-mail ┼──> SMTP server
└────┼─────────────┼──────┘          └────┼─────┘
     └────jms:─────┴──────────jms:────────┘
                        Artemis
```

Remove the `bus-mail` dependency and the `corporate` adapter settings from the application. Start `bus-mail` from its
own executable, with the adapter settings and the same broker. Supply the broker's user and password the same way.

```sh
java -jar bus-mail-<version>-exec.jar \
  --spring.profiles.active=amq \
  --spring.artemis.broker-url=tcp://broker.internal:61616 \
  --chthonios.adapter.mail.adapters.corporate.host=smtp.example.org \
  --chthonios.adapter.mail.adapters.corporate.from=reports@example.org
```

Only this process needs to reach the SMTP server or hold its credentials.

### 4. A process per service

```text
┌── JVM ──┐      ┌─── JVM ───┐      ┌── JVM ───┐
│ reports │      │ api-cache │      │ bus-mail ┼──> SMTP server
└────┼────┘      └────┼──────┘      └────┼─────┘
     └─────jms:───────┴───────jms:───────┘
                   Artemis
```

`reports` still depends on `api-cache` for its SDK, but scans only `org.chthonios.cache.sdk` and the `core` packages.

```java
@SpringBootApplication
@ComponentScan({
        "org.example.reports",
        "org.chthonios.cache.sdk",
        "org.chthonios.core.api",
        "org.chthonios.core.bus",
        "org.chthonios.core.conf.jackson",
        "org.chthonios.core.sdk"
})
public class ReportsApplication {
    public static void main(String[] args) {
        SpringApplication.run(ReportsApplication.class, args);
    }
}
```

`api-cache` and `bus-mail` run from their own `-exec.jar` files. All three use the `amq` profile and the same broker.
Only `api-cache` needs Hazelcast and ZooKeeper.

## Identity

IAM holds realms. A realm has its own issuer, users, groups, grants, clients and signing keys, and issues OAuth
tokens. It signs with its own RSA or elliptic curve keys, which are stored encrypted in IAM's database. The JWT service
is a separate tool and does not sign for realms.

Each service checks the tokens it is given. There is no gateway in front.

- A JWT is checked locally with the realm's public keys.
- A personal access token is opaque, so the service asks IAM about it.
- Access tokens carry audiences and scopes, and no groups. A service that needs groups looks them up through IAM.
- Access tokens are not stored and **cannot be revoked**. They last 30 minutes by default. Personal access tokens can be
  revoked.

A message sent to IAM over the bus becomes an in-memory request and passes through the same security chain and
controllers as HTTP.

The bill of materials, cache, data store, encryption and JWT services do not ask for a token. Limit who can reach them
over the network and the broker.

See [IAM realms](iam/index.md) and [Service authentication](iam/iac-access.md).

## Other fixed choices

- **Java and Maven.** The whole repository builds together at one version.
- **Flyway** owns every database schema. `db-schemas` creates the PostgreSQL databases and roles, and each service
  migrates its own database when it starts. The embedded profiles use H2.
- **Leader election** uses Camel's `master:` component with ZooKeeper. Scheduled jobs and some IAC operators run on the
  elected instance.
- **Cached values are encrypted.** The caller supplies a passphrase, salt and iteration count with each request, as the
  example above does.
