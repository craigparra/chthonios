# Operate IAM

Administration, signing keys, incident response, upgrades and monitoring. The examples use `BASE`, `REALM`, `TOKEN`
and the `bearer` function from [Try it](index.md#try-it).

- [Administer a realm](#administer-a-realm)
- [Replace signing keys](#replace-signing-keys)
- [Upgrade](#upgrade)
- [Roll out a second application](#roll-out-a-second-application)
- [Monitor sign-in](#monitor-sign-in)
- [Repeat the database checks](#repeat-the-database-checks)

## Administer a realm

These endpoints administer the users, groups, grants, clients and PATs a realm keeps in the database. They neither
list nor change what the settings hold. They need a token with IAM's audience and `iam:admin`, which
[realms.yml](set-up.md#describe-realms-in-a-file) grants to the group `DG-Super`. Start the server with that file for
these examples. A client or a PAT may hold it. A token that acts for a user may not administer. Each change is logged
with who made it.

Get a new token after you are granted the scope. Then make a user, a group with the user in it, and a grant for the
group. The password is read without showing it, and is not in the command:

```sh
TOKEN=$(curl -fsS -u chthonios -d grant_type=client_credentials $REALM/oauth2/token | jq -er .access_token)
read -rs NEW_PASSWORD
printf %s "$NEW_PASSWORD" | jq -Rs '{password: ., displayName: "Bob"}' | \
  bearer "$TOKEN" -X PUT "$REALM/admin/users/bob" -H 'Content-Type: application/json' -d @-
unset NEW_PASSWORD
bearer "$TOKEN" -X PUT "$REALM/admin/groups/operators" \
  -H 'Content-Type: application/json' -d '{"members": ["bob"]}'
bearer "$TOKEN" "$REALM/admin/grants" -H 'Content-Type: application/json' -d '{
  "group": "operators", "audience": "https://ops.example.org", "scopes": ["ops:restart"]}'
```

[Reference](reference.md#administration-endpoints) lists the endpoints.

A `PUT` creates or replaces the whole entry. Two things are kept: a user's password when you send none, and a client's
secret. IAM makes the secret and shows it once, in the reply that creates the client or replaces the secret. To change
a grant, delete it and make it again.

Names have 1 to 256 characters, with none of `: / \ ; %`, no control characters, no invisible characters, and no space
at either end. A client ID also has only printable ASCII. A password has at most 72 bytes.

Before you change users and groups:

- **You can create a database user whom an earlier source hides**: the file, or the directory if `ldap` comes before `db`. The password you set has no effect. Deleting it removes the real user's database grants and group memberships and revokes their PATs.
- **After you delete a user, wait `access-token-ttl` before you use the name again.** An old token of the deleted user passes for the new one. It could even make a PAT, which lasts much longer.
- Deleting a group deletes every database grant that names it, also one meant for a directory group of that name.
- Clients in the settings win over the database. Creating or changing one of that name is a 409.

## Replace signing keys

Each realm makes its first key when it is first needed. Every instance reads the keys from the database, and remembers
them for a minute. Replace a key like this:

```sh
bearer "$TOKEN" -X POST $REALM/admin/keys/rotate
```

The new key is published at once and signs after 2 minutes, when every instance and service can know it. The old key
is accepted until the last token it signed has expired.

- **After a leak, delete the realm's keys** with the statement below. Rotation leaves the leaked key valid for `access-token-ttl` plus 5 minutes, long enough to make `iam:admin` tokens. Deleting needs no restart. IAM instances may still publish the deleted key for about a minute. During that minute one instance can refuse a token from another. IAM makes a new key when next needed. The realm's access tokens stop working as caches refresh. PATs are unaffected.
- After IAM stops publishing a deleted key, [IAC can accept it for another minute](iac-access.md#when-iam-is-down). If IAM is down, IAC can accept it for up to an hour from IAC's last successful fetch.
- If the passphrase leaked too, isolate the deployment. Treat encrypted data as compromised and plan recovery of all affected state before restoring service.
- After any leak, look for users, grants, clients and PATs you do not know. They outlive the key. [Check each affected user's PATs](personal-access-tokens.md#find-and-revoke-another-users).
- **If you lower `access-token-ttl` and then rotate, the old key can be withdrawn early.** IAM uses the present setting to decide how long to keep it, so longer tokens it signed before stop working. Wait for the old `access-token-ttl` to pass before you rotate, unless stopping those tokens is what you want.
- **If the passphrase is lost or changed accidentally**, restore the correct secret on every replica.
  A wrong passphrase can prevent signing, rotation, external login and refresh. Deleting signing
  keys cannot recover encrypted identity mappings or membership snapshots. If recovery is
  impossible, isolate the deployment and plan a rebuild from trusted records. Revalidate links,
  grants and RoleBindings and replace affected credentials before admitting users.

The following statement removes only the signing keys for a compromised realm.
Replace `default` with the name of the realm.

```sql
delete from realm_keys where realm = 'default';
```

## Upgrade

An IAM database with the original `V1.0.0.001__schema.sql` upgrades in place.
Back it up with the matching IAM key passphrase and follow the [ordered rollout](#roll-out-a-second-application).
Earlier proof-of-concept Flyway histories remain incompatible. Preserve the old database for recovery
and provision a separate empty schema or standalone home. Plan how to restore users and grants,
re-register clients, sign in and replace PATs before switching traffic.

Ship the [CLI helpers and launcher](../cli.md#sign-in) together. Legacy UUID
credentials are rejected. Review every automation job that overrides the default endpoint.

## Roll out a second application

1. Back up IAM SQL and the matching `chthonios.service.iam.keys.passphrase` securely.
   Rehearse restoring them together on a private copy. Preserve the first migration and
   Flyway history. For a blank schema let Flyway run the full chain. For a database at
   `1.0.0.001`, validate that migration and apply pending migrations through `1.0.0.008`, including `002.1` and
   `005.1`. Stop on a checksum mismatch. Do not reset history or discard a working home.
   Deploy IAM with the application registrations while keeping the new application off traffic.
2. Enforce audience limits on issuance and verification, including HTTP, bus and cached
   credentials. Reissue incompatible PATs one target at a time. Drain older JWTs through
   their maximum lifetime. Test refusals for a bearer naming both applications and for
   a write attempted with only the target's read permission.
3. Verify every replica's public roots, exact callbacks, trusted issuers, service identities,
   clocks, shared IAM database and key material. Confirm live provider claims, permissions,
   consent and logout. A release whose schema stops at `1.0.0.001` has no browser login.
4. Check delivery in both directions with separate resource packs, IAC databases, service
   credentials and route permissions. Confirm that commands, events and watcher subscriptions
   reach only the intended application. Check leader election under failover.
5. Enable the second application only after these checks. Test one browser session across
   both applications, a denial and sign-out. For rollback set
   `chthonios.service.iac.interactive-auth=false` on affected IAC replicas. To disable
   the realm's interactive grants too, set its `interactive.enabled=false`. Keep schema,
   audience checks and explicit API authentication in place.

## Monitor sign-in

Export the Micrometer timer `iac.interactive.iam` for resolution latency and timeout
rates by application. Watch `iam.interactive.sql.pending` and
`iam.interactive.sql.utilization` for pool saturation. Break down
`iam.interactive.events` by operation, application and status to investigate admission
denials, failed redemptions, callback replays or refresh failures. Configure a private
exporter. Use `InteractiveAudit` logs to correlate sign-ins, switches, approvals, links
and revocations. Restrict audit access. Exclude request bodies, authorization headers,
cookies, callback parameters, credentials, passphrases and raw claims from logs and traces,
including at proxies and the broker.

## Repeat the database checks

The default profile checks run H2 without Docker. To include both PostgreSQL profiles, cache
`postgres:17` and `apache/artemis:2.57.0-alpine` in a local Docker engine and run

```sh
mvn -o -pl deployment-all -am -Dtest=InteractiveProfilesTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Diam.postgres.smoke=true test
```

Expect five tests including both named profile runs. Each uses new containers on random
loopback ports and separate schemas. These checks exercise real JMS with embedded LDAP,
a private Hazelcast member and election disabled. Check production broker ACLs, directory
integration, distributed election and provider compatibility separately.
