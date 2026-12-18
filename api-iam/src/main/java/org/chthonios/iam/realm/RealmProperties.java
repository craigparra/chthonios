package org.chthonios.iam.realm;

import org.chthonios.iam.realm.browser.SessionPolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * IAM's realm settings, as bound from {@code chthonios.service.iam}. Binding only checks the shape; the rules are
 * enforced when the realms are built, so a refusal can name the property that is wrong.
 *
 * @param baseUrl          where IAM is reached from outside: absolute, with no trailing slash, query or fragment
 * @param passwordForToken who may trade a password for a token, unless a realm says otherwise
 * @param accessTokenTtl   how long an access token lasts
 * @param groupsCacheTtl   how long a source's answer about groups is kept
 * @param realms           the realms by name
 * @param applications     logical browser application registrations by ID
 * @since 1.0.0
 */
@ConfigurationProperties("chthonios.service.iam")
public record RealmProperties(
        String baseUrl,
        @DefaultValue("service-accounts") PasswordForToken passwordForToken,
        @DefaultValue("30m") Duration accessTokenTtl,
        @DefaultValue("5m") Duration groupsCacheTtl,
        Map<String, RealmSettings> realms,
        Map<String, ApplicationSettings> applications) {

    /** The sources a realm gets when it names none. */
    public static final List<String> DEFAULT_SOURCES = List.of("file", "db", "ldap");

    /** The signing algorithm a realm gets when it names none. */
    public static final String DEFAULT_ALGORITHM = "RS256";

    /** Gives missing maps the empty value. */
    public RealmProperties {
        realms = realms == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(realms));
        applications = applications == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(applications));
    }

    /**
     * Trusted configuration for one logical browser application: an IAC deployment unless its scopes say otherwise.
     *
     * @param publicRoot    the public application root URL
     * @param audience      the resource audience
     * @param machineClient the separate confidential client ID
     * @param realms        the realms where the application is registered
     * @param scopes        the most its browser sign-ins may carry; {@link #IAC_SCOPES} when omitted
     * @param enabled       whether IAM serves this registration
     */
    public record ApplicationSettings(String publicRoot, String audience, String machineClient, Set<String> realms,
                                      Set<String> scopes, @DefaultValue("true") boolean enabled) {

        /** The scopes of an IAC application, which every application has unless it declares its own. */
        public static final Set<String> IAC_SCOPES = Set.of("iac:read", "iac:write");

        /** Registers an IAC application. */
        public ApplicationSettings(String publicRoot, String audience, String machineClient, Set<String> realms,
                                   boolean enabled) {
            this(publicRoot, audience, machineClient, realms, null, enabled);
        }

        /** Copies the realm names and scopes, giving missing realms the empty set and missing scopes IAC's. */
        @ConstructorBinding
        public ApplicationSettings {
            realms = realms == null ? Set.of() : Set.copyOf(realms);
            scopes = scopes == null ? IAC_SCOPES : Set.copyOf(scopes);
        }
    }

    /**
     * One realm's settings.
     *
     * @param sources          where users come from, in order; {@link #DEFAULT_SOURCES} when omitted
     * @param algorithm        the signing algorithm; {@link #DEFAULT_ALGORITHM} when omitted
     * @param passwordForToken overrides the instance setting, or null
     * @param users            users held in the file source
     * @param groups           groups held in the file store
     * @param grants           grants held in the file store
     * @param clients          clients held in the file store
     * @param interactive      public OAuth registrations
     * @param providers        upstream identity providers by registration key
     */
    public record RealmSettings(
            List<String> sources,
            String algorithm,
            PasswordForToken passwordForToken,
            List<UserSettings> users,
            List<GroupSettings> groups,
            List<GrantSettings> grants,
            List<ClientSettings> clients,
            Interactive interactive,
            Map<String, Provider> providers) {

        /** Creates a realm without upstream registrations. */
        public RealmSettings(List<String> sources, String algorithm, PasswordForToken passwordForToken,
                             List<UserSettings> users, List<GroupSettings> groups, List<GrantSettings> grants,
                             List<ClientSettings> clients, Interactive interactive) {
            this(sources, algorithm, passwordForToken, users, groups, grants, clients, interactive, Map.of());
        }

        /** Keeps the default interactive settings for realms assembled directly. */
        public RealmSettings(List<String> sources, String algorithm, PasswordForToken passwordForToken,
                             List<UserSettings> users, List<GroupSettings> groups, List<GrantSettings> grants,
                             List<ClientSettings> clients) {
            this(sources, algorithm, passwordForToken, users, groups, grants, clients, null);
        }

        /** Fills in what a realm leaves out. */
        @ConstructorBinding
        public RealmSettings {
            providers = providers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(providers));
            interactive = interactive == null ? Interactive.DEFAULT : interactive;
            sources = sources == null ? DEFAULT_SOURCES : List.copyOf(sources);
            algorithm = algorithm == null ? DEFAULT_ALGORITHM : algorithm;
            users = users == null ? List.of() : List.copyOf(users);
            groups = groups == null ? List.of() : List.copyOf(groups);
            grants = grants == null ? List.of() : List.copyOf(grants);
            clients = clients == null ? List.of() : List.copyOf(clients);
        }

        /**
         * @param replacement the grants to hold instead
         * @return the same settings with other grants
         */
        public RealmSettings withGrants(List<GrantSettings> replacement) {
            return new RealmSettings(sources, algorithm, passwordForToken, users, groups, replacement, clients, interactive, providers);
        }
    }

    /** The authoritative source of upstream memberships. */
    public enum GroupsFrom { LDAP, GRAPH, CLAIM }

    /**
     * @param issuerUri exact issuer of the validated identity
     * @param clientId OIDC client
     * @param clientSecret confidential client credential
     * @param displayName provider label
     * @param enabled whether to accept sign-ins and renewals
     * @param groupsFrom source of memberships
     * @param groupsClaim complete group array for claim providers
     * @param claimTtl snapshot lifetime, defaulting to the group cache TTL
     * @param admission required provider memberships
     * @param ldap stable directory lookup, if any
     * @param graph application identity for Graph
     * @param upstreamLogout request provider logout after local sign-out
     */
    public record Provider(URI issuerUri, String clientId, String clientSecret, String displayName,
                           @DefaultValue("true") boolean enabled, GroupsFrom groupsFrom,
                           @DefaultValue("groups") String groupsClaim, Duration claimTtl, Admission admission,
                           DirectoryMapping ldap, Graph graph, boolean upstreamLogout) {
        @Override public String toString() {
            return "Provider[issuerUri=" + issuerUri + "]";
        }
    }

    /**
     * @param allowAll admit everyone authenticated by the issuer
     * @param allowedGroups admit members of any listed group
     */
    public record Admission(boolean allowAll, Set<String> allowedGroups) {
        /** Copies the configured group set. */
        public Admission {
            allowedGroups = allowedGroups == null ? Set.of() : Set.copyOf(allowedGroups);
        }
    }

    /**
     * @param claim stable upstream identifier
     * @param attribute corresponding immutable directory attribute
     * @param link reuse the local subject and grants when true
     */
    public record DirectoryMapping(String claim, String attribute, boolean link) {}

    /**
     * @param baseUri Graph API root including the version
     * @param tokenUri tenant-specific client credentials endpoint
     * @param clientId application ID
     * @param clientSecret application credential
     * @param scope application permissions
     */
    public record Graph(@DefaultValue("https://graph.microsoft.com/v1.0") URI baseUri, URI tokenUri,
                        String clientId, String clientSecret,
                        @DefaultValue("https://graph.microsoft.com/.default") String scope) {
        @Override public String toString() {
            return "Graph[baseUri=" + baseUri + "]";
        }
    }

    /**
     * @param enabled        whether the realm accepts interactive grants
     * @param browserEnabled whether to register its built-in application browsers
     * @param deviceEnabled  whether to register the built-in CLI
     * @param clients        additional public registrations
     * @param rememberMe     whether to allow persistent browser sessions
     * @param normal         limits on ordinary browser sessions
     * @param remembered     limits when the user opts in to persistence
     * @param autoRedirect skip the chooser for a single provider without passwords
     * @param cliNormal      independent device refresh limits
     * @param cliRemembered  device refresh limits when persistence is allowed and requested
     */
    public record Interactive(@DefaultValue("true") boolean enabled, @DefaultValue("true") boolean browserEnabled,
                              @DefaultValue("true") boolean deviceEnabled, List<InteractiveClient> clients,
                              boolean rememberMe, SessionPolicy normal, SessionPolicy remembered,
                              SessionPolicy cliNormal, SessionPolicy cliRemembered,
                              @DefaultValue("true") boolean autoRedirect) {

        /** Registers both built-ins. */
        public static final Interactive DEFAULT = new Interactive(true, true, true, List.of());

        /** Registers clients without enabling persistent sessions. */
        public Interactive(boolean enabled, boolean browserEnabled, boolean deviceEnabled, List<InteractiveClient> clients) {
            this(enabled, browserEnabled, deviceEnabled, clients, false, null, null);
        }

        /** Registers clients with default device refresh limits. */
        public Interactive(boolean enabled, boolean browserEnabled, boolean deviceEnabled, List<InteractiveClient> clients,
                           boolean rememberMe, SessionPolicy normal, SessionPolicy remembered) {
            this(enabled, browserEnabled, deviceEnabled, clients, rememberMe, normal, remembered, null, null, true);
        }

        /** Copies additional registrations and supplies default browser and device deadlines. */
        @ConstructorBinding
        public Interactive {
            normal = normal == null ? SessionPolicy.NORMAL : normal;
            remembered = remembered == null ? SessionPolicy.REMEMBERED : remembered;
            cliNormal = cliNormal == null ? SessionPolicy.NORMAL : cliNormal;
            cliRemembered = cliRemembered == null ? SessionPolicy.REMEMBERED : cliRemembered;
            clients = clients == null ? List.of() : List.copyOf(clients);
        }
    }

    /**
     * @param id             public client ID
     * @param grants         allowed OAuth grant type values
     * @param redirectUris   exact callbacks for authorization codes
     * @param resources      permitted audiences
     * @param scopes         maximum scope set
     * @param requireConsent whether authorization requires approval, always true for devices
     */
    public record InteractiveClient(String id, Set<String> grants, Set<String> redirectUris, Set<String> resources,
                                    Set<String> scopes, @DefaultValue("true") boolean requireConsent) {

        /** Copies the registration and supplies empty sets for omitted fields. */
        public InteractiveClient {
            grants = grants == null ? Set.of() : Set.copyOf(grants);
            redirectUris = redirectUris == null ? Set.of() : Set.copyOf(redirectUris);
            resources = resources == null ? Set.of() : Set.copyOf(resources);
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        }
    }

    /**
     * A user held in the file source.
     *
     * @param username       the name
     * @param password       the password as a Spring {@code {id}hash} value
     * @param serviceAccount whether the user is a service account
     * @param displayName    the name to show, or null
     * @param email          the email address, or null
     */
    public record UserSettings(String username, String password, boolean serviceAccount, String displayName,
                               String email) {

        /** Leaves the password hash out, so logging the settings cannot leak it. */
        @Override
        public String toString() {
            return "UserSettings[username=" + username + ", serviceAccount=" + serviceAccount + "]";
        }
    }

    /**
     * A group held in the file store.
     *
     * @param name    the group's name
     * @param members the users in it, whichever source they come from
     */
    public record GroupSettings(String name, List<String> members) {

        /** Gives a group with no members the empty list. */
        public GroupSettings {
            members = members == null ? List.of() : List.copyOf(members);
        }
    }

    /**
     * A grant held in the file store: exactly one of {@code user} and {@code group}.
     *
     * @param user     the user it is for, or null
     * @param group    the group it is for, or null
     * @param audience the audience the scopes apply to
     * @param scopes   the scopes
     */
    public record GrantSettings(String user, String group, String audience, Set<String> scopes) {

        /** Gives a grant with no scopes the empty set. */
        public GrantSettings {
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        }
    }

    /**
     * A client held in the file store.
     *
     * @param id           the client's ID
     * @param secret       the secret as a Spring {@code {id}hash} value
     * @param audiences    the audiences it may ask for
     * @param scopes       the scopes it may ask for
     * @param actsForUsers whether it may act for users
     */
    public record ClientSettings(String id, String secret, Set<String> audiences, Set<String> scopes,
                                 boolean actsForUsers) {

        /** Gives a client with no audiences or scopes the empty sets. */
        public ClientSettings {
            audiences = audiences == null ? Set.of() : Set.copyOf(audiences);
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        }

        /** Leaves the secret hash out, so logging the settings cannot leak it. */
        @Override
        public String toString() {
            return "ClientSettings[id=" + id + ", audiences=" + audiences + ", scopes=" + scopes
                    + ", actsForUsers=" + actsForUsers + "]";
        }
    }
}
