package org.chthonios.iam.realm;

import org.chthonios.iam.realm.RealmProperties.RealmSettings;
import org.chthonios.iam.realm.access.RealmStore;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.user.DbSource;
import org.chthonios.iam.realm.user.ExternalGroups;
import org.chthonios.iam.realm.user.FileSource;
import org.chthonios.iam.realm.user.LdapLink;
import org.chthonios.iam.realm.user.UserChain;
import org.chthonios.iam.realm.user.UserSource;
import org.chthonios.iam.realm.user.UserSourceFactory;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks the realm settings and builds the realms from them. Every refusal is an {@link IllegalStateException}
 * whose message names the property that is wrong.
 *
 * @since 1.0.0
 */
final class RealmFactory {

    static final String DEFAULT_REALM = "default";
    private static final String DB_NAME = DbSource.NAME;
    private static final String PREFIX = "chthonios.service.iam";
    private static final Pattern REALM_NAME = Pattern.compile("[a-z0-9-]+");
    private static final Set<String> ALGORITHMS = Set.of("RS256", "RS384", "RS512", "PS256", "PS384", "PS512",
            "ES256", "ES384", "ES512");

    private final RealmProperties properties;
    private final Map<String, UserSourceFactory> factories;
    private final ShippedGrants shipped;

    RealmFactory(RealmProperties properties, List<UserSourceFactory> factories, ShippedGrants shipped) {
        this.properties = properties;
        this.factories = new LinkedHashMap<>();
        factories.forEach(f -> this.factories.put(f.name(), f));
        this.shipped = shipped;
    }

    // The application catalog needs the realm names, so this check runs once both have been built.
    /** Refuses configured grants and clients whose scopes do not belong to their audience. */
    static void validateTargets(RealmProperties properties, TargetPolicy targets) {
        properties.realms().forEach((name, settings) -> {
            String property = PREFIX + ".realms." + name;
            for (var grant : settings.grants()) {
                if (!targets.validGrant(grant.audience(), grant.scopes())) {
                    throw new IllegalStateException(property + ".grants: scope assigned to the wrong audience");
                }
            }
            for (var client : settings.clients()) {
                if (!targets.validClient(client.audiences(), client.scopes())) {
                    throw new IllegalStateException(property + ".clients: scope without a matching audience");
                }
            }
        });
    }

    /** Checks the settings of every enabled sign-in provider, allowing insecure ones only in development profiles. */
    static void validateProviders(RealmProperties properties, String[] profiles) {
        var development = Set.of("in-memory", "standalone", "compose", "ide-to-compose");
        boolean local = profiles.length > 0 && development.containsAll(List.of(profiles));
        properties.realms().forEach((realm, settings) -> {
            Set<String> issuers = new HashSet<>();
            settings.providers().forEach((key, provider) -> {
                if (!provider.enabled()) {
                    return;
                }
                String path = PREFIX + ".realms." + realm + ".providers." + key;
                if (!key.matches("[A-Za-z0-9_-]+") || !endpoint(provider.issuerUri(), local)
                        || !issuers.add(provider.issuerUri().toString()) || blank(provider.clientId())
                        || provider.groupsFrom() == null) {
                    throw new IllegalStateException(path + ": invalid registration or duplicate issuer");
                }
                var admission = provider.admission();
                if (admission == null ? !local : admission.allowAll() != admission.allowedGroups().isEmpty()
                        || !admission.allowedGroups().stream().allMatch(ExternalGroups::valid)) {
                    throw new IllegalStateException(path + ".admission: configure allow-all or allowed-groups");
                }
                if (provider.ldap() != null && !LdapLink.valid(provider.ldap())
                        || provider.groupsFrom() == RealmProperties.GroupsFrom.LDAP && provider.ldap() == null) {
                    throw new IllegalStateException(path + ".ldap: supply a stable mapping");
                }
                var graph = provider.graph();
                if (provider.groupsFrom() == RealmProperties.GroupsFrom.GRAPH && (graph == null
                        || !endpoint(graph.baseUri(), local) || !endpoint(graph.tokenUri(), local)
                        || blank(graph.clientId()) || blank(graph.clientSecret()) || blank(graph.scope()))) {
                    throw new IllegalStateException(path + ".graph: invalid application settings");
                }
                var ttl = provider.claimTtl() == null ? properties.groupsCacheTtl() : provider.claimTtl();
                if (provider.groupsFrom() == RealmProperties.GroupsFrom.CLAIM
                        && (blank(provider.groupsClaim()) || ttl.toSeconds() < 1)) {
                    throw new IllegalStateException(path + ": invalid groups-claim or claim-ttl");
                }
            });
        });
    }

    private static boolean endpoint(URI uri, boolean local) {
        return uri != null && PublicOrigin.allows(uri) && (local || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getRawUserInfo() == null && uri.getRawFragment() == null && uri.getRawQuery() == null;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** Builds the realms from configuration. The default realm always exists. */
    Realms build(String commonBase, String apiPath) {
        String configured = properties.baseUrl();
        String baseUrl = configured == null && !commonBase.isBlank()
                ? requireBaseUrl(serviceRoot(commonBase, apiPath), "chthonios.base-url")
                : requireBaseUrl(configured, PREFIX + ".base-url");
        Map<String, RealmSettings> settings = new LinkedHashMap<>(properties.realms());
        settings.computeIfAbsent(DEFAULT_REALM, name -> new RealmSettings(null, null, null, null, null, null, null));
        List<Realm> realms = new ArrayList<>();
        settings.forEach((name, realm) -> realms.add(build(baseUrl, name, realm)));
        return new Realms(realms);
    }

    private Realm build(String baseUrl, String name, RealmSettings settings) {
        String property = PREFIX + ".realms." + name;
        if (!REALM_NAME.matcher(name).matches()) {
            throw new IllegalStateException(property + ": the realm name '" + name + "' must match [a-z0-9-]+");
        }
        if (!ALGORITHMS.contains(settings.algorithm())) {
            throw new IllegalStateException(property + ".algorithm: '" + settings.algorithm()
                    + "' is not one of " + ALGORITHMS.stream().sorted().toList());
        }
        if (name.equals(DEFAULT_REALM) && settings.grants().isEmpty()) {
            settings = settings.withGrants(shipped.all());
        }
        FileSource file = new FileSource(property, settings);
        UserSource db = database(property, name);
        List<UserSource> sources = new ArrayList<>();
        for (String source : settings.sources()) {
            if (source.equals(FileSource.NAME)) {
                sources.add(file);
            } else if (source.equals(DB_NAME)) {
                sources.add(db);
            } else if (factories.containsKey(source)) {
                sources.add(factories.get(source).create(name));
            } else {
                throw new IllegalStateException(property + ".sources: unknown source '" + source + "'; known sources are "
                        + known());
            }
        }
        PasswordForToken passwordForToken = settings.passwordForToken() != null ? settings.passwordForToken()
                : properties.passwordForToken();
        return new Realm(name, baseUrl + "/realms/" + name, settings.algorithm(), passwordForToken,
                new UserChain(sources), List.of(file, (RealmStore) db));
    }

    // The database holds groups, grants and clients for every realm whatever its sources, so the one instance built
    // here serves both as a source and, after the file, as a store.
    private UserSource database(String property, String realm) {
        UserSourceFactory factory = factories.get(DB_NAME);
        UserSource db = factory == null ? null : factory.create(realm);
        if (!(db instanceof RealmStore)) {
            throw new IllegalStateException(property + ": the '" + DB_NAME + "' source is missing or cannot act as a store");
        }
        return db;
    }

    private List<String> known() {
        List<String> names = new ArrayList<>();
        names.add(FileSource.NAME);
        names.addAll(factories.keySet());
        return names;
    }

    /** Joins a base URL and an API path without doubling slashes. */
    static String serviceRoot(String base, String apiPath) {
        String path = apiPath.replaceFirst("^/+", "").replaceFirst("/+$", "");
        String root = base.replaceFirst("/+$", "");
        return path.isEmpty() ? root : root + "/" + path;
    }

    private static String requireBaseUrl(String baseUrl, String property) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException(property + " is required, such as http://localhost:8080/iam");
        }
        URI uri;
        try {
            uri = new URI(baseUrl);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(property + " is not a URL");
        }
        if (!PublicOrigin.allows(uri) || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || baseUrl.endsWith("/")) {
            throw new IllegalStateException(property + " must be an absolute HTTPS or loopback HTTP URL "
                    + "with no trailing slash, user info, query or fragment");
        }
        return baseUrl;
    }
}
