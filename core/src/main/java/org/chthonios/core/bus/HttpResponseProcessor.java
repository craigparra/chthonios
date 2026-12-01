package org.chthonios.core.bus;

import org.apache.camel.Exchange;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.stream.Collectors;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.HTTP_RESPONSE_PROCESSOR;

/**
 * <p>Abstract processor and that proxies HTTP(S) responses back across the bus, acting as a protocol
 * bridge from JMS to HTTP and back. Is the superclass of most API adapter services.</p>
 *
 * @since 1.0.0
 */
@Component(value = HTTP_RESPONSE_PROCESSOR)
public class HttpResponseProcessor extends AbstractProcessor {

    /**
     * Processes an exchange by reading the HTTP response body from the input stream, converting
     * it to a JSON-wrapped string, and setting it as the exchange message body for return
     * across the bus.
     *
     * @param exchange The Camel {@link Exchange} containing the HTTP response
     * @throws Exception If the response body cannot be read or serialised
     */
    @Override
    public void process(Exchange exchange) throws Exception {
        String correlationID = (String) exchange.getMessage().getHeader(CORRELATION_ID);

        try {
            String body = getBodyFromInputStream(exchange);
            // Passing a String to 'toJSON()' will wrap it in double quotes, meaning the common AbstractClient
            // logic will deserialize this value back into a String on the client-side, allowing applications that
            // use this class to have generic (String) responses
            exchange.getMessage().setBody(body != null ? toJSON(body) : "");
        } catch (Exception e) {
            throw new Exception("Failed to process HTTP endpoint (API) Response. "+CORRELATION_ID+": " + correlationID, e);
        }
    }

    private String getBodyFromInputStream(Exchange exchange) {
        InputStream in = exchange.getIn().getBody(InputStream.class);
        if (in != null) {
            return new BufferedReader(new InputStreamReader(in))
                    .lines()
                    .map(line -> line.replaceAll("\\P{Print}", "")) // Remove non-printable characters
                    .parallel() // Optional: Parallel streams for performance. Use based on expected load.
                    .collect(Collectors.joining("\n"));
        }

        return null;
    }
}
