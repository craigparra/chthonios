package org.chthonios.iac.service;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.CustomResourceDefinition;
import org.chthonios.iac.model.core.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A CustomResourceDefinition created on another instance, whose event hasn't arrived here yet.
 */
class ResourceRegistryRefreshTest {

    private final List<CustomResourceDefinition> stored = new ArrayList<>();
    private ResourceRegistry registry;

    @BeforeEach
    void setUp() throws Exception {
        var repository = mock(ResourceRepository.class);
        when(repository.queryKindredResources(CustomResourceDefinition.class)).thenAnswer(i -> new ArrayList<>(stored));
        var cache = new ResourceLocalCache(repository);
        registry = new ResourceRegistry(null, Map.of()) {
            @Override
            public ResourceLocalCache getResourceLocalCache() {
                return cache;
            }
        };
        stored.add(crd("First"));
        cache.getCustomResourceDefinitions();
        stored.add(crd("Second"));
    }

    private static CustomResourceDefinition crd(String kind) {
        return new YAMLMapper().readValue("""
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata: {name: test-v1-%1$s}
                spec: {apiVersion: cache.test/v1, kind: %1$s, verbs: [create, get]}
                """.formatted(kind), CustomResourceDefinition.class);
    }

    @Test
    void itsTypeIsFound() throws Exception {
        assertEquals(Resource.class, registry.getResourceType("cache.test/v1", "Second"));
    }

    @Test
    void itsApiVersionIsFoundFromItsKind() throws Exception {
        assertEquals("cache.test/v1", registry.getApiVersion("Second"));
    }

    @Test
    void aKindThatIsNotStoredIsStillRejected() {
        assertThrows(BadRequestException.class, () -> registry.getResourceType("cache.test/v1", "Third"));
    }
}
