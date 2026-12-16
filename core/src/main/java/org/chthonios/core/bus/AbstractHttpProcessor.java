package org.chthonios.core.bus;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpEncoding;
import org.apache.camel.Exchange;
import org.apache.camel.processor.aggregate.GroupedBodyAggregationStrategy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Components.CORRELATION_PROCESSOR;
import static org.chthonios.core.conf.Properties.HTTP_PARALLEL_QUEUE_SUFFIX;
import static org.apache.camel.Exchange.HTTP_METHOD;

/**
 * <p>Abstract processor and route builder that proxies HTTP(S) requests across the bus, acting as a protocol
 * bridge from JMS to HTTP and back. Is the superclass of most API adapter services.</p>
 *
 * @since 1.0.0
 */
@Component
public abstract class AbstractHttpProcessor extends AbstractProcessor {

    @Value(HTTP_PARALLEL_QUEUE_SUFFIX) private String batchSuffix;

    /**
     * Returns the base URL of the remote HTTP server to proxy requests to.
     *
     * @return The HTTP server URL
     */
    public abstract String getServerUrl();

    /**
     * Returns the base path for HTTP requests, typically derived from the request context.
     *
     * @param httpRequestContext The {@link HttpRequestContext} describing the current request
     * @return The base path segment for the HTTP endpoint
     */
    public abstract String getBasePath(HttpRequestContext httpRequestContext);

    /**
     * Returns the mandatory HTTP headers required for every request to the remote server.
     *
     * @param httpRequestContext The {@link HttpRequestContext} describing the current request
     * @return A map of header names to values that must be set on every outbound request
     */
    public abstract Map<String, String> getMandatoryHeaders(HttpRequestContext httpRequestContext);

    /**
     * Returns the Camel URI for the remote JMS endpoint that receives HTTP proxy requests.
     *
     * @return The remote Camel URI
     */
    public abstract String getRemoteUri();

    /**
     * Returns the unique route identifier used for logging and management.
     *
     * @return The route identifier string
     */
    public abstract String getRemoteId();

    /**
     * Returns the Camel direct route used for splitting individual requests in batch processing.
     *
     * @return The direct route URI
     */
    public abstract String getDirectRoute();

    /**
     * Configures the batch processing route that splits a list of {@link HttpRequestContext} objects
     * into individual parallel requests, aggregating the results.
     */
    @Override
    public void configure() {
        from(getRemoteUri() + batchSuffix)
                .id(getRemoteId() + " - Batch")
                .process(CORRELATION_PROCESSOR)
                .process(exchange -> {
                    List<HttpRequestContext> contexts = objectMapper.readValue(exchange.getIn().getBody(String.class), new TypeReference<>(){});
                    var bodies = new ArrayList<String>();
                    for (var context : contexts)
                        bodies.add(objectMapper.writeValueAsString(context));
                    exchange.getMessage().setBody(bodies);
                })
                .split(body())
                .parallelProcessing()
                .aggregationStrategy(new GroupedBodyAggregationStrategy())
                .to(getDirectRoute())
                .end()
                .process(exchange -> exchange.getMessage().setBody(objectMapper.writeValueAsString(exchange.getIn().getBody())));
    }

    /**
     * Processes an exchange by extracting the {@link HttpRequestContext} from the message body
     * and mapping it onto Camel HTTP component headers (method, path, query params, body, and endpoint).
     *
     * @param exchange The Camel {@link Exchange} to process
     * @throws Exception If the {@link HttpRequestContext} is null or cannot be deserialised
     */
    public void process(Exchange exchange) throws Exception {
        HttpRequestContext httpRequestContext = this.getBody(exchange, new TypeReference<>(){});

        if (httpRequestContext == null)
            throw new Exception("HttpRequestContext can't be null");

        // Set to HTTP headers
        Map<String, String> serverHeaders = getMandatoryHeaders(httpRequestContext);
        if (serverHeaders != null)
            serverHeaders.forEach((k, v) -> exchange.getMessage().setHeader(k, v));
        if (httpRequestContext.headers() != null)
            httpRequestContext.headers().forEach((k, v) -> exchange.getMessage().setHeader(k, v));

        // Set HTTP Method
        if (httpRequestContext.method() != null)
            exchange.getMessage().setHeader(HTTP_METHOD, httpRequestContext.method());
        else
            exchange.getMessage().setHeader(HTTP_METHOD, "GET");

        // Set HTTP Query Params
        if (httpRequestContext.queryParams() != null) {
            exchange.getMessage().setHeader(Exchange.HTTP_QUERY, httpRequestContext.paramString());
        }

        // Set HTTP Path
        if (getBasePath(httpRequestContext) != null)
            exchange.getMessage().setHeader(Exchange.HTTP_PATH, getBasePath(httpRequestContext)
                    + (httpRequestContext.path().startsWith("/") ? "" : "/")
                    + httpRequestContext.path()
            );

        // Set HTTP body
        var body = httpRequestContext.body();
        if (body != null && body.isString() && httpRequestContext.encoding() != HttpEncoding.JSON)
            exchange.getMessage().setBody(body.stringValue());
        else
            exchange.getMessage().setBody(body == null ? null : body.toString());

        // Set HTTP endpoint
        exchange.getMessage().setHeader(Exchange.TO_ENDPOINT, getServerUrl());
    }}
