package org.chthonios.core.sdk;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.apache.camel.Exchange;
import org.apache.camel.ExchangeTimedOutException;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.chthonios.core.bus.Headers.*;

/**
 * <p>Abstract client SDK for requesting (request-reply) or sending (fire-and-forget) generic {@link RemoteExchange}
 * objects.  The SDK client acts as a reductive facade over Apache Camel's ProducerTemplate and Exchange classes, with
 * a focus on simplicity and remote transports. </p>
 *
 * <p>The principal difference is the generic typing of the body used for marshalling and un-marshalling to the canonical JSON wire format,
 * and the limitation to String-only headers (Apache Camel allows Object headers, but presents complexities around serialising them across
 * remote protocols -- they are great for local but, less so for remote)</p>
 *
 * <p>Each SDK client subclass, generally implements a single target Remote URI (canonically a queue or topic) to which a RemoteExchange is passed,
 * though more complex cases can be handled with dynamic URI parameters.</p>
 *
 * @since 1.0.0
 */
@Component
public abstract class AbstractClient {

    private static final Logger logger = LoggerFactory.getLogger(AbstractClient.class);

    @Autowired
    private ClusterPassphrases clusterPassphrases;

    protected ProducerTemplate producer;
    protected ObjectMapper objectMapper;

    public AbstractClient() {
    }

    /**
     * Returns the {@link ProducerTemplate} used for sending messages to Camel endpoints.
     *
     * @return The Camel producer template
     */
    public ProducerTemplate getProducer() {
        return producer;
    }

    /**
     * Sets the {@link ProducerTemplate} used for sending messages to Camel endpoints.
     *
     * @param producer The Camel producer template to inject
     */
    @Autowired
    public void setProducer(ProducerTemplate producer) {
        this.producer = producer;
    }

    /**
     * Sets the {@link ObjectMapper} used for JSON serialisation and deserialisation.
     *
     * @param objectMapper The Jackson {@link ObjectMapper} to inject
     */
    @Autowired
    public void setObjectMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Returns the Camel URI of the remote endpoint that this client sends messages to.
     *
     * @return The remote Camel URI
     */
    protected abstract String getRemoteUri();

    /**
     * Sends a request-reply message to the default remote URI and returns the typed response.
     *
     * @param <In> The type of the outbound message body
     * @param <Out> The type of the expected response body
     * @param remoteExchange The outbound {@link RemoteExchange} containing headers and body
     * @param response An empty {@link RemoteExchange} to populate with the response
     * @param typeReference The Jackson {@link TypeReference} for deserialising the response body
     * @return The populated response {@link RemoteExchange}
     * @throws Exception If the request fails or a remote exception is returned
     */
    public <In, Out> RemoteExchange<Out> request(RemoteExchange<In> remoteExchange, RemoteExchange<Out> response, TypeReference<Out> typeReference) throws Exception {
        return request(getRemoteUri(), remoteExchange, response, typeReference);
    }

    /**
     * Sends a request-reply message to the specified URI and returns the typed response.
     *
     * @param <In> The type of the outbound message body
     * @param <Out> The type of the expected response body
     * @param uri The Camel URI to send the request to
     * @param remoteExchange The outbound {@link RemoteExchange} containing headers and body
     * @param response An empty {@link RemoteExchange} to populate with the response
     * @param typeReference The Jackson {@link TypeReference} for deserialising the response body
     * @return The populated response {@link RemoteExchange}
     * @throws Exception If the request fails or a remote exception is returned
     */
    public <In, Out> RemoteExchange<Out> request(String uri, RemoteExchange<In> remoteExchange, RemoteExchange<Out> response, TypeReference<Out> typeReference) throws Exception {
        traceCorrelationId(uri, remoteExchange.getHeaders());
        Exchange exchange = getProducer().request(requestEndpoint(uri), new Processor() {
            @Override
            public void process(Exchange exchange) throws Exception {
                setHeaders(exchange, remoteExchange.getHeaders());
                exchange.getMessage().setBody(objectMapper.writeValueAsString(remoteExchange.getBody()));
            }
        });
        return getRemoteExchange(exchange, response, typeReference);
    }

    /**
     * Sends wire-format text to the default SDK destination. Propagates a correlation ID and raises a
     * remote exception when the reply contains bus exception headers.
     *
     * @param headers mutable request headers used for correlation propagation
     * @param body wire-format request body
     * @return the reply body as a string, possibly null
     * @throws Exception if transport fails or the remote route reports an error
     */
    public String request(Map<String, String> headers, String body) throws Exception {
        String uri = getRemoteUri();
        traceCorrelationId(uri, headers);
        Exchange reply = exchangeRaw(uri, headers, body);
        throwOnException(reply);
        return reply.getMessage().getBody(String.class);
    }

    /**
     * Relays the supplied wire text and passes the reply headers to the callback before returning the
     * body. A route-reported error remains available in those headers so an HTTP binding can relay the
     * same reply.
     *
     * @param uri Camel consumer endpoint URI
     * @param headers outbound message headers
     * @param body wire-format request body, possibly null
     * @param replyHeaders consumer of the reply message headers
     * @return the reply body as a string, possibly null
     * @throws Exception if the Camel exchange fails or the reply cannot be read
     */
    public String requestRaw(String uri, Map<String, String> headers, String body,
                             Consumer<Map<String, Object>> replyHeaders) throws Exception {
        Exchange reply = exchangeRaw(uri, headers, body);
        if (reply.getException() != null) {
            throw reply.getException();
        }
        replyHeaders.accept(reply.getMessage().getHeaders());
        return reply.getMessage().getBody(String.class);
    }

    /**
     * Resolves the producer URI for a request, applying the cluster HTTP client configuration to
     * eligible destinations.
     *
     * @param uri configured producer URI
     * @return the URI to pass to the producer template
     */
    protected String requestEndpoint(String uri) {
        return clusterPassphrases == null ? uri : clusterPassphrases.outboundEndpoint(uri);
    }

    /**
     * Performs a synchronous Camel request with the supplied headers and wire text.
     *
     * @param uri target endpoint URI
     * @param headers headers to copy to the outbound message
     * @param body wire-format request body
     * @return the completed exchange, including any route failure
     */
    private Exchange exchangeRaw(String uri, Map<String, String> headers, String body) {
        return getProducer().request(requestEndpoint(uri), exchange -> {
            setHeaders(exchange, headers);
            exchange.getMessage().setBody(body);
        });
    }

    /**
     * Sends a one-way message to the default remote URI and returns the exchange result.
     *
     * @param <In> The type of the outbound message body
     * @param <Out> The type of the expected response body
     * @param remoteExchange The outbound {@link RemoteExchange} containing headers and body
     * @param response An empty {@link RemoteExchange} to populate with the response
     * @param typeReference The Jackson {@link TypeReference} for deserialising the response body
     * @return The populated response {@link RemoteExchange}
     * @throws Exception If the send operation fails or a remote exception is returned
     */
    public <In, Out> RemoteExchange<Out> send(RemoteExchange<In> remoteExchange, RemoteExchange<Out> response, TypeReference<Out> typeReference) throws Exception {
        return send(getRemoteUri(), remoteExchange, response, typeReference);
    }

    /**
     * Sends a one-way message to the specified URI and returns the exchange result.
     *
     * @param <In> The type of the outbound message body
     * @param <Out> The type of the expected response body
     * @param uri The Camel URI to send the message to
     * @param remoteExchange The outbound {@link RemoteExchange} containing headers and body
     * @param response An empty {@link RemoteExchange} to populate with the response
     * @param typeReference The Jackson {@link TypeReference} for deserialising the response body
     * @return The populated response {@link RemoteExchange}
     * @throws Exception If the send operation fails or a remote exception is returned
     */
    public <In, Out> RemoteExchange<Out> send(String uri, RemoteExchange<In> remoteExchange, RemoteExchange<Out> response, TypeReference<Out> typeReference) throws Exception {
        traceCorrelationId(uri, remoteExchange.getHeaders());
        Exchange exchange = getProducer().send(uri, new Processor() {
            @Override
            public void process(Exchange exchange) throws Exception {
                setHeaders(exchange, remoteExchange.getHeaders());
                exchange.getMessage().setBody(objectMapper.writeValueAsString(remoteExchange.getBody()));
            }
        });
        return getRemoteExchange(exchange, response, typeReference);
    }

    /**
     * Sends a fire-and-forget asynchronous message to the default remote URI.
     *
     * @param <In> The type of the outbound message body
     * @param remoteExchange The outbound {@link RemoteExchange} containing headers and body
     * @throws Exception If the message cannot be serialised or sent
     */
    public <In> void asyncSend(RemoteExchange<In> remoteExchange) throws Exception {
        this.asyncSend(this.getRemoteUri(), remoteExchange);
    }

    /**
     * Sends a fire-and-forget asynchronous message to the specified URI.
     *
     * @param <In> The type of the outbound message body
     * @param uri The Camel URI to send the message to
     * @param remoteExchange The outbound {@link RemoteExchange} containing headers and body
     * @throws Exception If the message cannot be serialised or sent
     */
    public <In> void asyncSend(String uri, final RemoteExchange<In> remoteExchange) throws Exception {
        this.traceCorrelationId(uri, remoteExchange.getHeaders());
        this.getProducer().asyncSend(uri, new Processor() {
            public void process(Exchange exchange) throws Exception {
                setHeaders(exchange, remoteExchange.getHeaders());
                exchange.getMessage().setBody(objectMapper.writeValueAsString(remoteExchange.getBody()));
            }
        });
    }

    private void throwOnException(Exchange exchange) throws Exception {
        if (exchange.getException() != null) {
            Throwable caused = exchange.getException();
            if (caused.getClass().isAssignableFrom(ExchangeTimedOutException.class)) {
                String exClassName = caused.getClass().getName();
                exchange.getMessage().setBody(ExceptionUtils.getStackTrace(caused));
                exchange.getMessage().setHeader(EXCEPTION, exClassName);
                exchange.getMessage().setHeader(EXCEPTION_MESSAGE, "Operation timed out.");
                exchange.getMessage().setHeader(EXCEPTION_TRACE, exchange.getMessage().getBody());
                logger.error("Operation timed out on URI {}, {} is {}.",
                        getRemoteUri(),
                        CORRELATION_ID,
                        exchange.getMessage().getHeader(CORRELATION_ID));
            } else {
                throw exchange.getException();
            }
        }

        if (exchange.getMessage().getHeader(EXCEPTION) != null) {
            throw new RemoteException(
                    (String) exchange.getMessage().getHeader(EXCEPTION),
                    (String) exchange.getMessage().getHeader(EXCEPTION_MESSAGE),
                    (String) exchange.getMessage().getHeader(EXCEPTION_TRACE),
                    (String) exchange.getMessage().getHeader(CORRELATION_ID)
            );
        }
    }

     /** Reads a reply's headers and body. Throws the error that a failed route replied with. */
     <Out> RemoteExchange<Out> getRemoteExchange(Exchange exchange, RemoteExchange<Out> remoteExchange, TypeReference<Out> typeReference) throws Exception {
        throwOnException(exchange);
        remoteExchange.setHeaders(this.getHeaders(exchange));

        Out body = null;

        Object object = exchange.getMessage().getBody();
        if (object instanceof byte[] bytes) {
            if (bytes.length > 0) {
                body = objectMapper.readValue(bytes, typeReference);
            }
        } else if (object instanceof org.apache.camel.converter.stream.InputStreamCache stream) {
            byte[] result = IOUtils.toByteArray(stream);
            body = objectMapper.readValue(result, typeReference);
        } else if (object != null) {
            try {
                body = objectMapper.readValue((String) object, typeReference);
            } catch (JacksonException e) {
                // ignore and return null; is attempting empty string into strong typeReference (works on String and object)
            }
        }
        remoteExchange.setBody(body);
        return remoteExchange;
    }

    private Map<String, String> getHeaders(Exchange exchange) {
        Map<String, String> headers = new HashMap<>();
        exchange.getMessage().getHeaders().forEach((key, value) -> {
            if (key.startsWith("x-chth") && !key.contains("secret") && !key.contains("password") && !key.contains("passphrase")) {
                headers.put(key, exchange.getMessage().getHeader(key, String.class));
            }
        });

        return headers;
    }

    /** Sets the headers of a request, except the cluster passphrase. */
    void setHeaders(Exchange exchange, Map<String, String> headers) {
        headers.forEach((key, value) -> {
            if (!CLUSTER_PASSPHRASE.equalsIgnoreCase(key)) {
                exchange.getMessage().setHeader(key, value);
            }
        });
    }

    /** Adds the current correlation ID to a request, or a new one when there is none. */
    void traceCorrelationId(String uri, Map<String, String> headers) {
        if (StringUtils.isEmpty(headers.get(CORRELATION_ID))){
            if (ThreadLocalState.hasCorrelationId()){
                headers.put(CORRELATION_ID, (ThreadLocalState.getCorrelationId()));
                logger.info("Passed {} as {} at URI {}.", CORRELATION_ID, headers.get(CORRELATION_ID), uri);

            } else {
                headers.put(CORRELATION_ID, UUID.randomUUID().toString());
                ThreadLocalState.putCorrelationId(headers.get(CORRELATION_ID));
                logger.info("Created {} as {} at URI {}.", CORRELATION_ID, headers.get(CORRELATION_ID), uri);
            }
        } else {
            logger.info("Passed {} {} at URI {}.", CORRELATION_ID, headers.get(CORRELATION_ID), uri);
        }
    }

    /**
     * Copies non-null entries from the given parameter map as string headers onto the exchange.
     *
     * @param exchange the exchange on which to set headers
     * @param params   a map of header names to values; {@code null} values are silently skipped
     */

    protected void setNonNullHeaders(RemoteExchange<?> exchange, Map<String, Object> params) {
        params.entrySet().stream()
                .filter(entry -> entry.getValue() != null)
                .forEach(entry -> exchange.setHeader(entry.getKey(), entry.getValue().toString()));
    }
}
