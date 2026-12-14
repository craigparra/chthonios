# Stage 5 — Service identities and delegated operations

Design for review · 14 December 2026 · Baseline `1d020a3`

This extends [IAM realms and OAuth](2026-12-13-iam-realms-oauth-design.md) and depends on
[Stage 4 audience isolation and application registration](2026-12-14-iam-interactive-login-design.md).
It describes a later release. Interactive login works with delegation entirely disabled.

## Two reasons to call Compute

Context inventories VMs on a schedule. Compute authorises the Context service using that service's
own grants and RoleBindings. A person using Context asks to restart one VM. Compute authorises
that person and can see which service acted for them. The first operation can run without any
user session. The second needs evidence of the user's authority.

The two applications share IAM and may share Artemis. They run independent resource packs,
pods, routes, release cycles and databases. Compute alone knows which VM rules apply. IAM
controls who may exchange credentials. A service cannot acquire the right to restart a VM
merely because it knows a username, a queue address or a cluster passphrase.

## Approaches

| Choice | Consequence | Decision |
| --- | --- | --- |
| Only service credentials | Simple unattended work, loses the user's downstream access limits | Keep for explicitly service-owned work |
| Forward the incoming credential | Fails across distinct audiences and obscures which service made the call | Exchange verified evidence for a target-specific credential |
| Allow only one hop | Cannot preserve the caller through Compute, Networking and DNS | Permit explicit chains with bounded depth |
| Trust all cluster peers | One registration implicitly reaches unrelated resource packs | Deny every delegation relationship until granted |
| Maintain matching trust lists in every service | Duplicates configuration and coordinates multiple releases | IAM manages delegation policy. Each target keeps local RBAC |
| One execution mode for every workflow | Either logout breaks reconciliation or every job outlives user authority | The controller declares the mode for each operation |

The decisions below describe required behaviour. **Proposed details** identify engineering choices
to make the contract concrete. There is no general workflow engine or cross-realm federation here.
Context, Compute, Networking and DNS illustrate the contracts. Deliver shared IAM, SDK and IAC
support and representative test controllers. Actual VM, network and DNS provisioning packs have
their own lifecycles and are outside this release.

## Administrative model

Assign a separate confidential IAM client to each acting service in each realm. Replicas share
one logical identity. Keep credentials in the deployment secret store. Give machine callers
explicit target grants for their own work. Give delegating clients a separate list of permitted
target applications and maximum scopes. Neither permission implies the other. Group lookup
permission, browser registration and device approval confer no delegation privileges.

**Proposed details.** Extend existing file and database client registrations with outgoing
relationships. Use the existing realm administration boundary for DB changes. Reject conflicting
registrations rather than adding their permissions together. Validate references, scopes, depth
and application ownership. Audit every policy change. The following is illustrative configuration
for one realm. Secrets and ordinary service grants are omitted.

```yaml
delegation:
  max-depth: 3
clients:
  - id: iac-context
    delegation:
      compute: ["iac:read", "iac:write"]
      networking: ["iac:read"]
  - id: iac-compute
    delegation:
      networking: ["iac:read", "iac:write"]
  - id: iac-networking
    delegation:
      dns: ["iac:read"]
```

Each entry authorises one immediate relationship. An application can take a permitted indirect
path through other services performing their own authorised operations. A missing direct entry
does not veto every indirect path. Review the reachable chains, especially services that accept
user-selected targets or actions. No entry permits a generic proxy. Restrict the operation,
resource and target in controller code. Scope limits cannot express a namespace or a particular VM.

### User approval and downstream targets

**Proposed details.** Keep the Stage 4 consent exemption for administrator-trusted first-party
IAC clients. For these, the administrator's delegation policy and the user's existing target
rights bound the operation. No new prompt appears at each hop. A device flow always needs
explicit approval. For clients requiring consent, disclose the downstream applications and
maximum scopes during approval and save the approved targets separately. No multi-target
bearer is issued. Require a fresh approval before expanding the set. A job needing an
unapproved target pauses or fails. A service cannot grant consent for the user. A consent
record never substitutes for a current grant or an authorised service relationship.

Stage 4 browser navigation remains read-only. A delegated browser read can resolve a live
application session. A delegated VM restart or provisioning submission must arrive through an
explicitly authenticated write, for example a CLI command with a user access token. No GET,
redirect, cookie alone or approval of a device code performs a mutation. A future browser
management UI would need an explicit protected submission flow. It is outside these stages.
Cap browser reads at `iac:read` for the whole chain, including when a user's write grant
implies permission to read. Apply the same restriction to downstream actions triggered by reads.

**Shared audiences have consequences.** A bearer accepted by both applications cannot prove
which one received it. **Proposed detail.** Require a distinct registered audience at each
participating application for verified delegation. Refuse ambiguous sources or targets. Applications
that deliberately share an audience can still use Stage 4 SSO and service credentials within that
common scope boundary. Assign distinct audiences before enabling application-specific delegation.

## Exchange and enforcement

```text
User → Context → Compute → Networking → DNS
         hop 1      hop 2      hop 3
```

Every arrow between services requires its own IAM decision. The original login consumes no hop.
The default maximum is three service hops, configurable per realm. Context calls IAM on hop one.
Compute authenticates as itself on hop two. Networking does so on hop three. DNS cannot continue
at the default limit. A direct Context to Networking read remains capped at read.

1. Authorise the initiating action on the source resource. The controller chooses service or
   delegated execution using trusted configuration. The caller cannot force the more powerful mode.
2. **Service execution.** Obtain an ordinary client-credentials token for the target and minimum
   requested scope. Compute checks the service subject, for example `client:iac-context` in
   `default`. A human initiator may be recorded for audit only. No user groups are inherited.
3. **Delegated execution.** Authenticate the service to its realm's token endpoint. Supply verified
   user evidence, one explicit `resource` target and explicit scopes. For a browser request IAM
   resolves the application's live session reference using the authenticated machine binding.
   For a user access token verify issuer, signature, expiry, type and intended source application.
   On later hops require the previous delegated token to have been issued to the current service's
   own application audience. Never forward the upstream credential to the next resource server.
4. IAM derives the subject and actor from verified data, checks the current relationship, user,
   admission and depth, then intersects the requested scopes with the incoming scope ceiling,
   current target grants of the user, permitted client scope ceiling and this relationship's cap.
   Keep delegated client caps independent of service-owned grants. Preserve original restrictions.
   **Proposed detail.** Refuse the whole request if any requested privilege would be lost.
   Require an explicit compatible scope at every hop. Never translate read into write.
5. IAM issues a realm-signed, single-target, short-lived access token. Record the original
   user as `sub`, the exchanging client as `azp`, and the current service as `act.sub`.
   Nest earlier actors under `act.act` using [OAuth token exchange](https://www.rfc-editor.org/rfc/rfc8693.html).
   Earlier actors are audit history. Their privileges cannot authorise a later action.
6. The next service verifies the token and applies its own scope, namespace, verb, resource,
   user and current group rules. It never treats an actor or originating username as an additional
   RBAC subject. Preserve realm qualification and the existing ban on actor credentials for
   IAM administration and personal token management.

**Proposed details.** Start with a 10-second delegated lifetime capped by the remaining evidence
lifetime. No refresh token. Do not reset the expiry at each hop. Refuse expired or malformed
chains, cycles and a fourth exchange at the default depth. Track a verified originating grant
reference in IAM for downstream revalidation. Check revocation and current source eligibility
on exchange. Keep historical actor claims informational. Never take the chain or its depth
from caller headers. If no reliable origin survives, stop and require renewed authority.

Accept realm user access tokens and live application sessions as initial evidence. Exclude PATs,
raw passwords, Cryptographs, provider tokens, client-only tokens and legacy username exchanges
from this initial delegated flow. PATs retain their existing direct uses and group limits.
Restrict issuance to eligible user grants with a verifiable origin. A JWT alone cannot prove
that a browser session is still active. Distinguish session-backed grants from independent CLI
grants. A session-derived internal JWT must retain the originating session binding.

### Existing username exchange

Stage 3's `ActForUser` accepts a named username from an explicitly trusted `acts-for-users`
client and issues a ten-second token with an actor. That is a separate privileged operation.
It supplies no evidence that a person initiated this request. Keep it disabled for ordinary
IAC clients. Do not let it start, extend or recover a delegation chain. **Proposed detail.**
Distinguish verified exchange grants by an IAM-issued origin record and token classification.
Reject clients configured for both modes. Audit and remove unnecessary legacy privileges before
enabling delegation. A legacy client that can act directly for any user remains a separate
high-trust exception regardless of the new policy.

Use the existing HTTP token endpoint and matching IAM bus operation with identical decisions
and OAuth errors. Keep browser session resolution on the authenticated first-party interface.
Use configured producers and ordinary authenticated target routes. A privileged queue, event
or caller-supplied identity header never substitutes for an exchange. Preserve the actor chain
through verified authentication details and trusted audit events. Never serialize bearer
credentials, browser handles, passphrases or refresh tokens into work items or event history.

## What happens twenty minutes after submission?

A user runs a provisioning command in Context and signs out while Compute is waiting for
capacity. Closing the browser that approved the CLI does not revoke the CLI grant. Running
`chth logout` for that context revokes its refresh family. **Proposed detail.** Treat revocation
of that family as the end of its authority for new exchanges and delegated work, even while
a previously issued access token could still pass local checks.

| Event | Delegated operation | Service-owned reconciliation |
| --- | --- | --- |
| Submission | Check the user's initiating rights and downstream delegation | Check the user's right to submit this specific intent and the service's authority to execute it |
| Next protected step | Obtain fresh evidence and recheck policy and target RBAC | Get fresh machine credentials and apply the service's current RBAC |
| Originating CLI grant revoked or browser session ended | No further exchanges backed by that grant. Pause for renewed authority or terminate | Continue only the authorised, recorded work |
| A grant or role is withdrawn | Subsequent decisions use current rights subject to cache lifetimes | Loss of the service's rights stops the affected step |
| IAM or membership source unavailable | Pause or fail. Never switch to service credentials | Retry safely where policy allows. Never bypass checks |
| Work already committed | Report partial progress. Apply the controller's recovery policy | Reconcile idempotently and keep the initiator in the audit record |

**Proposed details.** Persist a job ID, realm, initiating subject, operation, affected resources,
approved parameters or immutable intent version, execution mode and correlation ID in the owning
service's database. Bind retries to that intent. A changed request needs a new decision. For
delegated jobs persist only a non-secret reference to an IAM authorisation tied to the original
grant, service, job and limits. Revalidate it with machine authentication at each protected step.
Background checks never extend the user's idle deadline. Renew from the live origin through
the authorised chain, never from an expired downstream token. If no renewable origin exists,
pause for a new user approval. Recheck the original submitter and intent before resuming.

An already issued short JWT may remain usable until expiry. A queued action must check authority
again before performing a new protected step. Revocation cannot undo a completed VM operation.
Retries must handle timeouts after a successful side effect without creating duplicate VMs.
Recovery or cleanup needing machine authority must be declared separately. Never silently
promote denied delegated work. Existing event identity metadata is useful for audit, insufficient
for fresh authority. Logging out of a browser leaves independently approved CLI work governed by
its own grant.

**Proposed detail.** On a delayed delegated step, re-enter the original controller with the
recorded intent. Context checks that the initiator can still submit it. Each participating
controller then checks its current local rules as it obtains and forwards fresh authority.
If Context withdrew permission after Compute accepted the job, Compute cannot start a later
delegated step using an old event. Pause if a required service cannot revalidate. This adds
round trips and dependency on upstream availability. Ordinary service reconciliation avoids
that dependency by taking responsibility for the accepted intent. Test both paths with an
upstream RoleBinding removed between steps.

## Operations and acceptance

- Record realm, initiating subject, current service, actor chain, source, target, operation,
  decision, scopes, job ID, correlation ID and token ID where applicable. Record denials too.
  Protect audit access and redact credentials. Distinguish the executing principal from the human
  initiator in service-owned work.
- Each hop adds an IAM round trip, a signing operation and a target check. Measure latency,
  remaining token lifetime, timeouts, depth refusals, replay and denied renewals. Size SQL pools
  for this load. Use bounded retries. Do not cache authority across users, targets or jobs.
- Deploy consumer validation and audit support before enabling issuance. Configure distinct
  service identities and targets, then allow one relationship at a time. Removing a relationship
  blocks new exchanges once the policy is active. Drain outstanding short tokens, review queued
  work and account for group caches. A restart applies file policy changes on each replica.
- Verify Context inventory succeeds with machine rights alone. A user denied VM restart must
  stay denied even when Context itself can restart VMs. Check the inverse independently.
- Test the three-hop example on HTTP and Artemis. Verify exact actor order, scope reduction,
  realm isolation, missing links, wrong audiences, expired evidence, shared targets, missing
  user grants, cycles, malformed claims, forged headers, fourth hop and configuration changes.
  Confirm both explicit username exchange and PATs cannot bootstrap a verified chain.
- Exercise logout, idle expiry, role loss, policy withdrawal, duplicate delivery, IAM failure,
  retry after restart and partial completion in both modes. Verify absence of credentials from
  application databases, logs and event payloads outside the protected IAM state.

The builder owns the precise exchange extension fields, origin record schema, storage cleanup,
controller interfaces and retry scheduling. Preserve the separation of human and service
authority, bounded lifetimes and independently enforceable target decisions throughout.
