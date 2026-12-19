package org.chthonios.core.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.api.AbstractApi;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.chthonios.core.conf.Properties.IAM_API_AUTH_REALM;

/**
 * Builds a service's stateless HTTP sign-in chain. The service decides what each caller may do.
 *
 * @since 1.0.0
 */
public final class ServiceChains {
    private ServiceChains() {
    }

    /**
     * @param http   the service's security builder
     * @param path   the API prefix with optional slashes, or blank for the whole server
     * @param tokens checker for this service
     * @param basic  optional sign-in provider, null to refuse Basic credentials
     * @return the chain for this service alone
     */
    public static SecurityFilterChain build(HttpSecurity http, String path, TokenChecker tokens, BasicSignIn basic)
            throws Exception {
        var errors = new Errors(http.getSharedObject(ApplicationContext.class), basic != null);
        var bearer = new DefaultBearerTokenResolver();
        String root = path.strip().replaceAll("^/+|/+$", "");
        if (!root.isEmpty()) {
            http.securityMatcher("/" + root + "/**");
        }
        http.csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .addFilterBefore(new RequestContext(errors), BearerTokenAuthenticationFilter.class)
                .oauth2ResourceServer(server -> server
                        .authenticationManagerResolver(request -> tokens)
                        .authenticationEntryPoint(errors::write)
                        .bearerTokenResolver(request -> {
                            String token = request.getHeader(IAM_TOKEN);
                            if ((basic == null && isBasic(request)) || (token != null && token.isBlank())) {
                                throw new InvalidBearerTokenException("Invalid credentials");
                            }
                            return token != null ? token : bearer.resolve(request);
                        }));
        if (basic != null) {
            // Do not fall back to another service's authentication manager in a shared process.
            http.authenticationManager(new ProviderManager(basic))
                    .httpBasic(login -> login.authenticationEntryPoint(errors::write)
                            .withObjectPostProcessor(new BasicHeaders()));
        }
        return http.build();
    }

    private static boolean isBasic(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return "Basic".equalsIgnoreCase(header) || header != null && header.regionMatches(true, 0, "Basic ", 0, 6);
    }

    // Leave the original bytes for IAM to decode. The header goes only in the protected credential field.
    private static final class BasicHeaders implements ObjectPostProcessor<BasicAuthenticationFilter> {
        /** Uses the Basic header only when no explicit IAM token was sent. */
        @Override
        public <T extends BasicAuthenticationFilter> T postProcess(T filter) {
            filter.setAuthenticationConverter(request -> request.getHeader(IAM_TOKEN) == null && isBasic(request)
                    ? UsernamePasswordAuthenticationToken.unauthenticated("Basic", request.getHeader(HttpHeaders.AUTHORIZATION))
                    : null);
            return filter;
        }
    }

    // The filters can call IAM before a controller runs, including on requests that never reach one.
    private static final class RequestContext extends OncePerRequestFilter {
        private final Errors errors;

        RequestContext(Errors errors) {
            this.errors = errors;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            CallerContext.clear();
            String id = request.getHeader(CORRELATION_ID);
            if (id == null || id.isBlank()) {
                id = UUID.randomUUID().toString();
            }
            request.setAttribute(CORRELATION_ID, id);
            response.setHeader(CORRELATION_ID, id);
            ThreadLocalState.putCorrelationId(id);
            try {
                chain.doFilter(request, response);
            } catch (AccessDeniedException | AuthenticationServiceException failure) {
                // The bearer filter propagates these instead of invoking its entry point.
                errors.write(request, response, failure);
            } finally {
                CallerContext.clear();
            }
        }
    }

    // Authentication can fail before Spring MVC has selected an API to format the response.
    private static final class Errors extends AbstractApi {
        private final boolean basic;

        Errors(ApplicationContext context, boolean basic) {
            this.basic = basic;
            realm = context.getEnvironment().resolvePlaceholders(IAM_API_AUTH_REALM);
            objectMapper = context.getBean(ObjectMapper.class);
        }

        @Override protected boolean offersBasic() { return basic; }
        @Override protected String getAudience() { return null; }

        /** Writes a refusal as 401, 403 or 503 in the service's error format. */
        void write(HttpServletRequest request, HttpServletResponse response, Exception failure)
                throws ServletException, IOException {
            Exception refusal = switch (failure) {
                case AccessDeniedException e -> new UnauthorisedAccessException("Token does not grant this audience");
                case AuthenticationServiceException e -> new ServiceUnavailableException("IAM unavailable");
                default -> new InvalidCredentialException("Invalid credentials");
            };
            try {
                response.getWriter().write(getExceptionResponse(request, response, refusal));
            } catch (Exception e) {
                throw new ServletException("Cannot write authentication response", e);
            }
        }
    }
}
