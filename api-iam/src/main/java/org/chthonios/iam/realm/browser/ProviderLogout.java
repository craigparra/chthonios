package org.chthonios.iam.realm.browser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.RealmProperties.Provider;
import org.chthonios.iam.realm.Realms;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Optional;

import static org.chthonios.iam.realm.browser.OidcProvider.encode;

/** Only a configured registration can supply a logout endpoint. IAM always owns the return address. */
@Component
final class ProviderLogout {
    private final RealmProperties properties;
    private final Realms realms;
    private final BrowserCookies cookies;
    private final OidcProvider oidc;

    ProviderLogout(RealmProperties properties, Realms realms, BrowserCookies cookies, OidcProvider oidc) {
        this.properties = properties;
        this.realms = realms;
        this.cookies = cookies;
        this.oidc = oidc;
    }

    private Optional<Provider> enabled(String realm, String registration) {
        if (registration == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(properties.realms().get(realm)).map(r -> r.providers().get(registration))
                .filter(p -> p.enabled() && p.upstreamLogout());
    }

    /** Returns where to sign out of a provider, when provider sign-out is enabled. */
    Optional<URI> destination(String realm, String registration, String state) {
        return enabled(realm, registration).map(provider -> {
            var endpoint = oidc.endpoint(provider, oidc.discover(provider), "end_session_endpoint");
            var back = realms.find(realm).orElseThrow().issuer() + "/signed-out";
            return URI.create(endpoint + "?client_id=" + encode(provider.clientId())
                    + "&post_logout_redirect_uri=" + encode(back) + "&state=" + encode(state));
        });
    }

    /** Returns where to send the browser after its session ends: the provider's sign-out page, or the local one. */
    String afterRevocation(HttpServletResponse response, String registration) {
        var realm = RealmContext.current();
        var provider = enabled(realm.name(), registration);
        String local = cookies.path() + "/signed-out";
        if (provider.isEmpty()) {
            return local;
        }
        try {
            String binding = BrowserSecrets.random();
            String state = cookies.correlate(response, new AttemptStore.Attempt(realm.name(), "logout",
                    registration, provider.get().issuerUri().toString(), null, null, realm.issuer() + "/signed-out",
                    null, binding), binding);
            return destination(realm.name(), registration, state).orElseThrow().toString();
        } catch (RuntimeException failure) {
            return local + "?failed=true";
        }
    }

    /** Returns whether the browser has come back from the provider sign-out that it started. */
    boolean returned(HttpServletRequest request, HttpServletResponse response) {
        var realm = RealmContext.current();
        var attempt = cookies.consume(request, response, request.getParameter("state"));
        return attempt != null && "logout".equals(attempt.client()) && realm.name().equals(attempt.realm())
                && (realm.issuer() + "/signed-out").equals(attempt.callback())
                && enabled(realm.name(), attempt.target()).filter(p -> p.issuerUri().toString().equals(attempt.issuer())).isPresent();
    }
}
