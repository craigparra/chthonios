package org.chthonios.iac.service.controller;

import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.stream.IntStream;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CustomResourceAdviceControllerTest {
    @AfterEach
    void clear() {
        ThreadLocalState.clear();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void noGroupListLeavesIac(boolean limited) throws Exception {
        var mapper = new ObjectMapper();
        var memberships = IntStream.rangeClosed(1, 5000).mapToObj(i -> "group-" + i).toList();
        var details = new AuthenticationDetails("default", "ben", List.of("iac"), List.of("iac:write"),
                limited ? List.of("group-2") : null, memberships, 1);
        ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS, mapper.writeValueAsString(details));
        var producer = mock(ProducerTemplate.class);
        var exchange = new DefaultExchange(new DefaultCamelContext());
        when(producer.request(eq("direct:advice"), any(Processor.class))).thenAnswer(call -> {
            call.getArgument(1, Processor.class).process(exchange);
            return exchange;
        });
        var controller = new CustomResourceAdviceController(null, null, producer, mapper, null, null, null);
        var resource = new Resource("iac.chthonios.org/v1", "Resource", new ResourceMetadata("one", "default"));
        controller.request("direct:advice", resource, resource, "create", "ben", details, true);
        var message = exchange.getIn();
        assertEquals("ben", message.getHeader(IAM_AUTH_SUBJECT));
        assertFalse(message.getHeaders().containsKey("x-chth-iam-auth-roles"));
        assertFalse(message.getHeaders().toString().contains("group-"));
        assertFalse(message.getBody(String.class).contains("group-"));
        var sent = mapper.readValue(message.getHeader(IAM_AUTH_DETAILS, String.class), AuthenticationDetails.class);
        assertEquals("ben", sent.name());
        assertEquals(details.scopes(), sent.scopes());
        assertTrue(sent.roles().isEmpty());
        assertEquals(limited ? List.of() : null, sent.groupLimit());
    }
}
