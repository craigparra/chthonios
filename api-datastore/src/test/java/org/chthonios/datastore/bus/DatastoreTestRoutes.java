package org.chthonios.datastore.bus;


import org.apache.camel.builder.RouteBuilder;
import org.springframework.stereotype.Component;
import static org.chthonios.core.conf.Components.*;
import static java.lang.String.format;


@Component
public class DatastoreTestRoutes extends RouteBuilder {

    public void configure() throws Exception {
        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from("direct:datastore-test-ir")
                .id("Chthonios Datastore Idempotent Repository Test")
                .description("Chthonios Datastore Idempotent Repository Test")
                .idempotentConsumer(constant("message-1"))
                    .idempotentRepository(DATASTORE_IDEMPOTENT_REPOSITORY)
                .log(format("Datastore Idempotent Repository Test: %s", "message-1"))
                .to("mock:datastore-test-ir");

    }

}
