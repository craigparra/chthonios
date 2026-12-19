package org.chthonios.iam.realm.browser;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.oauth.CodeGrant.Request;
import org.chthonios.iam.realm.oauth.CodeGrant;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import tools.jackson.databind.json.JsonMapper;

import java.net.URLEncoder;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/** Browser-only authorization. The entered password and the consent decision never share a form. */
@Hidden
@Controller
@RequestMapping(IAM_API_PATH + "/realms/{realm}")
class AuthorizationPages {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ExternalLogin external;
    private final BrowserCookies cookies;
    private final AttemptStore attempts;
    private final SessionStore sessions;
    private final CodeGrant codes;
    private final InteractiveAudit audit;

    AuthorizationPages(ExternalLogin external, BrowserCookies cookies, AttemptStore attempts,
                       SessionStore sessions, CodeGrant codes, InteractiveAudit audit) {
        this.audit = audit;
        this.external = external;
        this.cookies = cookies;
        this.attempts = attempts;
        this.sessions = sessions;
        this.codes = codes;
    }

    /** Adds the realm's name and path to every page. */
    @ModelAttribute
    void page(Model model) {
        model.addAttribute("root", cookies.path());
        model.addAttribute("realmName", RealmContext.current().name());
    }

    /** Shows why a sign-in provider refused or could not be reached. */
    @ExceptionHandler({ProviderAdmission.Denied.class, SourceUnavailableException.class})
    String failure(RuntimeException error, Model model, HttpServletResponse response) {
        page(model);
        return LoginPages.providerFailure(error, model, response);
    }

    /** Returns the path that continues a request after a password sign-in. */
    String resume(String continuation, String handle) {
        if (DevicePages.CONTINUATION.equals(continuation)) {
            return "/device";
        }
        var realm = RealmContext.current();
        String state = attempts.save(new AttemptStore.Attempt(realm.name(), "authorization", continuation,
                realm.issuer(), null, null, null, null, handle));
        return "/oauth2/authorize?resume=" + state;
    }

    // Another tab can complete its own sign-in before this tab follows the redirect. Keep
    // the browser proof independent of the rotating SSO cookie, and require both on return.
    /** Returns the path that continues a request after a provider sign-in. It is bound to this browser. */
    String resumeExternal(String continuation, String identityId, HttpServletResponse response) {
        if (DevicePages.CONTINUATION.equals(continuation)) {
            return "/device";
        }
        var realm = RealmContext.current();
        String binding = BrowserSecrets.random();
        String state = cookies.correlate(response, new AttemptStore.Attempt(realm.name(), "external-authorization",
                continuation, realm.issuer(), null, null, null, identityId, binding), binding);
        return "/oauth2/authorize?resume=" + state;
    }

    /** Handles an authorisation request. It signs the user in, asks for consent or returns a code. */
    @GetMapping("/oauth2/authorize")
    String authorize(HttpServletRequest request, HttpServletResponse response, Model model) {
        var realm = RealmContext.current();
        String handle = cookies.handle(request);
        Request parameters = parameters(request, response, handle);
        if (parameters == null || !codes.allowed(parameters)) {
            return invalid(response, model);
        }
        var session = sessions.resolve(realm.name(), handle, true);
        model.addAttribute("client", parameters.clientId());
        if (request.getParameter("switch") != null && session.isPresent()) {
            return external.choose(model, JSON.writeValueAsString(parameters), true);
        }
        if (session.isEmpty()) {
            if (request.getParameter("resume") != null || request.getParameter("switch") != null) {
                return invalid(response, model);
            }
            return external.choose(model, JSON.writeValueAsString(parameters), false);
        }
        String code = issue(parameters, session.get(), false);
        if (code != null) {
            return redirect(response, parameters, code);
        }
        String continuation = JSON.writeValueAsString(parameters);
        cookies.bind(request, "/consent", continuation);
        String state = attempts.save(new AttemptStore.Attempt(realm.name(), "switch", continuation,
                realm.issuer(), null, null, null, null, handle));
        model.addAttribute("switchUrl", cookies.path() + "/oauth2/authorize?switch=" + state);
        model.addAttribute("subject", session.get().subject());
        model.addAttribute("resource", parameters.resource());
        model.addAttribute("scopes", new TreeSet<>(parameters.scopes()));
        return "iam/consent";
    }

    private Request parameters(HttpServletRequest request, HttpServletResponse response, String handle) {
        var realm = RealmContext.current();
        boolean switching = request.getParameter("switch") != null;
        String field = switching ? "switch" : "resume";
        String purpose = switching ? "switch" : "authorization";
        if (request.getParameter(field) != null && LoginPages.valid(request, field)) {
            String state = request.getParameter(field);
            var externalResume = switching ? null : cookies.consume(request, response, state);
            if (externalResume != null) {
                if (!"external-authorization".equals(externalResume.client())
                        || !realm.name().equals(externalResume.realm()) || !realm.issuer().equals(externalResume.issuer())
                        || sessions.identity(realm.name(), handle).filter(i -> i.id().equals(externalResume.localPath())).isEmpty()) {
                    return null;
                }
                return JSON.readValue(externalResume.target(), Request.class);
            }
            return attempts.consume(state, handle)
                    .filter(a -> purpose.equals(a.client()) && realm.name().equals(a.realm())
                            && realm.issuer().equals(a.issuer()))
                    .map(a -> JSON.readValue(a.target(), Request.class)).orElse(null);
        }
        if (!LoginPages.valid(request, "client_id", "redirect_uri", "response_type", "resource", "scope",
                "code_challenge", "code_challenge_method", "nonce", "state")
                || !"code".equals(request.getParameter("response_type"))
                || !"S256".equals(request.getParameter("code_challenge_method"))
                || request.getParameter("scope") == null) {
            return null;
        }
        return new Request(request.getParameter("client_id"), request.getParameter("redirect_uri"),
                request.getParameter("resource"), Set.copyOf(Arrays.asList(request.getParameter("scope").split(" "))),
                request.getParameter("code_challenge"), request.getParameter("nonce"), request.getParameter("state"));
    }

    /** Records whether the user allowed or denied an application, and continues its request. */
    @PostMapping("/consent")
    String consent(HttpServletRequest request, HttpServletResponse response, Model model) {
        String decision = request.getParameter("decision");
        if (!LoginPages.valid(request, "_csrf", "decision") || cookies.continuation(request) == null
                || !("allow".equals(decision) || "deny".equals(decision))) {
            return invalid(response, model);
        }
        var parameters = JSON.readValue(cookies.continuation(request), Request.class);
        var session = sessions.resolve(RealmContext.current().name(), cookies.handle(request), true);
        if (session.isEmpty() || !codes.allowed(parameters)) {
            return invalid(response, model);
        }
        if ("deny".equals(decision)) {
            denied(parameters, session.get());
            return redirect(response, parameters, "");
        }
        return redirect(response, parameters, issue(parameters, session.get(), true));
    }

    private String issue(Request parameters, SessionStore.Session session, boolean approved) {
        try {
            return codes.issue(parameters, session, approved);
        } catch (OAuth2AuthenticationException e) {
            denied(parameters, session);
            return "";
        }
    }

    private void denied(Request parameters, SessionStore.Session session) {
        audit.record("approval", session.realm(), session.subject(), audit.application(parameters.resource()),
                "denied", null);
    }

    private String redirect(HttpServletResponse response, Request request, String code) {
        String target = request.redirect() + (request.redirect().contains("?") ? "&" : "?")
                + (code.isEmpty() ? "error=access_denied" : "code=" + code)
                + (request.state() == null ? "" : "&state=" + URLEncoder.encode(request.state(), UTF_8))
                + "&iss=" + URLEncoder.encode(RealmContext.current().issuer(), UTF_8);
        response.setStatus(303);
        response.setHeader("Location", target);
        return null;
    }

    private String invalid(HttpServletResponse response, Model model) {
        response.setStatus(400);
        model.addAttribute("message", "This authorization request is invalid or expired. Return to the application.");
        return "iam/denied";
    }
}
