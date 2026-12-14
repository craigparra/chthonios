package org.chthonios.iam.realm.browser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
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
@Controller
@RequestMapping(IAM_API_PATH + "/realms/{realm}")
class LoginPages {

    private final BrowserCookies cookies;
    private final SessionStore sessions;
    private final AuthorizationPages authorization;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    LoginPages(BrowserCookies cookies, SessionStore sessions, AuthorizationPages authorization,
               @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc,
               @Qualifier("iamBrowserClock") Clock clock) {
        this.cookies = cookies;
        this.sessions = sessions;
        this.authorization = authorization;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @ModelAttribute
    void page(Model model) {
        model.addAttribute("root", cookies.path());
        model.addAttribute("realmName", RealmContext.current().name());
    }

    @GetMapping("/login")
    String login(HttpServletRequest request, Model model) {
        Realm realm = RealmContext.current();
        sessions.resolve(realm.name(), cookies.handle(request), true)
                .ifPresent(session -> model.addAttribute("subject", session.subject()));
        model.addAttribute("remember", cookies.policy(realm).rememberMe());
        return "iam/login";
    }

    @PostMapping("/login")
    String authenticate(HttpServletRequest request, HttpServletResponse response, Model model) {
        Realm realm = RealmContext.current();
        String username = request.getParameter("username");
        String password = request.getParameter("password");
        if (!valid(request, "username", "password", "remember", "_csrf") || username == null || username.isBlank()
                || username.length() > 512 || password == null || password.isBlank()
                || !flag(request, "remember")) {
            return denied(model, response, 400, "Check the sign-in form and try again.");
        }
        String account = BrowserSecrets.digest(realm.name() + ":" + username.toLowerCase(Locale.ROOT));
        if (!reserve(account)) {
            return denied(model, response, 429, "Too many sign-in attempts. Wait a minute and try again.");
        }
        String subject;
        try {
            subject = realm.users().authenticate(username, List.of(password))
                    .filter(user -> !user.serviceAccount()).map(user -> user.username()).orElse(null);
        } catch (SourceUnavailableException e) {
            return denied(model, response, 503, "The account directory is unavailable. Please try again later.");
        }
        if (subject == null) {
            return denied(model, response, 401, "Check your username and password and try again.");
        }
        jdbc.update("delete from browser_login_limits where account_digest = ?", account);
        sessions.revoke(realm.name(), cookies.handle(request), false);
        boolean remember = cookies.policy(realm).rememberMe() && "true".equals(request.getParameter("remember"));
        String handle = sessions.open(realm.name(), subject, remember);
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

    @PostMapping("/logout")
    String logout(HttpServletRequest request, HttpServletResponse response, Model model) {
        if (!valid(request, "all", "_csrf") || !flag(request, "all")) {
            return denied(model, response, 400, "Check the sign-out form and try again.");
        }
        sessions.revoke(RealmContext.current().name(), cookies.handle(request), "true".equals(request.getParameter("all")));
        cookies.session(response, null, false);
        return redirect(response, "/signed-out");
    }

    @GetMapping("/signed-out")
    String signedOut() {
        return "iam/signed-out";
    }

    @GetMapping(value = "/assets/login.css", produces = "text/css")
    @ResponseBody
    ClassPathResource styles() {
        return new ClassPathResource("static/iam/login.css");
    }

    @GetMapping(value = "/assets/tentacles.jpeg", produces = MediaType.IMAGE_JPEG_VALUE)
    @ResponseBody
    ClassPathResource logo() {
        return new ClassPathResource("static/iam/tentacles.jpeg");
    }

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

    private static String denied(Model model, HttpServletResponse response, int status, String message) {
        response.setStatus(status);
        model.addAttribute("message", message);
        return "iam/denied";
    }
}
