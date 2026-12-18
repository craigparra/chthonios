package org.chthonios.user.connect;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.sdk.BrowserIam;
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.conf.UserSecurity;
import org.chthonios.user.conf.UserSettings;
import org.chthonios.user.service.UserAccess;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Clock;
import java.util.NoSuchElementException;
import java.util.Set;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAM_BASE_URL;

/**
 * Browser-only entry points for connecting an external account. The gateway keeps its own application session with
 * IAM, as IAC does: an IAM browser sign-in leaves an opaque handle in a cookie, and each request resolves it to a
 * short-lived token. A connect then binds its state to that person and to a fresh {@code __Host-} cookie in this
 * browser.
 *
 * <p>Pages carry one fixed word, never provider text or identifiers, and nothing here is logged.</p>
 */
@RestController
final class ConnectApi {
    static final String BINDING = "__Host-user-connect";
    private static final String LOGIN_CALLBACK = "/user/login/callback";
    private static final String INSTANCE = "[a-z][a-z0-9-]{0,62}";
    private static final String REALM = "[a-z0-9-]{1,63}";

    private final ConnectService connect;
    private final UserSecurity security;
    private final UserAccess access;
    private final UserSettings settings;
    private final BrowserIam iam;
    private final Clock clock;
    private final String application;
    private final String session;
    private final String iamBase;
    private final boolean signIn;
    private final boolean secure;

    ConnectApi(ConnectService connect, UserSecurity security, UserAccess access, UserSettings settings, Iam iam,
               @Qualifier("userClock") Clock clock, @Value(IAM_BASE_URL) String iamBase,
               @Value("${chthonios.service.user.application-id:user}") String application,
               @Value("${chthonios.service.user.client.id:}") String id,
               @Value("${chthonios.service.user.client.secret:}") String secret,
               @Value("${chthonios.service.user.base-url:}") String root,
               @Value("${chthonios.base-url:}") String base) {
        if (!application.matches("[a-z0-9-]+")) throw new IllegalArgumentException("Invalid user application ID");
        this.connect = connect;
        this.security = security;
        this.access = access;
        this.settings = settings;
        this.clock = clock;
        this.application = application;
        this.iamBase = iamBase;
        session = "user-" + application;
        signIn = !id.isBlank();
        this.iam = signIn ? new BrowserIam(iam, id, secret) : null;
        String origin = !root.isBlank() ? root : base;
        secure = origin.regionMatches(true, 0, "https:", 0, 6);
    }

    /** Starts a connect for the signed-in person, signing them in through IAM first if this browser has no session. */
    @GetMapping("/user/connect/{instance}")
    void start(HttpServletRequest request, HttpServletResponse response, @PathVariable("instance") String instance)
            throws IOException {
        protect(response);
        String realm = request.getParameter("realm");
        if (!browser(request) || !only(request, "realm") || !instance.matches(INSTANCE) || !realm.matches(REALM)
                || !settings.realms().containsKey(realm)) {
            page(response, 400, "Failed");
            return;
        }
        if (!connect.enabled() || !signIn) {
            page(response, 503, "Failed");
            return;
        }
        if (!connect.offers(realm, instance)) {
            page(response, 404, "Failed");
            return;
        }
        String path = "/user/connect/" + instance + "?realm=" + realm;
        String value = read(request, session);
        try {
            if (value != null && value.startsWith(realm + ".") && opaque(value.substring(realm.length() + 1))) {
                var reply = iam.resolve(realm, value.substring(realm.length() + 1));
                if (reply.status() == 200) {
                    String token = reply.body().path("access_token").asString();
                    if (token.startsWith("pat-")) {
                        page(response, 503, "Failed");
                        return;
                    }
                    var caller = security.check(token);
                    if (!realm.equals(access.require(caller, UserAccess.Operation.SELF, null))) {
                        page(response, 403, "Failed");
                        return;
                    }
                    var started = connect.start(realm, caller.subject(), instance);
                    cookie(response, BINDING, started.binding(), ConnectStates.LIFETIME.toSeconds());
                    redirect(response, started.authorization().toString());
                    return;
                }
                if (reply.status() != 401 || !"invalid_token".equals(reply.body().path("error").asString())) {
                    page(response, reply.status() == 403 ? 403 : 503, "Failed");
                    return;
                }
            }
            if (value != null) cookie(response, session, "", 0);
            signIn(response, realm, path);
        } catch (UnauthorisedAccessException denied) {
            page(response, 403, "Failed");
        } catch (NoSuchElementException unknown) {
            page(response, 404, "Failed");
        } catch (Exception unavailable) {
            page(response, 503, "Failed");
        }
    }

    private void signIn(HttpServletResponse response, String realm, String path) throws Exception {
        String binding = ConnectStates.random();
        var reply = iam.start(realm, application, path, binding);
        if (reply.status() != 200) {
            page(response, reply.status() == 403 ? 403 : 503, "Failed");
            return;
        }
        String state = reply.body().path("state").asString();
        String url = reply.body().path("authorization_url").asString();
        if (!opaque(state) || !issuer(realm).equals(reply.body().path("issuer").asString())
                || !url.startsWith(issuer(realm) + "/oauth2/authorize?")) {
            page(response, 503, "Failed");
            return;
        }
        cookie(response, session + "-" + state, realm + "." + binding, 300);
        redirect(response, url);
    }

    /** IAM's return from the sign-in: opens this browser's session and goes back to the connect. */
    @GetMapping(LOGIN_CALLBACK)
    void signedIn(HttpServletRequest request, HttpServletResponse response) throws IOException {
        protect(response);
        int status;
        try {
            status = browser(request) ? complete(request, response) : 400;
        } catch (Exception unavailable) {
            status = 503;
        }
        if (status != 0) page(response, status, "Failed");
    }

    private int complete(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String state = request.getParameter("state");
        if (!opaque(state)) return 400;
        String name = session + "-" + state;
        String value = read(request, name);
        if (value == null || !value.contains(".")) return 400;
        String realm = value.substring(0, value.indexOf('.'));
        String binding = value.substring(value.indexOf('.') + 1);
        if (!opaque(binding) || !settings.realms().containsKey(realm)
                || !issuer(realm).equals(request.getParameter("iss"))) return 400;
        if (only(request, "state", "iss", "error") && "access_denied".equals(request.getParameter("error"))) {
            cookie(response, name, "", 0);
            return 403;
        }
        String code = request.getParameter("code");
        if (!only(request, "state", "iss", "code") || !opaque(code) || !signIn) return 400;
        var reply = iam.complete(realm, state, code, binding);
        if (reply.status() != 200) return switch (reply.status()) {
            case 400, 403 -> reply.status();
            default -> 503;
        };
        var body = reply.body();
        String handle = body.path("handle").asString();
        String path = body.path("path").asString();
        if (!opaque(handle) || !local(path, realm) || !issuer(realm).equals(body.path("issuer").asString())) {
            return 400;
        }
        long expires = body.path("expires_at").asLong();
        long age = expires == 0 ? -1 : (expires - clock.millis()) / 1000;
        if (expires != 0 && age <= 0) return 403;
        cookie(response, name, "", 0);
        cookie(response, session, realm + "." + handle, age);
        redirect(response, path);
        return 0;
    }

    /**
     * The provider's return. The flow is the one this browser started; the account is linked to the person who
     * started it.
     */
    @GetMapping("/user/connect/{instance}/callback")
    void callback(HttpServletRequest request, HttpServletResponse response, @PathVariable("instance") String instance)
            throws IOException {
        protect(response);
        String state = request.getParameter("state");
        boolean error = request.getParameter("error") != null && request.getParameter("code") == null
                && request.getParameterMap().keySet().stream()
                .allMatch(Set.of("state", "error", "error_description", "error_uri")::contains)
                && request.getParameterMap().values().stream().allMatch(v -> v.length == 1);
        if (!browser(request) || !instance.matches(INSTANCE) || state == null
                || !error && !only(request, "state", "code")) {
            page(response, 400, "Failed");
            return;
        }
        if (!connect.enabled()) {
            page(response, 503, "Failed");
            return;
        }
        String binding = read(request, BINDING);
        ConnectService.Outcome outcome;
        try {
            outcome = error ? connect.abandon(instance, state, binding)
                    : connect.finish(instance, state, request.getParameter("code"), binding);
        } catch (RuntimeException unavailable) {
            // The store failed, for example a serialization retry; the state may or may not be spent.
            outcome = ConnectService.Outcome.UNAVAILABLE;
        }
        if (binding != null) cookie(response, BINDING, "", 0);
        page(response, outcome.status(), outcome.word());
    }

    private String issuer(String realm) {
        return iamBase + "/realms/" + realm;
    }

    private boolean local(String path, String realm) {
        return path.matches("/user/connect/" + INSTANCE + "\\?realm=" + realm);
    }

    static boolean opaque(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{43}");
    }

    /** A plain browser navigation: no API credentials of any kind. */
    private static boolean browser(HttpServletRequest request) {
        for (String header : new String[]{"Authorization", IAM_TOKEN, IAM_PASSPHRASE, IAM_AUTHORIZATION,
                IAM_PASSWORD, CLUSTER_PASSPHRASE}) {
            if (request.getHeader(header) != null) return false;
        }
        return true;
    }

    private static boolean only(HttpServletRequest request, String... fields) {
        var parameters = request.getParameterMap();
        return parameters.keySet().equals(Set.of(fields)) && parameters.values().stream().allMatch(v -> v.length == 1);
    }

    /** The cookie's value, or "" when the browser sent it twice. */
    static String read(HttpServletRequest request, String name) {
        String found = null;
        if (request.getCookies() != null) {
            for (var cookie : request.getCookies()) {
                if (name.equals(cookie.getName())) {
                    if (found != null) return "";
                    found = cookie.getValue();
                }
            }
        }
        return found;
    }

    private void cookie(HttpServletResponse response, String name, String value, long seconds) {
        // The binding cookie is host-only on every path and always Secure, as its prefix requires; the provider's
        // redirect back is a top-level GET, which SameSite=Lax lets it ride.
        boolean binding = name.equals(BINDING);
        String path = binding ? "/" : name.equals(session) ? "/user" : LOGIN_CALLBACK;
        response.addHeader("Set-Cookie", ResponseCookie.from(name, value).httpOnly(true).sameSite("Lax")
                .secure(binding || secure).path(path).maxAge(seconds).build().toString());
    }

    private static void protect(HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; sandbox");
    }

    private static void redirect(HttpServletResponse response, String url) {
        response.setStatus(303);
        response.setHeader("Location", url);
    }

    private static void page(HttpServletResponse response, int status, String word) throws IOException {
        response.setStatus(status);
        response.setContentType("text/html;charset=UTF-8");
        response.getWriter().print("<!doctype html><html lang=en><title>" + word + "</title><h1>" + word + "</h1>");
    }
}
