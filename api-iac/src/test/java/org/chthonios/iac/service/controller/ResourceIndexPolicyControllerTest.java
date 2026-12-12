package org.chthonios.iac.service.controller;

import org.chthonios.iac.bus.ResourceIndexRoutes;
import org.chthonios.iac.model.core.ResourceIndexPolicy;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResourceIndexPolicyControllerTest {

    private static ResourceIndexPolicy policy(String column) {
        return new YAMLMapper().readValue("""
                apiVersion: iac.chthonios.org/v1
                kind: ResourceIndexPolicy
                metadata: {name: cache-test-v1-Widget}
                spec:
                  apiVersion: cache.test/v1
                  items: [{name: colour, column: %s, expression: {lang: groovy, expression: 'body.spec.colour'}}]
                """.formatted(column), ResourceIndexPolicy.class);
    }

    /** The indexer looks the policy up in the cache, so it must find the one that started the reindex. */
    @Test
    void theReindexAPolicyStartsUsesThatPolicy() throws Exception {
        var stored = new ArrayList<>(List.of(policy("s0")));
        var repository = mock(ResourceRepository.class);
        when(repository.queryKindredResources(ResourceIndexPolicy.class)).thenAnswer(i -> new ArrayList<>(stored));
        var cache = new ResourceLocalCache(repository);
        assertEquals("s0", cache.getResourceIndexPolicyColumn("cache-test-v1-Widget", "colour"));
        var indexedWith = new ArrayList<String>();
        var routes = new ResourceIndexRoutes() {
            @Override
            public void reindex(String apiVersion, String kind) throws Exception {
                indexedWith.add(cache.getResourceIndexPolicyColumn("cache-test-v1-Widget", "colour"));
            }
        };
        var controller = new ResourceIndexPolicyController("iac.chthonios.org/v1", "ResourceIndexPolicy", routes, cache, null);

        stored.set(0, policy("s1"));
        controller.updateResource(policy("s1"));

        assertEquals(List.of("s1"), indexedWith);
    }
}
