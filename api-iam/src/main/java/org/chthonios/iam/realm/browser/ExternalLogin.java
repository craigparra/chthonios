package org.chthonios.iam.realm.browser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.RealmProperties.Provider;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.user.ExternalIdentities;
import org.chthonios.iam.realm.user.ProviderAdmission.Denied;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;
import org.springframework.ui.Model;
import org.springframework.web.context.annotation.RequestScope;

import java.util.ArrayList;
import java.util.Map;

import static org.chthonios.iam.realm.browser.OidcProvider.encode;

/** A callback's consumed correlation and verified result live only for the current request. */
@Component
@RequestScope
class ExternalLogin {
    private final InteractiveAudit audit;
    private final RealmProperties properties;
    private final BrowserCookies cookies;
    private final SessionStore sessions;
    private final ExternalIdentities identities;
    private final ProviderAdmission admission;
    private final OidcProvider oidc;
    private final HttpServletRequest request;
    private final HttpServletResponse response;
    private AttemptStore.Attempt pending;
    private String consumed;
    private String identityId;

    ExternalLogin(RealmProperties properties, BrowserCookies cookies, SessionStore sessions,
                  ExternalIdentities identities, ProviderAdmission admission, OidcProvider oidc,
                  HttpServletRequest request, HttpServletResponse response, InteractiveAudit audit) {
        this.audit = audit;
        this.properties = properties;
        this.cookies = cookies;
        this.sessions = sessions;
        this.identities = identities;
        this.admission = admission;
        this.oidc = oidc;
        this.request = request;
        this.response = response;
    }

    boolean passwords() {
        var settings = properties.realms().get(RealmContext.current().name());
        return settings == null || !settings.sources().isEmpty();
    }

    private Map<String, Provider> registrations() {
        var settings = properties.realms().get(RealmContext.current().name());
        return settings == null ? Map.of() : settings.providers();
    }

    String choose(Model model, String continuation, boolean switching) {
        var realm = RealmContext.current();
        var policy = cookies.policy(realm);
        var enabled = registrations().entrySet().stream().filter(e -> e.getValue().enabled()).toList();
        if (!switching && !passwords() && enabled.size() == 1 && policy.autoRedirect()) {
            return start(enabled.getFirst().getKey(), continuation, false, false);
        }
        var options = new ArrayList<Option>();
        enabled.forEach(entry -> {
            String key = entry.getKey();
            var provider = entry.getValue();
            String binding = BrowserSecrets.random();
            String state = cookies.correlate(response, new AttemptStore.Attempt(realm.name(), "choice/" + key,
                    continuation, realm.issuer(), null, null, provider.issuerUri().toString(),
                    switching ? "switch" : null, binding), binding);
            options.add(new Option(provider.displayName() == null ? key : provider.displayName(),
                    cookies.path() + "/providers/" + key + "?state=" + state));
        });
        model.addAttribute("providers", options);
        model.addAttribute("passwords", passwords());
        model.addAttribute("remember", policy.rememberMe());
        cookies.bind(request, "/login", continuation);
        return "iam/login";
    }

    String select(String registration) {
        var realm = RealmContext.current();
        var choice = cookies.consume(request, response, request.getParameter("state"));
        var provider = registrations().get(registration);
        String remember = request.getParameter("remember");
        if (choice == null || provider == null || !provider.enabled() || !LoginPages.valid(request, "state", "remember")
                || !realm.name().equals(choice.realm()) || !realm.issuer().equals(choice.issuer())
                || !("choice/" + registration).equals(choice.client())
                || !provider.issuerUri().toString().equals(choice.callback())
                || remember != null && !"true".equals(remember)) {
            throw new Denied();
        }
        return start(registration, choice.target(), "switch".equals(choice.localPath()),
                remember != null && cookies.policy(realm).rememberMe());
    }

    private String start(String key, String continuation, boolean switching, boolean remember) {
        var realm = RealmContext.current();
        var provider = registrations().get(key);
        var endpoint = oidc.endpoint(provider, oidc.discover(provider), "authorization_endpoint");
        String binding = BrowserSecrets.random();
        var attempt = new AttemptStore.Attempt(realm.name(), "login/" + key, continuation, provider.issuerUri().toString(),
                BrowserSecrets.random(), BrowserSecrets.random(), realm.issuer() + "/callback/" + key,
                (remember ? "remember/" : "session/") + provider.clientId(), binding);
        String state = cookies.correlate(response, attempt, binding);
        response.setStatus(303);
        response.setHeader("Location", endpoint + "?response_type=code&scope=openid&client_id=" + encode(provider.clientId())
                + "&redirect_uri=" + encode(attempt.callback()) + "&state=" + state + "&nonce=" + attempt.nonce()
                + "&code_challenge_method=S256&code_challenge=" + BrowserSecrets.digest(attempt.verifier())
                + (switching ? "&prompt=select_account" : ""));
        return null;
    }

    String callback(String registration, AuthorizationPages authorization) {
        var realm = RealmContext.current();
        String state = request.getParameter("state");
        pending = cookies.consume(request, response, state);
        var provider = registrations().get(registration);
        String issuer = request.getParameter("iss");
        if (pending == null || provider == null || !provider.enabled() || !realm.name().equals(pending.realm())
                || !("login/" + registration).equals(pending.client())
                || !provider.issuerUri().toString().equals(pending.issuer())
                || !pending.localPath().equals((remember() ? "remember/" : "session/") + provider.clientId())
                || !(realm.issuer() + "/callback/" + registration).equals(pending.callback())
                || issuer != null && !pending.issuer().equals(issuer)
                || !LoginPages.valid(request, "code", "state", "iss", "session_state", "error", "error_description", "error_uri")) {
            return failure("invalid");
        }
        String code = request.getParameter("code");
        if (request.getParameter("error") != null || code == null || code.isBlank()) {
            return failure("cancelled");
        }
        consumed = state;
        String handle = finish(realm.name(), registration, oidc.exchange(provider, pending, code), state);
        cookies.session(response, handle, remember());
        response.setStatus(303);
        response.setHeader("Location", cookies.path() + (pending.target() == null ? "/login"
                : authorization.resumeExternal(pending.target(), identityId, response)));
        return null;
    }

    String failure(String reason) {
        response.setStatus(303);
        response.setHeader("Location", cookies.path() + "/login/failure/" + reason);
        return null;
    }

    private boolean remember() {
        return pending.localPath().startsWith("remember/");
    }

    String finish(String realm, String registration, OidcUser user, String state) {
        if (state == null || !state.equals(consumed) || !pending.realm().equals(realm)
                || !pending.client().equals("login/" + registration)
                || !pending.nonce().equals(user.getNonce()) || !pending.issuer().equals(user.getIssuer().toString())) {
            throw new Denied();
        }
        consumed = null;
        var linked = identities.resolve(realm, registrations().get(registration).issuerUri(),
                user.getSubject(), user.getIdToken().getClaims());
        var evidence = admission.check(linked);
        identityId = linked.id();
        if (sessions.revoke(realm, cookies.handle(request), false) > 0) {
            audit.record("switch", realm, linked.subject(), null, "success", null);
        }
        String handle = sessions.open(realm, linked.subject(), remember(), evidence);
        audit.login(realm, linked.subject(), registration);
        return handle;
    }

    record Option(String name, String url) {}
}
