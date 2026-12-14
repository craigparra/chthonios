package org.chthonios.iac.sdk;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceEventContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAC_TOPIC_URI_EVENT;

/**
 * SDK client that publishes IAC resource events to the JMS event topic.
 *
 * <p>Serialises the resource, verb, correlation ID, event ID, and optional execution context
 * into JMS headers and sends the event body asynchronously to the configured IAC event topic URI.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceEvent extends AbstractClient {

    @Value(IAC_TOPIC_URI_EVENT)
    protected String uri;

    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

    /** Publishes an event with its captured identity, even when called on another thread. */
    public void publishEvent(ResourceEventContext ctx, String verb) throws Exception {
        publish(ctx.resource, verb, ctx.executeContext, ctx.executeResult, ctx.getSubject(),
                ctx.getAuthenticationDetails(), ctx.getPassphrase());
    }

    /** Publishes a lifecycle event with the current request's grants. */
    public void publishEvent(Resource resource, String verb) throws Exception {
        publishEvent(resource, verb, null, null);
    }

    /** Captures the initiating caller before handing off to the asynchronous event producer. */
    public void publishEvent(Resource resource, String verb, Object executeContext, Object executeResult) throws Exception {
        var state = ThreadLocalState.headers.get();
        var identity = state.get(IAM_AUTH_DETAILS);
        publish(resource, verb, executeContext, executeResult, state.get(IAM_AUTH_SUBJECT),
                identity == null ? null : objectMapper.readValue(identity, AuthenticationDetails.class),
                state.get(IAM_PASSPHRASE));
    }

    private void publish(Resource resource, String verb, Object executeContext, Object executeResult,
                         String subject, AuthenticationDetails details, String passphrase) throws Exception {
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
        if (details != null) {
            // A limit restricts later lookups. Resolved memberships never travel with the event.
            var grants = new AuthenticationDetails(details.realm(), details.subject(), details.audience(),
                    details.scopes(), details.groupLimit(), List.of(), details.expires(),
                    details.evidenceId(), details.evidenceExp());
            remoteExchange.setHeader(IAM_AUTH_DETAILS, objectMapper.writeValueAsString(grants));
            remoteExchange.setHeader(IAM_AUTH_SUBJECT, grants.name());
        } else if (subject != null) {
            remoteExchange.setHeader(IAM_AUTH_SUBJECT, subject);
        }
        if (passphrase != null) remoteExchange.setHeader(IAM_PASSPHRASE, passphrase);
        asyncSend(remoteExchange);
    }
}
