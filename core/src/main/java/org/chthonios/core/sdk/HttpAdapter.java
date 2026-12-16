package org.chthonios.core.sdk;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.model.RemoteExchange;

import java.util.List;

/** An immutable handle to one adapter, using its owning SDK's managed transport. */
public final class HttpAdapter {
    private final HttpAdapters delegate;
    private final HttpAddresses.Endpoints endpoints;

    HttpAdapter(HttpAdapters delegate, HttpAddresses.Endpoints endpoints) {
        this.delegate = delegate;
        this.endpoints = endpoints;
    }

    public RemoteExchange<HttpResponseContext> request(HttpRequestContext context) throws Exception {
        return delegate.request(endpoints, context);
    }

    public RemoteExchange<List<HttpResponseContext>> parallelRequest(List<HttpRequestContext> contexts)
            throws Exception {
        return delegate.parallelRequest(endpoints, contexts);
    }

    public RemoteExchange<List<HttpResponseContext>> parallelRequest(HttpRequestContext template, List<String> bodies)
            throws Exception {
        return parallelRequest(bodies.stream().map(template::withText).toList());
    }
}
