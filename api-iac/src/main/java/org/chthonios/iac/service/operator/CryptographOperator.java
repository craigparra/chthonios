package org.chthonios.iac.service.operator;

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
public class CryptographOperator extends LocalCacheOperator {

    public CryptographOperator(ResourceLocalCache resourceLocalCache) {
        super(resourceLocalCache);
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
}
