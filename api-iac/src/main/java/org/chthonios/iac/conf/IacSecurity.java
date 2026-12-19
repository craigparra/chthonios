package org.chthonios.iac.conf;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.auth.BasicSignIn;
import org.chthonios.core.auth.GroupLookup;
import org.chthonios.core.auth.ServiceChains;
import org.chthonios.core.auth.ServiceToken;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.auth.TrustedRealms;
import org.chthonios.core.sdk.BrowserIam;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.api.BrowserNavigation;
import org.chthonios.knative.api.KnativeApi;
import org.chthonios.knative.conf.KnativeProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.PathContainer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.Clock;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.chthonios.core.conf.Properties.*;

/**
 * Shares IAC's issuer checks, PAT checks and group lookups across HTTP requests and resource operations.
 *
 * @since 1.0.0
 */
@Configuration(proxyBeanMethods = false)
public class IacSecurity {

    private final String clientId;
    private final String clientSecret;

    IacSecurity(@Value(IAC_CLIENT_ID) String clientId, @Value(IAC_CLIENT_SECRET) String clientSecret) {
        if (clientId.isBlank()) {
            throw new IllegalStateException("chthonios.service.iac.client.id is required");
        }
        if (clientSecret.isBlank()) {
            throw new IllegalStateException("chthonios.service.iac.client.secret is required");
        }
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    /** Provides the realms whose tokens IAC accepts. */
    @Bean
    TrustedRealms iacRealms(@Value(IAM_BASE_URL) String baseUrl, @Value(IAC_REALMS) List<String> names) {
        return new TrustedRealms(baseUrl, names);
    }

    /** Provides the client that IAC uses for browser sign-in. */
    @Bean
    BrowserIam iacBrowserIam(Iam iam) {
        return new BrowserIam(iam, clientId, clientSecret);
    }

    /** Provides the clock for browser sessions. */
    @Bean
    Clock iacBrowserClock() {
        return Clock.systemUTC();
    }

    /** Applies browser sign-in to resource page visits. */
    @Bean
    MappedInterceptor iacBrowserReads(BrowserNavigation navigation) {
        return new MappedInterceptor(null, navigation);
    }

    /** Provides the checker for access tokens issued to IAC, with IAM as an additional permitted audience. */
    @Bean
    TokenChecker iacTokens(Iam iam, TrustedRealms realms, @Value(AUDIENCE_IAC) String audience,
                           @Value(AUDIENCE_IAM) String iamAudience) {
        return new TokenChecker(iam, realms, audience, clientId, clientSecret, Set.of(iamAudience));
    }

    /** Provides IAC's own token for calling IAM. */
    @Bean
    ServiceToken iacServiceToken(Iam iam, TrustedRealms realms, @Value(AUDIENCE_IAM) String audience) {
        return new ServiceToken(iam, realms, audience, clientId, clientSecret);
    }

    /** Provides the lookup of a caller's current groups in IAM. */
    @Bean
    GroupLookup iacGroups(Iam iam, ServiceToken tokens) {
        return new GroupLookup(iam, tokens);
    }

    // Only this exact POST bypasses service sign-in. KnativeApi verifies the sender/source
    // pair before accepting the body. Fail startup if another MVC operation can handle it.
    /** Secures the Knative receiver's path separately from the IAC API. */
    @Bean
    @Order(0)
    @ConditionalOnProperty(prefix = KnativeProperties.RECEIVER, name = "enabled", havingValue = "true")
    SecurityFilterChain knativeReceiverChain(HttpSecurity http, KnativeProperties properties,
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings) {
        var path = properties.receiver().path();
        checkReceiverPath(mappings, path);
        return http.securityMatcher(request -> "POST".equals(request.getMethod())
                        && request.getRequestURI().equals(request.getContextPath() + path))
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll()).build();
    }

    private static void checkReceiverPath(RequestMappingHandlerMapping mappings, String path) {
        var target = PathContainer.parsePath(path);
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            var mapping = entry.getKey();
            if (KnativeApi.class.isAssignableFrom(entry.getValue().getBeanType())) continue;
            var methods = mapping.getMethodsCondition().getMethods();
            if (!methods.isEmpty() && !methods.contains(RequestMethod.POST)) continue;
            if (mapping.getPathPatternsCondition().getPatterns().stream().anyMatch(pattern -> pattern.matches(target))) {
                throw new IllegalStateException("Knative receiver path conflicts with an existing operation");
            }
        }
    }

    // IAM's realm endpoints come first when the services share a server.
    /** Secures the IAC API with tokens, and with HTTP Basic when it is enabled. */
    @Bean
    @Order(2)
    SecurityFilterChain iacSecurityFilterChain(HttpSecurity http, Iam iam, TrustedRealms realms, TokenChecker tokens,
                                              @Value(IAC_API_PATH) String path, @Value(AUDIENCE_IAC) String audience,
                                              @Value(IAC_BASIC_AUTH) boolean basicAuth,
                                              KnativeProperties properties) throws Exception {
        var receiver = properties.receiver();
        if (receiver.enabled()) {
            // A custom broker scheme would otherwise look anonymous to the IAC token filters.
            http.addFilterBefore((request, response, chain) -> {
                var credentials = Collections.list(((HttpServletRequest) request).getHeaders("Authorization"));
                if (receiver.grants().stream().anyMatch(grant -> credentials.contains(grant.authorization()))) {
                    ((HttpServletResponse) response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }
                chain.doFilter(request, response);
            }, UsernamePasswordAuthenticationFilter.class);
        }
        BasicSignIn basic = basicAuth ? new BasicSignIn(iam, tokens, realms.names().getFirst(), audience) : null;
        return ServiceChains.build(http, path, tokens, basic);
    }
}
