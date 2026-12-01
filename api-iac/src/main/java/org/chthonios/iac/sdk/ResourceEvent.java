package org.chthonios.iac.sdk;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceEventContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAC_TOPIC_URI_EVENT;

@Component
/**
 * SDK client that publishes IAC resource events to the JMS event topic.

 * <p>Serialises the resource, verb, correlation ID, event ID, and optional execution context
 * into JMS headers and sends the event body asynchronously to the configured IAC event topic URI.</p>
 *
 * @since 1.0.0
 */
public class ResourceEvent extends AbstractClient {

    @Value(IAC_TOPIC_URI_EVENT)
    protected String uri;

    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

    public void publishEvent(ResourceEventContext ctx, String verb) throws Exception {
        publishEvent(ctx.resource,ctx.verb,ctx.executeContext,ctx.executeResult);
    }

    public void publishEvent(Resource resource, String verb) throws Exception {
        publishEvent(resource,verb,null,null);
    }

    public void publishEvent(Resource resource, String verb, Object executeContext, Object executeResult) throws Exception {
        RemoteExchange<Resource> remoteExchange = new RemoteExchange<>(resource);

        remoteExchange.setHeader(IAC_EVENT_ID, UUID.randomUUID().toString());
        remoteExchange.setHeader(IAC_EVENT_RESOURCE_ID, resource.getId());
        remoteExchange.setHeader(IAC_EVENT_TIMESTAMP, String.valueOf(System.currentTimeMillis()));
        remoteExchange.setHeader(IAC_EVENT_VERB, verb);
        remoteExchange.setHeader(IAC_EVENT_KIND, resource.getKind());
        remoteExchange.setHeader(IAC_EVENT_API_VERSION, resource.getApiVersion());
        remoteExchange.setHeader(IAC_EVENT_NAME, resource.getMetadata().getName());
        remoteExchange.setHeader(IAC_EVENT_NAMESPACE, resource.getMetadata().getNamespace());
        remoteExchange.setHeader(IAC_EVENT_EXEC_CONTEXT, objectMapper.writeValueAsString(executeContext));
        remoteExchange.setHeader(IAC_EVENT_EXEC_RESULT, objectMapper.writeValueAsString(executeResult));
        remoteExchange.setHeader(IAM_AUTH_DETAILS, ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS));
        remoteExchange.setHeader(IAM_AUTH_SUBJECT, ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT));
        remoteExchange.setHeader(IAM_PASSPHRASE, ThreadLocalState.headers.get().get(IAM_PASSPHRASE));
        asyncSend(remoteExchange);
    }
}
