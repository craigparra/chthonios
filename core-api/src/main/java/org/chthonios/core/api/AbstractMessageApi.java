package org.chthonios.core.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;

/**
 * Base-path HTTP binding for a single SDK consumer. Cluster peers send canonical JSON as text and
 * carry service identity in message headers. Subclasses supply the SDK and its inbound route URI.
 *
 * @since 1.0.0
 */
public abstract class AbstractMessageApi extends AbstractApi {

    @Autowired
    private ClusterPassphrases clusterPassphrases;

    /**
     * Selects the SDK that performs the raw request/reply handoff.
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

    /**
     * Authenticates the cluster peer and relays the request body to this binding’s consumer URI. A
     * missing, invalid or duplicate cluster passphrase produces HTTP 401 before SDK dispatch.
     * Route-reported errors travel back in the message headers and body.
     *
     * @param request incoming HTTP request
     * @param response response to receive the status and message headers
     * @param body canonical wire text, or null for an empty request
     * @return the raw reply body, or null for an empty reply or rejected request
     * @throws Exception if the SDK handoff or reply processing fails
     */
    @PostMapping(value = {"", "/"}, produces = "application/json")
    public String post(HttpServletRequest request, HttpServletResponse response,
                       @RequestBody(required = false) String body) throws Exception {
        try {
            var credentials = request.getHeaders(CLUSTER_PASSPHRASE);
            if (!credentials.hasMoreElements() || !clusterPassphrases.accepts(credentials.nextElement())
                    || credentials.hasMoreElements()) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return null;
            }
            var headers = readMessageHeaders(request);
            return getSdk().requestRaw(getConsumerUri(), headers, body,
                    replyHeaders -> writeMessageHeaders(response, replyHeaders));
        } finally {
            clear();
        }
    }
}
