package org.chthonios.iac.service;

import org.chthonios.iac.model.core.Event;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.controller.ResourceController;
import org.chthonios.iac.service.controller.AsyncStoreAndForwardController;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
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
import static org.mockito.Mockito.*;

/**
 * When {@link ResourceService} updates the local cache and tells other instances about a change.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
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

    @Test
    void repeatedWriteWithoutAnnotationsPreservesStoredRevision(
            @Autowired @Qualifier("resourceService") ResourceService live) throws Exception {
        var event = Event.normal("created");
        event.setMetadata(new ResourceMetadata("unchanged-event", "changes"));
        live.create(event, false);
        var loaded = (Event) live.get(event.getApiVersion(), "changes", "Event", "unchanged-event");
        assertEquals(1, Resource.Annotations.get(live.update(loaded, false), Resource.Annotations.REVISION));
        loaded.withNote("modified");
        live.update(loaded, false);
        var again = Event.normal("created").withNote("modified");
        again.setMetadata(new ResourceMetadata("unchanged-event", "changes"));
        again.getSpec().setTime(event.getSpec().getTime());
        var saved = live.update(again, false);
        assertEquals(2, Resource.Annotations.get(saved, Resource.Annotations.REVISION));
        assertEquals(event.getId(), saved.getId());
        live.delete(saved);
    }

    @Test
    void asynchronousResourcesAlsoSkipUnchangedUpdates() throws Exception {
        var repository = mock(ResourceRepository.class);
        var delegate = mock(ResourceController.class);
        var controller = new AsyncStoreAndForwardController(delegate, repository);
        when(repository.storeUpdate(resource)).thenReturn(new ResourceRepository.StoreResult(resource, false),
                new ResourceRepository.StoreResult(resource, true));
        controller.updateResource(resource);
        verifyNoInteractions(delegate);
        when(delegate.updateResource(resource)).thenReturn(resource);
        controller.updateResource(resource);
        verify(delegate).updateResource(resource);
        verify(repository).storeResource(resource, false);
    }

    @Test
    void onlyChangedRevisionsAnnounceUpdateAndPatch() throws Exception {
        var registry = mock(ResourceRegistry.class);
        var repository = mock(ResourceRepository.class);
        var controller = mock(ResourceController.class);
        var event = mock(ResourceEvent.class);
        var target = new ResourceService(registry, repository, null, event, null,
                mock(ResourceAuthenticator.class), null, null);
        ReflectionTestUtils.setField(target, "maxRetries", 1);
        when(registry.getController("v1", "Kind")).thenReturn(controller);
        when(controller.getApiVersion()).thenReturn("v1");
        when(registry.getCanonicalKind("Kind")).thenReturn("Kind");
        when(registry.getResourceLocalCache()).thenReturn(mock(ResourceLocalCache.class));
        var stored = new Resource("v1", "Kind", new ResourceMetadata("name", "ns"));
        Resource.Annotations.add(stored, Resource.Annotations.REVISION, 4000);
        when(repository.queryResource("v1", "Kind", "ns", "name")).thenReturn(stored);
        Resource.Annotations.add(resource, Resource.Annotations.REVISION, 4000);
        when(controller.patchResource("ns", "name", "spec")).thenReturn(resource);
        when(controller.updateResource(resource)).thenReturn(resource);
        target.update(resource, false);
        target.patch("v1", "ns", "Kind", "name", "spec", false);
        target.patch("v1", "ns", "Kind", "name", "spec", true);
        verifyNoInteractions(event);

        Resource.Annotations.revision(resource);
        target.update(resource, false);
        target.patch("v1", "ns", "Kind", "name", "spec", false);
        verify(event).publishEvent(resource, "update", null, null);
        verify(event).publishEvent(resource, "patch", null, null);
    }
}
