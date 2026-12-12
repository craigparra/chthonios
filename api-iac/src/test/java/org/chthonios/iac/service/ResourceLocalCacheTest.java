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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The namespace ancestry that {@link ResourceAuthenticator} uses to apply role bindings hierarchically.
 */
class ResourceLocalCacheTest {

    private final List<Namespace> stored = new ArrayList<>();
    private ResourceRepository repository;
    private ResourceLocalCache cache;

    @BeforeEach
    void setUp() throws Exception {
        repository = mock(ResourceRepository.class);
        when(repository.queryKindredResources(Namespace.class)).thenAnswer(i -> new ArrayList<>(stored));
        cache = new ResourceLocalCache(repository);
    }

    private static Namespace namespace(String name, String parent) {
        var metadata = new GlobalMetadata();
        metadata.setName(name);
        Map<String, Object> annotations = new HashMap<>();
        if (parent != null) annotations.put(Resource.Annotations.PARENT, "iac.chthonios.org/v1/default/Namespace/" + parent);
        metadata.setAnnotations(annotations);
        var namespace = new Namespace(metadata);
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

    /** Stores a namespace and tells the cache, as the service does. */
    private void store(Namespace namespace) {
        stored.removeIf(n -> n.getMetadata().getName().equals(namespace.getMetadata().getName()));
        stored.add(namespace);
        cache.onChange(namespace, "update");
    }

    @Test
    void storingANamespace_acceptsAGrandchild() throws Exception {
        store(namespace("a", null));
        store(namespace("a-b", "a"));
        store(namespace("a-b-c", "a-b"));

        assertEquals(List.of("a-b", "a"), cache.getNamespaceParents("a-b-c"));
    }

    @Test
    void storingANamespace_onAnUnloadedCacheKeepsTheStoredNamespaces() throws Exception {
        stored.add(namespace("a", null));
        stored.add(namespace("a-b", "a"));
        stored.add(namespace("x-y", "x"));

        store(namespace("a-b-c", "a-b"));

        assertEquals(List.of("a-b", "a"), cache.getNamespaceParents("a-b-c"));
        assertEquals(List.of("x"), cache.getNamespaceParents("x-y"));
    }

    @Test
    void changingALinkChangesTheAncestorsOfItsDescendants() throws Exception {
        store(namespace("a", null));
        store(namespace("a-b", null));
        store(namespace("a-b-c", "a-b"));
        assertEquals(List.of("a-b"), cache.getNamespaceParents("a-b-c"));

        store(namespace("a-b", "a"));
        assertEquals(List.of("a-b", "a"), cache.getNamespaceParents("a-b-c"));

        stored.removeIf(n -> n.getMetadata().getName().equals("a-b"));
        cache.onChange(namespace("a-b", "a"), "delete");
        assertEquals(List.of("a-b"), cache.getNamespaceParents("a-b-c"));
    }

    @Test
    void storingANamespaceWithoutAParent_doesNotLoadThemAgain() throws Exception {
        store(namespace("a", null));
        store(namespace("a-b", "a"));
        cache.getNamespaceParents("a-b");

        store(namespace("unrelated", null));
        cache.getNamespaceParents("a-b");

        verify(repository, times(1)).queryKindredResources(Namespace.class);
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
