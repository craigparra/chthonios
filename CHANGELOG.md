# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/2.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

JMS request/reply settings are moved into Spring profiles, so a deployment chooses how services reach
each other: temporary reply queues, exclusive reply queues, or in-VM endpoints for the all-in-one
deployment.

### Added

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
- `ResourcePrimer` in `api-iac` primes an empty IAC database on startup. If there is no global
  `chthonios` Cryptograph, it creates one whose key is `chthonios.passphrase` (environment
  `CHTHONIOS_PASSPHRASE`), then loads the core resources from `org/chthonios/iac/<kind>/*.yaml`: API
  groups, resource schemas, namespaces, aliases, resource log policies and resource index policies, in
  that order and alphabetically within a kind. Without a configured passphrase it generates one from four
  datastore mnemonics and logs it once. If the Cryptograph exists, the primer does nothing.

### Changed

- The default document store's maximum upload size is read from
  `chthonios.service.iac.document.stores.default.max.size` (default 50000 bytes). It was fixed at 50000,
  and the property was ignored. `application-default.properties` in `api-iac` sets it to 20000000
  (20 MB).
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
  - `chthonios.gateway.policy.queue.uri.fwd.iac` is added for the IAC forward to the policy gateway.
  - `chthonios.gateway.policy.queue.uri.fwd.iam` is added for the IAM forward to the policy gateway,
    which used the gateway's consumer URI.

### Fixed

- A RoleBinding without a namespace authorised a Cryptograph subject by looking up the Cryptograph
  named after the bound Role instead of the subject. It worked only while both were named the same.
- `MimeUtils.getMimeType` knows RDF and data formats, which previously fell back to
  `application/octet-stream`: `.ttl` (`text/turtle`), `.nt`, `.nq`, `.trig`, `.n3`, `.jsonld`, `.rdf` and
  `.owl` (`application/rdf+xml`), and `.yaml`/`.yml` (`application/yaml`). Its `.jpg`/`.jpeg` and
  `.png` entries are `image/jpeg` and `image/png`, instead of `image/x-citrix-jpeg` and
  `image/image/x-png`.

- The secure IAM queue URI reads `chthonios.service.iam.queue.secure.uri` instead of sharing
  `chthonios.service.iam.queue.trusted.uri` with the trusted queue, so overriding one no longer points
  both IAM routes at the same queue.

[Unreleased]: https://github.com/craigparra/chthonios/commits/HEAD
