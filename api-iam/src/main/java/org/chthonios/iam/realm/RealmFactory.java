package org.chthonios.iam.realm;

import org.chthonios.iam.realm.RealmProperties.GrantSettings;
import org.chthonios.iam.realm.RealmProperties.RealmSettings;
import org.chthonios.iam.realm.access.RealmStore;
import org.chthonios.iam.realm.user.FileSource;
import org.chthonios.iam.realm.user.UserChain;
import org.chthonios.iam.realm.user.UserSource;
import org.chthonios.iam.realm.user.UserSourceFactory;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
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
    private static final String PREFIX = "chthonios.service.iam";
    private static final Pattern REALM_NAME = Pattern.compile("[a-z0-9-]+");
    private static final Set<String> ALGORITHMS = Set.of("RS256", "RS384", "RS512", "PS256", "PS384", "PS512",
            "ES256", "ES384", "ES512");

    private final RealmProperties properties;
    private final Map<String, UserSourceFactory> factories;
    private final String iamAudience;
    private final String iacAudience;

    RealmFactory(RealmProperties properties, List<UserSourceFactory> factories, String iamAudience,
                 String iacAudience) {
        this.properties = properties;
        this.factories = new LinkedHashMap<>();
        factories.forEach(f -> this.factories.put(f.name(), f));
        this.iamAudience = iamAudience;
        this.iacAudience = iacAudience;
    }

    Realms build() {
        String baseUrl = requireBaseUrl(properties.baseUrl());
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
            settings = settings.withGrants(shippedGrants());
        }
        FileSource file = new FileSource(property, settings);
        List<UserSource> sources = new ArrayList<>();
        for (String source : settings.sources()) {
            if (source.equals(FileSource.NAME)) {
                sources.add(file);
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
                new UserChain(sources), List.<RealmStore>of(file));
    }

    private List<String> known() {
        List<String> names = new ArrayList<>();
        names.add(FileSource.NAME);
        names.addAll(factories.keySet());
        return names;
    }

    private List<GrantSettings> shippedGrants() {
        return List.of(new GrantSettings(null, "system:authenticated", iamAudience, Set.of("iam:tokens")),
                new GrantSettings(null, "system:authenticated", iacAudience, Set.of("iac:read", "iac:write")));
    }

    private static String requireBaseUrl(String baseUrl) {
        String property = PREFIX + ".base-url";
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException(property + " is required, such as http://localhost:8080/iam");
        }
        URI uri;
        try {
            uri = new URI(baseUrl);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(property + " '" + baseUrl + "' is not a URL", e);
        }
        boolean web = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
        if (!web || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || baseUrl.endsWith("/")) {
            throw new IllegalStateException(property + " '" + baseUrl
                    + "' must be an absolute http or https URL with no trailing slash, query or fragment");
        }
        return baseUrl;
    }
}
