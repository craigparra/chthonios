package org.chthonios.iac.service;

import com.networknt.schema.JsonSchema;
import org.chthonios.iac.model.core.CustomResourceDefinition;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceSchema;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.chthonios.iac.model.rbac.RoleBindingSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * How {@link ResourceLocalCache} follows changes: what a reader sees after, during and across a change.
 */
class ResourceLocalCacheChangeTest {

    private final ObjectMapper yaml = new YAMLMapper();
    private final List<CustomResourceDefinition> storedCrds = new ArrayList<>();
    private ResourceRepository repository;
    private ResourceLocalCache cache;

    @BeforeEach
    void setUp() throws Exception {
        repository = mock(ResourceRepository.class);
        when(repository.queryKindredResources(CustomResourceDefinition.class)).thenAnswer(i -> new ArrayList<>(storedCrds));
        cache = new ResourceLocalCache(repository);
    }

    private CustomResourceDefinition crd(String kind) {
        return yaml.readValue("""
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata: {name: test-v1-%1$s}
                spec: {apiVersion: cache.test/v1, kind: %1$s, verbs: [create, get]}
                """.formatted(kind), CustomResourceDefinition.class);
    }

    private static List<String> kinds(List<CustomResourceDefinition> crds) {
        return crds.stream().map(crd -> crd.getSpec().getKind()).toList();
    }

    private Role role(String name, String kind) {
        return yaml.readValue("""
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata: {name: %s}
                spec: {rules: [{apiGroups: [cache.test], resources: [%s], verbs: [get]}]}
                """.formatted(name, kind), Role.class);
    }

    private String binding(String name, String role) {
        return """
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata: {name: %s}
                spec:
                  subjects: [{kind: User, name: bob, apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: %s, apiGroup: rbac.chthonios.org}
                """.formatted(name, role);
    }

    @Test
    void aSchemaIsCompiledOnceForEachLoadOfTheSchemas() throws Exception {
        var stored = yaml.readValue("""
                apiVersion: iac.chthonios.org/v1
                kind: ResourceSchema
                metadata: {name: compiled}
                spec: {schema: {type: string}}
                """, ResourceSchema.class);
        when(repository.queryKindredResources(ResourceSchema.class)).thenAnswer(i -> List.of(stored));
        var compilations = new AtomicInteger();
        var schema = "{\"type\":\"string\"}";
        Callable<JsonSchema> read = () -> cache.getCompiledSchema(schema, schemas -> text -> {
            compilations.incrementAndGet();
            return mock(JsonSchema.class);
        });

        var first = read.call();
        assertSame(first, read.call());
        assertEquals(1, compilations.get());

        cache.onChange(stored, "update");
        assertNotSame(first, read.call());
        assertEquals(2, compilations.get());
    }

    @Test
    void aReadAfterAChangeSeesIt() throws Exception {
        storedCrds.add(crd("First"));
        assertEquals(List.of("First"), kinds(cache.getCustomResourceDefinitions()));

        storedCrds.add(crd("Second"));
        cache.onChange(storedCrds.getLast(), "create");

        assertEquals(List.of("First", "Second"), kinds(cache.getCustomResourceDefinitions()));
    }

    @Test
    void aLoadOvertakenByAChangeIsNotKept() throws Exception {
        storedCrds.add(crd("First"));
        var overtaken = new AtomicBoolean();
        when(repository.queryKindredResources(CustomResourceDefinition.class)).thenAnswer(i -> {
            var rows = new ArrayList<>(storedCrds);
            if (overtaken.compareAndSet(false, true)) {
                storedCrds.add(crd("Second"));
                cache.onChange(storedCrds.getLast(), "create");
            }
            return rows;
        });

        cache.getCustomResourceDefinitions();

        assertEquals(List.of("First", "Second"), kinds(cache.getCustomResourceDefinitions()));
    }

    @Test
    void aListAlreadyReadIsUnaffectedByAChange() throws Exception {
        storedCrds.add(crd("First"));
        var read = cache.getCustomResourceDefinitions();

        cache.onChange(storedCrds.getFirst(), "delete");
        cache.clear();

        assertEquals(List.of("First"), kinds(read));
    }

    @Test
    void aReaderNeverSeesRoleBindingsPartlyLoaded() throws Exception {
        var seen = new AtomicReference<Integer>();
        var first = yaml.readValue(binding("first", "reader"), RoleBinding.class);
        var template = yaml.readValue(binding("second", "reader"), RoleBinding.class);
        // Reads from another thread at the moment the load reaches the second binding.
        var second = new RoleBinding() {
            private final AtomicBoolean reading = new AtomicBoolean();

            @Override
            public RoleBindingSpec getSpec() {
                if (reading.compareAndSet(false, true)) {
                    try {
                        seen.set(CompletableFuture.supplyAsync(() -> {
                            try {
                                return cache.getRoleBindingsForKind("cache.test/v1", "Widget").size();
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        }).get(5, TimeUnit.SECONDS));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }
                return template.getSpec();
            }
        };
        second.setApiVersion(template.getApiVersion());
        second.setKind(template.getKind());
        second.setMetadata(template.getMetadata());
        when(repository.queryKindredResources(Role.class)).thenReturn(List.of(role("reader", "Widget")));
        when(repository.queryKindredResources(RoleBinding.class)).thenReturn(List.of(first, second));

        cache.getRoleBindingsForKind("cache.test/v1", "Widget");

        assertEquals(2, seen.get());
    }

    @Test
    void aRoleChangeReachesTheBindingsOfItsKinds() throws Exception {
        var bound = yaml.readValue(binding("first", "reader"), RoleBinding.class);
        when(repository.queryKindredResources(RoleBinding.class)).thenReturn(List.of(bound));
        when(repository.queryKindredResources(Role.class)).thenReturn(List.of(role("reader", "Widget")));
        assertEquals(0, cache.getRoleBindingsForKind("cache.test/v1", "Gadget").size());

        Resource changed = role("reader", "Gadget");
        when(repository.queryKindredResources(Role.class)).thenReturn(List.of((Role) changed));
        cache.onChange(changed, "update");

        assertEquals(1, cache.getRoleBindingsForKind("cache.test/v1", "Gadget").size());
        assertEquals(0, cache.getRoleBindingsForKind("cache.test/v1", "Widget").size());
    }

    @Test
    void aBindingWhoseRoleIsMissingDoesNotHideTheOthers() throws Exception {
        when(repository.queryKindredResources(Role.class)).thenReturn(List.of(role("reader", "Widget")));
        when(repository.queryKindredResources(RoleBinding.class)).thenReturn(List.of(
                yaml.readValue(binding("dangling", "gone"), RoleBinding.class),
                yaml.readValue(binding("good", "reader"), RoleBinding.class)));

        assertEquals(1, cache.getRoleBindingsForKind("cache.test/v1", "Widget").size());
    }
}
