package org.chthonios.iam.realm.browser;

import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.RealmProperties.Interactive;
import org.chthonios.iam.realm.user.MembershipEvidence;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/**
 * Realm SSO sessions shared by IAM replicas. Application references use the stable internal ID and must
 * check the parent on every use. A rotated or deleted cookie cannot authenticate by that ID.
 *
 * @since 1.0.0
 */
@Component
public final class SessionStore {

    private static final RowMapper<Session> ROW = (rs, n) -> new Session(rs.getString("id"), rs.getString("realm"),
            rs.getString("subject"), rs.getBoolean("remembered"), Instant.ofEpochMilli(rs.getLong("created_at")),
            Instant.ofEpochMilli(rs.getLong("idle_expires")), Instant.ofEpochMilli(rs.getLong("expires_at")),
            rs.getString("evidence_id"), rs.getObject("evidence_exp") == null ? null
                    : Instant.ofEpochSecond(rs.getLong("evidence_exp")));

    private final MembershipEvidence.Check admission;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final RealmProperties properties;
    private final TransactionTemplate transaction;

    /**
     * @param jdbc the IAM database
     * @param clock the time source for expiry checks
     * @param properties the configured realm policies
     * @param admission live membership check
     */
    public SessionStore(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, @Qualifier("iamBrowserClock") Clock clock,
                        RealmProperties properties, MembershipEvidence.Check admission) {
        this.admission = admission;
        this.jdbc = jdbc;
        this.clock = clock;
        this.properties = properties;
        transaction = new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
    }

    /**
     * @param realm the authenticating realm
     * @param subject the authenticated subject
     * @param remember whether persistence was requested
     * @return a new opaque realm cookie, persistent only if allowed
     */
    public String open(String realm, String subject, boolean remember) {
        return open(realm, subject, remember, null);
    }

    /**
     * @param realm authenticating realm
     * @param subject canonical subject
     * @param remember whether persistence was requested
     * @param evidence verified membership evidence or null for local authentication
     * @return new opaque realm cookie
     */
    public String open(String realm, String subject, boolean remember, MembershipEvidence evidence) {
        cleanup();
        Interactive settings = settings(realm);
        boolean persistent = remember && settings.rememberMe();
        SessionPolicy policy = persistent ? settings.remembered() : settings.normal();
        String handle = BrowserSecrets.random();
        Instant now = Instant.ofEpochMilli(clock.millis());
        Instant expiry = now.plus(policy.maximum());
        Instant deadline = evidence == null ? null : Instant.ofEpochSecond(evidence.validUntil().getEpochSecond());
        if (deadline != null && deadline.isBefore(expiry)) {
            expiry = deadline;
        }
        if (!expiry.isAfter(now)) {
            throw new IllegalArgumentException("Expired membership evidence");
        }
        jdbc.update("""
                insert into browser_sessions(id, realm, subject, handle_digest, remembered, created_at,
                                             idle_expires, expires_at, evidence_id, evidence_exp)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, BrowserSecrets.random(), realm, subject, BrowserSecrets.digest(handle), persistent,
                now.toEpochMilli(), Math.min(now.plus(policy.idle()).toEpochMilli(), expiry.toEpochMilli()),
                expiry.toEpochMilli(), evidence == null ? null : evidence.version(),
                deadline == null ? null : deadline.getEpochSecond());
        return handle;
    }

    /**
     * @param realm the expected realm
     * @param handle the realm cookie
     * @param touch whether authenticated activity should extend idle time
     * @return the live session, if any
     * @throws ProviderAdmission.Denied for a revoked or expired provider identity
     */
    public Optional<Session> resolve(String realm, String handle, boolean touch) {
        return handle == null ? Optional.empty() : resolve(realm, "handle_digest", BrowserSecrets.digest(handle), touch);
    }

    /**
     * @param realm the expected realm
     * @param id a trusted internal reference from another IAM record
     * @param touch whether authenticated activity should extend idle time
     * @return the live parent session, if any
     */
    public Optional<Session> resolveById(String realm, String id, boolean touch) {
        return resolve(realm, "id", id, touch);
    }

    private Optional<Session> resolve(String realm, String column, String value, boolean touch) {
        var current = jdbc.query("select * from browser_sessions where realm = ? and " + column + " = ?",
                ROW, realm, value).stream().findFirst();
        if (current.isEmpty()) {
            return Optional.empty();
        }
        var candidate = current.get();
        if (candidate.evidenceId() != null) {
            try {
                if (!clock.instant().isBefore(candidate.evidenceExpiresAt())) {
                    throw new ProviderAdmission.ReauthenticationRequired();
                }
                if (!clock.instant().isBefore(candidate.idleExpiresAt())) {
                    return Optional.empty();
                }
                var evidence = admission.recheck(realm, candidate.subject(), candidate.evidenceId());
                if (!evidence.validUntil().equals(candidate.evidenceExpiresAt())) {
                    throw new ProviderAdmission.Denied();
                }
            } catch (ProviderAdmission.Denied denied) {
                // A grant exchange can roll back. Revocation must survive that rollback.
                var revoke = new TransactionTemplate(transaction.getTransactionManager());
                revoke.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
                revoke.executeWithoutResult(status -> jdbc.update("delete from browser_sessions where id = ?", candidate.id()));
                if ("handle_digest".equals(column)) {
                    throw denied;
                }
                return Optional.empty();
            }
        }
        return transaction.execute(status -> locked(realm, column, value).map(session -> {
            if (!touch) {
                return session;
            }
            Interactive settings = settings(realm);
            SessionPolicy policy = session.remembered() ? settings.remembered() : settings.normal();
            long deadline = Math.min(session.expiresAt().toEpochMilli(), clock.instant().plus(policy.idle()).toEpochMilli());
            if (deadline <= session.idleExpiresAt().toEpochMilli()) {
                return session;
            }
            jdbc.update("update browser_sessions set idle_expires = ? where id = ?", deadline, session.id());
            return new Session(session.id(), realm, session.subject(), session.remembered(), session.createdAt(),
                    Instant.ofEpochMilli(deadline), session.expiresAt(), session.evidenceId(), session.evidenceExpiresAt());
        }));
    }

    /**
     * @param realm the expected realm
     * @param handle the current realm cookie
     * @return a replacement for a live cookie without changing the session's deadlines
     */
    public Optional<String> rotate(String realm, String handle) {
        if (resolve(realm, handle, false).isEmpty()) {
            return Optional.empty();
        }
        return transaction.execute(status -> locked(realm, "handle_digest", BrowserSecrets.digest(handle)).map(session -> {
            String replacement = BrowserSecrets.random();
            jdbc.update("update browser_sessions set handle_digest = ? where id = ?",
                    BrowserSecrets.digest(replacement), session.id());
            return replacement;
        }));
    }

    /**
     * @param realm the expected realm
     * @param handle the current realm cookie
     * @param all whether to sign out all of this subject's browsers in this realm
     * @return the number of sessions removed
     */
    public int revoke(String realm, String handle, boolean all) {
        return handle == null ? 0 : revoke(realm, "handle_digest", BrowserSecrets.digest(handle), all);
    }

    /**
     * @param realm the expected realm
     * @param id a trusted internal reference from another IAM record
     * @param all whether to sign out all of this subject's browsers in this realm
     * @return the number of sessions removed
     */
    public int revokeById(String realm, String id, boolean all) {
        return revoke(realm, "id", id, all);
    }

    // A new sign-in can replace both the handle and the evidence version. Match the immutable
    // identity link, never a local username that could also have signed in through another source.
    /** Returns the external identity behind a session. */
    Optional<Identity> identity(String realm, String handle) {
        if (handle == null) {
            return Optional.empty();
        }
        return jdbc.query("""
                select i.id, i.provider from browser_sessions s join external_evidence e on s.evidence_id = e.version
                join external_identities i on i.id = e.identity_id
                where s.realm = ? and s.handle_digest = ? and s.idle_expires > ?
                  and i.realm = s.realm and i.subject = s.subject
                """, (rs, n) -> new Identity(rs.getString(1), rs.getString(2)),
                realm, BrowserSecrets.digest(handle), clock.millis()).stream().findFirst();
    }

    /** An external identity and its provider. */
    record Identity(String id, String provider) {}

    // Logout must work without a live upstream connection, even when the directory is down.
    /** Who signed out, and the provider they had signed in with. */
    record Logout(String provider, String subject) {}

    /** Ends one session, or all of the user's sessions. Returns null when nothing was ended. */
    Logout logout(String realm, String handle, boolean all) {
        if (handle == null) {
            return null;
        }
        return transaction.execute(status -> {
            var provider = identity(realm, handle).map(Identity::provider);
            String subject = jdbc.query("select subject from browser_sessions where realm = ? and handle_digest = ?",
                    (rs, n) -> rs.getString(1), realm, BrowserSecrets.digest(handle)).stream().findFirst().orElse(null);
            return revoke(realm, handle, all) == 0 ? null : new Logout(provider.orElse(null), subject);
        });
    }

    private int revoke(String realm, String column, String value, boolean all) {
        return transaction.execute(status -> {
            if (!all) {
                return locked(realm, column, value)
                        .map(session -> jdbc.update("delete from browser_sessions where id = ?", session.id()))
                        .orElse(0);
            }
            // Take the same lock order for two simultaneous sign-outs from different devices.
            jdbc.query("select id from browser_sessions where realm = ? and subject = "
                    + "(select subject from browser_sessions where realm = ? and " + column + " = ?) order by id for update",
                    rs -> { }, realm, realm, value);
            var current = locked(realm, column, value);
            if (current.isEmpty()) {
                return 0;
            }
            return jdbc.update("delete from browser_sessions where realm = ? and subject = ?",
                    realm, current.get().subject());
        });
    }

    private Optional<Session> locked(String realm, String column, String value) {
        return jdbc.query("select * from browser_sessions where realm = ? and " + column + " = ? for update",
                        ROW, realm, value).stream().findFirst()
                .filter(session -> clock.instant().isBefore(session.idleExpiresAt()));
    }

    /**
     * Leave rows locked by a concurrent logout or touch for the next cleanup.
     *
     * @return how many expired sessions were removed
     */
    public int cleanup() {
        return jdbc.update("""
                delete from browser_sessions where id in (
                    select id from browser_sessions where idle_expires <= ? for update skip locked
                )
                """, clock.millis());
    }

    private Interactive settings(String realm) {
        var configured = properties.realms().get(realm);
        return configured == null ? Interactive.DEFAULT : configured.interactive();
    }

    /**
     * @param id stable internal parent ID, never a browser credential
     * @param realm the authenticating realm
     * @param subject the authenticated subject
     * @param remembered whether the cookie may persist
     * @param createdAt original authentication time
     * @param idleExpiresAt current exclusive deadline, capped by absolute expiry
     * @param expiresAt absolute exclusive deadline
     * @param evidenceId verified sign-in reference, null for local users
     * @param evidenceExpiresAt exclusive evidence deadline, null for local users
     */
    public record Session(String id, String realm, String subject, boolean remembered, Instant createdAt,
                          Instant idleExpiresAt, Instant expiresAt, String evidenceId, Instant evidenceExpiresAt) {

        /** Creates a session for a local sign-in. */
        public Session(String id, String realm, String subject, boolean remembered, Instant createdAt,
                       Instant idleExpiresAt, Instant expiresAt) {
            this(id, realm, subject, remembered, createdAt, idleExpiresAt, expiresAt, null, null);
        }

        /** Omit identity and session data from logs. */
        @Override
        public String toString() {
            return "Session[]";
        }
    }
}
