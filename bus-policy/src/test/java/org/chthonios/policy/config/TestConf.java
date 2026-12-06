package org.chthonios.policy.config;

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
                PACKAGE_CORE_API,
                PACKAGE_CORE_BUS,
                PACKAGE_CORE_CONF_JACKSON,
                PACKAGE_CORE_LANG,
                PACKAGE_CORE_SDK,
                PACKAGE_JWT_SDK,
                PACKAGE_POLICY,
                PACKAGE_CACHE,
                PACKAGE_ENCRYPTION_SERVICE,
                PACKAGE_TEST_CONF_ZOOKEEPER,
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
