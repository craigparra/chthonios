package org.chthonios.iac.service.operator;

import jakarta.annotation.PreDestroy;
import org.apache.camel.cluster.CamelClusterEventListener;
import org.apache.camel.cluster.CamelClusterMember;
import org.apache.camel.cluster.CamelClusterService;
import org.apache.camel.cluster.CamelClusterView;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.iac.service.publication.PublicationSettings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.CAMEL_MASTER_ENABLED;
import static org.chthonios.core.conf.Properties.IAC_APPLICATION_ID;

/** Every instance invalidates its directory. Only the native watcher is leader-elected. */
@Component
public class PublicationConfigurationOperator extends LocalCacheOperator implements CamelClusterEventListener.Leadership {
    public static final String MASTER_GROUP = "iac/v1/resourcePublicationOperator/events";
    private final PublicationDirectory directory;
    private final PublicationSettings settings;
    @Value(CAMEL_MASTER_ENABLED) private boolean masterEnabled;
    @Value(IAC_APPLICATION_ID) private String application;
    @Autowired(required = false) private CamelClusterService cluster;
    private CamelClusterView view;
    private volatile boolean ready;

    /** Creates the operator that keeps the publication directory current. */
    public PublicationConfigurationOperator(ResourceLocalCache cache, PublicationDirectory directory, PublicationSettings settings) {
        super(cache);
        this.directory = directory;
        this.settings = settings;
    }

    @Override public String getWatcherId() { return "IAC - Publication Configuration"; }
    @Override public String getApiVersion() { return "iac.chthonios.org/v1"; }
    @Override public String getKind() { return "*"; }

    @Override
    protected boolean filterKind(String kind) {
        return "CloudEventDestination".equalsIgnoreCase(kind) || "ResourcePublicationPolicy".equalsIgnoreCase(kind)
                || "ResourcePublicationPolicyBinding".equalsIgnoreCase(kind);
    }

    @Override
    public void configure() {
        from(getEventsTopicUri())
                .id(getWatcherId() + " Topic")
                .filter().method(getClass(), "filter")
                .process(eventProcessor());

        long period = settings.getRefreshInterval().toMillis();
        from("timer:publicationRefresh?period=" + period + "&delay=" + period)
                .id(getWatcherId() + " Refresh")
                .process(exchange -> {
                    if (ready) directory.refresh();
                });
    }

    /** Starts the directory, and follows cluster leadership when publication runs on one instance. */
    @EventListener(ApplicationReadyEvent.class)
    public void startDirectory() throws Exception {
        // Start closed on a shared topic. Camel immediately reports the leader when subscribing
        // to a running view, then reports every transition including loss of leadership.
        directory.leadershipChanged(!masterEnabled);
        if (masterEnabled && cluster != null) {
            String prefix = "iac".equals(application) ? "" : application + "/";
            view = cluster.getView(prefix + MASTER_GROUP);
            view.addEventListener(this);
        }
        ready = true;
    }

    @Override
    public void leadershipChanged(CamelClusterView view, CamelClusterMember leader) {
        directory.leadershipChanged(leader != null && leader.isLocal());
    }

    /** Stops following leadership and stops the directory. */
    @PreDestroy
    public void stopDirectory() throws Exception {
        ready = false;
        if (view != null) {
            view.removeEventListener(this);
            cluster.releaseView(view);
        }
        directory.stop();
    }
}
