package org.chthonios.core.sdk;

import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.bus.AuthenticationDetailsProcessor;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.POLICY_QUEUE_URI_SDK_SERVICE;

/**
 * Checks an IAM token against the policy for a service audience and optional operation.
 * A successful claim check installs the subject and authentication details returned by the policy service.
 *
 * @since 1.0.0
 */
@Component
public class Policy extends AbstractClient {

    @Value(POLICY_QUEUE_URI_SDK_SERVICE) private String uri;
    private final AuthenticationDetailsProcessor authenticationDetailsProcessor;

    /**
     * Creates a policy client that installs the authenticated identity from a successful reply.
     *
     * @param authenticationDetailsProcessor processor for the authentication details returned by policy
     */
    @Autowired
    public Policy(AuthenticationDetailsProcessor authenticationDetailsProcessor) {
        this.authenticationDetailsProcessor = authenticationDetailsProcessor;
    }

    /**
     * {@inheritDoc}
     *
     * @return the Policy service queue URI for JWT policy claim checks.
     */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

    /**
     * Checks whether the token grants access to the audience using its default operation policy.
     *
     * @param audience the service audience
     * @param token the credential to verify
     * @return a {@link RemoteExchange} whose headers contain the subject and authentication details.
     * @throws Exception if the Policy bus request fails or a remote exception is raised
     */
    public RemoteExchange<String> authorise(String audience, String token) throws Exception {
        return authorise(audience, token, null);
    }

    /**
     * Checks a token against the policy for the specified audience and operation. The reply carries
     * the authenticated identity.
     *
     * @param audience service audience to check
     * @param token IAM credential to verify
     * @param operation operation whose policy applies, or null for the audience check
     * @return the policy reply with authenticated subject and details headers
     * @throws Exception if the policy request fails, denies access or returns an incomplete identity
     */
    public RemoteExchange<String> authorise(String audience, String token, String operation) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(POLICY_OPERATION, operation);
        remoteExchange.setHeader(POLICY_AUDIENCE, audience);
        remoteExchange.setHeader(IAM_TOKEN, token);

        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Sends a claim check and installs the authenticated identity from the reply before returning it.
     *
     * @param <In> The type of the outbound message body
     * @param <Out> The type of the expected response body
     * @param uri The Camel URI to send the request to
     * @param remoteExchange The outbound {@link RemoteExchange} containing headers and body
     * @param response An empty {@link RemoteExchange} to populate with the response
     * @param typeReference The Jackson {@link TypeReference} for deserialising the response body
     * @return The populated response {@link RemoteExchange}
     * @throws ServiceUnavailableException if the reply omits the authenticated subject or details
     * @throws Exception if the exchange fails or the policy service rejects the request
     */
    @Override
    public <In, Out> RemoteExchange<Out> request(String uri, RemoteExchange<In> remoteExchange, RemoteExchange<Out> response, TypeReference<Out> typeReference) throws Exception {
        traceCorrelationId(uri, remoteExchange.getHeaders());
        Exchange exchange = getProducer().request(requestEndpoint(uri), new Processor() {
            @Override
            public void process(Exchange exchange) throws Exception {
                setHeaders(exchange, remoteExchange.getHeaders());
                exchange.getMessage().setBody(objectMapper.writeValueAsString(remoteExchange.getBody()));
            }
        });

        var result = getRemoteExchange(exchange, response, typeReference);
        if (StringUtils.isAnyEmpty(result.getHeader(IAM_AUTH_SUBJECT), result.getHeader(IAM_AUTH_DETAILS))) {
            throw new ServiceUnavailableException("Policy response is missing the authenticated identity.");
        }
        authenticationDetailsProcessor.process(exchange);
        return result;
    }

}
