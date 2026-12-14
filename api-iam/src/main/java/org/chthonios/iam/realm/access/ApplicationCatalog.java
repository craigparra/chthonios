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
 * Trusted registrations of the logical IAC deployments. Replicas of a deployment share one registration.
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
            if (config.enabled()) {
                active.put(id, build(id, config, this.realms));
            }
        });
        requireDistinctRegistrations(active);
        this.applications = Map.copyOf(active);
        this.iacAudiences = active.values().stream().map(Application::audience).collect(Collectors.toUnmodifiableSet());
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
     * @return the distinct audiences of enabled IAC deployments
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
        return new Application(id, publicRoot(property + ".public-root", settings.publicRoot()),
                settings.audience(), machine, settings.realms());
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
        for (Application app : applications.values()) {
            if (!callbacks.add(callbackKey(app.callback()))) {
                throw invalid(PREFIX + app.id() + ".public-root", "callback is already registered");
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
     * One logical IAC application.
     *
     * @param id            the application ID
     * @param publicRoot    the public URL at which IAC is reached
     * @param audience      the audience of access to IAC
     * @param machineClient the separate confidential client ID
     * @param realms        the realms in which this application is enabled
     */
    public record Application(String id, URI publicRoot, String audience, String machineClient, Set<String> realms) {

        /** Copies the realm names so a registration cannot change. */
        public Application {
            realms = Set.copyOf(realms);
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
