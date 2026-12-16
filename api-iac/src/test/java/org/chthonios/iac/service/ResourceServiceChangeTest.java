package org.chthonios.iac.service;

import org.chthonios.iac.model.core.GlobalMetadata;
import org.chthonios.iac.model.core.Resource;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.sdk.ResourceEvent;
import org.chthonios.iac.service.controller.AsyncStoreAndForwardController;
import org.chthonios.iac.service.controller.ResourceController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * When {@link ResourceService} updates the local cache and tells other instances about a change.
 */
class ResourceServiceChangeTest {

    private final List<String> calls = new ArrayList<>();
    private final Resource resource = new Resource("v1", "Kind", new ResourceMetadata("name", "ns"));
    private ResourceService service;
    private Resource announced;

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
                announced = resource;
            }
        };
        service = new ResourceService(registry, null, new ObjectMapper(), event, null, null, null, null);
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
    void immediateAnnouncementFreezesNamespaceAndBodyBeforeAsyncSerialisation() throws Exception {
        var nested = new ArrayList<>(List.of("original"));
        resource.setSpec(Map.of("items", nested));
        resource.setId("stored");
        service.publishEvent(resource, "create");
        resource.getMetadata().setNamespace("edited");
        nested.clear();
        resource.setId("edited");

        var wire = new ObjectMapper().valueToTree(announced);
        assertEquals("ns", wire.at("/metadata/namespace").asString());
        assertEquals("original", wire.at("/spec/items/0").asString());
        assertEquals("stored", announced.getId());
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
    void detachedSnapshotRetainsGlobalMetadataAndDatabaseIdentity() throws Exception {
        resource.setMetadata(new GlobalMetadata("original"));
        resource.setId("original-id");
        beginTransaction();
        service.publishEvent(resource, "update");
        resource.getMetadata().setName("changed");
        resource.setId("changed-id");
        complete(TransactionSynchronization.STATUS_COMMITTED);
        assertInstanceOf(GlobalMetadata.class, announced.getMetadata());
        assertEquals("original", announced.getMetadata().getName());
        assertEquals("original-id", announced.getId());
    }

    @Test
    void aRolledBackChangeSendsNoEventButDropsWhatWasCached() throws Exception {
        beginTransaction();
        service.publishEvent(resource, "update");

        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertEquals(List.of("cache update"), calls);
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
        var target = new ResourceService(registry, repository, new ObjectMapper(), event, null,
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
        verify(event).publishEvent(isA(Resource.class), eq("update"), isNull(), isNull());
        verify(event).publishEvent(isA(Resource.class), eq("patch"), isNull(), isNull());
    }
}
