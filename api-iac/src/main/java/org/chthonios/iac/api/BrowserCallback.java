package org.chthonios.iac.api;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.net.URLEncoder;
import java.time.Clock;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.conf.Properties.IAC_API_PATH;
import static org.chthonios.iac.api.BrowserNavigation.*;

/** Browser-only entry points. The application never accepts a caller-supplied issuer or redirect URL. */
@Hidden
@RestController
@RequestMapping(IAC_API_PATH + "/login")
final class BrowserCallback {
    private final BrowserNavigation navigation;
    private final Clock clock;

    BrowserCallback(BrowserNavigation navigation, @Qualifier("iacBrowserClock") Clock clock) {
        this.navigation = navigation;
        this.clock = clock;
    }

    /** Shows the page where a browser user chooses the realm to sign in to. */
    @GetMapping("/choose")
    void choose(HttpServletRequest request, HttpServletResponse response) throws IOException {
        protect(response);
        String path = request.getParameter("path");
        if (!navigation.browser(request) || !only(request, "path") || !navigation.local(path)) {
            response.setStatus(400);
            return;
        }
        page(response, "Choose a realm");
        for (String realm : navigation.realms.names()) {
            String url = navigation.root + "/login/start?realm=" + realm + "&path=" + URLEncoder.encode(path, UTF_8);
            String label = realm.equals(navigation.realms.names().getFirst()) ? "Continue with " : "Switch to ";
            response.getWriter().println("<p><a href=\"" + HtmlUtils.htmlEscape(url) + "\">" + label + realm + "</a></p>");
        }
    }

    /** Starts a sign-in to the chosen realm that returns to a local path. */
    @GetMapping("/start")
    void start(HttpServletRequest request, HttpServletResponse response) {
        protect(response);
        if (!navigation.browser(request) || !only(request, "realm", "path")) {
            response.setStatus(400);
            return;
        }
        navigation.start(response, request.getParameter("realm"), request.getParameter("path"));
    }

    /** Completes a sign-in when IAM redirects the browser back, or redirects to the failure page. */
    @GetMapping("/callback")
    void callback(HttpServletRequest request, HttpServletResponse response) {
        protect(response);
        if (!navigation.browser(request)) {
            response.setStatus(400);
            return;
        }
        int status;
        try {
            status = complete(request, response);
        } catch (Exception unavailable) {
            status = 503;
        }
        if (status != 0) redirect(response, navigation.root + "/login/failed?status=" + status);
    }

    private int complete(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String state = request.getParameter("state");
        if (!opaque(state)) return 400;
        String name = navigation.session + "-" + state;
        String value = read(request, name);
        if (value == null || !value.contains(".")) return 400;
        String realm = value.substring(0, value.indexOf('.'));
        String binding = value.substring(value.indexOf('.') + 1);
        if (!opaque(binding) || !navigation.realms.names().contains(realm)
                || !navigation.issuer(realm).equals(request.getParameter("iss"))) return 400;
        if (only(request, "state", "iss", "error") && "access_denied".equals(request.getParameter("error"))) {
            navigation.cookie(response, name, "", 0);
            return 403;
        }
        String code = request.getParameter("code");
        if (!only(request, "state", "iss", "code") || !opaque(code)) return 400;
        var reply = navigation.iam.complete(realm, state, code, binding);
        if (reply.status() != 200) return switch (reply.status()) {
            case 400, 403 -> reply.status();
            default -> 503;
        };
        var body = reply.body();
        String handle = body.get("handle").asString();
        String path = body.get("path").asString();
        if (!opaque(handle) || !navigation.local(path) || !navigation.issuer(realm).equals(body.get("issuer").asString())) {
            return 400;
        }
        long expires = body.get("expires_at").asLong();
        long age = expires == 0 ? -1 : (expires - clock.millis()) / 1000;
        if (expires != 0 && age <= 0) return 403;
        navigation.cookie(response, name, "", 0);
        navigation.cookie(response, navigation.session, realm + "." + handle, age);
        redirect(response, path);
        return 0;
    }

    /** Shows why a sign-in failed, with links for changing account. */
    @GetMapping("/failed")
    void failed(HttpServletRequest request, HttpServletResponse response) throws IOException {
        protect(response);
        if (!navigation.browser(request)) {
            response.setStatus(400);
            return;
        }
        int status = switch (String.valueOf(request.getParameter("status"))) {
            case "503" -> 503;
            case "403" -> 403;
            default -> 400;
        };
        response.setStatus(status);
        navigation.accountLinks(response, status == 503 ? "Sign-in is unavailable" : "Sign-in could not be completed");
    }

    private static boolean only(HttpServletRequest request, String... fields) {
        var parameters = request.getParameterMap();
        return parameters.keySet().equals(Set.of(fields)) && parameters.values().stream().allMatch(v -> v.length == 1);
    }
}
