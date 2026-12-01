package org.chthonios.iac.sdk;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.model.RemoteExchange;
import org.apache.camel.ProducerTemplate;

/**
 * SDK client for sending messages to a configured Camel producer endpoint.

 * <p>Wraps a Camel {@link org.apache.camel.ProducerTemplate} and provides synchronous
 * ({@link #request}) and asynchronous ({@link #send}) variants for sending
 * {@link org.chthonios.core.model.RemoteExchange} messages to the configured URI.</p>
 *
 * @since 1.0.0
 */
public class Producer extends AbstractClient {

    private String uri;

    public Producer(ProducerTemplate producerTemplate, ObjectMapper objectMapper, String uri) {
        this.setProducer(producerTemplate);
        this.setObjectMapper(objectMapper);
        this.uri = uri;
    }

    public RemoteExchange<Object> request(RemoteExchange<Object> remoteExchange) throws Exception {
        return request(uri, remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public void send(RemoteExchange<Object> remoteExchange) throws Exception {
        asyncSend(uri, remoteExchange);
    }

    @Override
    protected String getRemoteUri() {
        return uri;
    }
}
