package org.chthonios.iam.realm.browser;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.oauth.RealmContextFilter;
import org.chthonios.iam.realm.oauth.RealmSecurity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Only the listed pages may use realm cookies. Token and message operations keep their own authentication.
 *
 * @since 1.0.0
 */
@Configuration(proxyBeanMethods = false)
class BrowserSecurity {

    private final SpringTemplateEngine engine = new SpringTemplateEngine();
    private final Realms realms;
    private final BrowserCookies cookies;
    private final List<RequestMatcher> pages;

    BrowserSecurity(Realms realms, BrowserCookies cookies, @Value(IAM_API_PATH) String apiPath) {
        this.realms = realms;
        this.cookies = cookies;
        var realm = PathPatternRequestMatcher.withDefaults().basePath(RealmSecurity.root(apiPath) + "/{realm}");
        pages = List.of(realm.matcher(HttpMethod.GET, "/login"), realm.matcher(HttpMethod.POST, "/login"),
                realm.matcher(HttpMethod.GET, "/login/failure/{reason}"),
                realm.matcher(HttpMethod.GET, "/providers/{registration}"), realm.matcher(HttpMethod.GET, "/callback/{registration}"),
                realm.matcher(HttpMethod.GET, "/oauth2/authorize"), realm.matcher(HttpMethod.POST, "/consent"),
                realm.matcher(HttpMethod.GET, "/device"), realm.matcher(HttpMethod.POST, "/device"),
                realm.matcher(HttpMethod.POST, "/logout"), realm.matcher(HttpMethod.GET, "/signed-out"),
                realm.matcher(HttpMethod.GET, "/assets/login.css"), realm.matcher(HttpMethod.GET, "/assets/tentacles.jpeg"));
    }

    // The monolith also has IAC engines for user-authored string templates. Never render IAM pages with those.
    /** Provides the template renderer for IAM's pages. */
    @Bean
    ThymeleafViewResolver thymeleafViewResolver() {
        var templates = new ClassLoaderTemplateResolver();
        templates.setPrefix("templates/");
        templates.setSuffix(".html");
        templates.setCharacterEncoding("UTF-8");
        engine.setTemplateResolver(templates);
        var views = new ThymeleafViewResolver();
        views.setTemplateEngine(engine);
        views.setViewNames(new String[]{"iam/*"});
        views.setCharacterEncoding("UTF-8");
        views.setOrder(0);
        return views;
    }

    /** Secures the browser pages. They keep no server session and check every form. */
    @Bean
    @Order(0)
    SecurityFilterChain browserChain(HttpSecurity http) {
        http.securityMatcher(new OrRequestMatcher(pages))
                .addFilterAfter(RealmContextFilter.pages(realms, pages, realm -> cookies.policy(realm).enabled()),
                        HeaderWriterFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .csrf(csrf -> csrf.csrfTokenRepository(cookies)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .exceptionHandling(errors -> errors.accessDeniedHandler((request, response, ex) -> {
                    response.setStatus(403);
                    response.setContentType("text/html;charset=UTF-8");
                    var context = new Context(request.getLocale(), Map.of("root", cookies.path(),
                            "realmName", RealmContext.current().name(),
                            "message", "This form is no longer valid. Return to sign in and try again."));
                    engine.process("iam/denied", context, response.getWriter());
                }))
                .headers(headers -> headers
                        .referrerPolicy(policy -> policy.policy(ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; img-src 'self'; "
                                + "style-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'")))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll());
        return http.build();
    }
}
