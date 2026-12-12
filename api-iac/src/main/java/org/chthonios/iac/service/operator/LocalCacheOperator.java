package org.chthonios.iac.service.operator;

import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceLocalCache;
import org.apache.camel.Exchange;

import static org.chthonios.core.bus.Headers.IAC_EVENT_VERB;

/**
 * Base for the operators that keep this instance's {@link ResourceLocalCache} in step with changes made by any
 * instance. They aren't leader-elected: every instance consumes the event topic.
 *
 * @since 1.0.0
 */
public abstract class LocalCacheOperator extends AbstractResourceEventWatcher {

    private final ResourceLocalCache resourceLocalCache;

    protected LocalCacheOperator(ResourceLocalCache resourceLocalCache) {
        this.resourceLocalCache = resourceLocalCache;
    }

    @Override
    protected boolean filterVerb(String verb) {
        return ResourceLocalCache.isChange(verb);
    }

    @Override
    public void process(Exchange exchange) throws Exception {
        resourceLocalCache.onChange(exchange.getIn().getBody(Resource.class), exchange.getIn().getHeader(IAC_EVENT_VERB, String.class));
    }
}
