package org.chthonios.iac.bus.watcher;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;

/**
 * Abstract base class for leader-elected IAC resource event watchers.
 *
 * <p>Extends {@link AbstractResourceEventWatcher} to add Camel master component support.
 * Only one active leader in the cluster will consume from the event queue at a time, preventing
 * duplicate processing. Two Camel routes are configured: a topic route that fans out events to the
 * per-watcher SDK queue, and a queue route that applies filtering, unmarshalling, and dispatching.</p>
 *
 * @since 1.0.0
 */
@Component
public abstract class AbstractLeaderElectedResourceEventWatcher extends AbstractResourceEventWatcher {

    @Value(IAC_QUEUE_URI_EVENT) protected String eventQueueUri;
    @Value(IAC_QUEUE_URI_EVENT_PARAMS) protected String eventQueueUriParams;
    @Value(IAC_QUEUE_URI_EVENT_SDK_PARAMS) protected String eventQueueUriSdkParams;
    @Value(IAC_APPLICATION_ID) private String application = "iac";
    @Value(CAMEL_MASTER_ENABLED) protected boolean masterEnabled = true;

    /**
     * Returns the events topic URI prefixed with the Camel master component directive for this watcher's group.
     *
     * @return the master-prefixed topic URI ensuring leader-election behaviour, or the plain topic URI
     *         when {@code chthonios.camel.master.enabled} is false
     */
    @Override
    public String getEventsTopicUri() {
        return masterUri(getWatcherMasterGroup(), super.getEventsTopicUri());
    }

    /**
     * Wraps a consumer URI in the Camel master component for the given group, so only the cluster leader
     * consumes from it. Returns the URI unchanged when {@code chthonios.camel.master.enabled} is false,
     * as in the single-instance {@code standalone} profile.
     *
     * @param group the master group (lock) name
     * @param uri   the consumer endpoint URI
     * @return the master-wrapped or plain URI
     */
    protected String masterUri(String group, String uri) {
        String prefix = "iac".equals(application) ? "" : application + "/";
        return masterEnabled ? "master:" + prefix + group + ":" + uri : uri;
    }

    /**
     * Returns the Camel master group name used for leader election for this watcher.
     *
     * @return the master group name
     */
    public abstract String getWatcherMasterGroup();

    /**
     * Returns the SDK-specific event queue URI for this watcher, derived from the base event queue URI
     * and the watcher class name.
     *
     * @return the SDK event queue URI
     */
    public String getEventQueueUriSdk() {
        return String.format("%s.%s%s",eventQueueUri,this.getClass().getSimpleName().toUpperCase(),eventQueueUriSdkParams);
    }

    /**
     * Returns the consumer event queue URI for this watcher, derived from the base event queue URI
     * and the watcher class name.
     *
     * @return the consumer event queue URI
     */
    public String getEventQueueUri() {
        return String.format("%s.%s%s",eventQueueUri,this.getClass().getSimpleName().toUpperCase(),eventQueueUriParams);
    }

    /**
     * Configures two Camel routes: one that forwards events from the master-elected topic to the
     * SDK queue, and one that processes events from the consumer queue with filtering and dispatching.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .handled(true)
                .bean(EXCEPTION_PROCESSOR);

        from(getEventsTopicUri())
                .id(getWatcherId().concat(" Topic"))
                .description("Chthonios IAC Service - Events Topic - " + getWatcherId())
                .to(getEventQueueUriSdk());

        from(getEventQueueUri())
                .id(getWatcherId().concat(" Queue"))
                .description("Chthonios IAC Service - Event Queue - " + getWatcherId())
                .filter().method(getClass(), "filter")
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .process(eventProcessor())
                .end();
    }
}
