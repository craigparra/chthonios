package org.chthonios.iac.service;

import org.chthonios.core.bus.Headers;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.sdk.ResourceEvent;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.ResourceServiceTransactions;
import org.chthonios.iac.service.controller.ResourceController;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Characterises and locks in the Postgres contention-retry behaviour of {@link ResourceService},
 * following the root-cause analysis of degradation under load (see logs.txt investigation):
 * flat-jitter retry only covered annotate/label/link/move/transform, upsert/delete had none, and
 * backoff never grew with contention.
 */
@ActiveProfiles(PROFILE_IN_MEMORY)
class ResourceServiceRetryTest {

    @AfterEach
    void clearThreadLocalState() {
        ThreadLocalState.clear();
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    // ── shared backoff calculation ──────────────────────────────────────────────

    @Test
    void baseBackoffMillis_growsExponentiallyThenCaps() {
        assertEquals(100L, ResourceService.baseBackoffMillis(1));
        assertEquals(200L, ResourceService.baseBackoffMillis(2));
        assertEquals(400L, ResourceService.baseBackoffMillis(3));
        assertEquals(800L, ResourceService.baseBackoffMillis(4));
        assertEquals(1600L, ResourceService.baseBackoffMillis(5));
        assertEquals(2000L, ResourceService.baseBackoffMillis(6), "backoff must cap rather than keep doubling");
        assertEquals(2000L, ResourceService.baseBackoffMillis(20), "large attempt counts must not overflow or exceed the cap");
    }

    // ── retryOnContention, exercised via annotate ───────────────────────

    @Test
    void annotate_retriesOnLockContentionThenSucceeds() throws Exception {
        int[] attempts = {0};
        ResourceServiceTransactions transactions = new ResourceServiceTransactions(null, null, null, null, null, null, null) {
            @Override
            public Object annotate(String apiVersion, String namespace, String kind, String name, Map<String, Object> source, boolean dryRun, ResourceSelectors selectors) {
                attempts[0]++;
                if (attempts[0] < 3) throw new CannotAcquireLockException("simulated contention");
                return "ok";
            }
        };
        ResourceService service = new ResourceService(null, null, null, null, null, mock(ResourceAuthenticator.class), null, transactions);
        ReflectionTestUtils.setField(service, "maxRetries", 5);

        Object result = service.annotate("v1", "ns", "kind", "name", Map.of("k", "v"), false, ResourceSelectors.emptySet());

        assertEquals("ok", result);
        assertEquals(3, attempts[0], "should succeed on the 3rd attempt");
    }

    @Test
    void annotate_exhaustsRetriesAndThrows() {
        int[] attempts = {0};
        ResourceServiceTransactions transactions = new ResourceServiceTransactions(null, null, null, null, null, null, null) {
            @Override
            public Object annotate(String apiVersion, String namespace, String kind, String name, Map<String, Object> source, boolean dryRun, ResourceSelectors selectors) {
                attempts[0]++;
                throw new CannotAcquireLockException("simulated contention");
            }
        };
        ResourceService service = new ResourceService(null, null, null, null, null, mock(ResourceAuthenticator.class), null, transactions);
        ReflectionTestUtils.setField(service, "maxRetries", 3);

        RuntimeException ex = assertThrows(RuntimeException.class, () ->
                service.annotate("v1", "ns", "kind", "name", Map.of("k", "v"), false, ResourceSelectors.emptySet()));

        assertEquals(3, attempts[0], "must stop after maxRetries attempts");
        assertTrue(ex.getMessage().contains("Max retries exceeded (3)"), "message should report the retry budget");
        assertInstanceOf(CannotAcquireLockException.class, ex.getCause());
    }

    @Test
    void retryOnContention_recordsRetryCountInThreadLocalState() throws Exception {
        int[] attempts = {0};
        ResourceServiceTransactions transactions = new ResourceServiceTransactions(null, null, null, null, null, null, null) {
            @Override
            public Object annotate(String apiVersion, String namespace, String kind, String name, Map<String, Object> source, boolean dryRun, ResourceSelectors selectors) {
                attempts[0]++;
                if (attempts[0] < 3) throw new CannotAcquireLockException("simulated contention");
                return "ok";
            }
        };
        ResourceService service = new ResourceService(null, null, null, null, null, mock(ResourceAuthenticator.class), null, transactions);
        ReflectionTestUtils.setField(service, "maxRetries", 5);

        service.annotate("v1", "ns", "kind", "name", Map.of("k", "v"), false, ResourceSelectors.emptySet());

        assertEquals("2", ThreadLocalState.headers.get().get(Headers.IAC_RETRY_COUNT), "2 retries were needed before the 3rd attempt succeeded");
    }

    @Test
    void retryOnContention_doesNotRetryWhenNestedInsideActiveTransaction() {
        // A Postgres serialization failure aborts the *whole* enclosing transaction; retrying a
        // statement inside it can never succeed. When a transaction is
        // already active we are nested inside an outer transactional boundary, so retryOnContention
        // must propagate the CannotAcquireLockException immediately and let that outer boundary roll
        // back and restart the whole transaction.
        TransactionSynchronizationManager.setActualTransactionActive(true);

        int[] attempts = {0};
        ResourceServiceTransactions transactions = new ResourceServiceTransactions(null, null, null, null, null, null, null) {
            @Override
            public Object annotate(String apiVersion, String namespace, String kind, String name, Map<String, Object> source, boolean dryRun, ResourceSelectors selectors) {
                attempts[0]++;
                throw new CannotAcquireLockException("simulated contention");
            }
        };
        ResourceService service = new ResourceService(null, null, null, null, null, mock(ResourceAuthenticator.class), null, transactions);
        ReflectionTestUtils.setField(service, "maxRetries", 5);

        CannotAcquireLockException ex = assertThrows(CannotAcquireLockException.class, () ->
                service.annotate("v1", "ns", "kind", "name", Map.of("k", "v"), false, ResourceSelectors.emptySet()));

        assertEquals(1, attempts[0], "must not retry inside an active transaction; the outer boundary owns the retry");
        assertEquals("simulated contention", ex.getMessage(), "the original contention exception must propagate unchanged");
    }

    // ── upsert/delete previously had zero retry coverage ─────────────────────────

    @Test
    void insertOrUpdate_retriesOnLockContentionThenSucceeds() throws Exception {
        int[] attempts = {0};
        ResourceRepository repository = new ResourceRepository() {
            @Override
            public ResourceList queryKindredResources(String kind, int offset, int limit) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ResourceList queryKindredResources(String kind, ResourceSelectors selectors, int offset, int limit) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ResourceList queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors, int offset, int limit) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ResourceList queryNamespaceResources(String namespace, int offset, int limit) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Resource queryResource(String apiVersion, String kind, String namespace, String name) throws Exception {
                attempts[0]++;
                if (attempts[0] < 3) throw new CannotAcquireLockException("simulated contention");
                throw new ResourceNotFoundException("not found, take the create path");
            }
        };
        ResourceController controller = new ResourceController() {
            @Override
            public String getApiVersion() {
                return "v1";
            }

            @Override
            public String getKind() {
                return "Kind";
            }
        };
        ResourceRegistry registry = new ResourceRegistry(null, Map.of()) {
            @Override
            public ResourceController getController(String apiVersion, String kind) {
                return controller;
            }
        };

        ResourceService service = new ResourceService(registry, repository, null, null, null, mock(ResourceAuthenticator.class), null, null);
        ReflectionTestUtils.setField(service, "maxRetries", 5);

        Resource resource = new Resource("v1", "Kind", new ResourceMetadata("name", "ns"));
        Resource result = service.insertOrUpdate(null, null, null, null, null, resource, true);

        assertSame(resource, result, "dry-run upsert should pass the resource through unchanged once contention clears");
        assertEquals(3, attempts[0], "queryResource should have been attempted 3 times");
    }

    @Test
    void delete_retriesOnLockContentionThenSucceeds() throws Exception {
        int[] attempts = {0};
        Resource deleted = new Resource("v1", "Kind", new ResourceMetadata("name", "ns"));
        ResourceController controller = new ResourceController() {
            @Override
            public String getApiVersion() {
                return "v1";
            }

            @Override
            public String getKind() {
                return "Kind";
            }

            @Override
            public Resource deleteResource(String namespace, String name) {
                attempts[0]++;
                if (attempts[0] < 3) throw new CannotAcquireLockException("simulated contention");
                return deleted;
            }
        };
        ResourceRegistry registry = new ResourceRegistry(null, Map.of()) {
            @Override
            public String getCanonicalKind(String kind) {
                return kind;
            }

            @Override
            public void confirmVerbSupported(String apiVersion, String kind, String verb) {
            }

            @Override
            public ResourceLocalCache getResourceLocalCache() {
                return new ResourceLocalCache(null);
            }

            @Override
            public ResourceController getController(String apiVersion, String kind) {
                return controller;
            }
        };
        List<String> publishedVerbs = new java.util.ArrayList<>();
        ResourceEvent resourceEvent = new ResourceEvent() {
            @Override
            public void publishEvent(Resource resource, String verb, Object executeContext, Object executeResult) {
                publishedVerbs.add(verb);
            }
        };

        ResourceService service = new ResourceService(registry, null, new ObjectMapper(), resourceEvent, null, null, null, null);
        ReflectionTestUtils.setField(service, "maxRetries", 5);

        Object result = service.delete("v1", "ns", "Kind", "name", false, ResourceSelectors.emptySet());

        assertSame(deleted, result);
        assertEquals(3, attempts[0], "controller.deleteResource should have been attempted 3 times");
        assertEquals(List.of("delete"), publishedVerbs, "the delete event must publish exactly once, after contention clears");
    }
}
