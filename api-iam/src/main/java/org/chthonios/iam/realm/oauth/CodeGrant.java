package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.browser.InteractiveAudit;
import org.chthonios.iam.realm.browser.SessionStore.Session;
import org.chthonios.iam.realm.browser.SessionStore;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_GRANT;

/**
 * Issues short-lived PKCE codes and checks a live realm session and the current grants at exchange.
 *
 * @since 1.0.0
 */
@Component
public final class CodeGrant {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final InteractiveAudit audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final BrowserSecrets secrets;
    private final SessionStore sessions;
    private final InteractiveClients clients;
    private final AccessService access;
    private final ConsentStore consent;

    CodeGrant(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, @Qualifier("iamBrowserClock") Clock clock,
              BrowserSecrets secrets, SessionStore sessions, InteractiveClients clients, AccessService access,
              ConsentStore consent, InteractiveAudit audit) {
        this.audit = audit;
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        this.clock = clock;
        this.secrets = secrets;
        this.sessions = sessions;
        this.clients = clients;
        this.access = access;
        this.consent = consent;
    }

    /**
     * @param request authorization parameters received by the browser endpoint
     * @return whether this registration allows the exact callback, resource and scopes
     */
    public boolean allowed(Request request) {
        var realm = RealmContext.current();
        return request.resource() != null && request.redirect() != null && !request.scopes().isEmpty()
                && request.challenge() != null && request.challenge().matches("[A-Za-z0-9_-]{43}")
                && (!request.scopes().contains("openid") || request.nonce() != null && !request.nonce().isBlank())
                && clients.find(realm.name(), request.clientId()).filter(client ->
                        client.getAuthorizationGrantTypes().contains(AUTHORIZATION_CODE)
                        && client.getRedirectUris().contains(request.redirect())
                        && InteractiveClients.resources(client).contains(request.resource())
                        && client.getScopes().containsAll(request.scopes())).isPresent();
    }

    /**
     * @param request the validated parameters
     * @param session the live authenticated session
     * @param approved whether this submission explicitly approved the request
     * @return a fresh code or null when consent is still needed
     */
    public String issue(Request request, Session session, boolean approved) {
        var realm = RealmContext.current();
        if (!realm.name().equals(session.realm()) || !allowed(request)) {
            throw invalid();
        }
        var grant = new ApprovedGrant(session.realm(), session.subject(), request.clientId(), request.resource(),
                request.scopes(), session.id(), clock.instant(), session.evidenceId(), session.evidenceExpiresAt());
        if (grant.evidenceId() != null) {
            requireParent(grant);
        }
        requireAccess(grant);
        if (clients.requiresConsent(grant.realm(), grant.clientId()) && !consent.approved(grant)) {
            if (!approved) {
                return null;
            }
            consent.remember(grant);
        }
        String code = BrowserSecrets.random();
        String digest = BrowserSecrets.digest(code);
        var saved = new Saved(realm.issuer(), clients.builtIn(grant.realm(), grant.clientId()), request, grant);
        String payload = secrets.encrypt("code:" + digest, JSON.writeValueAsBytes(saved));
        jdbc.update("delete from browser_codes where expires_at <= ?", clock.millis());
        jdbc.update("insert into browser_codes(code_digest, expires_at, payload) values (?, ?, ?)",
                digest, grant.approvedAt().plusSeconds(60).toEpochMilli(), payload);
        audit.record("approval", realm.name(), grant.subject(), audit.application(grant.resource()), "success", null);
        return code;
    }

    private Session requireParent(ApprovedGrant grant) {
        return sessions.resolveById(grant.realm(), grant.sessionId(), false)
                .filter(session -> grant.subject().equals(session.subject())
                        && Objects.equals(grant.evidenceId(), session.evidenceId())
                        && Objects.equals(grant.evidenceExpiresAt(), session.evidenceExpiresAt()))
                .orElseThrow(CodeGrant::invalid);
    }

    private void requireAccess(ApprovedGrant grant) {
        var realm = RealmContext.current();
        if (grant.evidenceId() == null
                && realm.users().find(grant.subject()).filter(user -> !user.serviceAccount()).isEmpty()) {
            throw invalid();
        }
        // OpenID describes the authentication, never a resource permission. An empty scope selection
        // means "all" to AccessService, so never copy that result into the approved scopes.
        var requested = new HashSet<>(grant.scopes());
        requested.remove("openid");
        var granted = access.forUser(realm, grant.subject(), requested, Set.of(grant.resource()), grant.evidenceId());
        if (!granted.scopes().containsAll(requested)) {
            throw invalid();
        }
    }

    /**
     * @param code opaque authorization code
     * @param clientId authenticated application's browser registration
     * @param redirect exact registered callback
     * @param verifier original PKCE verifier
     * @return the approved grant once only
     */
    public ApprovedGrant redeem(String code, String clientId, URI redirect, String verifier) {
        return exchange(code, clientId, Objects.toString(redirect, null), verifier).grant();
    }

    /**
     * Checks the correlation values from a trusted application's pending attempt before consuming a code.
     *
     * @param code opaque authorization code
     * @param clientId authenticated application's browser registration
     * @param redirect exact registered callback
     * @param verifier original PKCE verifier
     * @param state expected browser state
     * @param nonce expected OpenID nonce
     * @return the grant and its parent, locked until the enclosing transaction completes
     */
    public Redemption redeem(String code, String clientId, URI redirect, String verifier, String state, String nonce) {
        var exchanged = exchange(code, clientId, Objects.toString(redirect, null), verifier,
                saved -> saved.builtIn() && state != null && state.equals(saved.request().state())
                        && nonce != null && nonce.equals(saved.request().nonce())
                        && saved.grant().scopes().contains("openid"));
        return new Redemption(exchanged.saved().grant(), exchanged.parent());
    }

    /**
     * @param grant approved first-party access
     * @param parent verified session used to authorize the application handle
     */
    public record Redemption(ApprovedGrant grant, Session parent) {
    }

    private record Exchange(Saved saved, Session parent) {
    }

    /** Exchanges a code for its grant. Refuses the codes of built-in clients. */
    Saved exchange(String code, String clientId, String redirect, String verifier) {
        return exchange(code, clientId, redirect, verifier, saved -> !saved.builtIn()).saved();
    }

    private Exchange exchange(String code, String clientId, String redirect, String verifier, Predicate<Saved> flow) {
        try {
            var exchanged = consume(code, clientId, redirect, verifier, flow);
            var grant = exchanged.saved().grant();
            audit.record("redemption", grant.realm(), grant.subject(), audit.application(grant.resource()), "success", null);
            return exchanged;
        } catch (OAuth2AuthenticationException denied) {
            audit.record("redemption", RealmContext.current().name(), null, audit.application(clientId), "denied", null);
            throw denied;
        }
    }

    private Exchange consume(String code, String clientId, String redirect, String verifier, Predicate<Saved> flow) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{43}") || verifier == null
                || !verifier.matches("[A-Za-z0-9._~-]{43,128}")) {
            throw invalid();
        }
        var realm = RealmContext.current();
        String digest = BrowserSecrets.digest(code);
        return transaction.execute(status -> {
            Saved saved = jdbc.query("select payload from browser_codes where code_digest = ? for update",
                            (rs, n) -> rs.getString(1), digest).stream().findFirst()
                    .flatMap(payload -> secrets.decrypt("code:" + digest, payload))
                    .map(bytes -> JSON.readValue(bytes, Saved.class)).orElseThrow(CodeGrant::invalid);
            var grant = saved.grant();
            var request = saved.request();
            if (!realm.name().equals(grant.realm()) || !realm.issuer().equals(saved.issuer())
                    || saved.builtIn() != clients.builtIn(grant.realm(), grant.clientId()) || !flow.test(saved)
                    || !grant.clientId().equals(clientId) || !request.redirect().equals(redirect)
                    || !request.challenge().equals(BrowserSecrets.digest(verifier)) || !allowed(request)
                    || clients.requiresConsent(grant.realm(), clientId) && !consent.approved(grant)) {
                throw invalid();
            }
            // Admission denial revokes in a separate transaction. Never repeat that check
            // once this transaction has acquired the session row lock.
            var parent = requireParent(grant);
            try {
                requireAccess(grant);
            } catch (OAuth2AuthenticationException e) {
                throw invalid();
            }
            if (jdbc.update("delete from browser_codes where code_digest = ? and expires_at > ?",
                    digest, clock.millis()) != 1) {
                throw invalid();
            }
            return new Exchange(saved, parent);
        });
    }

    private static OAuth2AuthenticationException invalid() {
        return OAuthErrors.refused(INVALID_GRANT, "The authorization code is invalid or expired.");
    }

    /** An authorisation request and the grant that the user approved. */
    record Saved(String issuer, boolean builtIn, Request request, ApprovedGrant grant) {
        @Override
        public String toString() {
            return "Saved[]";
        }
    }

    /**
     * @param clientId public registration
     * @param redirect exact callback string
     * @param resource single requested audience
     * @param scopes scope set including any OpenID request
     * @param challenge S256 challenge
     * @param nonce OpenID nonce
     * @param state opaque client correlation
     */
    public record Request(String clientId, String redirect, String resource, Set<String> scopes, String challenge,
                          String nonce, String state) {
        /** Keep callback parameters private. */
        @Override
        public String toString() {
            return "Request[]";
        }
    }

    /**
     * @param realm authenticating realm
     * @param subject user who signed in
     * @param clientId approved public client
     * @param resource single approved audience
     * @param scopes approved scopes
     * @param sessionId internal parent session ID
     * @param approvedAt time this authorization was granted
     * @param evidenceId opaque sign-in reference or null for a local sign-in
     * @param evidenceExpiresAt exclusive evidence deadline or null for a local sign-in
     */
    public record ApprovedGrant(String realm, String subject, String clientId, String resource, Set<String> scopes,
                                String sessionId, Instant approvedAt, String evidenceId, Instant evidenceExpiresAt) {
        /** Creates an approval for a local sign-in. */
        public ApprovedGrant(String realm, String subject, String clientId, String resource, Set<String> scopes,
                             String sessionId, Instant approvedAt) {
            this(realm, subject, clientId, resource, scopes, sessionId, approvedAt, null, null);
        }

        /** Freeze the approved scope set. */
        public ApprovedGrant {
            if ((evidenceId == null) != (evidenceExpiresAt == null) || evidenceId != null && evidenceId.isBlank()) {
                throw new IllegalArgumentException("Invalid membership evidence");
            }
            scopes = Set.copyOf(scopes);
        }

        /** Keep session details private. */
        @Override
        public String toString() {
            return "ApprovedGrant[]";
        }
    }
}
