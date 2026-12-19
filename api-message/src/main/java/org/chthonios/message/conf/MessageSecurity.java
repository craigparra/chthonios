package org.chthonios.message.conf;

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
import org.chthonios.message.bus.MessageRoutes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAM_BASE_URL;

/** Owns this service's issuer policy without exporting shared checker or realm beans. */
@Configuration(proxyBeanMethods = false)
public class MessageSecurity {
    private final TokenChecker tokens;
    private final ApplicationEventPublisher audit;

    MessageSecurity(Iam iam, ApplicationEventPublisher audit, @Value(IAM_BASE_URL) String base,
                    Environment environment,
                    @Value("${chthonios.service.message.audience:https://service-message-v1.dev.chthonios.org}") String audience,
                    @Value("${chthonios.service.message.client.id:}") String id,
                    @Value("${chthonios.service.message.client.secret:}") String secret) {
        if (audience.isBlank() || id.isBlank() != secret.isBlank()) {
            throw new IllegalArgumentException("Invalid message audience or incomplete introspection credentials");
        }
        this.audit = audit;
        var realms = Binder.get(environment).bind("chthonios.service.message.realms", Bindable.listOf(String.class))
                .orElse(List.of("default"));
        tokens = new TokenChecker(iam, new TrustedRealms(base, realms), audience, id, secret) {
            @Override public AuthenticationDetails check(String token)
                    throws InvalidCredentialException, UnauthorisedAccessException, ServiceUnavailableException {
                if (id.isBlank() && token != null && token.startsWith("pat-")) throw new InvalidCredentialException();
                return super.check(token);
            }
        };
    }

    /** Checks an access token issued for the message service. */
    public AuthenticationDetails check(String token)
            throws InvalidCredentialException, UnauthorisedAccessException, ServiceUnavailableException {
        return tokens.check(token);
    }

    /** In-process event for protected audit sinks only. Never log the principal. */
    public record SendAudit(String realm, String subject, String correlationId) {
        @Override public String toString() { return "SendAudit"; }
    }

    /** Requires {@code message:send}, and records who is sending. */
    public void authorize(AuthenticationDetails caller, String correlation)
            throws InvalidCredentialException, UnauthorisedAccessException {
        if (caller == null) throw new InvalidCredentialException();
        if (!caller.has("message:send")) throw new UnauthorisedAccessException();
        audit.publishEvent(new SendAudit(caller.realm(), caller.subject(), correlation));
    }

    /** Leaves the cluster endpoint open to the check of the cluster passphrase. */
    @Bean
    @Order(-1)
    @ConditionalOnWebApplication
    SecurityFilterChain messagePeerChain(HttpSecurity http) {
        // The relay checks the cluster key first. Only the local Camel consumer checks the sender.
        return http.securityMatcher("/message/exchange/message")
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll()).build();
    }

    /** Secures the message API with access tokens. */
    @Bean
    @Order(1)
    @ConditionalOnWebApplication
    SecurityFilterChain messageSecurityFilterChain(HttpSecurity http) throws Exception {
        return ServiceChains.build(http, "message", tokens, null);
    }

    // Reject form credentials before servlet parameter lookup or multipart parsing. Mirror even
    // authentication failures raised by the public security filters before MVC selects a handler.
    /** Refuses form content types and repeats each reply's status in a header. */
    @Bean
    static FilterRegistrationBean<Filter> messageBodyFilter() {
        var registration = new FilterRegistrationBean<Filter>((request, response, chain) -> {
            var input = (HttpServletRequest) request;
            var output = new HttpServletResponseWrapper((HttpServletResponse) response) {
                @Override public void setStatus(int status) {
                    super.setStatus(status);
                    if (!containsHeader(MESSAGE_STATUS)) setHeader(MESSAGE_STATUS, Integer.toString(status));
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
                    || Collections.list(input.getHeaders("Content-Type")).size() > 1) {
                output.setStatus(400);
                output.setContentType("application/json");
                output.getWriter().write(MessageRoutes.Reply.invalid().json());
                return;
            }
            chain.doFilter(input, output);
        });
        registration.addUrlPatterns("/message/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
