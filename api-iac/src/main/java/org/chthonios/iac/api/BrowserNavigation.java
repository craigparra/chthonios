package org.chthonios.iac.api;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.auth.TrustedRealms;
import org.chthonios.core.lang.InteractiveLoginRequiredException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.sdk.BrowserIam;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.conf.IacApplication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * Applies IAM browser references only to navigations handled by IAC resource controllers.
 * The regular service chain has already processed any explicit credentials.
 *
 * @since 1.0.0
 */
@Component
public final class BrowserNavigation implements HandlerInterceptor {
    private static final Logger LOG = LoggerFactory.getLogger(BrowserNavigation.class);
    private static final Pattern RESOURCE = Pattern.compile(
            "/(?:namespaces/[^/]+/[^/]+(?:/[^/]+(?:/(?:[^/]+|-/revisions|-/parent))?)?"
                    + "|documents/[^/]+/[^/]+|kinds/[^/]+(?:/[^/]+)?|json-schemas/[^/]+)");
    private static final SecureRandom RANDOM = new SecureRandom();
    @Autowired(required = false)
    private MeterRegistry metrics = Metrics.globalRegistry;
    private final boolean enabled;
    private final boolean secure;
    private final String application;
    private final TokenChecker tokens;
    final TrustedRealms realms;
    final BrowserIam iam;
    final String root;
    final String session;

    BrowserNavigation(IacApplication app, TrustedRealms realms, BrowserIam iam, TokenChecker tokens,
                      @Value(IAC_INTERACTIVE_AUTH) boolean enabled, @Value(IAC_API_PATH) String path,
                      @Value(IAC_BASE_URL) String publicRoot, @Value(BASE_URL) String base) {
        application = app.id();
        session = "iac-" + application;
        this.realms = realms;
        this.iam = iam;
        this.tokens = tokens;
        this.enabled = enabled;
        String prefix = path.strip().replaceAll("^/+|/+$", "");
        root = prefix.isEmpty() ? "" : "/" + prefix;
        URI origin = URI.create(!publicRoot.isBlank() ? publicRoot : !base.isBlank() ? base : realms.baseUrl());
        secure = "https".equalsIgnoreCase(origin.getScheme());
        if (enabled && (!allowed(origin) || !allowed(URI.create(realms.baseUrl())))) {
            throw new IllegalArgumentException("Browser login requires HTTPS or a loopback HTTP origin");
        }
    }

    private static boolean allowed(URI uri) {
        return uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawQuery() == null
                && uri.getRawFragment() == null && ("https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme())
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost().toLowerCase(Locale.ROOT)));
    }

    /** @return whether an anonymous denial on this resource GET may initiate login */
    public boolean eligible(HttpServletRequest request) {
        return browser(request) && local(destination(request))
                && request.getParameter("dryRun") == null && request.getParameter("drRun") == null;
    }

    /** Returns whether a request is a plain browser page visit, not an API, CLI or background request. */
    boolean browser(HttpServletRequest request) {
        if (!enabled || !"GET".equals(request.getMethod())) return false;
        for (String header : List.of("Authorization", IAM_TOKEN, IAM_PASSPHRASE, IAM_AUTHORIZATION,
                IAM_PASSWORD, IAC_DRY_RUN, CLI_CHANNEL, CLI_COMMAND_LINE, CLI_ARGS, "X-Requested-With", "Purpose", "Sec-Purpose")) {
            if (request.getHeader(header) != null) return false;
        }
        String agent = request.getHeader("User-Agent");
        if (agent != null && agent.matches("(?i)^(curl|wget|chth|httpie|python-requests)(/.*)?$")) return false;
        String mode = request.getHeader("Sec-Fetch-Mode");
        String dest = request.getHeader("Sec-Fetch-Dest");
        if (mode != null && !"navigate".equals(mode) || dest != null && !"document".equals(dest)) return false;
        try {
            double html = 0;
            double other = 0;
            for (var type : MediaType.parseMediaTypes(Collections.list(request.getHeaders("Accept")))) {
                if ("text".equals(type.getType()) && "html".equals(type.getSubtype())) {
                    html = type.getQualityValue();
                } else if (!type.isWildcardType() && !"application/xhtml+xml".equals(type.toString())) {
                    other = Math.max(other, type.getQualityValue());
                }
            }
            return html > 0 && html >= other;
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static String destination(HttpServletRequest request) {
        String query = request.getQueryString();
        return request.getRequestURI() + (query == null ? "" : "?" + query);
    }

    /** Returns whether a path is a safe IAC resource path to return to after sign-in. */
    boolean local(String path) {
        if (path == null || path.length() > 4096 || !path.startsWith(root + "/")) return false;
        String[] parts = path.split("[?]", 2);
        if (!parts[0].matches("/[a-zA-Z0-9._~/-]+") || parts[0].contains("//")
                || !RESOURCE.matcher(parts[0].substring(root.length())).matches()) return false;
        for (String segment : parts[0].split("/")) {
            if (segment.equals(".") || segment.equals("..")) return false;
        }
        if (parts.length == 2) {
            var seen = new HashSet<String>();
            for (String param : parts[1].split("&", -1)) {
                if (!param.matches("(apiVersion|key|start|end|from|to|offset|limit|download)=[A-Za-z0-9._~:/-]+")
                        || !seen.add(param.substring(0, param.indexOf('=')))) return false;
            }
        }
        return true;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method) || !(method.getBean() instanceof AbstractResourceApi)
                || !eligible(request) || authenticated()) return true;
        protect(response);
        String value = read(request, session);
        if (value == null) return true;
        int delimiter = value.indexOf('.');
        String realm = delimiter > 0 ? value.substring(0, delimiter) : "";
        String handle = value.substring(delimiter + 1);
        try {
            if (realms.names().contains(realm) && opaque(handle)) {
                var reply = resolve(realm, handle);
                if (reply.status() == 200) {
                    String token = reply.body().get("access_token").asString();
                    if (token.startsWith("pat-")) return fail(response, 503);
                    var caller = tokens.check(token);
                    if (!realm.equals(caller.realm())) return fail(response, 403);
                    SecurityContextHolder.getContext().setAuthentication(
                            new PreAuthenticatedAuthenticationToken(caller, null, List.of()));
                    return true;
                }
                if (reply.status() != 401 || !"invalid_token".equals(reply.body().path("error").asString())) {
                    return fail(response, reply.status() == 403 ? 403 : 503);
                }
            }
            cookie(response, session, "", 0);
            return true;
        } catch (UnauthorisedAccessException denied) {
            return fail(response, 403);
        } catch (Exception unavailable) {
            return fail(response, 503);
        }
    }

    private Iam.Reply resolve(String realm, String handle) throws Exception {
        var sample = Timer.start(metrics);
        String status = "unavailable";
        try {
            var reply = iam.resolve(realm, handle);
            status = switch (reply.status()) {
                case 200 -> "success";
                case 401 -> "expired";
                case 403 -> "denied";
                default -> "unavailable";
            };
            return reply;
        } catch (java.net.SocketTimeoutException timeout) {
            status = "timeout";
            throw timeout;
        } finally {
            sample.stop(metrics.timer("iac.interactive.iam", "operation", "resolve", "application", application,
                    "status", status));
        }
    }

    private static boolean authenticated() {
        var caller = SecurityContextHolder.getContext().getAuthentication();
        return caller != null && caller.isAuthenticated() && !(caller instanceof AnonymousAuthenticationToken);
    }

    /**
     * @return true if this browser denial was handled before a challenge was written
     */
    public boolean onDenial(HttpServletRequest request, HttpServletResponse response, Exception failure) {
        boolean login = failure instanceof InteractiveLoginRequiredException || failure instanceof RemoteException remote
                && InteractiveLoginRequiredException.class.getName().equals(remote.getRemoteExceptionName());
        if (!eligible(request)) return false;
        if (authenticated() && failure instanceof UnauthorisedAccessException) {
            protect(response);
            fail(response, 403);
            return true;
        }
        if (!login || authenticated()) return false;
        protect(response);
        String path = destination(request);
        if (realms.names().size() > 1) {
            redirect(response, root + "/login/choose?path=" + URLEncoder.encode(path, StandardCharsets.UTF_8));
        } else {
            start(response, realms.names().getFirst(), path);
        }
        return true;
    }

    /** Starts a sign-in with IAM and redirects the browser to it. The attempt is bound to this browser by a cookie. */
    void start(HttpServletResponse response, String realm, String path) {
        if (!realms.names().contains(realm) || !local(path)) {
            response.setStatus(400);
            return;
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String binding = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        try {
            var reply = iam.start(realm, application, path, binding);
            if (reply.status() != 200) {
                response.setStatus(reply.status() == 403 ? 403 : 503);
                return;
            }
            String state = reply.body().get("state").asString();
            String url = reply.body().get("authorization_url").asString();
            if (!opaque(state) || !issuer(realm).equals(reply.body().get("issuer").asString())
                    || !url.startsWith(issuer(realm) + "/oauth2/authorize?")) {
                response.setStatus(503);
                return;
            }
            if (realms.names().size() > 1) {
                LOG.info("event=realm-selection realm={} subject=- application={} outcome=success correlation={}",
                        realm, application, java.util.UUID.randomUUID());
            }
            cookie(response, session + "-" + state, realm + "." + binding, 300);
            redirect(response, url);
        } catch (Exception unavailable) {
            response.setStatus(503);
        }
    }

    /** Returns the issuer URL of a realm. */
    String issuer(String realm) {
        return realms.baseUrl() + "/realms/" + realm;
    }

    /** Returns whether a value has the form of an opaque 256-bit handle. */
    static boolean opaque(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{43}");
    }

    /** Reads a cookie. Returns null when it is absent and an empty string when it was sent more than once. */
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

    /** Writes an HTTP-only cookie, scoped to the service for sessions and to the callback for sign-in attempts. */
    void cookie(HttpServletResponse response, String name, String value, long seconds) {
        String path = name.equals(session) ? (root.isEmpty() ? "/" : root) : root + "/login/callback";
        response.addHeader("Set-Cookie", ResponseCookie.from(name, value).httpOnly(true).sameSite("Lax")
                .secure(secure).path(path).maxAge(seconds).build().toString());
    }

    /** Stops a sign-in page from being cached, framed or sent as a referrer. */
    static void protect(HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; sandbox");
    }

    /** Redirects the browser with a 303 status. */
    static void redirect(HttpServletResponse response, String url) {
        response.setStatus(303);
        response.setHeader("Location", url);
    }

    /** Writes a page that links to each realm's account page. */
    void accountLinks(HttpServletResponse response, String title) throws IOException {
        page(response, title);
        for (String realm : realms.names()) {
            String url = HtmlUtils.htmlEscape(issuer(realm) + "/login");
            response.getWriter().println("<p><a href=\"" + url + "\">Change account in " + realm + "</a></p>");
        }
    }

    /** Starts an HTML page with a title and heading. */
    static void page(HttpServletResponse response, String title) throws IOException {
        response.setContentType("text/html;charset=UTF-8");
        response.getWriter().println("<!doctype html><html lang=en><title>" + title + "</title><h1>" + title + "</h1>");
    }

    private boolean fail(HttpServletResponse response, int status) {
        response.setStatus(status);
        if (status == 403) {
            try {
                accountLinks(response, "Access denied");
            } catch (IOException disconnected) {
                // A closed browser response cannot be retried.
            }
        }
        return false;
    }
}
