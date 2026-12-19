# Run the messaging services

How to use four transports in one process, or run each service as its own.

## Use four transports at once

For the private development bundle, build `deployment-all` with its dependencies and run its `-exec.jar` with the
default standalone profile. No destination is enabled at startup. Keep the listener on loopback. Combine the
[mail](mail.md), [Slack](slack.md), [Telstra](sms.md) and [inbox](inbox.md#send-to-the-inbox-from-the-gateway)
examples into **one** `chthonios.service.message.transports` map. Keep the accompanying adapter settings, sender
registration and [inbox grants](inbox.md#identity-and-grants). Include a reader grant for Alice on IAM as well.
Explicit selection works without a default transport.

For example, send one literal text body to `POST /message/send` with the
gateway bearer and these headers. Each transport gets its own destination
list. This example submits real deliveries when pointed at live adapters.

```http
Content-Type: text/plain
x-chth-message-transports: mail,im,sms,inbox
x-chth-message-mail-to: ops@example.org
x-chth-message-im-providers: engineering,corporate
x-chth-message-im-to: C01234
x-chth-message-sms-to: 0491570006
x-chth-message-inbox-to: user:Alice
```

Expect five results in selection order. Check each outcome. A successful
inbox UUID remains valid even when Slack refuses or a Telstra reply is lost.
Use Alice's own reader bearer to [resume her stream](inbox.md#streaming-and-recovery).
A validation error in the last branch stops the entire request before dispatch.

## Run separate processes

Build `bus-http`, `bus-mail` and `api-inbox` and run each service's
`-exec.jar` with its own configuration file and listener. Run the gateway
with `org.chthonios.message.Application` as the main class. Use a runtime
classpath built from the plain `api-message` JAR, the four provider JARs
and their transitive runtime dependencies, including the transports.
The gateway executable alone has no providers. Keep backend credentials on
the adapters, the native sender secret on the gateway and the cursor key and
database credentials on the inbox.

Supply the gateway settings explicitly when launching the plain JAR
with its plugins. For instance, put these defaults in the gateway's
external configuration alongside its provider settings. Set a distinct
listener port and reply suffix for each process.

```properties
server.port=8081
camel.main.name=camel-context
camel.main.run-controller=true
chthonios.service.name.message=service-message
chthonios.service.health.category=MESSAGE
chthonios.service.versions.audience=https://service-message-v1.dev.chthonios.org
chthonios.service.replyto.suffix=message.1
logging.level.org.apache.activemq.audit=OFF
```

Set `spring.profiles.active=amq` and point `spring.artemis.broker-url` at
the same protected broker on each service, IAM and the calling SDK. For
exclusive replies select `amq-exclusive-reply-to` instead and assign a
unique `chthonios.service.replyto.suffix` to each process. Set
`chthonios.service.iam.base-url` consistently with the issuer on each
service that verifies tokens.

For cluster HTTP use the `http` profile with the same platform broker
for topics. The following settings show the caller and gateway peer
addresses. The shared HTTP root here points at the HTTP adapter. Override
the mail client for each named mail adapter in use. Supply the cluster
key at every participating peer and configure the IAM URL on the inbox too.

```properties
spring.profiles.active=http
chthonios.cluster.passphrase=${CLUSTER_KEY}
chthonios.service.iam.base-url=https://identity.example.org/iam
chthonios.service.iam.http.url=https://identity.example.org/iam
chthonios.service.message.http.url=https://gateway.example.org/message
chthonios.service.inbox.http.url=https://notifications.example.org/inbox
chthonios.service.http.url=https://bridge.example.org
chthonios.adapter.mail.clients.corporate.sdk-uri=https://mail.example.org/mail/exchange/mail
chthonios.adapter.mail.clients.internal.sdk-uri=https://mail.example.org/mail/exchange/mail
```

## Test it locally

From the reactor root, build the artifacts first. Then exercise both JMS
reply styles and authenticated HTTP with separate processes and disposable
loopback SMTP, HTTP and HTTPS servers. The test uses synthetic IAM and adapter
credentials and a temporary broker.

```sh
mvn -pl deployment-all -am package -DskipTests
mvn -pl deployment-all -am test -Dmessaging.packaged=true \
  -Dtest=MessagingProcessesTest -Dsurefire.failIfNoSpecifiedTests=false
```
