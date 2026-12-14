package org.chthonios.iam.realm.browser;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = {
        "spring.ldap.embedded.port=0",
        "chthonios.service.iam.realms.default.providers.work.issuer-uri=http://localhost:1",
        "chthonios.service.iam.realms.default.providers.work.client-id=iam",
        "chthonios.service.iam.realms.default.providers.work.groups-from=claim",
        "chthonios.service.iam.realms.default.providers.work.admission.allow-all=true"
})
@DirtiesContext
@ActiveProfiles(PROFILE_IN_MEMORY)
class ProviderLogoutTest {
    @Test
    void logoutStaysLocalByDefault(@Autowired ProviderLogout logout) {
        assertTrue(logout.destination("default", "work", BrowserSecrets.random()).isEmpty());
    }
}
