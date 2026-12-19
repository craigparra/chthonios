package org.chthonios.iam.realm.browser;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.RealmProperties.Interactive;
import org.chthonios.iam.realm.oauth.RealmSecurity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.DeferredCsrfToken;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;

import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Each rendered form gets an independent, single-use CSRF token backed by an encrypted SQL attempt.
 * The tab's HttpOnly cookie and current SSO handle bind the token to the browser and account.
 *
 * @since 1.0.0
 */
@Component
final class BrowserCookies implements CsrfTokenRepository {

    private static final String ACTION = BrowserCookies.class.getName() + ".action";
    private static final String CONTINUATION = BrowserCookies.class.getName() + ".continuation";
    private static final String BINDING = BrowserCookies.class.getName() + ".binding";
    private static final int MAX_PENDING = 16;
    private final HttpServletRequest currentRequest;
    private final RealmProperties properties;
    private final AttemptStore attempts;
    private final String root;

    BrowserCookies(RealmProperties properties, AttemptStore attempts, @Value(IAM_API_PATH) String apiPath,
                   HttpServletRequest currentRequest) {
        this.currentRequest = currentRequest;
        this.properties = properties;
        this.attempts = attempts;
        root = RealmSecurity.root(apiPath);
    }

    /** Returns a realm's browser sign-in settings. */
    Interactive policy(Realm realm) {
        var settings = properties.realms().get(realm.name());
        return settings == null ? Interactive.DEFAULT : settings.interactive();
    }

    /** Returns the path of the current realm. */
    String path() {
        return root + "/" + RealmContext.current().name();
    }

    /** Returns the session handle from the current realm's cookie. */
    String handle(HttpServletRequest request) {
        return read(request, "iam-" + RealmContext.current().name());
    }

    /**
     * Writes the session cookie, which lasts past the browser session only when remembered. A null handle deletes it.
     */
    void session(HttpServletResponse response, String handle, boolean remember) {
        Realm realm = RealmContext.current();
        var age = handle == null ? Duration.ZERO : remember ? policy(realm).remembered().maximum() : Duration.ofSeconds(-1);
        write(response, "iam-" + realm.name(), handle, age);
    }

    // Store the validated continuation with the single-use form. It never travels in a hidden input.
    /** Ties a form to its action and to the request it continues. */
    void bind(HttpServletRequest request, String action, String continuation) {
        request.setAttribute(ACTION, path() + action);
        request.setAttribute(CONTINUATION, continuation);
    }

    /** Returns what the submitted form continues. */
    String continuation(HttpServletRequest request) {
        return (String) request.getAttribute(CONTINUATION);
    }

    @Override
    public CsrfToken generateToken(HttpServletRequest request) {
        // Spring asks for a fresh token even when rejecting an invalid POST. Do not persist those.
        if (!request.getMethod().equals("GET")) {
            return token(BrowserSecrets.random());
        }
        Realm realm = RealmContext.current();
        String binding = BrowserSecrets.random();
        request.setAttribute(BINDING, binding);
        return token(attempts.save(new AttemptStore.Attempt(realm.name(), "csrf", continuation(request), realm.issuer(),
                null, null, (String) request.getAttribute(ACTION), null, binding + ":" + handle(request))));
    }

    @Override
    public void saveToken(CsrfToken token, HttpServletRequest request, HttpServletResponse response) {
        if (token != null && request.getAttribute(BINDING) instanceof String binding) {
            pending(request, response, "form-", token.getToken(), binding);
        }
    }

    /** Saves a sign-in attempt and binds it to this browser with a cookie. Returns its state value. */
    String correlate(HttpServletResponse response, AttemptStore.Attempt attempt, String binding) {
        String state = attempts.save(attempt);
        pending(currentRequest, response, "oidc-", state, binding);
        return state;
    }

    // Browsers normally send older cookies first for the same path. Keep recent tabs
    // independent, accounting for cookies already set or consumed in this response.
    private void pending(HttpServletRequest request, HttpServletResponse response, String prefix,
                         String state, String binding) {
        var names = new LinkedHashSet<String>();
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (cookie.getName().matches(prefix + "[A-Za-z0-9_-]{43}")) {
                    names.add(cookie.getName());
                }
            }
        }
        for (String header : response.getHeaders("Set-Cookie")) {
            if (header.startsWith(prefix)) {
                String name = header.substring(0, header.indexOf('='));
                if (header.startsWith(name + "=;")) {
                    names.remove(name);
                } else {
                    names.add(name);
                }
            }
        }
        while (names.size() >= MAX_PENDING) {
            write(response, names.removeFirst(), null, Duration.ZERO);
        }
        write(response, prefix + BrowserSecrets.digest(state), binding, Duration.ofMinutes(5));
    }

    /** Returns the attempt that this browser started, once only, or null. */
    AttemptStore.Attempt consume(HttpServletRequest request, HttpServletResponse response, String state) {
        if (state == null || !state.matches("[A-Za-z0-9_-]{43}")) {
            return null;
        }
        String name = "oidc-" + BrowserSecrets.digest(state);
        String binding = read(request, name);
        write(response, name, null, Duration.ZERO);
        return attempts.consume(state, binding).orElse(null);
    }

    private static String formCookie(String state) {
        return "form-" + BrowserSecrets.digest(state);
    }

    @Override
    public DeferredCsrfToken loadDeferredToken(HttpServletRequest request, HttpServletResponse response) {
        String state = request.getParameter("_csrf");
        if ("POST".equals(request.getMethod()) && state != null && state.matches("[A-Za-z0-9_-]{43}")) {
            write(response, formCookie(state), null, Duration.ZERO);
        }
        return CsrfTokenRepository.super.loadDeferredToken(request, response);
    }

    @Override
    public CsrfToken loadToken(HttpServletRequest request) {
        String state = request.getParameter("_csrf");
        if (!"POST".equals(request.getMethod()) || state == null || !state.matches("[A-Za-z0-9_-]{43}")) {
            return null;
        }
        String binding = read(request, formCookie(state));
        Realm realm = RealmContext.current();
        return binding == null ? null : attempts.consume(state, binding + ":" + handle(request))
                .filter(a -> "csrf".equals(a.client()) && realm.name().equals(a.realm()) && realm.issuer().equals(a.issuer()))
                .filter(a -> a.callback() == null || a.callback().equals(request.getRequestURI()))
                .map(a -> {
                    request.setAttribute(CONTINUATION, a.target());
                    return token(state);
                }).orElse(null);
    }

    private static CsrfToken token(String state) {
        return new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", state);
    }

    private static String read(HttpServletRequest request, String name) {
        String value = null;
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (name.equals(cookie.getName())) {
                    if (value != null) {
                        return null;
                    }
                    value = cookie.getValue();
                }
            }
        }
        return value;
    }

    private void write(HttpServletResponse response, String name, String value, Duration age) {
        boolean secure = URI.create(RealmContext.current().issuer()).getScheme().equalsIgnoreCase("https");
        response.addHeader("Set-Cookie", ResponseCookie.from(name, value == null ? "" : value)
                .path(path()).httpOnly(true).sameSite("Lax").secure(secure).maxAge(age).build().toString());
    }
}
