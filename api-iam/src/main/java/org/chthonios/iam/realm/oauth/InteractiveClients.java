package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.PublicOrigin;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.RealmProperties.Interactive;
import org.chthonios.iam.realm.RealmProperties.InteractiveClient;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.ShippedGrants;
import org.chthonios.iam.realm.access.ApplicationCatalog;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.user.FileSource;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.DEVICE_CODE;
import static org.springframework.security.oauth2.core.AuthorizationGrantType.REFRESH_TOKEN;

/**
 * Public OAuth clients selected by trusted realm configuration. The stores remain confidential-only.
 *
 * @since 1.0.0
 */
@Component
public final class InteractiveClients {

    static final String PUBLIC_PREFIX = "public:";
    private static final String RESOURCES = "realm-resources";
    private static final Set<String> GRANTS = Set.of(AUTHORIZATION_CODE.getValue(), DEVICE_CODE.getValue(),
            REFRESH_TOKEN.getValue());
    private final Map<String, Set<String>> applications = new HashMap<>();
    private final Map<String, Map<String, RegisteredClient>> registrations = new HashMap<>();

    /**
     * @param properties the additional registrations and application settings
     * @param realms     the realm stores to check for existing IDs
     * @param catalog    trusted application callbacks and audiences
     * @param shipped    the installation's default audiences and scopes
     * @param targets    the scope policy
     */
    public InteractiveClients(RealmProperties properties, Realms realms, ApplicationCatalog catalog,
                              ShippedGrants shipped, TargetPolicy targets) {
        for (Realm realm : realms.all()) {
            var settings = properties.realms().get(realm.name());
            Interactive config = settings == null ? Interactive.DEFAULT : settings.interactive();
            if (!config.enabled()) {
                continue;
            }
            var machines = new HashSet<String>();
            // Disabling a built-in must not let a custom callback claim its trusted ID.
            String cli = catalog.cliClient(realm.name());
            var builtIns = new HashSet<String>();
            builtIns.add(cli);
            var resources = new HashSet<String>();
            var clients = new HashMap<String, RegisteredClient>();
            var ids = new LinkedHashSet<>(properties.applications().keySet());
            if (ApplicationCatalog.keepsImplicit(properties.applications())) {
                ids.add(ApplicationCatalog.DEFAULT_APPLICATION);
            }
            for (String id : ids) {
                var application = properties.applications().get(id);
                if (application != null) {
                    if (!application.realms().isEmpty() && !application.realms().contains(realm.name())) {
                        continue;
                    }
                    machines.add(application.machineClient());
                    if (!application.enabled()) {
                        continue;
                    }
                }
                var app = catalog.require(realm.name(), id);
                machines.add(app.machineClient());
                builtIns.add(app.browserClient());
                // The CLI is a client of IAM and IAC only.
                if (app.iac()) {
                    resources.add(app.audience());
                }
                if (config.browserEnabled()) {
                    var scopes = new HashSet<>(app.scopes());
                    scopes.add("openid");
                    register(realm, clients, new InteractiveClient(app.browserClient(),
                            Set.of(AUTHORIZATION_CODE.getValue()), Set.of(app.callback().toString()),
                            Set.of(app.audience()), scopes, false), targets);
                }
            }
            if (config.deviceEnabled()) {
                resources.add(shipped.iamAudience());
                register(realm, clients, new InteractiveClient(cli,
                        Set.of(DEVICE_CODE.getValue(), REFRESH_TOKEN.getValue()), Set.of(), resources,
                        resources.size() == 1 ? Set.of("iam:tokens") : Set.of("iam:tokens", "iac:read", "iac:write"),
                        true), targets);
            }
            applications.put(realm.name(), Set.copyOf(builtIns));
            for (InteractiveClient client : config.clients()) {
                if (builtIns.contains(client.id())) {
                    throw invalid(realm, "public ID conflicts with a built-in client");
                }
                register(realm, clients, client, targets);
            }
            if (clients.keySet().stream().anyMatch(machines::contains)) {
                throw invalid(realm, "public ID conflicts with an application machine client");
            }
            registrations.put(realm.name(), Map.copyOf(clients));
        }
    }

    /**
     * @param realm    the realm name
     * @param clientId the exact public ID
     * @return the registration if enabled in this realm
     */
    public Optional<RegisteredClient> find(String realm, String clientId) {
        return clientId == null ? Optional.empty()
                : Optional.ofNullable(registrations.getOrDefault(realm, Map.of()).get(clientId));
    }

    /**
     * @param realm    the realm name
     * @param clientId the public ID
     * @return whether approval is required, defaulting to true
     */
    public boolean requiresConsent(String realm, String clientId) {
        return find(realm, clientId).map(client -> client.getClientSettings().isRequireAuthorizationConsent())
                .orElse(true);
    }

    /**
     * @param client a public registration
     * @return its allowed audiences
     */
    public static Set<String> resources(RegisteredClient client) {
        return client.getClientSettings().getSetting(RESOURCES);
    }

    /** Returns whether a client is built into the realm. */
    boolean builtIn(String realm, String client) {
        return applications.getOrDefault(realm, Set.of()).contains(client);
    }

    /** Returns the scopes that a realm's interactive clients can request with a grant type. */
    List<String> scopes(String realm, AuthorizationGrantType grant) {
        return registrations.getOrDefault(realm, Map.of()).values().stream()
                .filter(client -> client.getAuthorizationGrantTypes().contains(grant))
                .flatMap(client -> client.getScopes().stream()).distinct().sorted().toList();
    }

    private static void register(Realm realm, Map<String, RegisteredClient> clients, InteractiveClient client,
                                 TargetPolicy targets) {
        String id = client.id();
        if (id == null || id.isBlank() || !FileSource.isClientId(id) || clients.containsKey(id)
                || realm.stores().stream().anyMatch(store -> store.client(id).isPresent())) {
            throw invalid(realm, "invalid or duplicate public client ID");
        }
        boolean code = client.grants().contains(AUTHORIZATION_CODE.getValue());
        boolean device = client.grants().contains(DEVICE_CODE.getValue());
        if ((!code && !device) || !GRANTS.containsAll(client.grants())) {
            throw invalid(realm, "unsupported public grant");
        }
        if (code == client.redirectUris().isEmpty()
                || !client.redirectUris().stream().allMatch(InteractiveClients::safe)) {
            throw invalid(realm, "authorization codes require exact redirect URIs");
        }
        if (client.resources().isEmpty() || client.resources().stream().anyMatch(String::isBlank)
                || client.scopes().isEmpty() || !targets.validClient(client.resources(), client.scopes())) {
            throw invalid(realm, "invalid resources or scopes");
        }
        var registration = RegisteredClient.withId(PUBLIC_PREFIX + id).clientId(id)
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .clientSettings(ClientSettings.builder().requireProofKey(code)
                        .requireAuthorizationConsent(device || client.requireConsent())
                        .setting(RESOURCES, client.resources()).build());
        client.grants().forEach(grant -> registration.authorizationGrantType(new AuthorizationGrantType(grant)));
        client.redirectUris().forEach(registration::redirectUri);
        client.scopes().forEach(registration::scope);
        clients.put(id, registration.build());
    }

    private static boolean safe(String redirect) {
        try {
            URI uri = URI.create(redirect);
            return PublicOrigin.allows(uri) && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && !redirect.contains("*") && uri.getPort() != 0 && uri.getPort() <= 65535;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static IllegalStateException invalid(Realm realm, String reason) {
        return new IllegalStateException("chthonios.service.iam.realms." + realm.name() + ".interactive.clients: "
                + reason);
    }
}
