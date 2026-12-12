package org.chthonios.iac.service.operator;

import org.chthonios.iac.service.ResourceLocalCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_ROLE_BINDING_ID;

@Component
/**
 * Event watcher operator that keeps the role binding cache in sync when RoleBinding resources change.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class RoleBindingOperator extends LocalCacheOperator {

    public RoleBindingOperator(ResourceLocalCache resourceLocalCache) {
        super(resourceLocalCache);
    }

    @Value(IAC_OPERATOR_ROLE_BINDING_ID)
    private String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "rbac.chthonios.org/v1";
    }

    public String getKind() {
        return "RoleBinding";
    }
}
