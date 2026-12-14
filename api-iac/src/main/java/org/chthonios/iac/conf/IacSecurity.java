package org.chthonios.iac.conf;

import org.chthonios.core.auth.BasicSignIn;
import org.chthonios.core.auth.GroupLookup;
import org.chthonios.core.auth.ServiceChains;
import org.chthonios.core.auth.ServiceToken;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.auth.TrustedRealms;
import org.chthonios.core.sdk.BrowserIam;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.api.BrowserNavigation;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

import java.time.Clock;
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

    @Bean
    TrustedRealms iacRealms(@Value(IAM_BASE_URL) String baseUrl, @Value(IAC_REALMS) List<String> names) {
        return new TrustedRealms(baseUrl, names);
    }

    @Bean
    BrowserIam iacBrowserIam(Iam iam) {
        return new BrowserIam(iam, clientId, clientSecret);
    }

    @Bean
    Clock iacBrowserClock() {
        return Clock.systemUTC();
    }

    @Bean
    MappedInterceptor iacBrowserReads(BrowserNavigation navigation) {
        return new MappedInterceptor(null, navigation);
    }

    @Bean
    TokenChecker iacTokens(Iam iam, TrustedRealms realms, @Value(AUDIENCE_IAC) String audience,
                           @Value(AUDIENCE_IAM) String iamAudience) {
        return new TokenChecker(iam, realms, audience, clientId, clientSecret, Set.of(iamAudience));
    }

    @Bean
    ServiceToken iacServiceToken(Iam iam, TrustedRealms realms, @Value(AUDIENCE_IAM) String audience) {
        return new ServiceToken(iam, realms, audience, clientId, clientSecret);
    }

    @Bean
    GroupLookup iacGroups(Iam iam, ServiceToken tokens) {
        return new GroupLookup(iam, tokens);
    }

    // IAM's realm endpoints come first when the services share a server.
    @Bean
    @Order(2)
    SecurityFilterChain iacSecurityFilterChain(HttpSecurity http, Iam iam, TrustedRealms realms, TokenChecker tokens,
                                              @Value(IAC_API_PATH) String path, @Value(AUDIENCE_IAC) String audience,
                                              @Value(IAC_BASIC_AUTH) boolean basicAuth) throws Exception {
        BasicSignIn basic = basicAuth ? new BasicSignIn(iam, tokens, realms.names().getFirst(), audience) : null;
        return ServiceChains.build(http, path, tokens, basic);
    }
}
