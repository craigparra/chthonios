package org.chthonios.http.bus;

import org.apache.camel.Exchange;
import org.apache.camel.Service;
import org.apache.camel.builder.RouteBuilder;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.http.conf.AdapterDefinition;
import org.springframework.stereotype.Component;

/** Creates the routes of every HTTP adapter. */
@Component
public final class HttpAdapterRoutes extends RouteBuilder {
    private final AdapterCatalog catalog;
    private final HttpMetrics metrics;

    /** Creates the routes over the configured adapters. */
    public HttpAdapterRoutes(AdapterCatalog catalog, HttpMetrics metrics) {
        this.catalog = catalog;
        this.metrics = metrics;
    }

    @Override public void configure() throws Exception {
        onException(Exception.class).maximumRedeliveries(0).handled(true).process(HttpEnvelope::fail);
        for (var adapter : catalog.all()) routes(adapter);
    }

    private void routes(AdapterDefinition adapter) throws Exception {
        var execution = new AdapterExecution(adapter, new BackendHttp());
        getContext().addService(new Service() {
            @Override public void start() {}
            @Override public void stop() { execution.close(); }
        });
        var results = new OrderedResults();

        from(adapter.internalUri()).routeId(adapter.routeId() + " - HTTP")
                .process(e -> execute(e, adapter, execution));

        from(adapter.endpoints().single()).routeId(adapter.routeId() + " - Adapter")
                .process(e -> HttpEnvelope.read(e, adapter, false))
                .to(adapter.internalUri())
                .process(e -> HttpEnvelope.write(e, adapter, false));

        from(adapter.endpoints().batch()).routeId(adapter.routeId() + " - Batch")
                .process(e -> HttpEnvelope.read(e, adapter, true))
                .split(body(), results).parallelProcessing().synchronous()
                    .executorService(execution.executor())
                    .to(adapter.internalUri())
                .end()
                .process(e -> {
                    e.getMessage().setBody(results.finish(e));
                    HttpEnvelope.write(e, adapter, true);
                });
    }

    private void execute(Exchange exchange, AdapterDefinition adapter, AdapterExecution execution) {
        long start = System.nanoTime();
        var result = switch (exchange.getMessage().getBody()) {
            case HttpRequestContext request -> execution.execute(request);
            case HttpResponseContext rejected when rejected == HttpEnvelope.INVALID -> rejected;
            default -> throw new IllegalArgumentException("Invalid HTTP item");
        };
        String outcome = result.failure() == null ? result.status() / 100 + "xx" : result.failure().code();
        metrics.record(adapter.name(), outcome, System.nanoTime() - start);
        HttpEnvelope.complete(exchange, result);
    }
}
