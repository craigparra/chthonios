package org.chthonios.iam.realm.browser;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.ShippedGrants;
import org.chthonios.iam.realm.access.ApplicationCatalog;
import org.chthonios.iam.realm.oauth.DeviceGrant;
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

import java.util.List;
import java.util.TreeSet;

import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/** Sign in first, enter a code, then explicitly approve or deny it on a separately bound form. */
@Hidden
@Controller
@RequestMapping(IAM_API_PATH + "/realms/{realm}")
class DevicePages {

    // A fixed marker, distinct from serialized authorization parameters. Never accept a return URL.
    static final String CONTINUATION = "device";
    private final InteractiveAudit audit;
    private final ApplicationCatalog catalog;
    private final ShippedGrants shipped;
    private final DeviceGrant devices;
    private final ExternalLogin external;
    private final BrowserCookies cookies;
    private final SessionStore sessions;
    private final AttemptStore attempts;

    DevicePages(DeviceGrant devices, ExternalLogin external, BrowserCookies cookies,
                SessionStore sessions, AttemptStore attempts, InteractiveAudit audit,
                ApplicationCatalog catalog, ShippedGrants shipped) {
        this.catalog = catalog;
        this.shipped = shipped;
        this.audit = audit;
        this.devices = devices;
        this.external = external;
        this.cookies = cookies;
        this.sessions = sessions;
        this.attempts = attempts;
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

    /** Shows that a device request is invalid or has expired. */
    @ExceptionHandler(OAuth2AuthenticationException.class)
    String invalid(HttpServletResponse response, Model model) {
        page(model);
        return LoginPages.denied(model, response, 400,
                "This device request is invalid or unavailable. Check the code and try again.");
    }

    /** Shows the form for a device code, or the request to review once a code is entered. */
    @GetMapping("/device")
    String show(HttpServletRequest request, HttpServletResponse response, Model model) {
        var realm = RealmContext.current();
        String handle = cookies.handle(request);
        String state = request.getParameter("review");
        if (!LoginPages.valid(request, "review")) {
            return invalid(response, model);
        }
        var session = sessions.resolve(realm.name(), handle, true);
        if (session.isEmpty()) {
            return state == null ? external.choose(model, CONTINUATION, false) : invalid(response, model);
        }
        model.addAttribute("subject", session.get().subject());
        String code = null;
        if (state != null) {
            code = attempts.consume(state, handle)
                    .filter(a -> CONTINUATION.equals(a.client()) && realm.name().equals(a.realm())
                            && realm.issuer().equals(a.issuer()))
                    .map(AttemptStore.Attempt::target).orElse(null);
            var pending = devices.review(code, handle);
            model.addAttribute("code", code);
            model.addAttribute("client", pending.clientId());
            model.addAttribute("resource", pending.resource());
            model.addAttribute("applications", shipped.iamAudience().equals(pending.resource())
                    ? List.of("IAM") : catalog.applicationsFor(realm.name(), pending.resource()));
            model.addAttribute("scopes", new TreeSet<>(pending.scopes()));
            model.addAttribute("remember", pending.remember());
        }
        cookies.bind(request, "/device", code);
        return "iam/device";
    }

    /** Handles an entered device code or the user's decision on a request. */
    @PostMapping("/device")
    String submit(HttpServletRequest request, HttpServletResponse response, Model model) {
        var realm = RealmContext.current();
        String handle = cookies.handle(request);
        String code = cookies.continuation(request);
        if (code == null) {
            String input = request.getParameter("user_code");
            if (!LoginPages.valid(request, "_csrf", "user_code") || input == null || input.length() > 16
                    || sessions.resolve(realm.name(), handle, false).isEmpty()) {
                return invalid(response, model);
            }
            String state = attempts.save(new AttemptStore.Attempt(realm.name(), CONTINUATION, input.strip(),
                    realm.issuer(), null, null, null, null, handle));
            response.setStatus(303);
            response.setHeader("Location", cookies.path() + "/device?review=" + state);
            return null;
        }
        String decision = request.getParameter("decision");
        if (!LoginPages.valid(request, "_csrf", "decision") || !("allow".equals(decision) || "deny".equals(decision))) {
            return invalid(response, model);
        }
        var reviewed = devices.decideAndReport(code, handle, "allow".equals(decision));
        audit.record("device-approval", realm.name(), reviewed.subject(),
                audit.application(reviewed.resource()), "allow".equals(decision) ? "success" : "denied", null);
        model.addAttribute("decision", decision);
        return "iam/device";
    }
}
