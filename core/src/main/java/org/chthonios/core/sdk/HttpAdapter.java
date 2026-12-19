package org.chthonios.core.sdk;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.model.RemoteExchange;

import java.util.List;
import java.util.function.Supplier;

/** An immutable handle to one adapter, using its owning SDK's managed transport. */
public final class HttpAdapter {
    private final HttpAdapters delegate;
    private final Supplier<HttpAddresses.Endpoints> endpoints;

    HttpAdapter(HttpAdapters delegate, Supplier<HttpAddresses.Endpoints> endpoints) {
        this.delegate = delegate;
        this.endpoints = endpoints;
    }

    /** Sends one request. */
    public RemoteExchange<HttpResponseContext> request(HttpRequestContext context) throws Exception {
        return delegate.request(endpoints.get(), context);
    }

    /** Set correlation on the adapter exchange, keeping it out of backend headers. */
    public RemoteExchange<HttpResponseContext> request(HttpRequestContext context, String correlationId) throws Exception {
        return delegate.request(endpoints.get(), context, correlationId);
    }

    /** Sends several requests and returns the replies in order. */
    public RemoteExchange<List<HttpResponseContext>> parallelRequest(List<HttpRequestContext> contexts)
            throws Exception {
        return delegate.parallelRequest(endpoints.get(), contexts);
    }

    /** Sends the same request with each of several text bodies. */
    public RemoteExchange<List<HttpResponseContext>> parallelRequest(HttpRequestContext template, List<String> bodies)
            throws Exception {
        return parallelRequest(bodies.stream().map(template::withText).toList());
    }
}
