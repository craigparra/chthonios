package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.browser.InteractiveAudit;
import org.chthonios.iam.realm.browser.SessionPolicy;
import org.chthonios.iam.realm.oauth.CodeGrant.ApprovedGrant;
import org.chthonios.iam.realm.user.MembershipEvidence;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.DEVICE_CODE;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.REFRESH_TOKEN;

/**
 * Rotates a public client's refresh credential under a shared family lock. A spent credential
 * identifies its family until the absolute deadline, so replay also invalidates later rotations.
 *
 * @since 1.0.0
 */
@Component
public final class RefreshFamilies {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    @Autowired
    private InteractiveAudit audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final RealmProperties properties;
    private final BrowserSecrets secrets;
    private final Realms realms;
    private final InteractiveClients clients;
    private final AccessService access;
    private final ConsentStore consent;
    private final MembershipEvidence.Check admission;

    RefreshFamilies(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, @Qualifier("iamBrowserClock") Clock clock,
                    RealmProperties properties, BrowserSecrets secrets, Realms realms, InteractiveClients clients,
                    AccessService access, ConsentStore consent, MembershipEvidence.Check admission) {
        this.admission = admission;
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
        this.properties = properties;
        this.secrets = secrets;
        this.realms = realms;
        this.clients = clients;
        this.access = access;
        this.consent = consent;
    }

    /**
     * @param grant approved device grant or grant of a code-only registration
     * @param remember whether the user requested persistence for this family
     * @return the initial opaque credential
     */
    public String start(ApprovedGrant grant, boolean remember) {
        return start(grant, remember, client(grant).getAuthorizationGrantTypes().contains(DEVICE_CODE));
    }

    /** Starts a family of refresh tokens for a code grant and returns the first. */
    String startCode(ApprovedGrant grant) {
        return start(grant, false, false);
    }

    private String start(ApprovedGrant grant, boolean remember, boolean device) {
        var realm = realms.find(grant.realm()).orElseThrow(RefreshFamilies::invalid);
        var client = client(grant);
        if (!client.getAuthorizationGrantTypes().contains(device ? DEVICE_CODE : AUTHORIZATION_CODE)
                || !client.getScopes().containsAll(grant.scopes()) || grant.scopes().isEmpty()) {
            throw invalid();
        }
        try {
            admitted(grant);
        } catch (ProviderAdmission.Denied denied) {
            throw invalid();
        }
        cleanup();
        var saved = new Saved(realm.issuer(), grant, device, remember && settings(grant.realm()).rememberMe());
        var policy = policy(saved);
        String id = BrowserSecrets.random();
        String token = BrowserSecrets.random();
        String digest = BrowserSecrets.digest(token);
        var now = clock.instant();
        var maximum = now.plus(policy.maximum());
        var expiry = grant.evidenceExpiresAt() != null && grant.evidenceExpiresAt().isBefore(maximum)
                ? grant.evidenceExpiresAt() : maximum;
        if (!expiry.isAfter(now)) {
            throw invalid();
        }
        transaction.executeWithoutResult(status -> {
            jdbc.update("""
                    insert into refresh_families(id, current_digest, idle_expires, expires_at, payload)
                    values (?, ?, ?, ?, ?)
                    """, id, digest, Math.min(now.plus(policy.idle()).toEpochMilli(), expiry.toEpochMilli()),
                    expiry.toEpochMilli(), protect(id, saved));
            record(id, digest);
        });
        return token;
    }

    private RealmProperties.Interactive settings(String realm) {
        var configured = properties.realms().get(realm);
        return configured == null ? RealmProperties.Interactive.DEFAULT : configured.interactive();
    }

    private SessionPolicy policy(Saved saved) {
        var config = settings(saved.grant().realm());
        boolean persistent = saved.remember() && config.rememberMe();
        if (saved.device()) {
            return persistent ? config.cliRemembered() : config.cliNormal();
        }
        return persistent ? config.remembered() : config.normal();
    }

    private RegisteredClient client(ApprovedGrant grant) {
        return clients.find(grant.realm(), grant.clientId())
                .filter(c -> c.getAuthorizationGrantTypes().contains(REFRESH_TOKEN)
                        && InteractiveClients.resources(c).contains(grant.resource()))
                .orElseThrow(RefreshFamilies::invalid);
    }

    /**
     * @param realm authenticating realm
     * @param clientId public client ID
     * @param token current opaque credential
     * @return the remaining permissions and replacement credential
     */
    public Rotation rotate(String realm, String clientId, String token) {
        return rotate(realm, clientId, token, null, Set.of(), Function.identity());
    }

    /**
     * Exchanges a refresh token for a new one. A requested scope can only narrow the grant, and reusing a spent token
     * revokes the family.
     */
    <T> T rotate(String realm, String clientId, String token, String resource, Set<String> requested,
                 Function<Rotation, T> issue) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) {
            throw invalid();
        }
        String digest = BrowserSecrets.digest(token);
        T result = transaction.execute(status -> {
            var issuer = realms.find(realm).orElseThrow(RefreshFamilies::invalid);
            var family = locked(digest);
            if (family == null || !family.matches(issuer, clientId) || family.current() == null
                    || family.idle() <= clock.millis() || family.expires() <= clock.millis()) {
                return null;
            }
            if (!digest.equals(family.current())) {
                revoke(family);
                return null;
            }
            var saved = family.saved();
            var approved = saved.grant();
            if (resource != null && !approved.resource().equals(resource)) {
                throw OAuthErrors.refused(OAuthErrors.INVALID_TARGET);
            }
            try {
                admitted(approved);
            } catch (ProviderAdmission.Denied denied) {
                revoke(family);
                return null;
            }
            var grant = narrow(issuer, saved, requested);
            String next = BrowserSecrets.random();
            String replacement = BrowserSecrets.digest(next);
            var now = clock.instant();
            if (family.idle() <= now.toEpochMilli() || family.expires() <= now.toEpochMilli()) {
                return null;
            }
            long idle = Math.min(family.expires(), now.plus(policy(saved).idle()).toEpochMilli());
            jdbc.update("update refresh_families set current_digest = ?, idle_expires = ?, payload = ? where id = ?",
                    replacement, idle, protect(family.id(), new Saved(saved.issuer(), grant, saved.device(),
                            saved.remember())), family.id());
            record(family.id(), replacement);
            // If signing fails, roll back the replacement so the holder can retry.
            return Objects.requireNonNull(issue.apply(new Rotation(grant, next)));
        });
        // Refuse only after the transaction has committed the revocation.
        if (result == null) {
            throw invalid();
        }
        return result;
    }

    private void admitted(ApprovedGrant grant) {
        if (grant.evidenceId() != null && !admission.recheck(grant.realm(), grant.subject(), grant.evidenceId())
                .validUntil().equals(grant.evidenceExpiresAt())) {
            throw new ProviderAdmission.Denied();
        }
    }

    private ApprovedGrant narrow(Realm realm, Saved saved, Set<String> requested) {
        var grant = saved.grant();
        var client = client(grant);
        if (!client.getAuthorizationGrantTypes().contains(saved.device() ? DEVICE_CODE : AUTHORIZATION_CODE)
                || !saved.device() && clients.requiresConsent(grant.realm(), grant.clientId()) && !consent.approved(grant)
                || grant.evidenceId() == null
                && realm.users().find(grant.subject()).filter(user -> !user.serviceAccount()).isEmpty()) {
            throw invalid();
        }
        var held = Map.of(grant.resource(), grant.scopes());
        var current = access.stillGranted(realm, grant.subject(), held, null, grant.evidenceId())
                .orElseThrow(RefreshFamilies::invalid);
        var scopes = new HashSet<>(current.scopes());
        if (grant.scopes().contains("openid")) {
            scopes.add("openid");
        }
        scopes.retainAll(client.getScopes());
        if (scopes.isEmpty()) {
            throw invalid();
        }
        if (!scopes.containsAll(requested)) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_SCOPE);
        }
        return new ApprovedGrant(grant.realm(), grant.subject(), grant.clientId(), grant.resource(),
                requested.isEmpty() ? scopes : requested, grant.sessionId(), grant.approvedAt(),
                grant.evidenceId(), grant.evidenceExpiresAt());
    }

    /**
     * @param realm authenticating realm
     * @param clientId public client ID
     * @param token any member of the family, ignored if unknown or bound elsewhere
     */
    public void revoke(String realm, String clientId, String token) {
        if (token != null && token.matches("[A-Za-z0-9_-]{43}")) {
            transaction.executeWithoutResult(status -> {
                var family = locked(BrowserSecrets.digest(token));
                if (family != null && realms.find(realm).filter(r -> family.matches(r, clientId)).isPresent()) {
                    revoke(family);
                }
            });
        }
    }

    private void revoke(Family family) {
        if (jdbc.update("update refresh_families set current_digest = null where id = ? and current_digest is not null",
                family.id()) == 1 && audit != null) {
            var grant = family.saved().grant();
            audit.record("revocation", grant.realm(), grant.subject(), audit.application(grant.resource()), "success", null);
        }
    }

    private String protect(String id, Saved saved) {
        return secrets.encrypt("refresh:" + id, JSON.writeValueAsBytes(saved));
    }

    private void record(String id, String digest) {
        jdbc.update("insert into refresh_tokens(digest, family_id) values (?, ?)", digest, id);
    }

    private Family locked(String digest) {
        return jdbc.query("""
                select id, current_digest, idle_expires, expires_at, payload from refresh_families
                where id = (select family_id from refresh_tokens where digest = ?) for update
                """, (rs, n) -> {
            String id = rs.getString("id");
            var saved = secrets.decrypt("refresh:" + id, rs.getString("payload"))
                    .map(bytes -> JSON.readValue(bytes, Saved.class)).orElseThrow(RefreshFamilies::invalid);
            return new Family(id, rs.getString("current_digest"), rs.getLong("idle_expires"),
                    rs.getLong("expires_at"), saved);
        }, digest).stream().findFirst().orElse(null);
    }

    /** Removes expired families together with every spent digest. */
    public void cleanup() {
        jdbc.update("delete from refresh_families where expires_at <= ?", clock.millis());
    }

    private static OAuth2AuthenticationException invalid() {
        return OAuthErrors.refused(OAuth2ErrorCodes.INVALID_GRANT, "The refresh credential is invalid or expired.");
    }

    private record Saved(String issuer, ApprovedGrant grant, boolean device, boolean remember) {
    }

    private record Family(String id, String current, long idle, long expires, Saved saved) {
        /** Returns whether the family belongs to a realm and client. */
        boolean matches(Realm realm, String clientId) {
            return realm.issuer().equals(saved.issuer()) && realm.name().equals(saved.grant().realm())
                    && saved.grant().clientId().equals(clientId);
        }
    }

    /**
     * @param grant remaining approved rights
     * @param token replacement credential
     */
    public record Rotation(ApprovedGrant grant, String token) {
        /** Never expose a credential in diagnostics. */
        @Override
        public String toString() {
            return "Rotation[]";
        }
    }
}
