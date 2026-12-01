package org.chthonios.core.bus;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.model.RemoteExchange;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.builder.RouteBuilder;
import org.apache.commons.io.IOUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

import static org.chthonios.core.conf.Properties.LOGGING_THROUGHPUT_PARAMS;

/**
 * <p>Abstract processor and route builder that provides marshalling and unmarshalling for from the canonical JSON wire format
 * to Java objects.  Is the superclass of most message services.</p>
 *
 * @since 1.0.0
 */
@Component
public abstract class AbstractProcessor extends RouteBuilder implements Processor {

    @Value(LOGGING_THROUGHPUT_PARAMS) protected String groupLoggingParameters;

    protected ObjectMapper objectMapper;

    /**
     * Returns the {@link ObjectMapper} used for JSON serialisation and deserialisation.
     *
     * @return The configured Jackson {@link ObjectMapper} instance
     */
    public ObjectMapper getObjectMapper() {
        return objectMapper;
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
     * Configures Camel routes. Subclasses override this method to define their route definitions.
     *
     * @throws Exception If route configuration fails
     */
    @Override
    public void configure() throws Exception {
    }

    /**
     * Deserialises the exchange message body from the canonical JSON wire format into a typed Java object.
     *
     * @param <T> The target type for deserialisation
     * @param exchange The Camel {@link Exchange} containing the message body
     * @param type The Jackson {@link TypeReference} describing the target type
     * @return The deserialised body object
     * @throws Exception If the body cannot be read or deserialised
     */
    protected <T> T getBody(Exchange exchange, TypeReference<T> type) throws Exception {
        T body;

        Object object = exchange.getMessage().getBody();
        if (object instanceof org.apache.camel.converter.stream.InputStreamCache stream) {
            byte[] result = IOUtils.toByteArray(stream);
            body = objectMapper.readValue(result, type);
        } else {
            body = objectMapper.readValue(exchange.getMessage().getBody(String.class), type);
        }

        return body;
    }

    /**
     * Marshalls a plain string result into the exchange body, wrapping it as JSON if the string
     * is not already valid JSON.
     *
     * @param exchange The Camel {@link Exchange} whose body will be set
     * @param result The plain string to marshall into the exchange body
     * @throws Exception If JSON serialisation fails
     */
    protected void marshallBodyFromPlainString(Exchange exchange, String result) throws Exception {
        Object body;
        try {
            objectMapper.readValue(result, new TypeReference<Map<String, Object>>(){});
            body = result;
        } catch (JacksonException e) {
            body = objectMapper.writeValueAsString(result);
        }
        exchange.getIn().setBody(body);
    }

    /**
     * Unmarshalls the exchange body to a plain string, deserialising from JSON if necessary.
     *
     * @param exchange The Camel {@link Exchange} containing the message body
     * @return The body as a plain string
     * @throws Exception If the body cannot be read or deserialised
     */
    protected String unmarshallBodyToPlainString(Exchange exchange) throws Exception {
        Object body = getBody(exchange, new TypeReference<>(){});
        if (body instanceof String stringBody) {
            return stringBody;
        } else {
            return objectMapper.writeValueAsString(body);
        }
    }

    /**
     * Serialises the given object to JSON and sets it as the exchange message body.
     *
     * @param exchange The Camel {@link Exchange} whose body will be set
     * @param object The object to serialise to JSON
     * @throws Exception If JSON serialisation fails
     */
    protected void setBody(Exchange exchange, Object object) throws Exception {
        exchange.getMessage().setBody(objectMapper.writer().writeValueAsString(object));
    }

    /**
     * Extracts the body from a {@link RemoteExchange} and copies any x-chth-prefixed headers
     * onto the Camel exchange message.
     *
     * @param <T> The body type of the remote exchange
     * @param exchange The Camel {@link Exchange} to receive the headers
     * @param remoteExchange The {@link RemoteExchange} containing the body and headers
     * @return The body extracted from the remote exchange
     */
    protected <T> T getBodyAndHeaders(Exchange exchange, RemoteExchange<T> remoteExchange) {
        remoteExchange.getHeaders().forEach((key, value) -> {
            if (key.startsWith("x-chth")) {
                exchange.getMessage().setHeader(key, value);
            }
        });
        return remoteExchange.getBody();
    }

    /**
     * Serialises the given object to a JSON string.
     *
     * @param object The object to serialise
     * @return The JSON string representation
     * @throws Exception If JSON serialisation fails
     */
    protected String toJSON(Object object) throws Exception {
        return objectMapper.writer().writeValueAsString(object);
    }

    /**
     * Deserialises a JSON string into a typed Java object.
     *
     * @param <T> The target type for deserialisation
     * @param string The JSON string to deserialise
     * @param typeReference The Jackson {@link TypeReference} describing the target type
     * @return The deserialised object
     * @throws Exception If JSON deserialisation fails
     */
    protected <T> T fromJSON(String string, TypeReference<T> typeReference) throws Exception {
        return objectMapper.readValue(string, typeReference);
    }

}
