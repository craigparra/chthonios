package org.chthonios.inbox.conf;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.chthonios.core.auth.ServiceChains;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.auth.TrustedRealms;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import java.util.Collections;
import java.util.Locale;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAM_BASE_URL;

/** Owns this service's issuer policy without exporting shared checker or realm beans. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InboxSettings.class)
public class InboxSecurity {
    private final TokenChecker tokens;

    InboxSecurity(Iam iam, InboxSettings settings, @Value(IAM_BASE_URL) String base,
                    @Value("${chthonios.service.inbox.client.id:}") String id,
                    @Value("${chthonios.service.inbox.client.secret:}") String secret) {
        if (id.isBlank() != secret.isBlank()) {
            throw new IllegalArgumentException("Incomplete inbox introspection credentials");
        }
        tokens = new TokenChecker(iam, new TrustedRealms(base, settings.realms()), settings.audience(), id, secret) {
            @Override public AuthenticationDetails check(String token)
                    throws InvalidCredentialException, UnauthorisedAccessException, ServiceUnavailableException {
                if (id.isBlank() && token != null && token.startsWith("pat-")) throw new InvalidCredentialException();
                return super.check(token);
            }
        };
    }

    /** Checks an access token issued for the inbox service. */
    public AuthenticationDetails check(String token)
            throws InvalidCredentialException, UnauthorisedAccessException, ServiceUnavailableException {
        return tokens.check(token);
    }

    /** Leaves the cluster endpoint open to the check of the cluster passphrase. */
    @Bean
    @Order(-1)
    @ConditionalOnWebApplication
    SecurityFilterChain inboxPeerChain(HttpSecurity http) {
        // The relay checks the cluster key first. Only the local Camel consumer checks the caller.
        return http.securityMatcher("/inbox/exchange/inbox")
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll()).build();
    }

    /** Secures the inbox API with access tokens. */
    @Bean
    @Order(1)
    @ConditionalOnWebApplication
    SecurityFilterChain inboxSecurityFilterChain(HttpSecurity http) throws Exception {
        return ServiceChains.build(http, "inbox", tokens, null);
    }

    // Reject form credentials before servlet parameter lookup or multipart parsing. Mirror even
    // authentication failures raised by the public security filters before MVC selects a handler.
    /** Refuses form content types and repeats each reply's status in a header. */
    @Bean
    static FilterRegistrationBean<Filter> inboxBodyFilter() {
        var registration = new FilterRegistrationBean<Filter>((request, response, chain) -> {
            var input = (HttpServletRequest) request;
            var output = new HttpServletResponseWrapper((HttpServletResponse) response) {
                @Override public void setStatus(int status) {
                    super.setStatus(status);
                    if (!containsHeader(INBOX_STATUS)) setHeader(INBOX_STATUS, Integer.toString(status));
                }
            };
            String type = input.getContentType();
            if (type != null) {
                String media = type.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
                if (media.startsWith("multipart/") || media.equals("application/x-www-form-urlencoded")) {
                    output.setStatus(415);
                    return;
                }
            }
            if (Collections.list(input.getHeaders(IAM_TOKEN)).size()
                    + Collections.list(input.getHeaders("Authorization")).size() > 1
                    || Collections.list(input.getHeaders(CORRELATION_ID)).size() > 1
                    || Collections.list(input.getHeaders(INBOX_OPERATION)).size() > 1
                    || Collections.list(input.getHeaders("Content-Type")).size() > 1) {
                output.setStatus(400);
                return;
            }
            chain.doFilter(input, output);
        });
        registration.addUrlPatterns("/inbox/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
