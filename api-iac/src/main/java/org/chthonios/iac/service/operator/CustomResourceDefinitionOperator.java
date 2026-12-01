package org.chthonios.iac.service.operator;

import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.chthonios.iac.service.ResourceLocalCache;
import org.apache.camel.Exchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_CRD_ID;

@Component
/**
 * Event watcher operator that invalidates the CRD cache when CustomResourceDefinition resources change.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class CustomResourceDefinitionOperator extends AbstractResourceEventWatcher {

    private final ResourceLocalCache resourceLocalCache;

    public CustomResourceDefinitionOperator(ResourceLocalCache resourceLocalCache) {
        this.resourceLocalCache = resourceLocalCache;
    }

    @Value(IAC_OPERATOR_CRD_ID)
    private String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "CustomResourceDefinition";
    }

    @Override
    protected boolean filterVerb(String verb){
        return switch (verb) {
            case "create", "update", "delete" -> true; // allow event;
            default -> false;
        };
    }

    @Override
    public void process(Exchange exchange) throws Exception {
        resourceLocalCache.clearResourceSchemaCaches();
        resourceLocalCache.clearCustomResourceDefinitionCaches();
    }
}
