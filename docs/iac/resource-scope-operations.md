# Operate resource scopes

How to activate [resource scopes](resource-scope.md), control access to them, and recover from failures.

- [First activation](#first-activation)
- [Authority and confidentiality](#authority-and-confidentiality)
- [Index maintenance identity](#index-maintenance-identity)
- [Recovery and downgrade](#recovery-and-downgrade)
- [Controllers and side effects](#controllers-and-side-effects)
- [Limits and monitoring](#limits-and-monitoring)
- [Acceptance tests and measurements](#acceptance-tests-and-measurements)

## First activation

1. Inventory every process with write access, including other replicas, imports,
   index workers, maintenance jobs, plugins and direct SQL clients. Drain requests
   and workers and wait for open transactions to finish. Remove old writer
   credentials or block their access at the database. Prevent older images from
   restarting. An old binary that ignores the fence can bypass enforcement.
2. Back up the database. Start with a fresh ResourceScope catalog. Private
   projections and partition keys from development builds are incompatible.
   Do not use `replace-writer-config` to carry those projections forward.
   Run the normal IAC Flyway migrations through
   `1.0.0.013` on H2 or PostgreSQL. Check migration success and resolve any
   pre-existing conflicting resources. Verify registration of `ResourceScope`,
   `ResourceScopeBinding`, `ResourceScopePolicy` and
   `ResourceScopePolicyBinding` at `iac.chthonios.org/v1` on every replica.
   Check serializable transactions and the configuration fence with the tests
   below. Keep ingress closed until every writer passes.
3. Establish RBAC and audit grants as described below. Test every controller,
   index and side effect used in this installation with protection enabled in
   staging. Complete indexing. Verify producer approvals on every writer.
4. Only after all writers support this protocol, configure every replica with
   the same nonblank issuer and isolation domain, compatible limits and this
   explicit acknowledgement. Use names unique to the installation.

   ```yaml
   chthonios:
     service:
       iac:
         scope:
           compatible-writers: scope-v1
           issuer: production-iac
           domain: primary
   ```

   The acknowledgement is an operator assertion. The server checks the schema
   marker and pins the protocol, key format, issuer, domain and limits under the database
   configuration fence. Each transaction checks the installed configuration,
   producer version and alias projection. A stale replica fails before staging.
   With no acknowledgement, ordinary unconfigured IAC remains available.
   Scope declarations and protected use require activation.
5. Install declarations and grants. Wait for each required scope to pass an
   authorised observation and enumerate a sample. Install policies, then
   bindings. Verify both a blocked unconditioned write and a conditional
   preview at every ingress. Reopen traffic only after those checks.

## Authority and confidentiality

Unmatched RBAC operations are open. Start with a global wildcard role and
binding for administrators, then grant named roles the minimum required
permissions. Include the declaration CRUD paths, index policies, aliases,
audit data, `grant`, `selectAcrossNamespaces`, `observe`, `enumerate`,
`coverage` and `condition` in the review. Root still supplies a basis when
required. Omitted, empty and `default` mean global.

* Grant declaration editors `store` on the particular declaration kinds they
  manage, alongside ordinary CRUD permissions. The controller stages updates
  to status during creation and deletion, so include `update` on those kinds.
  The four declaration kinds accept `store` as a role permission only. This
  grants no generic action endpoint and does not replace effective permissions.
* Check observation through every input, including exclusions. Enumeration
  also intersects member list and get permissions. A principal with observation
  can detect activity even if all member content is hidden. Re-run a restricted
  challenge with and without an objection and compare the unauthorised view.
* Audit each public scope's **direct** selection against private namespaces,
  labels, annotations and indexes. Independent selectors can overlap without
  a graph edge. Review broad negative rules and global cross-namespace approvals,
  including their original approving actors. Revoking edit permission leaves
  committed approvals in force.
* A grant controls composition. The default pins the source revision. Review
  following grants, exact namespace recipients and onward delegation explicitly.
  Replace grants when either named endpoint is recreated. Check alternate
  grant paths before concluding that access has been withdrawn.
* Treat a changed access fingerprint as a reason to restart traversal. The
  service checks current identity and external groups at use. Database ordering
  covers IAC-owned facts. Independent remote IAM revocation can race a local
  commit.
* Protect the database, backups, diagnostics and audit tables. Disable collection
  of request and reply bodies and private headers in clients, proxies and
  tracing. Never publish tokens, cursors, private telemetry or raw member IDs.

## Index maintenance identity

On each replica, supply `chthonios.service.iac.resource.indexer.token` from a
secret, without a Bearer prefix. Use a dedicated IAC identity with an IAC
audience token and `iac:write`. Bind it to a role in each affected namespace.
For example, this rule covers the sample contract's indexed claims.

```yaml
rules:
  - apiGroups: [test.org]
    resources: [Claim]
    verbs: [reindex, update]
```

Both the recovery timer and ordinary asynchronous indexer check the token.
They need `reindex` on every indexed target they process, including unchanged
rows. Changed rows also require `update` and remain subject to applicable
policies. Granting `reindex` on a target kind adds no action endpoint. Keep
the administrator wildcard rule in force. With no configured token these
jobs run anonymously and cannot reindex protected rows. Invalid credentials
stop the job. Rotate the secret and restart workers before expiry. Check
the credential and role bindings if indexed scopes fail to activate.

## Recovery and downgrade

Only a complete current generation with valid dependencies can serve a basis.
The recovery timer registers change capture, scans bounded snapshot pages,
collects reference sources and witnesses, then resolves source projections
in dependency order. Each page commits its cursor with the private changes.
The worker can resume at that cursor after a crash, even if all the sources
for a join sort before their first witness. Changes arriving during either
pass are captured. Only after the last reference page can recovery replay
committed transactions and check pins under the writer fence for promotion.
Publication and notifications can be off. During initial
creation, invalidation, failed reindexing or grant loss, matching policies
continue to block use. After restoring the prerequisite, verify a **fresh**
basis. Never force a generation pointer, edit a checkpoint or reuse a token.

Check the private failure counters and reasons. For `REGISTRATION`, check
upstream readiness, grant paths, producer approvals and the retirement backlog.
For `RETENTION`, reduce write volume while rebuilding or raise the capture and
retention budgets after testing. For `REPLAY`, check index evaluation and
capture continuity. For `BUDGET` or `ACTIVATION`, inspect expansion, concurrent
changes and input pins. Snapshot and projection pages shrink on overflow.
Replay keeps each committed transaction whole. If a captured change exceeds
the replay budget, recovery abandons that generation and includes the change
in a new snapshot after a delay. Repeated high fan-out writes can prevent
catch-up. Quiesce those writers or raise recovery budgets after testing.
Each promotion invalidates earlier bases.

After a database rewind, fork or restore, isolate the copy from all traffic,
including delivery workers. Reconcile outstanding intents and rotate issuer
or domain to a fresh value before use. Never reuse a retired context. For an
intentional configuration change, drain every writer first. Read the private
`writer_config` value from `scope_runtime` and supply it once as
`chthonios.service.iac.scope.replace-writer-config` with the new settings and
the acknowledgement. Check that the new pin is installed and remove the
replacement setting. Validate existing graph and policy sizes before lowering
limits. A mismatched pin prevents a stale replica switching the service back.

**Refuse downgrade while enforcement is needed.** A replica without the
acknowledgement refuses startup with any active declarations, including broken
bindings. Even a matching replacement pin cannot disable enforcement. To
retire the feature under change control, stop business traffic, settle delivery
and remove bindings, policies, grants and scopes using authorised audited IAC
operations. Remove downstream scopes first. Verify no active declarations,
pending jobs or incompatible schema consumers remain before removing the
acknowledgement. Keep older software off the database unless its migration
and writer compatibility has been verified separately.

## Controllers and side effects

Protection applies across the service once declarations exist, and on
voluntary conditional requests. Check existing handlers before activation.
Only reviewed transactional controllers and supported durable intent paths
can run. Review every decorator and overridden method. The Java
`@EffectContract.Contained` marker requires rollback and retry safety, no
independent transactions and no external effects. Unknown controllers,
matching custom advice, scripted selectors, output transformations, route
or rule compilation and document writes including uploads may be refused.
Approve each index producer by exact language, expression and evaluator
version in `approved-producers`. A changed producer can require rebuilding.

Explicit `CloudEventDestination.publish` can commit a frozen intent. A receipt
covers that commit. One dispatcher per replica polls at one-second intervals
and sends one event at a time. Only 2xx acknowledges delivery. A crash after
send may repeat the send. Deduplicate by CloudEvent **source and ID** and
check current authority again at the recipient if execution requires it.
Coordinate connection and credential changes. Investigate failed deliveries
before replaying anything. A changed endpoint cannot silently retarget the
approved payload. Ordinary publication remains best effort.

## Limits and monitoring

Settings use the prefix `chthonios.service.iac.scope.`. Use positive values.
These starting budgets come from the disposable measurements below. Repeat
the tests with deployment-size fixtures and realistic connection pooling.

| Property | Default | Bounds |
| --- | ---: | --- |
| depth / input | 8 / 16 | Graph depth and direct inputs, rules and basis width |
| fan-out / closure | 32 / 128 | Reverse edges and live captures, reachable nodes |
| bucket | 64 | Candidate and inverse lookup size, with one overflow probe |
| work | 4096 | Shared synchronous maintenance work |
| capture | 4096 | Capture subscriptions per operation, rebuild work and partition reserve |
| retention | 512 | Original images and queued transactions per live generation |
| page | 128 | Enumeration, snapshot, catch-up and cleanup batches |
| attempts | 5 | Total transaction attempts, short random delay after conflict rollback |
| recovery-period | 1000 | Recovery timer interval in milliseconds |
| basis-ttl | PT15M | Basis lifetime, expired records pruned in bounded batches |
| delivery.attempts | 5 | Delivery claims, including worker failures |
| delivery.lease-ms | 30000 | Lease in milliseconds, must exceed 15000 |
| delivery.retry-ms | 5000 | Delay between failed delivery attempts |

A budget overflow invalidates a bounded affected set or fences the partition.
If that fails the mutation rolls back. Check the following only from a private
operator session, away from latency-sensitive writes.

```sql
select writer_protocol, writer_config, aliases_ready, overflows from scope_runtime;
select recovery_state, failure_reason, count(*), max(failures), min(check_at)
from scope_instance group by recovery_state, failure_reason;
select count(*), max(watermark - capture_cursor), max(original_count)
from scope_checkpoint;
select reference_stage, count(*) from scope_checkpoint
where scanned and reference_stage >= 0 group by reference_stage;
select count(*) from scope_retired;
select delivery_state, count(*), min(due_at), max(attempts)
from scope_intent group by delivery_state;
```

Alert on persistent lag, rising overflows, repeated failures, expired leases,
terminal failures or a growing retirement queue. Check timestamps in epoch
milliseconds. A partition fence can invalidate a pointer before the timer
updates its status. Use authorised observation to check actual readiness.
Trusted in-process monitoring can read `ScopeReadiness.retries()` and
`rejectedBases()` per replica since startup. Rejections include stale and
otherwise invalid inputs. Keep these out of public health responses. Restrict
access to `scope_admin_audit`, receipts and intents. Retain receipts for the
entire possible retry window and agree audit and terminal-delivery retention
before cleanup.

## Acceptance tests and measurements

Use Java 25 and a **disposable** PostgreSQL database. Set
`SCOPE_TEST_JDBC_URL`, `SCOPE_TEST_JDBC_USER` and
`SCOPE_TEST_JDBC_PASSWORD` via protected environment settings. Never use
service credentials. Ordinary developer runs without these settings use H2.
For acceptance, require both engines.

```sh
mvn -o -pl api-iac -am -Dsurefire.failIfNoSpecifiedTests=false \
  -Dscope.acceptance=true '-Dtest=Scope*Test,ConditionalCommitTest' test
```

Check the API IAC Surefire reports for both parameter invocations and zero
failures, errors or skips. The shared contract exercises the service and its
JSON adapter. The Spring test uses real HTTP and SDK/Camel against in-memory
IAC. Separate writer contexts share a disposable schema per race. They do
not need notifications.

One local Java 25 sample used H2 2.3 in memory and loopback PostgreSQL 17
with a fresh JDBC connection per transaction. Times are milliseconds, rounded
to two decimals. Use these synthetic observations to choose a starting point for local tests.

| Measurement | H2 | PostgreSQL |
| --- | ---: | ---: |
| Broad rule commit, 1 / 16 candidates | 0.70 / 1.87 | 13.52 / 56.08 |
| Broad rule commit, 64 / 128 candidates | 6.33 / 11.75 | 152.22 / 271.26 |
| Reverse fan-out commit, 1 / 8 / 32 dependants | 2.68 / 1.78 / 4.70 | 17.24 / 36.79 / 84.01 |
| Reachability, depth 8, 16 inputs, 128 nodes | 0.90 | 42.26 |
| Two writers, peer fence wait over two attempts | 5.80 | 81.63 |
| Catch-up at 8 / 72 / 200 resources | 15.05 / 13.63 / 33.63 | 71.91 / 155.14 / 374.99 |
| One entering claim, 50,000 existing refutations | 29.81 | 31.58 |
| Empty delivery poll, mean of ten | 0.25 | 6.55 |

The candidate counts equalled the number of broad rules. The 64-row default
limits time spent holding the configuration fence. The test raises it to
128 for the final comparison. Both engines rejected the 129th graph node,
and both competing peers retried once. Catch-up retained 8, 64 and 128
originals, taking one, one and two rounds. A 256-unit recovery budget failed
a whole 64-row replay, while 4096 covered the 128-row batch. The default
retention leaves room for four pages of original images. Size this against
the longest expected scan and actual transaction rate.

The fan-out fixture bulk-loads source rows and dormant join projections before
timing the claim commit. Both engines looked up one candidate and read 4,070
join projections, including the overflow probe. Both invalidated the affected
generation and kept the unrelated scope usable. The separate
target-last test uses a real index producer and deterministic IDs. It resumes
with a new worker during projection, captures another matching write and
checks final membership. Ordinary runs use 96 sources with a reduced recovery
budget and also exercise a replay overflow followed by a new snapshot. Run the
large case separately on a disposable database with the settings above.

```sh
mvn -o -pl api-iac -am -Dsurefire.failIfNoSpecifiedTests=false \
  -Dscope.acceptance=true -Dscope.largeRecovery=true \
  '-Dtest=ScopeBenchmarkTest#targetLast' test
```

In a local run with 50,000 sources and the default limits, both engines took
782 pages to recover and promoted exactly 50,001 members including the new
write. Elapsed time from registration through verification was 20.341 seconds
on H2 and 404.544 seconds on PostgreSQL. The test ran pages back to back.
Production scheduling adds delay between pages. Other tests used separate
schemas on the same local server during this sample.
