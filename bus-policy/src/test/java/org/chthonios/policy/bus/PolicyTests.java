package org.chthonios.policy.bus;

import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.policy.config.TestConf;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ActiveProfiles(PROFILE_IN_MEMORY)
@SpringBootTest(classes = TestConf.class)
public class PolicyTests {

    @Autowired
    PolicyRoutes policyRoutes;

    @Autowired
    CamelContext camelContext;

    @Value("${chthonios.service.iam.audience}")
    String iamAudience;

    @Value("${chthonios.service.iac.audience}")
    String iacAudience;


    // ─── calculateRoutingSlip — audience routing ──────────────────────────────

    @Test
    void testCalculateRoutingSlip_iamAudience_setsRoutingSlipAndForward() throws Exception {
        Exchange exchange = new DefaultExchange(camelContext);
        exchange.getMessage().setHeader(POLICY_AUDIENCE, iamAudience);
        exchange.getMessage().setHeader(POLICY_OPERATION, IAM_OPERATION_TOKENS);

        policyRoutes.calculateRoutingSlip(exchange);

        assertThat(exchange.getMessage().getHeader(POLICY_ROUTING_SLIP)).isNotNull();
        assertThat(exchange.getMessage().getHeader(POLICY_ROUTING_SLIP).toString())
                .contains("direct:policy-jwt-checkToken");
        assertThat(exchange.getMessage().getHeader(POLICY_FORWARD).toString())
                .contains("INTERNAL.QUEUE.SERVICE.IAM.REQ.V1");
    }

    @Test
    void testCalculateRoutingSlip_iamAudience_unknownOperation_setsNoopForward() throws Exception {
        Exchange exchange = new DefaultExchange(camelContext);
        exchange.getMessage().setHeader(POLICY_AUDIENCE, iamAudience);
        exchange.getMessage().setHeader(POLICY_OPERATION, "unknown-operation");

        policyRoutes.calculateRoutingSlip(exchange);

        assertThat(exchange.getMessage().getHeader(POLICY_ROUTING_SLIP)).isNotNull();
        // Unknown IAM operation → noop forward URI
        assertThat(exchange.getMessage().getHeader(POLICY_FORWARD).toString())
                .contains("policy-forward-noop");
    }

    @Test
    void testCalculateRoutingSlip_iacAudience_setsIacServiceUri() throws Exception {
        Exchange exchange = new DefaultExchange(camelContext);
        exchange.getMessage().setHeader(POLICY_AUDIENCE, iacAudience);

        policyRoutes.calculateRoutingSlip(exchange);

        assertThat(exchange.getMessage().getHeader(POLICY_FORWARD).toString())
                .contains("PRIVILEGED.QUEUE.SERVICE.IAC.REQ.V1");
    }

    // ─── calculateRoutingSlip — negative / error paths ────────────────────────

    @Test
    void testCalculateRoutingSlip_missingAudience_throwsUnauthorised() {
        Exchange exchange = new DefaultExchange(camelContext);
        // No POLICY_AUDIENCE header set

        assertThatThrownBy(() -> policyRoutes.calculateRoutingSlip(exchange))
                .isInstanceOf(UnauthorisedAccessException.class)
                .hasMessageContaining(POLICY_AUDIENCE);
    }

    @Test
    void testCalculateRoutingSlip_unknownAudience_throwsUnauthorised() {
        Exchange exchange = new DefaultExchange(camelContext);
        exchange.getMessage().setHeader(POLICY_AUDIENCE, "https://unknown-audience.example.com");

        assertThatThrownBy(() -> policyRoutes.calculateRoutingSlip(exchange))
                .isInstanceOf(UnauthorisedAccessException.class)
                .hasMessageContaining("Unknown audience");
    }

    // ─── checkToken — negative path (no JMS calls needed) ────────────────────

    @Test
    void testCheckToken_missingToken_throwsInvalidCredential() {
        Exchange exchange = new DefaultExchange(camelContext);
        // No IAM_TOKEN header set

        assertThatThrownBy(() -> policyRoutes.checkToken(exchange))
                .isInstanceOf(InvalidCredentialException.class)
                .hasMessageContaining(IAM_TOKEN);
    }
}
