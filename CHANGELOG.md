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
- `direct` Spring profile for `deployment-all`, in `application-direct.properties`, mapping every JMS
  queue to an in-VM `direct:` endpoint (`seda:` for the one-way cache recycle queue). Topics stay on
  JMS, as they reach every replica.

### Changed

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

- The secure IAM queue URI reads `chthonios.service.iam.queue.secure.uri` instead of sharing
  `chthonios.service.iam.queue.trusted.uri` with the trusted queue, so overriding one no longer points
  both IAM routes at the same queue.

[Unreleased]: https://github.com/craigparra/chthonios/commits/HEAD
