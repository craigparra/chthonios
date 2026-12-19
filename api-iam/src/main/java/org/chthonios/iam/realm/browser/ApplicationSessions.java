package org.chthonios.iam.realm.browser;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.ApplicationCatalog;
import org.chthonios.iam.realm.access.ApplicationCatalog.Application;
import org.chthonios.iam.realm.oauth.CodeGrant;
import org.chthonios.iam.realm.oauth.CodeGrant.ApprovedGrant;
import org.chthonios.iam.realm.oauth.InteractiveClients;
import org.chthonios.iam.realm.oauth.InteractiveTokens;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.iam.realm.web.OAuthErrors.refused;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.ACCESS_DENIED;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_REQUEST;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_TOKEN;

/** Issues opaque application cookies and resolves each one against the live realm session. */
@Component
final class ApplicationSessions {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final InteractiveAudit audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ApplicationCatalog catalog;
    private final InteractiveClients clients;
    private final AttemptStore attempts;
    private final CodeGrant codes;
    private final SessionStore sessions;
    private final AccessService access;
    private final InteractiveTokens tokens;

    ApplicationSessions(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, ApplicationCatalog catalog,
                        InteractiveClients clients, AttemptStore attempts, CodeGrant codes, SessionStore sessions,
                        AccessService access, InteractiveTokens tokens, InteractiveAudit audit) {
        this.audit = audit;
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        this.catalog = catalog;
        this.clients = clients;
        this.attempts = attempts;
        this.codes = codes;
        this.sessions = sessions;
        this.access = access;
        this.tokens = tokens;
    }

    /** Starts a sign-in that returns to a local path of the application, bound to one browser. */
    Map<String, String> start(String machine, String id, String path, String binding) {
        var realm = RealmContext.current();
        var app = application(machine, id);
        if (!opaque(binding) || !local(app, path)) {
            throw refused(INVALID_REQUEST);
        }
        String verifier = BrowserSecrets.random();
        String nonce = BrowserSecrets.random();
        String target = JSON.writeValueAsString(new Target(id, machine, app.audience()));
        String state = attempts.save(new AttemptStore.Attempt(realm.name(), app.browserClient(), target, realm.issuer(),
                nonce, verifier, app.callback().toString(), path, binding));
        // Request authentication. Resource permissions are evaluated separately at every resolution.
        String url = UriComponentsBuilder.fromUriString(realm.issuer()).path("/oauth2/authorize")
                .queryParam("response_type", "code").queryParam("client_id", app.browserClient())
                .queryParam("redirect_uri", "{callback}").queryParam("resource", "{audience}")
                .queryParam("scope", "openid").queryParam("nonce", nonce).queryParam("state", state)
                .queryParam("code_challenge_method", "S256").queryParam("code_challenge", BrowserSecrets.digest(verifier))
                .encode().buildAndExpand(app.callback(), app.audience()).toUriString();
        return Map.of("authorization_url", url, "issuer", realm.issuer(), "state", state);
    }

    /** Exchanges the code from a sign-in for a session. A refusal is audited. */
    Map<String, Object> complete(String machine, String state, String code, String binding) {
        try {
            return redeem(machine, state, code, binding);
        } catch (OAuth2AuthenticationException denied) {
            audit.record("callback", RealmContext.current().name(), null, audit.application(machine), "denied", null);
            throw denied;
        }
    }

    private Map<String, Object> redeem(String machine, String state, String code, String binding) {
        if (!opaque(state) || !opaque(code) || !opaque(binding)) {
            throw refused(INVALID_REQUEST);
        }
        var realm = RealmContext.current();
        // A swapped code, wrong machine or failed insert must roll back both consumptions.
        return transaction.execute(status -> {
            var attempt = attempts.consume(state, binding)
                    .filter(a -> realm.name().equals(a.realm()) && realm.issuer().equals(a.issuer()) && a.verifier() != null)
                    .orElseThrow(() -> refused(INVALID_REQUEST));
            var target = JSON.readValue(attempt.target(), Target.class);
            var app = application(machine, target.id());
            if (!machine.equals(target.machine()) || !app.audience().equals(target.audience())) {
                throw refused(ACCESS_DENIED);
            }
            if (!app.browserClient().equals(attempt.client()) || !app.callback().toString().equals(attempt.callback())
                    || !local(app, attempt.localPath())) {
                throw refused(ACCESS_DENIED);
            }
            var redemption = codes.redeem(code, app.browserClient(), app.callback(), attempt.verifier(),
                    state, attempt.nonce());
            if (!app.audience().equals(redemption.grant().resource())) {
                throw refused(ACCESS_DENIED);
            }
            var parent = redemption.parent();
            String handle = BrowserSecrets.random();
            jdbc.update("""
                    insert into browser_app_handles(handle_digest, session_id, application, machine, audience, issuer, callback)
                    values (?, ?, ?, ?, ?, ?, ?)
                    """, BrowserSecrets.digest(handle), parent.id(), app.id(), machine, app.audience(), realm.issuer(),
                    attempt.callback());
            return Map.of("handle", handle, "path", attempt.localPath(), "issuer", realm.issuer(),
                    "expires_at", parent.remembered() ? parent.expiresAt().toEpochMilli() : 0L);
        });
    }

    /** Returns an access token for a session handle. A failure is audited. */
    String resolve(String machine, String handle) {
        try {
            return resolveHandle(machine, handle);
        } catch (OAuth2AuthenticationException denied) {
            audit.record("resolve", RealmContext.current().name(), null, audit.application(machine), "denied", null);
            throw denied;
        } catch (RuntimeException failure) {
            audit.record("resolve", RealmContext.current().name(), null, audit.application(machine), "unavailable", null);
            throw failure;
        }
    }

    private String resolveHandle(String machine, String handle) {
        if (!opaque(handle)) {
            throw refused(INVALID_TOKEN);
        }
        var realm = RealmContext.current();
        return transaction.execute(status -> {
            var reference = jdbc.query("""
                    select h.* from browser_app_handles h join browser_sessions s on s.id = h.session_id
                    where h.handle_digest = ? and s.realm = ? and h.issuer = ?
                    """, (rs, n) -> new Reference(rs.getString("session_id"), rs.getString("application"),
                    rs.getString("machine"), rs.getString("audience"), rs.getString("callback")),
                    BrowserSecrets.digest(handle), realm.name(), realm.issuer()).stream().findFirst()
                    .orElseThrow(() -> refused(INVALID_TOKEN));
            var app = application(machine, reference.app());
            if (!machine.equals(reference.machine()) || !app.audience().equals(reference.audience())
                    || !app.callback().toString().equals(reference.callback())) {
                throw refused(ACCESS_DENIED);
            }
            var parent = sessions.resolveById(realm.name(), reference.parent(), true)
                    .orElseThrow(() -> refused(INVALID_TOKEN));
            if (parent.evidenceId() == null && realm.users().find(parent.subject()).filter(user -> !user.serviceAccount()).isEmpty()) {
                throw refused(ACCESS_DENIED);
            }
            Set<String> scopes;
            try {
                // Never more than the application declares, and only what the person is granted of that.
                scopes = access.forUser(realm, parent.subject(), app.scopes(),
                        Set.of(app.audience()), parent.evidenceId()).scopes();
            } catch (OAuth2AuthenticationException e) {
                throw refused(ACCESS_DENIED);
            }
            var grant = new ApprovedGrant(realm.name(), parent.subject(), app.browserClient(), app.audience(),
                    scopes, parent.id(), parent.createdAt(), parent.evidenceId(), parent.evidenceExpiresAt());
            return tokens.forRequest(grant, parent.idleExpiresAt());
        });
    }

    private Application application(String machine, String id) {
        String realm = RealmContext.current().name();
        if (id == null) {
            throw refused(INVALID_REQUEST);
        }
        Application app;
        try {
            app = catalog.require(realm, id);
        } catch (IllegalArgumentException e) {
            throw refused(ACCESS_DENIED);
        }
        if (!app.machineClient().equals(machine) || clients.find(realm, app.browserClient()).isEmpty()) {
            throw refused(ACCESS_DENIED);
        }
        return app;
    }

    private static boolean opaque(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{43}");
    }

    private static boolean local(Application app, String path) {
        if (path == null || path.length() > 4096) {
            return false;
        }
        String root = app.publicRoot().getRawPath();
        String[] parts = path.split("[?]", 2);
        String location = parts[0];
        if (!location.matches("/[a-zA-Z0-9._~/-]*") || location.contains("//")
                || !location.equals(root) && !location.startsWith(root + "/")
                || location.startsWith(root + "/login/")) {
            return false;
        }
        for (String segment : location.split("/")) {
            if (segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        if (parts.length == 2) {
            Set<String> seen = new HashSet<>();
            for (String param : parts[1].split("&", -1)) {
                if (!param.matches("(apiVersion|key|start|end|from|to|offset|limit|download)=[A-Za-z0-9._~:/-]+")
                        || !seen.add(param.substring(0, param.indexOf('=')))) {
                    return false;
                }
            }
        }
        return true;
    }

    private record Target(String id, String machine, String audience) {}

    private record Reference(String parent, String app, String machine, String audience, String callback) {}
}
