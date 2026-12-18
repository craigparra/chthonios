package org.chthonios.iam.realm.access;

import org.chthonios.iam.realm.PublicOrigin;
import org.chthonios.iam.realm.RealmProperties.ApplicationSettings;
import org.chthonios.iam.realm.user.FileSource;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Trusted registrations of the logical browser applications: the IAC deployments, and any other service that signs
 * people in through IAM with scopes of its own. Replicas of a deployment share one registration.
 *
 * <p>An application declares the most its browser sign-ins may carry with {@code scopes}, by default
 * {@code iac:read,iac:write}. Only applications with IAC scopes are IAC deployments. Declaring applications that are
 * all something else keeps the implicit {@code iac} application of a single installation.</p>
 *
 * @since 1.0.0
 */
public final class ApplicationCatalog {

    /** The application ID of the implicit single installation. */
    public static final String DEFAULT_APPLICATION = "iac";

    /** The public command-line client used in each realm. */
    public static final String CLI_CLIENT = "chth-cli";

    private static final String BROWSER_CLIENT = "iac-browser";
    private static final String PREFIX = "chthonios.service.iam.applications.";
    private static final Pattern APPLICATION_ID = Pattern.compile("[a-z0-9-]+");
    private static final Pattern SCOPE = Pattern.compile("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*)+");

    private final Map<String, Application> applications;
    private final Set<String> realms;
    private final Set<String> iacAudiences;

    /**
     * @param settings the application registrations by ID
     * @param realms   the names of all known realms
     */
    public ApplicationCatalog(Map<String, ApplicationSettings> settings, Set<String> realms) {
        this.realms = Set.copyOf(realms);
        Map<String, Application> active = new LinkedHashMap<>();
        settings.forEach((id, config) -> {
            if (!APPLICATION_ID.matcher(id).matches()) {
                throw invalid(PREFIX + id, "application ID must match [a-z0-9-]+");
            }
            // The ID and browser client of the implicit IAC application stay IAC's, enabled or not.
            if (DEFAULT_APPLICATION.equals(id) && !iac(config.scopes())) {
                throw invalid(PREFIX + id + ".scopes", "the iac application must have IAC scopes");
            }
            if (config.enabled()) {
                active.put(id, build(id, config, this.realms));
            }
        });
        requireDistinctRegistrations(active);
        this.applications = Map.copyOf(active);
        this.iacAudiences = active.values().stream().filter(Application::iac).map(Application::audience)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * @param declared the configured application registrations by ID
     * @return whether the implicit {@code iac} application is served beside them: when none is named {@code iac} and
     *         none, enabled or not, has IAC scopes
     */
    public static boolean keepsImplicit(Map<String, ApplicationSettings> declared) {
        return !declared.containsKey(DEFAULT_APPLICATION)
                && declared.values().stream().noneMatch(settings -> iac(settings.scopes()));
    }

    /**
     * Refuses an application that is not an IAC deployment but shares an audience reserved for IAM or IAC, where its
     * people's grants would mean something else.
     *
     * @param targets the audience policy
     * @throws IllegalStateException naming the application's audience setting
     */
    public void requireOwnAudiences(TargetPolicy targets) {
        applications.values().stream().filter(app -> !app.iac() && targets.reserved(app.audience())).findFirst()
                .ifPresent(app -> {
                    throw invalid(PREFIX + app.id() + ".audience", "an application without IAC scopes needs an "
                            + "audience other than IAM's and IAC's");
                });
    }

    /**
     * @param realm the realm requesting the application
     * @param id    the logical application ID
     * @return the enabled registration for this realm
     * @throws IllegalArgumentException if the application is unavailable in this realm
     */
    public Application require(String realm, String id) {
        Application app = applications.get(id);
        if (app == null || !app.realms().contains(realm)) {
            throw new IllegalArgumentException("Application is unavailable in this realm");
        }
        return app;
    }

    /**
     * @param realm the realm requesting the public CLI registration
     * @return the CLI client ID for this realm
     * @throws IllegalArgumentException if the realm is unknown
     */
    public String cliClient(String realm) {
        if (!realms.contains(realm)) {
            throw new IllegalArgumentException("CLI client is unavailable in this realm");
        }
        return CLI_CLIENT;
    }

    /**
     * @param realm requesting realm
     * @param audience requested resource
     * @return all enabled application IDs sharing this audience in the realm, in display order
     */
    public List<String> applicationsFor(String realm, String audience) {
        return applications.values().stream()
                .filter(app -> app.realms().contains(realm) && app.audience().equals(audience))
                .map(Application::id).sorted().toList();
    }

    /**
     * @return the distinct audiences of enabled IAC deployments, leaving out applications without IAC scopes
     */
    public Set<String> iacAudiences() {
        return iacAudiences;
    }

    private static Application build(String id, ApplicationSettings settings, Set<String> realms) {
        String property = PREFIX + id;
        if (settings.audience() == null || settings.audience().isBlank()) {
            throw invalid(property + ".audience", "an audience is required");
        }
        String machine = settings.machineClient();
        if (machine == null || machine.isBlank() || machine.contains(":") || !FileSource.isClientId(machine)) {
            throw invalid(property + ".machine-client", "a confidential client ID is required");
        }
        if (settings.realms().isEmpty() || !realms.containsAll(settings.realms())) {
            throw invalid(property + ".realms", "one or more known realms are required");
        }
        Set<String> scopes = scopes(property + ".scopes", settings.scopes());
        return new Application(id, publicRoot(property + ".public-root", settings.publicRoot()),
                settings.audience(), machine, settings.realms(), scopes);
    }

    private static Set<String> scopes(String property, Set<String> scopes) {
        if (scopes.isEmpty() || !scopes.stream().allMatch(scope -> SCOPE.matcher(scope).matches())) {
            throw invalid(property, "one or more scopes such as user:self are required");
        }
        if (scopes.stream().anyMatch(scope -> scope.startsWith("iam:"))) {
            throw invalid(property, "IAM scopes are not for applications");
        }
        if (iac(scopes) && !ApplicationSettings.IAC_SCOPES.containsAll(scopes)) {
            throw invalid(property, "IAC scopes are iac:read and iac:write, and cannot be mixed with others");
        }
        return scopes;
    }

    private static boolean iac(Set<String> scopes) {
        return scopes.stream().anyMatch(scope -> scope.startsWith("iac:"));
    }

    private static URI publicRoot(String property, String root) {
        URI uri;
        try {
            uri = new URI(root == null ? "" : root);
        } catch (URISyntaxException e) {
            throw invalid(property, "a valid public root URL is required");
        }
        if (!PublicOrigin.allows(uri) || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || !uri.normalize().equals(uri) || uri.getRawPath().contains("%")
                || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw invalid(property, "an HTTPS public root or loopback HTTP root without user info, query or fragment is required");
        }
        return URI.create(root.endsWith("/") ? root.substring(0, root.length() - 1) : root);
    }

    private static void requireDistinctRegistrations(Map<String, Application> applications) {
        Set<String> callbacks = new HashSet<>();
        Map<String, Set<String>> clients = new LinkedHashMap<>();
        Map<String, Set<String>> audiences = new LinkedHashMap<>();
        for (Application app : applications.values()) {
            if (!callbacks.add(callbackKey(app.callback()))) {
                throw invalid(PREFIX + app.id() + ".public-root", "callback is already registered");
            }
            // An audience accepts one set of scopes, whichever application a token is for.
            if (!audiences.computeIfAbsent(app.audience(), ignored -> app.scopes()).equals(app.scopes())) {
                throw invalid(PREFIX + app.id() + ".audience", "audience is already registered with other scopes");
            }
            for (String realm : app.realms()) {
                clients.computeIfAbsent(realm, ignored -> new HashSet<>(Set.of(CLI_CLIENT))).add(app.browserClient());
            }
        }
        for (Application app : applications.values()) {
            for (String realm : app.realms()) {
                if (!clients.get(realm).add(app.machineClient())) {
                    throw invalid(PREFIX + app.id() + ".machine-client", "client ID is already registered in this realm");
                }
            }
        }
    }

    private static String callbackKey(URI callback) {
        String scheme = callback.getScheme().toLowerCase(Locale.ROOT);
        String host = callback.getHost().toLowerCase(Locale.ROOT);
        int port = callback.getPort() == -1 ? ("https".equals(scheme) ? 443 : 80) : callback.getPort();
        return scheme + "://" + host + ":" + port + callback.getPath();
    }

    private static IllegalStateException invalid(String property, String reason) {
        return new IllegalStateException(property + ": " + reason);
    }

    /**
     * One logical browser application.
     *
     * @param id            the application ID
     * @param publicRoot    the public URL at which the application is reached
     * @param audience      the audience of access to the application
     * @param machineClient the separate confidential client ID
     * @param realms        the realms in which this application is enabled
     * @param scopes        the most its browser sign-ins may carry
     */
    public record Application(String id, URI publicRoot, String audience, String machineClient, Set<String> realms,
                              Set<String> scopes) {

        /** Copies the realm names and scopes so a registration cannot change. */
        public Application {
            realms = Set.copyOf(realms);
            scopes = Set.copyOf(scopes);
        }

        /**
         * @return whether this is an IAC deployment, whose audience accepts IAC scopes
         */
        public boolean iac() {
            return ApplicationCatalog.iac(scopes);
        }

        /**
         * @return the exact registered callback URL for the application's browser flow
         */
        public URI callback() {
            return URI.create(publicRoot + "/login/callback");
        }

        /**
         * @return the first-party public browser client ID
         */
        public String browserClient() {
            return DEFAULT_APPLICATION.equals(id) ? BROWSER_CLIENT : BROWSER_CLIENT + "-" + id;
        }
    }
}
