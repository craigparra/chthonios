package org.chthonios.iac.service;

import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.GlobalMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The namespace ancestry that {@link ResourceAuthenticator} uses to apply role bindings hierarchically.
 */
class ResourceLocalCacheTest {

    private final List<Namespace> stored = new ArrayList<>();
    private ResourceLocalCache cache;

    @BeforeEach
    void setUp() throws Exception {
        var repository = mock(ResourceRepository.class);
        when(repository.queryKindredResources(Namespace.class)).thenAnswer(i -> new ArrayList<>(stored));
        cache = new ResourceLocalCache(repository);
    }

    private static Namespace namespace(String name, String parent) {
        var metadata = new GlobalMetadata();
        metadata.setName(name);
        Map<String, Object> annotations = new HashMap<>();
        if (parent != null) annotations.put(Resource.Annotations.PARENT, "iac.chthonios.org/v1/default/Namespace/" + parent);
        metadata.setAnnotations(annotations);
        var namespace = new Namespace();
        namespace.setMetadata(metadata);
        return namespace;
    }

    @Test
    void namespaceParents_listsEveryAncestorNearestFirst() throws Exception {
        stored.add(namespace("a-b-c-d", "a-b-c"));
        stored.add(namespace("a-b-c", "a-b"));
        stored.add(namespace("a-b", "a"));
        stored.add(namespace("a", null));

        assertEquals(List.of("a-b-c", "a-b", "a"), cache.getNamespaceParents("a-b-c-d"));
        assertEquals(List.of("a-b", "a"), cache.getNamespaceParents("a-b-c"));
        assertEquals(List.of("a"), cache.getNamespaceParents("a-b"));
        assertEquals(List.of(), cache.getNamespaceParents("a"));
        assertEquals(List.of("a-b", "a"), cache.getNamespaceParents("A-B-C"));
        assertEquals(List.of(), cache.getNamespaceParents("unknown"));
        assertEquals(List.of(), cache.getNamespaceParents(""));
        assertEquals(List.of(), cache.getNamespaceParents(null));
    }

    @Test
    void addNamespace_acceptsAGrandchild() throws Exception {
        cache.addNamespace(namespace("a", null));
        cache.addNamespace(namespace("a-b", "a"));
        cache.addNamespace(namespace("a-b-c", "a-b"));

        assertEquals(List.of("a-b", "a"), cache.getNamespaceParents("a-b-c"));
    }

    @Test
    void addNamespace_onAnUnloadedCacheKeepsTheStoredNamespaces() throws Exception {
        stored.add(namespace("a", null));
        stored.add(namespace("a-b", "a"));
        stored.add(namespace("x-y", "x"));

        cache.addNamespace(namespace("a-b-c", "a-b"));

        assertEquals(List.of("a-b", "a"), cache.getNamespaceParents("a-b-c"));
        assertEquals(List.of("x"), cache.getNamespaceParents("x-y"));
    }

    @Test
    void changingALinkChangesTheAncestorsOfItsDescendants() throws Exception {
        cache.addNamespace(namespace("a", null));
        cache.addNamespace(namespace("a-b", null));
        cache.addNamespace(namespace("a-b-c", "a-b"));
        assertEquals(List.of("a-b"), cache.getNamespaceParents("a-b-c"));

        cache.addNamespace(namespace("a-b", "a"));
        assertEquals(List.of("a-b", "a"), cache.getNamespaceParents("a-b-c"));

        cache.removeNamespace(namespace("a-b", "a"));
        assertEquals(List.of("a-b"), cache.getNamespaceParents("a-b-c"));
    }

    @Test
    void namespaceParents_stopsAtACycle() throws Exception {
        stored.add(namespace("a", "b"));
        stored.add(namespace("b", "a"));
        stored.add(namespace("self", "self"));

        assertEquals(List.of("b"), cache.getNamespaceParents("a"));
        assertEquals(List.of(), cache.getNamespaceParents("self"));
    }
}
