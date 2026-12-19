package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.browser.SessionStore;
import org.chthonios.iam.realm.oauth.CodeGrant.ApprovedGrant;
import org.chthonios.iam.realm.user.MembershipEvidence;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.DEVICE_CODE;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_CLIENT;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_GRANT;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_REQUEST;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_SCOPE;

/**
 * Realm-bound device requests. The human code permits review only, the device code permits polling only.
 *
 * @since 1.0.0
 */
@Component
public final class DeviceGrant {

    static final int LIFETIME = 600;
    static final int INTERVAL = 5;
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final BrowserSecrets secrets;
    private final SessionStore sessions;
    private final InteractiveClients clients;
    private final AccessService access;
    private final TargetPolicy targets;
    private final RealmProperties properties;
    private final MembershipEvidence.Check admission;

    DeviceGrant(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, @Qualifier("iamBrowserClock") Clock clock,
                BrowserSecrets secrets, SessionStore sessions, InteractiveClients clients, AccessService access,
                TargetPolicy targets, RealmProperties properties, MembershipEvidence.Check admission) {
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        this.clock = clock;
        this.secrets = secrets;
        this.sessions = sessions;
        this.clients = clients;
        this.access = access;
        this.targets = targets;
        this.properties = properties;
        this.admission = admission;
    }

    /**
     * @param clientId public device registration
     * @param resource single intended audience
     * @param scopes requested scope ceiling
     * @param remember whether the CLI requests an extended refresh lifetime
     * @return independent secrets for the client and the person signing in
     */
    public DeviceCodes begin(String clientId, String resource, Set<String> scopes, boolean remember) {
        var realm = RealmContext.current();
        var request = new Request(clientId, resource, Set.copyOf(scopes), remember);
        validate(request);
        String device = BrowserSecrets.random();
        String digest = BrowserSecrets.digest(device);
        var user = new StringBuilder();
        for (int i = 0; i < 10; ++i) {
            user.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        String code = user.insert(5, '-').toString();
        long now = clock.millis();
        // Keep expired rows briefly so a late poll can be distinguished from an unknown code.
        jdbc.update("delete from device_grants where expires_at <= ?", now - LIFETIME * 1000L);
        var saved = new Saved(realm.name(), realm.issuer(), request, false, null);
        jdbc.update("""
                insert into device_grants(device_digest,user_digest,expires_at,next_poll,interval_ms,payload)
                values (?,?,?,?,?,?)
                """, digest, userDigest(code), now + LIFETIME * 1000L, now, INTERVAL * 1000L, protect(digest, saved));
        return new DeviceCodes(device, code);
    }

    private void validate(Request request) {
        var realm = RealmContext.current();
        var client = clients.find(realm.name(), request.clientId())
                .filter(c -> c.getAuthorizationGrantTypes().contains(DEVICE_CODE))
                .orElseThrow(() -> OAuthErrors.refused(INVALID_CLIENT));
        if (request.resource() == null || !InteractiveClients.resources(client).contains(request.resource())) {
            throw OAuthErrors.refused(OAuthErrors.INVALID_TARGET);
        }
        if (request.scopes().isEmpty() || !client.getScopes().containsAll(request.scopes())
                || !targets.validGrant(request.resource(), request.scopes())) {
            throw OAuthErrors.refused(INVALID_SCOPE);
        }
        var config = properties.realms().get(realm.name());
        if (request.remember() && (config == null || !config.interactive().rememberMe())) {
            throw OAuthErrors.refused(INVALID_REQUEST);
        }
    }

    private String userDigest(String code) {
        if (code == null || !code.matches("[a-zA-Z2-9]{5}-?[a-zA-Z2-9]{5}")) {
            throw invalid();
        }
        return BrowserSecrets.digest(code.replace("-", "").toUpperCase(Locale.ROOT));
    }

    /**
     * @param userCode code entered in the browser
     * @param session signed-in realm handle
     * @return the exact request to display before asking for consent
     */
    public Request review(String userCode, String session) {
        var current = sessions.resolve(RealmContext.current().name(), session, true).orElseThrow(DeviceGrant::invalid);
        reserve(current.subject());
        return transaction.execute(status -> pending(userCode).saved().request());
    }

    // Bind the limit to the account across replicas, even if the browser obtains a new session.
    private void reserve(String subject) {
        String key = BrowserSecrets.digest("device:" + RealmContext.current().name() + ":" + subject);
        long now = clock.millis();
        jdbc.update("delete from browser_login_limits where expires_at <= ?", now);
        try {
            jdbc.update("insert into browser_login_limits(account_digest, attempts, expires_at) values (?, 1, ?)",
                    key, now + 60_000L);
        } catch (DuplicateKeyException e) {
            if (jdbc.update("update browser_login_limits set attempts = attempts + 1 "
                    + "where account_digest = ? and attempts < 5", key) != 1) {
                throw invalid();
            }
        }
    }

    private Row pending(String code) {
        var row = lock("user_digest", userDigest(code));
        if (row.saved().decided() || row.expires() <= clock.millis()) {
            throw invalid();
        }
        validate(row.saved().request());
        return row;
    }

    /**
     * @param userCode reviewed code recovered from the single-use form
     * @param session signed-in realm handle bound to that form
     * @param approved whether the person explicitly allowed the request
     */
    public void decide(String userCode, String session, boolean approved) {
        decideAndReport(userCode, session, approved);
    }

    /**
     * @param userCode reviewed code recovered from the single-use form
     * @param session signed-in realm handle bound to that form
     * @param approved whether the person explicitly allowed the request
     * @return the authenticated subject and resource of the committed decision
     */
    public Decision decideAndReport(String userCode, String session, boolean approved) {
        var current = sessions.resolve(RealmContext.current().name(), session, true).orElseThrow(DeviceGrant::invalid);
        return transaction.execute(status -> {
            var row = pending(userCode);
            var saved = row.saved();
            var request = saved.request();
            ApprovedGrant grant = null;
            if (approved) {
                var held = access.forUser(RealmContext.current(), current.subject(), request.scopes(),
                        Set.of(request.resource()), current.evidenceId());
                grant = new ApprovedGrant(saved.realm(), current.subject(), request.clientId(), request.resource(),
                        held.scopes(), current.id(), clock.instant(), current.evidenceId(), current.evidenceExpiresAt());
            }
            var decision = new Saved(saved.realm(), saved.issuer(), request, true, grant);
            jdbc.update("update device_grants set payload = ? where device_digest = ?",
                    protect(row.digest(), decision), row.digest());
            return new Decision(current.subject(), request.resource());
        });
    }

    /**
     * @param subject local account that made the decision
     * @param resource approved or denied target
     */
    public record Decision(String subject, String resource) {}

    /**
     * @param clientId public client that initiated the request
     * @param deviceCode opaque polling secret
     * @return the approved grant at most once
     */
    public ApprovedGrant poll(String clientId, String deviceCode) {
        return redeem(clientId, deviceCode).grant();
    }

    /** Exchanges a device code for its grant once the user has decided. Refuses early polling and expired codes. */
    Saved redeem(String clientId, String deviceCode) {
        if (deviceCode == null || !deviceCode.matches("[a-zA-Z0-9_-]{43}")) {
            throw invalid();
        }
        var result = transaction.execute(status -> {
            var row = lock("device_digest", BrowserSecrets.digest(deviceCode));
            var saved = row.saved();
            if (!saved.request().clientId().equals(clientId)) {
                throw invalid();
            }
            long now = clock.millis();
            if (row.expires() <= now) {
                throw OAuthErrors.refused("expired_token", "The device code expired.");
            }
            if (now < row.next() || !saved.decided()) {
                boolean early = now < row.next();
                long interval = row.interval() + (early ? INTERVAL * 1000L : 0);
                jdbc.update("update device_grants set interval_ms = ?, next_poll = ? where device_digest = ?",
                        interval, now + interval, row.digest());
                return new Poll(null, early ? "slow_down" : "authorization_pending");
            }
            if (saved.grant() != null) {
                validate(saved.request());
                recheck(saved.grant());
                if (row.expires() <= clock.millis()) {
                    throw OAuthErrors.refused("expired_token", "The device code expired.");
                }
            }
            jdbc.update("delete from device_grants where device_digest = ?", row.digest());
            return new Poll(saved, saved.grant() == null ? "access_denied" : null);
        });
        // Throw only after committing the updated interval or consuming the denial.
        if (result.error() != null) {
            throw OAuthErrors.refused(result.error());
        }
        return result.saved();
    }

    private void recheck(ApprovedGrant grant) {
        var realm = RealmContext.current();
        try {
            if (grant.evidenceId() != null) {
                if (!admission.recheck(grant.realm(), grant.subject(), grant.evidenceId()).validUntil()
                        .equals(grant.evidenceExpiresAt())) {
                    throw invalid();
                }
            } else if (realm.users().find(grant.subject()).filter(u -> !u.serviceAccount()).isEmpty()) {
                throw invalid();
            }
            if (!access.forUser(realm, grant.subject(), grant.scopes(), Set.of(grant.resource()), grant.evidenceId())
                    .scopes().containsAll(grant.scopes())) {
                throw invalid();
            }
        } catch (ProviderAdmission.Denied denied) {
            throw invalid();
        }
    }

    private String protect(String digest, Saved saved) {
        return secrets.encrypt("device:" + digest, JSON.writeValueAsBytes(saved));
    }

    private Row lock(String column, String digest) {
        var realm = RealmContext.current();
        return jdbc.query("select * from device_grants where " + column + " = ? for update", (rs, n) -> {
            String key = rs.getString("device_digest");
            var saved = secrets.decrypt("device:" + key, rs.getString("payload"))
                    .map(bytes -> JSON.readValue(bytes, Saved.class))
                    .filter(s -> realm.name().equals(s.realm()) && realm.issuer().equals(s.issuer()))
                    .orElseThrow(DeviceGrant::invalid);
            return new Row(key, rs.getLong("expires_at"), rs.getLong("next_poll"), rs.getLong("interval_ms"), saved);
        }, digest).stream().findFirst().orElseThrow(DeviceGrant::invalid);
    }

    private static OAuth2AuthenticationException invalid() {
        return OAuthErrors.refused(INVALID_GRANT, "The device request is invalid or already used.");
    }

    private record Row(String digest, long expires, long next, long interval, Saved saved) {}
    private record Poll(Saved saved, String error) {}
    /** A device request and the user's decision on it. */
    record Saved(String realm, String issuer, Request request, boolean decided, ApprovedGrant grant) {}

    /**
     * @param clientId public client requesting authorization
     * @param resource single target audience
     * @param scopes requested permissions
     * @param remember whether an extended CLI lifetime was requested
     */
    public record Request(String clientId, String resource, Set<String> scopes, boolean remember) {}

    /**
     * @param deviceCode high-entropy polling secret
     * @param userCode human-readable verification code
     */
    public record DeviceCodes(String deviceCode, String userCode) {
        @Override
        public String toString() {
            return "DeviceCodes[]";
        }
    }
}
