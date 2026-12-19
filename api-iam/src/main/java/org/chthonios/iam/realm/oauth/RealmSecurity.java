package org.chthonios.iam.realm.oauth;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.admin.AdminApi;
import org.chthonios.iam.realm.browser.InteractiveAudit;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.pat.PatApi;
import org.chthonios.iam.realm.pat.PatService;
import org.chthonios.iam.realm.user.DirectoryApi;
import org.chthonios.iam.realm.user.GroupsApi;
import org.chthonios.iam.realm.user.IdentitiesApi;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.servlet.filter.OrderedHiddenHttpMethodFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.server.authorization.web.OAuth2ClientAuthenticationFilter;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2AuthorizationCodeAuthenticationConverter;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2ClientCredentialsAuthenticationConverter;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2DeviceCodeAuthenticationConverter;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2RefreshTokenAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Wires the endpoints under {@code /realms} to Spring Security's authorization server. Everything is handed to Spring
 * here rather than as beans, because the monolith shares one context with services that have their own.
 *
 * @since 1.0.0
 */
@Configuration
public class RealmSecurity {

    /**
     * The chain for every path under {@code /realms}. It comes before IAM's older chain.
     *
     * @param http       the builder
     * @param realms     the realms served
     * @param keys       their signing keys
     * @param access     the decider of tokens' audiences and scopes
     * @param targets    the audience policy for existing tokens
     * @param pats       the checker of personal access tokens
     * @param properties the realm settings, for how long an access token lasts
     * @param interactive the public clients in each realm
     * @param codes single-use authorization codes
     * @param devices explicit browser device approvals
     * @param issued interactive token signer
     * @param families rotating refresh credentials
     * @param audit interactive outcomes
     * @param clock time source for exclusive membership deadlines
     * @param apiPath    the path IAM's API is served under, or blank
     * @return the chain
     */
    @Bean
    @Order(1)
    SecurityFilterChain realmSecurityFilterChain(HttpSecurity http, Realms realms, RealmKeys keys,
                                                 AccessService access, TargetPolicy targets, PatService pats,
                                                 RealmProperties properties, InteractiveClients interactive,
                                                 CodeGrant codes, DeviceGrant devices, InteractiveTokens issued,
                                                 RefreshFamilies families, InteractiveAudit audit,
                                                 @Qualifier("iamBrowserClock") Clock clock,
                                                 @Value(IAM_API_PATH) String apiPath) {
        String root = root(apiPath);
        AuthorizationServerSettings settings = AuthorizationServerSettings.builder().multipleIssuersAllowed(true)
                .build();
        PathPatternRequestMatcher.Builder realm = PathPatternRequestMatcher.withDefaults().basePath(root + "/{realm}");
        PathPatternRequestMatcher token = realm.matcher(HttpMethod.POST, settings.getTokenEndpoint());
        PathPatternRequestMatcher introspect = realm.matcher(HttpMethod.POST,
                settings.getTokenIntrospectionEndpoint());
        PathPatternRequestMatcher revoke = realm.matcher(HttpMethod.POST, settings.getTokenRevocationEndpoint());
        var device = realm.matcher(HttpMethod.POST, settings.getDeviceAuthorizationEndpoint());
        var start = realm.matcher(HttpMethod.POST, "/browser/start");
        var complete = realm.matcher(HttpMethod.POST, "/browser/complete");
        var resolve = realm.matcher(HttpMethod.POST, "/browser/resolve");
        RequestMatcher backChannel = new OrRequestMatcher(start, complete, resolve);
        RequestMatcher forClients = new OrRequestMatcher(token, introspect, revoke, backChannel);
        List<PathPatternRequestMatcher> endpoints = new ArrayList<>(List.of(
                token, introspect, revoke, device, start, complete, resolve,
                realm.matcher(HttpMethod.GET, settings.getJwkSetEndpoint()),
                realm.matcher(HttpMethod.GET, "/.well-known/openid-configuration"),
                realm.matcher(HttpMethod.GET, settings.getOidcUserInfoEndpoint()),
                realm.matcher(HttpMethod.GET, GroupsApi.PATH),
                realm.matcher(HttpMethod.GET, DirectoryApi.PATH),
                realm.matcher(HttpMethod.GET, IdentitiesApi.PATH),
                realm.matcher(HttpMethod.GET, PatApi.PATH),
                realm.matcher(HttpMethod.POST, PatApi.PATH),
                realm.matcher(HttpMethod.DELETE, PatApi.PATH + "/{id}")));
        AdminApi.ENDPOINTS.forEach((method, paths) ->
                paths.forEach(path -> endpoints.add(realm.matcher(method, path))));

        var publicClient = new CodeExchange.Client(token, revoke, interactive);
        RealmClients clients = new RealmClients(properties.accessTokenTtl(), interactive);
        var machine = new OAuth2ClientAuthenticationFilter(new ClientSecretProvider(clients)::authenticate, backChannel);
        // Keep the once-per-request marker distinct from the authorization server's OAuth filter.
        machine.setBeanName("browserMachineAuthentication");
        machine.setAuthenticationConverter(new DirectoryCredentials.Converter(clients, token));
        machine.setAuthenticationFailureHandler(OAuthErrors::write);
        RealmTokens bearers = new RealmTokens(keys, pats, targets, clock);
        StatelessAuthorizations authorizations = new StatelessAuthorizations(bearers, clients, pats);
        JWKSource<SecurityContext> signingKeys = (selector, context) ->
                selector.select(new JWKSet(keys.signingKey(RealmContext.current())));
        JWKSource<SecurityContext> publishedKeys = (selector, context) ->
                selector.select(keys.publicKeys(RealmContext.current()));
        JwtGenerator tokens = new JwtGenerator(new NimbusJwtEncoder(signingKeys));
        tokens.setJwtCustomizer(new AccessTokenClaims());

        http.setSharedObject(JWKSource.class, publishedKeys);
        // A failed realm login must not fall back to another service's authentication manager.
        http.getSharedObject(AuthenticationManagerBuilder.class).parentAuthenticationManager(null);
        http.securityMatcher(root + "/**")
                .addFilterAfter(new RealmContextFilter(realms, endpoints, settings), HeaderWriterFilter.class)
                .addFilterAfter(new DeviceExchange.Begin(device, devices), CsrfFilter.class)
                .addFilterAfter(machine, CsrfFilter.class)
                // Spring's authorization server turns this back on when it is disabled, and it would then answer a
                // change sent without a token before anything could ask for one.
                .csrf(csrf -> csrf.ignoringRequestMatchers(AnyRequestMatcher.INSTANCE))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(entryPoint(forClients)))
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .oauth2AuthorizationServer(server -> server
                        .authorizationServerSettings(settings)
                        .registeredClientRepository(clients)
                        .authorizationService(authorizations)
                        .tokenGenerator(tokens)
                        .clientAuthentication(client -> client
                                .authenticationConverters(all -> replace(all,
                                        publicClient, new DirectoryCredentials.Converter(clients, token)))
                                .authenticationProviders(all -> replace(all, publicClient, new ClientSecretProvider(clients),
                                        new DirectoryCredentialsProvider(clients)))
                                .errorResponseHandler(OAuthErrors::write))
                        .tokenEndpoint(endpoint -> endpoint
                                .accessTokenRequestConverters(all -> replace(all,
                                        new OAuth2ClientCredentialsAuthenticationConverter(),
                                        new OAuth2AuthorizationCodeAuthenticationConverter(),
                                        new OAuth2DeviceCodeAuthenticationConverter(),
                                        new OAuth2RefreshTokenAuthenticationConverter(), new ActForUser.Converter()))
                                .authenticationProviders(all -> replace(all,
                                        new ClientCredentialsProvider(access, authorizations, tokens,
                                                properties.accessTokenTtl()),
                                        new DeviceExchange(devices, issued, families),
                                        new CodeExchange(codes, issued, families), new RefreshGrant(families, issued, audit),
                                        new ActForUser.Provider(access, clients, tokens)))
                                .errorResponseHandler(OAuthErrors::write))
                        .tokenIntrospectionEndpoint(endpoint -> endpoint.errorResponseHandler(OAuthErrors::write))
                        .tokenRevocationEndpoint(endpoint -> endpoint
                                .authenticationProviders(all -> replace(all, new RevocationProvider(authorizations,
                                        pats, families)))
                                .errorResponseHandler(OAuthErrors::write))
                        .oidc(oidc -> oidc
                                .providerConfigurationEndpoint(endpoint ->
                                        endpoint.providerConfigurationCustomizer(document -> Discovery.describe(document, interactive)))
                                .userInfoEndpoint(endpoint -> endpoint
                                        .authenticationProviders(all -> replace(all, new UserInfoProvider()))
                                        .errorResponseHandler(UserInfoProvider::refused))))
                .oauth2ResourceServer(bearer -> bearer.authenticationEntryPoint(OAuthErrors::write)
                        .bearerTokenResolver(bearerTokens(forClients))
                        .jwt(jwt -> jwt.authenticationManager(bearers)));
        return http.build();
    }

    /**
     * Checks the body of every request under {@code /realms} before any other filter can read it.
     *
     * @param apiPath the path IAM's API is served under, or blank
     * @return the filter, which only requests under that path reach
     */
    @Bean
    FilterRegistrationBean<RealmBodyFilter> realmBodyFilter(@Value(IAM_API_PATH) String apiPath) {
        FilterRegistrationBean<RealmBodyFilter> registration = new FilterRegistrationBean<>(new RealmBodyFilter());
        registration.addUrlPatterns(root(apiPath) + "/*");
        // Spring's filter for hidden methods is the first that may read a form, and the one for PUT, PATCH and DELETE
        // reads all of it into memory.
        registration.setOrder(OrderedHiddenHttpMethodFilter.DEFAULT_ORDER - 1);
        return registration;
    }

    /**
     * @param apiPath the path IAM's API is served under, with or without slashes around it, or blank
     * @return the path the realms are served under
     */
    public static String root(String apiPath) {
        String path = apiPath.strip().replaceAll("^/+|/+$", "");
        return (path.isEmpty() ? "" : "/" + path) + "/realms";
    }

    // Spring says only that nobody has signed in. How they should depends on the endpoint.
    private static AuthenticationEntryPoint entryPoint(RequestMatcher forClients) {
        return (request, response, exception) -> OAuthErrors.write(request, response,
                exception instanceof OAuth2AuthenticationException || forClients.matches(request) ? exception
                        : OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN));
    }

    // Spring's resolver reads only the Authorization header unless told otherwise. An endpoint for clients refuses any
    // bearer token, because a valid one would otherwise take the place of the client's own credentials.
    private static BearerTokenResolver bearerTokens(RequestMatcher forClients) {
        BearerTokenResolver header = new DefaultBearerTokenResolver();
        return request -> {
            String token = header.resolve(request);
            if (token != null && forClients.matches(request)) {
                throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN);
            }
            return token;
        };
    }

    // Spring's defaults include grants and ways to sign in that realms do not offer.
    @SafeVarargs
    private static <T> void replace(List<T> all, T... wanted) {
        all.clear();
        all.addAll(List.of(wanted));
    }
}
