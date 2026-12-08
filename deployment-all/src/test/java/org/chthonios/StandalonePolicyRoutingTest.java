package org.chthonios;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.ResourcePropertySource;

import static org.chthonios.core.conf.Properties.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Checks the separation of the policy claim-check endpoint from the policy gateway in the standalone
 * profile.
 */
class StandalonePolicyRoutingTest {

    /**
     * Checks that standalone policy SDK calls and gateway forwards resolve to distinct direct
     * endpoints.
     *
     * @throws Exception if the profile resource cannot be read
     */
    @Test
    void sdkChecksClaimsOnASeparateEndpointFromGatewayForwards() throws Exception {
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new ResourcePropertySource("classpath:application-standalone.properties"));

        String gateway = environment.resolveRequiredPlaceholders(POLICY_QUEUE_URI);
        String service = environment.resolveRequiredPlaceholders(POLICY_QUEUE_URI_SERVICE);
        assertTrue(gateway.startsWith("direct:"));
        assertTrue(service.startsWith("direct:"));
        assertNotEquals(gateway, service);
        assertEquals(service, environment.resolveRequiredPlaceholders(POLICY_QUEUE_URI_SDK_SERVICE));
        assertEquals(gateway, environment.resolveRequiredPlaceholders(POLICY_QUEUE_URI_FWD));
        assertEquals(gateway, environment.resolveRequiredPlaceholders(POLICY_QUEUE_URI_FWD_IAM));
        assertEquals(gateway, environment.resolveRequiredPlaceholders(POLICY_QUEUE_URI_FWD_IAC));
    }
}
