package org.chthonios.core.sdk;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.stereotype.Component;

import java.util.List;

/** Resolves conventional HTTP adapter names without consulting the server. */
@Component
public class HttpAdapters extends AbstractHttpClient {
    private final HttpAddresses addresses;

    /** Creates the client over the configured addresses. */
    public HttpAdapters(HttpAddresses addresses) {
        this.addresses = addresses;
    }

    @Override
    protected String getRemoteUri() {
        return "HTTP adapters";
    }

    /** Returns the client of one adapter. */
    public HttpAdapter get(String name) {
        return new HttpAdapter(this, addresses.handle(name));
    }

    /** Sends one request through a named adapter. */
    public RemoteExchange<HttpResponseContext> request(String name, HttpRequestContext context) throws Exception {
        return get(name).request(context);
    }

    /** Use explicit correlation when dispatching from a worker thread. */
    public RemoteExchange<HttpResponseContext> request(String name, HttpRequestContext context, String correlationId)
            throws Exception {
        return get(name).request(context, correlationId);
    }

    /** Sends several requests through a named adapter and returns the replies in order. */
    public RemoteExchange<List<HttpResponseContext>> parallelRequest(String name, List<HttpRequestContext> contexts)
            throws Exception {
        return get(name).parallelRequest(contexts);
    }

    /** Sends the same request through a named adapter with each of several text bodies. */
    public RemoteExchange<List<HttpResponseContext>> parallelRequest(String name, HttpRequestContext template,
                                                                     List<String> bodies) throws Exception {
        return get(name).parallelRequest(template, bodies);
    }
}
