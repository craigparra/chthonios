package org.chthonios.core.api;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.concurrent.Callable;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;

/**
 * Accepts a cluster peer's POST at the path mapped by the concrete controller.
 * The binding sends the request body and its {@code x-chth-*} headers to one Camel consumer.
 * The cluster passphrase authenticates this HTTP request and is excluded from the exchange.
 *
 * @since 1.0.0
 */
public abstract class AbstractMessageApi extends AbstractApi {

    @Autowired
    private ClusterPassphrases clusterPassphrases;

    /**
     * Supplies the client used to send the request body and collect the reply headers.
     *
     * @return the SDK for this service binding
     */
    protected abstract AbstractClient getSdk();

    /**
     * Identifies the route that consumes messages received at this HTTP path.
     *
     * @return the inbound Camel endpoint URI
     */
    protected abstract String getConsumerUri();

    /** Resolve an authenticated request before reducing repeated headers to single values. */
    protected String resolveConsumerUri(HttpServletRequest request) {
        return getConsumerUri();
    }

    /**
     * Authenticates the cluster peer and relays the request body to this binding’s consumer URI. A
     * missing, invalid or duplicate cluster passphrase produces HTTP 401 before SDK dispatch.
     * Route-reported errors travel back in the message headers and body.
     *
     * @param request incoming HTTP request
     * @param response response to receive the status and message headers
     * @param body canonical wire text, or null for an empty request
     * @return the raw reply body, or null for an empty reply or rejected request
     * @throws Exception if the Camel exchange fails or the reply body cannot be read
     */
    @Hidden // For cluster peers only: the published form of each operation is its own route.
    @PostMapping(value = {"", "/"}, produces = "application/json")
    public String post(HttpServletRequest request, HttpServletResponse response,
                       @RequestBody(required = false) String body) throws Exception {
        return relay(request, response, () -> body);
    }

    /** Dynamic bindings can defer reading a bounded body until after authentication and selection. */
    protected String relay(HttpServletRequest request, HttpServletResponse response, Callable<String> body)
            throws Exception {
        try {
            var credentials = request.getHeaders(CLUSTER_PASSPHRASE);
            if (!credentials.hasMoreElements() || !clusterPassphrases.accepts(credentials.nextElement())
                    || credentials.hasMoreElements()) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return null;
            }
            String consumer;
            try {
                consumer = resolveConsumerUri(request);
            } catch (IllegalArgumentException invalidSelection) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                return null;
            }
            var headers = readMessageHeaders(request);
            return getSdk().requestRaw(consumer, headers, body.call(),
                    replyHeaders -> writeMessageHeaders(response, replyHeaders));
        } finally {
            clear();
        }
    }
}
