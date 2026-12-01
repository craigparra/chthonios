package org.chthonios.iac.service.operator;

import org.chthonios.iac.model.core.Cryptograph;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.chthonios.iac.service.ResourceLocalCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_CRYPTOGRAPH_ID;

@Component
/**
 * Event watcher operator that keeps the cryptograph cache in sync when Cryptograph resources change.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class CryptographOperator extends AbstractResourceEventWatcher {

    private final ResourceLocalCache resourceLocalCache;

    public CryptographOperator(ResourceLocalCache resourceLocalCache) {
        this.resourceLocalCache = resourceLocalCache;
    }

    @Value(IAC_OPERATOR_CRYPTOGRAPH_ID)
    private String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "Cryptograph";
    }

    @Override
    protected boolean filterVerb(String verb){
        return switch (verb) {
            case "create", "update", "delete" -> true; // allow event;
            default -> false;
        };
    }

    // adding the cryptograph here would require a query anyway, because the event body is
    // the mutated (secure) copy returned from the resource service
    // prior to publishing the event, so we just clear the cache.

    public Resource createResource(Resource resource) throws Exception {
        resourceLocalCache.clearCryptographCache();
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        resourceLocalCache.clearCryptographCache();
        return resource;
    }

    public Resource deleteResource(Resource resource) throws Exception {
        resourceLocalCache.removeCryptograph((Cryptograph)resource);
        return resource;
    }
}
