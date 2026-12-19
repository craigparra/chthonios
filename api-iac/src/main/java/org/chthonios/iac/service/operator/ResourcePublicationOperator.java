package org.chthonios.iac.service.operator;

import org.apache.camel.Exchange;
import org.chthonios.iac.bus.watcher.AbstractLeaderElectedResourceEventWatcher;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.iac.service.publication.ResourcePublications;
import org.chthonios.knative.sdk.Knative;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

import static org.chthonios.core.bus.Headers.IAC_EVENT_VERB;

/** Only the leader forwards resource occurrences. Its directory refreshes on the same master view. */
@Component
public class ResourcePublicationOperator extends AbstractLeaderElectedResourceEventWatcher {
    private final PublicationDirectory directory;
    private final ResourcePublications publications;
    private final Knative transport;
    private final AtomicLong failures = new AtomicLong();

    /** Creates the operator that publishes resource events to the destinations that policies select. */
    public ResourcePublicationOperator(PublicationDirectory directory, ResourcePublications publications, Knative transport) {
        this.directory = directory;
        this.publications = publications;
        this.transport = transport;
    }

    @Override public String getWatcherId() { return "IAC - Resource Publication"; }
    @Override public String getWatcherMasterGroup() { return PublicationConfigurationOperator.MASTER_GROUP; }
    @Override public String getApiVersion() { return "*"; }
    @Override public String getKind() { return "*"; }

    @Override
    protected boolean filterApiVersion(String version) {
        return version != null && version.indexOf('/') > 0;
    }

    @Override
    protected boolean filterVerb(String verb) {
        return verb != null && !verb.isBlank() && !"get".equalsIgnoreCase(verb) && !"list".equalsIgnoreCase(verb);
    }

    @Override
    public void configure() {
        if (!publications.configured()) return;
        // Avoid the base watcher's exchange log and general exception processor. Consume on
        // the elected node itself so a competing follower cannot drain a shared work queue.
        onException(Exception.class).handled(true).process(exchange -> failures.incrementAndGet());
        from(getEventsTopicUri()).id(getWatcherId() + " Topic")
                .filter().method(getClass(), "filter")
                .process(eventProcessor());
    }

    @Override
    public void process(Exchange exchange) {
        var message = exchange.getIn();
        var verb = message.getHeader(IAC_EVENT_VERB, String.class);
        var resource = message.getBody(Resource.class);
        if (!filterVerb(verb) || !filterApiVersion(resource.getApiVersion())) return;
        if ("publish".equalsIgnoreCase(verb) && "iac.chthonios.org/v1".equals(resource.getApiVersion())
                && "CloudEventDestination".equalsIgnoreCase(resource.getKind())) return;
        var targets = directory.select(resource, verb);
        if (targets.isEmpty()) return;
        try {
            var publication = publications.nativeEvent(resource, message.getHeaders());
            for (var connection : targets.values()) {
                try {
                    transport.send(connection, publication);
                } catch (RuntimeException failed) {
                    failures.incrementAndGet();
                }
            }
        } catch (IllegalArgumentException rejected) {
            failures.incrementAndGet();
        }
    }

    /** Returns how many publications failed. */
    public long failureCount() {
        return failures.get();
    }
}
