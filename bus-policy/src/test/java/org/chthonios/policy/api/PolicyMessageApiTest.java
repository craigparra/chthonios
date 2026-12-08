package org.chthonios.policy.api;

import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.Policy;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.chthonios.core.bus.Headers.POLICY_AUDIENCE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Checks peer authentication and consumer selection for the two policy POST endpoints. */
class PolicyMessageApiTest {

    /**
     * Verifies that each endpoint rejects an anonymous request and dispatches an authenticated
     * request with the caller's audience header to its own consumer.
     *
     * @throws Exception if the policy POST cannot be dispatched
     */
    @Test
    void gatewayAndClaimChecksDispatchToSeparateConsumers() throws Exception {
        var sdk = mock(Policy.class);
        var keys = new ClusterPassphrases(new MockEnvironment().withProperty("chthonios.cluster.passphrase", "peer"));
        var gateway = new PolicyGatewayMessageApi("direct:gateway");
        var service = new PolicyServiceMessageApi("direct:claims");
        for (var api : List.of(gateway, service)) {
            api.setPolicy(sdk);
            ReflectionTestUtils.setField(api, "clusterPassphrases", keys);
        }
        var mvc = MockMvcBuilders.standaloneSetup(gateway, service)
                .addPlaceholderValue("chthonios.gateway.policy.api.path", "policy").build();

        for (var route : Map.of("policy", "direct:gateway", "policy-service", "direct:claims").entrySet()) {
            var request = post("/policy/exchange/" + route.getKey()).header(POLICY_AUDIENCE, "iam");
            mvc.perform(request).andExpect(status().isUnauthorized());
            mvc.perform(request.header(CLUSTER_PASSPHRASE, "peer")).andExpect(status().isOk());
            verify(sdk).requestRaw(eq(route.getValue()), eq(Map.of(POLICY_AUDIENCE, "iam")), eq(null), any());
        }
        verifyNoMoreInteractions(sdk);
    }
}
