# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/2.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

Support for a kind defined in more than one API group, such as `Statement` in
`context.chthonios.org/v1` and `rdf.chthonios.org/v1`.

### Added

- Optional `apiVersion` query parameter on `GET /kinds/{kind}` and `GET /kinds/{kind}/{name}`,
  also read from the `IAC_API_VERSION` header, to limit cross-namespace lists to one API version.
- `apiVersion` overloads of `listKindredResources` and `listKindredResourcesWithName` in the
  `Resources` SDK client, `ResourceService`, `ResourceRepository` and the bus `list-kind` and
  `list-kind-with-name` routes.
- Optional `spec.apiVersion` on `ResourceIndexPolicy`, defaulting to `iac.chthonios.org/v1`. A policy
  can use the long-form name `<apiVersion-with-dashes>-<kind>`, for example
  `rdf-chthonios-org-v1-Statement`, to index a kind in a specific API version.
- `ResourceRegistry.getApiVersions(kind)`, returning every API version that defines a kind.
- `KindInSeveralApiGroupsTests` covering apply, list, indexing and role bindings for a kind in two
  API groups.

### Changed

- Index policies are resolved by API version and kind: the qualified policy first, then a bare-kind
  policy with no `spec.apiVersion`, which still applies to the kind in any API version.
- Reindexing a `ResourceIndexPolicy` targets the policy's own `spec.apiVersion` and kind instead of
  resolving the API version from the policy name.
- Updating a `ResourceIndexPolicy` drops the previous version's cache keys and columns before adding
  the new one, so a changed `spec.apiVersion` or item list takes effect.
- `ResourceRegistry.confirmVerbSupported` accepts the caller's API version and only resolves it from
  the kind when none is given. `ResourceService` passes the request's API version through.
- `AggregatingResourceRepository` routes by kind name only, without resolving the kind's API version.

### Removed

- **Breaking:** The `knative` global is no longer set on the Drools session in
  `CustomResourceAdviceController`. Advice rules that reference `knative` must be updated.

### Fixed

- A Role whose rules name a kind defined in more than one API group is no longer rejected as
  referencing a kind that does not exist, so RoleBindings to it can be created. Role validation now
  checks each rule's kind and verbs in the rule's own `apiGroups`.
- A Role rule whose `apiGroups` don't define the kind, such as `apiGroups: ["foo.org"]` with
  `resources: ["Route"]`, is rejected instead of being validated against the kind's default API group.
- Getting, listing, patching, deleting or executing a resource whose kind is defined in more than
  one API group no longer fails when the request carries an API version.
- Index columns for namespaced and cross-namespace queries come from the policy for the resource's
  API version, not from whichever policy matches the bare kind.
- Executing `reindex` on an unknown `ResourceIndexPolicy` returns a bad request error instead of a
  null pointer exception.

[Unreleased]: https://github.com/craigparra/chthonios/commits/HEAD
