package org.chthonios.iac.service;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.sdk.ResourceEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

/**
 * When {@link ResourceService} updates the local cache and tells other instances about a change.
 */
class ResourceServiceChangeTest {

    private final List<String> calls = new ArrayList<>();
    private final Resource resource = new Resource("v1", "Kind", new ResourceMetadata("name", "ns"));
    private ResourceService service;

    @BeforeEach
    void setUp() {
        var cache = new ResourceLocalCache(mock(ResourceRepository.class)) {
            @Override
            public void onChange(Resource resource, String verb) {
                calls.add("cache " + verb);
            }

            @Override
            public void clear() {
                calls.add("cache clear");
            }
        };
        var registry = new ResourceRegistry(null, Map.of()) {
            @Override
            public ResourceLocalCache getResourceLocalCache() {
                return cache;
            }
        };
        var event = new ResourceEvent() {
            @Override
            public void publishEvent(Resource resource, String verb, Object executeContext, Object executeResult) {
                calls.add("event " + verb);
            }
        };
        service = new ResourceService(registry, null, null, event, null, null, null, null);
    }

    @AfterEach
    void endTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private static void beginTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    private static void complete(int status) {
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (status == TransactionSynchronization.STATUS_COMMITTED) synchronization.afterCommit();
            synchronization.afterCompletion(status);
        }
    }

    @Test
    void theLocalCacheFollowsAChangeBeforeTheEventIsSent() throws Exception {
        service.publishEvent(resource, "create");

        assertEquals(List.of("cache create", "event create"), calls);
    }

    @Test
    void aChangeInATransactionWaitsForTheCommit() throws Exception {
        beginTransaction();
        service.publishEvent(resource, "update");
        assertEquals(List.of(), calls);

        complete(TransactionSynchronization.STATUS_COMMITTED);

        assertEquals(List.of("cache update", "event update"), calls);
    }

    @Test
    void aRolledBackChangeSendsNoEventButDropsWhatWasCached() throws Exception {
        beginTransaction();
        service.publishEvent(resource, "update");

        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertEquals(List.of("cache update"), calls);
    }
}
