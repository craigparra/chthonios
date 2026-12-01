package org.chthonios.iac.conf;

import org.chthonios.policy.service.JwtValidationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.chthonios.core.conf.Components.*;

@Configuration
@ComponentScan(
        basePackages = {
                PACKAGE_CACHE,
                PACKAGE_CORE_BUS,
                PACKAGE_CORE_CONF_JACKSON,
                PACKAGE_CORE_LANG,
                PACKAGE_DATASTORE,
                PACKAGE_ENCRYPTION,
                PACKAGE_IAC,
                PACKAGE_IAM,
                PACKAGE_JWT,
                PACKAGE_LDAP_SDK,
                PACKAGE_POLICY
        },
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = JwtValidationService.class)
)
public class TestConf {

    // Stubs out JwtValidationService.init(), which otherwise makes a real network call to
    // Microsoft's OIDC discovery endpoint on every test context start.
    @Bean
    public JwtValidationService jwtValidationService() {
        return new JwtValidationService() {
            @Override
            public void init() {
            }

            @Override
            public Jwt validateToken(String rawToken) {
                throw new UnsupportedOperationException("JwtValidationService is stubbed out for tests");
            }
        };
    }
}
