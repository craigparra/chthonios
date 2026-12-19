package org.chthonios.knative.sdk;

import org.apache.camel.ProducerTemplate;
import org.chthonios.knative.bus.KnativeProducerRoutes;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.model.Publication;
import org.springframework.stereotype.Component;

/** Client for local, best-effort acceptance of a CloudEvent. */
@Component("knativeTransport")
public class Knative {
    private final KnativeProperties properties;
    private final ProducerTemplate producer;

    /** Creates the client over the configured connections. */
    public Knative(KnativeProperties properties, ProducerTemplate producer) {
        this.properties = properties;
        this.producer = producer;
    }

    /** Returns after enqueueing. A successful return does not imply remote delivery. */
    public void send(String connection, Publication event) {
        if (!properties.isConfigured(connection)) throw new IllegalArgumentException("Unknown Knative connection");
        KnativeProducerRoutes.enqueue(producer, connection, event);
    }
}
