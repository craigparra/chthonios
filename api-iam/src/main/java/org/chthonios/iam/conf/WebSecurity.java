package org.chthonios.iam.conf;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;

import static org.chthonios.core.conf.Properties.IAM_AD_DEBUG;

/**
 * <p>Defines {@link org.springframework.security.web.SecurityFilterChain} and
 * {@link org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer} Beans</p>
 *
 * @since 1.0.0
 */
@Configuration
@EnableWebSecurity
public class WebSecurity {

    @Value(IAM_AD_DEBUG)
    public boolean adDebug;

    /**
     * Configures the primary security filter chain: disables CSRF, permits all requests to
     * {@code /auth} (GET and POST), and enables HTTP Basic authentication.
     *
     * @param http the {@link HttpSecurity} builder provided by Spring Security
     * @return the built {@link SecurityFilterChain}
     * @throws Exception if HTTP security configuration fails
     */
    @Bean
    SecurityFilterChain apiSecurityFilterChain(HttpSecurity http) throws Exception {
        http.securityMatchers((matchers) ->
                {
                    matchers.requestMatchers(HttpMethod.GET,"/auth");
                    matchers.requestMatchers(HttpMethod.POST,"/auth");
                })
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests( auth -> {
                    auth.requestMatchers(HttpMethod.GET,"/auth").permitAll();
                    auth.requestMatchers(HttpMethod.POST,"/auth").permitAll();
                })
                .httpBasic((httpBasic) -> httpBasic.init(http));
        return http.build();
    }

    /**
     * Returns a {@link WebSecurityCustomizer} that enables or disables Spring Security debug logging
     * based on the {@code adDebug} property.
     *
     * @return a customizer that configures the web security debug flag
     */
    @Bean
    WebSecurityCustomizer webSecurityCustomizer() {
        return (web) -> web.debug(this.adDebug);
    }

}
