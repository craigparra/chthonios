package org.chthonios.core.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.bus.AbstractHttpProcessor;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.beans.factory.annotation.Value;

import java.util.List;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.HTTP_PARALLEL_QUEUE_SUFFIX;

/**
 * <p>Abstract client SDK for requesting (request-reply) generic {@link RemoteExchange}
 * objects, where the target is an {@link AbstractHttpProcessor} that provides a
 * message-orient facade (protocol-bridge) for an external HTTP(s) service (api).</p>
 *
 * <p>Each SDK client subclass, generally implements strongly typed operations aligned with the HTTP(s) operations
 * supported by the API, but custom requests can be made dynamically by constructing an {@link HttpRequestContext}
 * directly where strong typed equivalents have not been implemented.</p>
 *
 * @since 1.0.0
 */
public abstract class AbstractHttpClient extends AbstractClient {

    @Value(HTTP_PARALLEL_QUEUE_SUFFIX)
    private String batchSuffix;

    /**
     * Returns the service name used for constructing operation header keys.
     *
     * @return The service name string
     */
    protected abstract String getServiceName();

    /**
     * Sends a single HTTP request through the bus by wrapping the {@link HttpRequestContext}
     * in a {@link RemoteExchange} and dispatching it to the remote HTTP processor.
     *
     * @param requestHelper The {@link HttpRequestContext} describing the HTTP request
     * @return A {@link RemoteExchange} containing the HTTP response body as a string
     * @throws Exception If the request fails or a remote exception is returned
     */
    public RemoteExchange<String> request(HttpRequestContext requestHelper) throws Exception {
        RemoteExchange<HttpRequestContext> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(String.format("x-chth-%s-operation", getServiceName()), HTTP_OPERATION_BASIC_REQUEST);
        remoteExchange.setBody(requestHelper);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Sends multiple HTTP requests in parallel through the bus and returns the aggregated results.
     *
     * @param requestContexts The list of {@link HttpRequestContext} objects to process in parallel
     * @return A {@link RemoteExchange} containing the list of HTTP response bodies
     * @throws Exception If the parallel request fails or a remote exception is returned
     */
    public RemoteExchange<List<String>> parallelRequest(List<HttpRequestContext> requestContexts) throws Exception {
        RemoteExchange<List<HttpRequestContext>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(String.format("x-chth-%s-operation", getServiceName()), HTTP_OPERATION_PARALLEL_REQUEST);
        remoteExchange.setBody(requestContexts);
        return request(getRemoteUri() + batchSuffix, remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Sends multiple HTTP requests in parallel, using a template context for shared headers,
     * query params, method, and path, with individual request bodies.
     *
     * @param templateContext The {@link HttpRequestContext} template providing shared request properties
     * @param requestBodies The list of individual request bodies to send
     * @return A {@link RemoteExchange} containing the list of HTTP response bodies
     * @throws Exception If the parallel request fails or a remote exception is returned
     */
    public RemoteExchange<List<String>> parallelRequest(HttpRequestContext templateContext, List<String> requestBodies) throws Exception {
        RemoteExchange<List<HttpRequestContext>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(String.format("x-chth-%s-operation", getServiceName()), HTTP_OPERATION_PARALLEL_REQUEST);
        remoteExchange.setBody(requestBodies.stream()
                .map(body -> new HttpRequestContext(
                        templateContext.headers(),
                        templateContext.queryParams(),
                        templateContext.method(),
                        templateContext.path(),
                        body
                ))
                .toList()
        );
        return request(getRemoteUri() + batchSuffix, remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Unmarshalls the string body of a {@link RemoteExchange} into a strongly-typed object
     * using the provided {@link TypeReference}.
     *
     * @param <Out> The target type for the unmarshalled body
     * @param remoteExchange The {@link RemoteExchange} containing the JSON string body
     * @param valueTypeRef The Jackson {@link TypeReference} for deserialisation
     * @return A new {@link RemoteExchange} with the deserialised body and original headers
     * @throws Exception If JSON deserialisation fails
     */
    protected <Out> RemoteExchange<Out> unmarshall(RemoteExchange<String> remoteExchange, TypeReference<Out> valueTypeRef) throws Exception {
        RemoteExchange<Out> remoteExchangeAsObject = new RemoteExchange<>();
        remoteExchangeAsObject.setBody(objectMapper.readValue(remoteExchange.getBody(), valueTypeRef));
        remoteExchangeAsObject.setHeaders(remoteExchange.getHeaders());
        return remoteExchangeAsObject;
    }
}
