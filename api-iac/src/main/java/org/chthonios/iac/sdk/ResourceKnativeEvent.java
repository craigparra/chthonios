package org.chthonios.iac.sdk;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.DestinationRef;
import org.chthonios.iac.model.core.ResourceEventContext;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.chthonios.iac.service.publication.PublicationSettings;

/** Rule and Route adapter. The caller's context supplies only the resource, never authority or headers. */
public class ResourceKnativeEvent {
    public static final String BEAN_NAME = "knative";

    private final PublicationSettings settings;
    private final ExplicitPublisher publisher;

    /** Creates the publisher over the deployment's publication settings. */
    public ResourceKnativeEvent(PublicationSettings settings, ExplicitPublisher publisher) {
        this.settings = settings;
        this.publisher = publisher;
    }

    /** Publishes an event's resource to the default destination. */
    public void sendCloudEvent(String source, String type, ResourceEventContext ctx) throws Exception {
        if (ctx == null || ctx.resource == null) throw new BadRequestException("Missing resource");
        sendCloudEvent(source, type, ctx, ctx.resource);
    }

    /** Publishes content to the default destination. */
    public void sendCloudEvent(String source, String type, ResourceEventContext ctx, Object content) throws Exception {
        sendCloudEventTo(settings.getDefaultDestination(), source, type, ctx, content);
    }

    /** Publishes content to a destination given as {@code namespace/name}. */
    public void sendCloudEventTo(String destination, String source, String type, ResourceEventContext ctx,
                                 Object content) throws Exception {
        String[] parts = destination == null ? new String[0] : destination.split("/", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new BadRequestException("Expected a namespace/name destination");
        }
        publisher.publishWorkflow(new DestinationRef(parts[0], parts[1]), source, type, content);
    }
}
