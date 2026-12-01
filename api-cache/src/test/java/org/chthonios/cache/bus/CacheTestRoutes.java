package org.chthonios.cache.bus;

import org.apache.camel.builder.RouteBuilder;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;
import static java.lang.String.format;


@Component
public class CacheTestRoutes extends RouteBuilder {

    public void configure() throws Exception {
        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from("direct:cache-test-ir")
                .id("Chthonios Cache Idempotent Repository Test")
                .description("Chthonios Cache Idempotent Repository Test")
                .idempotentConsumer(constant("message-1"))
                    .idempotentRepository(CACHE_IDEMPOTENT_REPOSITORY_HOUR)
                .log(format("Cache Idempotent Repository Test: %s", "message-1"))
                .to("mock:cache-test-ir");

    }

}
