package org.chthonios.iam.realm.browser;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Local realm sign-in. Only the ordered user sources check passwords. Neither Basic authentication
 * nor the realm's policy for exchanging passwords for tokens participates here.
 *
 * @since 1.0.0
 */
@Hidden
@Controller
@RequestMapping(IAM_API_PATH + "/realms/{realm}")
class LoginPages {

    private final InteractiveAudit audit;
    private final ExternalLogin external;
    private final ProviderLogout providerLogout;
    private final BrowserCookies cookies;
    private final SessionStore sessions;
    private final AuthorizationPages authorization;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    LoginPages(ExternalLogin external, ProviderLogout providerLogout, BrowserCookies cookies, SessionStore sessions,
               AuthorizationPages authorization, @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc,
               @Qualifier("iamBrowserClock") Clock clock, InteractiveAudit audit) {
        this.audit = audit;
        this.external = external;
        this.providerLogout = providerLogout;
        this.cookies = cookies;
        this.sessions = sessions;
        this.authorization = authorization;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Adds the realm's name and path to every page. */
    @ModelAttribute
    void page(Model model) {
        model.addAttribute("root", cookies.path());
        model.addAttribute("realmName", RealmContext.current().name());
    }

    /** Shows the sign-in page, or the signed-in user. */
    @GetMapping("/login")
    String login(HttpServletRequest request, HttpServletResponse response, Model model) {
        Realm realm = RealmContext.current();
        boolean switching = "true".equals(request.getParameter("switch"));
        if (switching) {
            audit.record("switch", realm.name(), null, null, "requested", null);
        } else {
            var session = sessions.resolve(realm.name(), cookies.handle(request), true);
            if (session.isPresent()) {
                model.addAttribute("subject", session.get().subject());
                return "iam/login";
            }
        }
        return external.choose(model, null, switching);
    }

    /** Starts a sign-in with a provider. */
    @GetMapping("/providers/{registration}")
    String select(@PathVariable("registration") String registration, HttpServletResponse response) {
        return external.select(registration);
    }

    /** Completes a sign-in with a provider. A failure is audited. */
    @GetMapping("/callback/{registration}")
    String callback(@PathVariable("registration") String registration, HttpServletResponse response) {
        try {
            return external.callback(registration, authorization);
        } catch (ProviderAdmission.Denied | SourceUnavailableException error) {
            recordFailure(error);
            return external.failure(reason(error));
        }
    }

    /** Shows why a sign-in with a provider failed. */
    @GetMapping("/login/failure/{reason}")
    String callbackFailure(@PathVariable("reason") String reason, Model model, HttpServletResponse response) {
        return providerFailure(reason, model, response);
    }

    private static String providerFailure(String reason, Model model, HttpServletResponse response) {
        return switch (reason) {
            case "cancelled" -> denied(model, response, 403, "Provider sign-in was cancelled or unsuccessful.");
            case "expired" -> denied(model, response, 401, "Your provider sign-in has expired. Sign in again to continue.");
            case "unavailable" -> denied(model, response, 503, "Your identity provider is unavailable. Please try again later.");
            case "denied" -> denied(model, response, 403, "Your provider sign-in could not be approved.");
            default -> denied(model, response, 400, "This sign-in request is invalid or expired.");
        };
    }

    /** Records and shows why a sign-in with a provider failed. */
    @ExceptionHandler({ProviderAdmission.Denied.class, SourceUnavailableException.class})
    String failure(RuntimeException error, Model model, HttpServletResponse response) {
        page(model);
        recordFailure(error);
        return providerFailure(error, model, response);
    }

    private void recordFailure(RuntimeException error) {
        audit.record("admission", RealmContext.current().name(), null, null,
                error instanceof SourceUnavailableException ? "unavailable" : "denied", null);
    }

    /** Shows the page for a provider's failure. */
    static String providerFailure(RuntimeException error, Model model, HttpServletResponse response) {
        return providerFailure(reason(error), model, response);
    }

    private static String reason(RuntimeException error) {
        if (error instanceof ProviderAdmission.ReauthenticationRequired) {
            return "expired";
        }
        return error instanceof SourceUnavailableException ? "unavailable" : "denied";
    }

    /** Signs a user in with a password. */
    @PostMapping("/login")
    String authenticate(HttpServletRequest request, HttpServletResponse response, Model model) {
        Realm realm = RealmContext.current();
        String username = request.getParameter("username");
        String password = request.getParameter("password");
        if (!external.passwords() || !valid(request, "username", "password", "remember", "_csrf")
                || username == null || username.isBlank() || username.length() > 512 || password == null || password.isBlank()
                || !flag(request, "remember")) {
            return denied(model, response, 400, "Check the sign-in form and try again.");
        }
        String account = BrowserSecrets.digest(realm.name() + ":" + username.toLowerCase(Locale.ROOT));
        if (!reserve(account)) {
            audit.record("login", realm.name(), null, null, "limited", null);
            return denied(model, response, 429, "Too many sign-in attempts. Wait a minute and try again.");
        }
        RealmUser authenticated;
        try {
            authenticated = realm.users().authenticate(username, List.of(password))
                    .filter(user -> !user.serviceAccount()).orElse(null);
        } catch (SourceUnavailableException e) {
            audit.record("login", realm.name(), null, null, "unavailable", null);
            return denied(model, response, 503, "The account directory is unavailable. Please try again later.");
        }
        if (authenticated == null) {
            audit.record("login", realm.name(), null, null, "denied", null);
            return denied(model, response, 401, "Check your username and password and try again.");
        }
        String subject = authenticated.username();
        jdbc.update("delete from browser_login_limits where account_digest = ?", account);
        if (sessions.revoke(realm.name(), cookies.handle(request), false) > 0) {
            audit.record("switch", realm.name(), subject, null, "success", null);
        }
        boolean remember = cookies.policy(realm).rememberMe() && "true".equals(request.getParameter("remember"));
        String handle = sessions.open(realm.name(), subject, remember);
        audit.login(realm.name(), subject, authenticated.source());
        cookies.session(response, handle, remember);
        if (cookies.continuation(request) != null) {
            return redirect(response, authorization.resume(cookies.continuation(request), handle));
        }
        return redirect(response, "/login");
    }

    // Reserve before checking the password so concurrent requests cannot race through an empty window.
    private boolean reserve(String account) {
        long now = clock.millis();
        jdbc.update("delete from browser_login_limits where expires_at <= ?", now);
        try {
            jdbc.update("insert into browser_login_limits(account_digest, attempts, expires_at) values (?, 1, ?)",
                    account, now + Duration.ofMinutes(1).toMillis());
            return true;
        } catch (DuplicateKeyException e) {
            return jdbc.update("update browser_login_limits set attempts = attempts + 1 "
                    + "where account_digest = ? and attempts < 5", account) == 1;
        }
    }

    /** Signs the user out of this session or of all their sessions. */
    @PostMapping("/logout")
    String logout(HttpServletRequest request, HttpServletResponse response, Model model) {
        if (!valid(request, "all", "_csrf") || !flag(request, "all")) {
            return denied(model, response, 400, "Check the sign-out form and try again.");
        }
        var logout = sessions.logout(RealmContext.current().name(), cookies.handle(request),
                "true".equals(request.getParameter("all")));
        if (logout != null) {
            audit.record("true".equals(request.getParameter("all")) ? "logout-all" : "logout",
                    RealmContext.current().name(), logout.subject(), null, "success", null);
        }
        cookies.session(response, null, false);
        response.setStatus(303);
        response.setHeader("Location", providerLogout.afterRevocation(response, logout == null ? null : logout.provider()));
        return null;
    }

    /** Shows that the user is signed out, with a warning when the provider could not be told. */
    @GetMapping("/signed-out")
    String signedOut(HttpServletRequest request, HttpServletResponse response, Model model) {
        if (valid(request, "failed") && "true".equals(request.getParameter("failed"))) {
            model.addAttribute("warning", true);
        } else if (!request.getParameterMap().isEmpty() && (!valid(request, "state")
                || !providerLogout.returned(request, response))) {
            response.setStatus(400);
            model.addAttribute("warning", true);
        }
        return "iam/signed-out";
    }

    /** Serves the pages' style sheet. */
    @GetMapping(value = "/assets/login.css", produces = "text/css")
    @ResponseBody
    ClassPathResource styles() {
        return new ClassPathResource("static/iam/login.css");
    }

    /** Serves the pages' logo. */
    @GetMapping(value = "/assets/tentacles.jpeg", produces = MediaType.IMAGE_JPEG_VALUE)
    @ResponseBody
    ClassPathResource logo() {
        return new ClassPathResource("static/iam/tentacles.jpeg");
    }

    /** Returns whether a form has only the expected fields, each sent once. */
    static boolean valid(HttpServletRequest request, String... fields) {
        Set<String> allowed = Set.of(fields);
        return request.getParameterMap().entrySet().stream()
                .allMatch(e -> allowed.contains(e.getKey()) && e.getValue().length == 1);
    }

    private static boolean flag(HttpServletRequest request, String name) {
        String value = request.getParameter(name);
        return value == null || "true".equals(value) || "false".equals(value);
    }

    private String redirect(HttpServletResponse response, String path) {
        response.setStatus(303);
        response.setHeader("Location", cookies.path() + path);
        return null;
    }

    /** Shows a refusal with a status and message. */
    static String denied(Model model, HttpServletResponse response, int status, String message) {
        response.setStatus(status);
        model.addAttribute("message", message);
        return "iam/denied";
    }
}
