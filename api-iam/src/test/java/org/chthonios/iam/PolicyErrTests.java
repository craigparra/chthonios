package org.chthonios.iam;

import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.mock.MockEndpoint;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.bus.Headers.POLICY_AUDIENCE;
import static org.chthonios.core.conf.Properties.POLICY_QUEUE_URI_FWD;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
public class PolicyErrTests {

    @Autowired CamelContext camelContext;
    @Autowired ProducerTemplate producerTemplate;

    @Value("${chthonios.gateway.dummy.queue.privileged.uri.fwd:mock:queue:PRIVILEGED.QUEUE.SERVICE.DUMMY.V1}")
    private String dummyUri;

    @Value(POLICY_QUEUE_URI_FWD)
    private String policyGatewayUri;

    @Test
    public void sendWithWrongAudienceFails () throws Exception {
        MockEndpoint message = camelContext.getEndpoint(dummyUri, MockEndpoint.class);
        message.expectedMessageCount(0);

        Exchange exchange = producerTemplate.request(this.policyGatewayUri, exchange1 -> exchange1.getMessage().setHeader(POLICY_AUDIENCE,"dummy"));

        Assertions.assertEquals("org.chthonios.core.lang.UnauthorisedAccessException", exchange.getMessage().getHeader("x-chth-exception"));
        Assertions.assertTrue((exchange.getMessage().getHeader("x-chth-exception-message", String.class)).startsWith("Unknown audience (dummy) requested in header x-chth-policy-audience."));
        message.assertIsSatisfied();
    }

    @Test
    public void sendWithNoAudienceFails () throws Exception {
        MockEndpoint message = camelContext.getEndpoint(dummyUri, MockEndpoint.class);
        message.expectedMessageCount(0);

        Exchange exchange = producerTemplate.request(this.policyGatewayUri, exchange1 -> {});

        Assertions.assertEquals("org.chthonios.core.lang.UnauthorisedAccessException", exchange.getMessage().getHeader("x-chth-exception"));
        Assertions.assertTrue(((String)(exchange.getMessage().getHeader("x-chth-exception-message"))).startsWith("No audience was requested in header x-chth-policy-audience."));
        message.assertIsSatisfied();
    }

}
