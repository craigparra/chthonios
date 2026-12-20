package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceSchemaValidator;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** How often an operation loads the schemas and kinds that every write needs, and which of them it sees. */
class OperationReuseTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final ScopeWriterTest w = new ScopeWriterTest();
    DatabaseResourceRepository reads;
    ResourceLocalCache cache;

    ScopeDatabase setup(String engine) throws Exception {
        var db = w.setup(engine);
        reads = spy(w.repository);
        cache = w.cache;
        ReflectionTestUtils.setField(cache, "resourceRepository", reads);
        return db;
    }

    @AfterEach void clear() { w.clear(); }

    private void loads(int times, Class<? extends Resource> type) throws Exception {
        verify(reads, times(times)).queryKindredResources(type);
    }

    private Resource schema(String name, String type) {
        return w.f.mapper.convertValue(Map.of("apiVersion", ScopeWriterTest.API, "kind", "ResourceSchema",
                "metadata", Map.of("name", name),
                "spec", Map.of("schema", Map.of("$id", "https://reuse.test/" + name, "type", type))), ResourceSchema.class);
    }

    private Resource kind(String kind) {
        return w.f.mapper.convertValue(Map.of("apiVersion", ScopeWriterTest.API, "kind", "CustomResourceDefinition",
                "metadata", Map.of("name", "reuse-test-v1-" + kind.toLowerCase(Locale.ROOT)),
                "spec", Map.of("apiVersion", "reuse.test/v1", "kind", kind, "verbs", List.of("create", "get"))),
                CustomResourceDefinition.class);
    }

    private Resource aliases(String name, String alias, String kind) {
        return w.f.mapper.convertValue(Map.of("apiVersion", ScopeWriterTest.API, "kind", "Aliases",
                "metadata", Map.of("name", name),
                "spec", Map.of("apiVersion", "reuse.test/v1", "kind", kind, "names", List.of(alias))), Aliases.class);
    }

    private List<String> schemas() throws Exception {
        return cache.getResourceSchemas().stream().map(s -> s.getMetadata().getName()).sorted().toList();
    }

    @ParameterizedTest @MethodSource("engines")
    void anOperationLoadsSchemasAndKindsOnce(String engine) throws Exception {
        try (var db = setup(engine)) {
            w.repository.storeResource(schema("first", "string"));
            w.repository.storeResource(kind("Widget"));
            w.f.run(() -> {
                for (int i = 0; i < 5; i++) {
                    assertEquals(List.of("first"), schemas());
                    assertNotNull(cache.getCustomResourceDefinition("reuse.test/v1", "Widget"));
                    w.repository.storeResource(w.item("item-" + i));
                }
                return null;
            });
            loads(1, ResourceSchema.class);
            loads(1, CustomResourceDefinition.class);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void anOperationSeesItsOwnChangesAndTheNextOneLoadsThem(String engine) throws Exception {
        try (var db = setup(engine)) {
            w.repository.storeResource(schema("first", "string"));
            w.f.run(() -> {
                assertEquals(List.of("first"), schemas());
                assertTrue(cache.getCustomResourceDefinitions().isEmpty());
                w.repository.storeResource(schema("second", "string"));
                assertEquals(List.of("first", "second"), schemas());
                w.repository.storeResource(kind("Widget"));
                assertNotNull(cache.getCustomResourceDefinition("reuse.test/v1", "Widget"));
                w.repository.deleteResource(ScopeWriterTest.API, "ResourceSchema", null, "first");
                assertEquals(List.of("second"), schemas());
                return null;
            });
            clearInvocations(reads);
            w.f.run(() -> { assertEquals(List.of("second"), schemas()); return null; });
            loads(1, ResourceSchema.class);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void anOperationLoadsAliasesOnceUntilItChangesOne(String engine) throws Exception {
        try (var db = setup(engine)) {
            w.repository.storeResource(aliases("widgets", "wd", "Widget"));
            clearInvocations(reads);
            assertThrows(Exception.class, () -> w.f.run(() -> {
                for (int i = 0; i < 5; i++) assertEquals("reuse.test/v1/Widget", cache.getAliases().get("wd"));
                loads(1, Aliases.class);
                w.repository.storeResource(aliases("gadgets", "gd", "Gadget"));
                assertEquals("reuse.test/v1/Gadget", cache.getAliases().get("gd"));
                loads(2, Aliases.class);
                throw new Exception("abort");
            }));
            assertNull(cache.getAliases().get("gd"));
            assertEquals("reuse.test/v1/Widget", cache.getAliases().get("wd"));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void uncommittedSchemasAndKindsStayInsideTheOperation(String engine) throws Exception {
        try (var db = setup(engine)) {
            w.repository.storeResource(schema("first", "string"));
            assertThrows(Exception.class, () -> w.f.run(() -> {
                w.repository.storeResource(schema("second", "string"));
                w.repository.storeResource(kind("Widget"));
                assertEquals(List.of("first", "second"), schemas());
                assertNotNull(cache.getCustomResourceDefinition("reuse.test/v1", "Widget"));
                for (var held : List.of("resourceSchemas", "customResourceDefinitions"))
                    assertNull(ReflectionTestUtils.invokeMethod(ReflectionTestUtils.getField(cache, held), "loaded"));
                throw new Exception("abort");
            }));
            assertEquals(List.of("first"), schemas());
            assertNull(cache.getCustomResourceDefinition("reuse.test/v1", "Widget"));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void anOperationStillLoadsPermissionsOnEveryRead(String engine) throws Exception {
        try (var db = setup(engine)) {
            w.f.run(() -> { cache.getRole("any"); cache.getRole("any"); return null; });
            loads(2, Role.class);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void validationFollowsAChangeToAReferencedSchema(String engine) throws Exception {
        try (var db = setup(engine)) {
            var validator = new ResourceSchemaValidator(w.f.mapper, cache);
            var reference = "{\"$ref\":\"https://reuse.test/first\"}";
            w.repository.storeResource(schema("first", "string"));
            w.f.run(() -> {
                validator.validate("\"text\"", reference);
                validator.validate("\"text\"", reference);
                loads(1, ResourceSchema.class);
                w.repository.storeResource(schema("first", "integer"));
                validator.validate("1", reference);
                assertThrows(Exception.class, () -> validator.validate("\"text\"", reference));
                return null;
            });
            validator.validate("2", reference);
            assertThrows(Exception.class, () -> validator.validate("\"text\"", reference));
        }
    }

    private void readAll() throws Exception {
        w.f.run(() -> {
            schemas();
            cache.getCustomResourceDefinitions();
            cache.getAliases();
            return null;
        });
    }

    private void seed() throws Exception {
        w.repository.storeResource(schema("first", "string"));
        w.repository.storeResource(kind("Widget"));
        w.repository.storeResource(aliases("widgets", "wd", "Widget"));
        clearInvocations(reads);
    }

    @ParameterizedTest @MethodSource("engines")
    void operationsShareListsThatHaveNotChanged(String engine) throws Exception {
        try (var db = setup(engine)) {
            seed();
            for (int i = 0; i < 4; i++) {
                readAll();
                w.repository.storeResource(w.item("item-" + i));
            }
            loads(1, ResourceSchema.class);
            loads(1, CustomResourceDefinition.class);
            loads(1, Aliases.class);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void aChangeLoadsOnlyTheListItChanged(String engine) throws Exception {
        try (var db = setup(engine)) {
            seed();
            readAll();
            w.repository.storeResource(schema("second", "string"));
            readAll();
            loads(2, ResourceSchema.class);
            loads(1, CustomResourceDefinition.class);
            loads(1, Aliases.class);
            w.repository.storeResource(kind("Gadget"));
            readAll();
            loads(2, ResourceSchema.class);
            loads(2, CustomResourceDefinition.class);
            loads(1, Aliases.class);
            w.repository.storeResource(aliases("gadgets", "gd", "Gadget"));
            readAll();
            loads(2, Aliases.class);
            assertEquals(List.of("first", "second"), schemas());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void aRolledBackChangeIsNeverShared(String engine) throws Exception {
        try (var db = setup(engine)) {
            seed();
            assertThrows(Exception.class, () -> w.f.run(() -> {
                w.repository.storeResource(schema("undone", "string"));
                assertEquals(List.of("first", "undone"), schemas());
                throw new Exception("abort");
            }));
            w.f.run(() -> { assertEquals(List.of("first"), schemas()); return null; });
            // The next change takes the revision that the rolled-back one had.
            w.repository.storeResource(schema("second", "string"));
            w.f.run(() -> { assertEquals(List.of("first", "second"), schemas()); return null; });
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void anotherServersChangeIsSeenWithoutItsEvent(String engine) throws Exception {
        try (var db = setup(engine)) {
            seed();
            var other = new ResourceLocalCache(reads);
            w.f.run(() -> { assertEquals(1, other.getResourceSchemas().size()); return null; });
            w.repository.storeResource(schema("second", "string"));
            w.f.run(() -> { assertEquals(2, other.getResourceSchemas().size()); return null; });
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void aChangeThatDoesNotRaiseTheRevisionIsSeenAfterItsEvent(String engine) throws Exception {
        try (var db = setup(engine)) {
            seed();
            readAll();
            // As a server from before the revisions would leave it.
            db.jdbc.update("delete from resources where kind='resourceschema'");
            w.f.run(() -> { assertEquals(List.of("first"), schemas()); return null; });
            cache.onChange(schema("first", "string"), "delete");
            w.f.run(() -> { assertEquals(List.of(), schemas()); return null; });
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void anOperationRaisesARevisionOnceAndOnlyForAChange(String engine) throws Exception {
        try (var db = setup(engine)) {
            seed();
            var before = revisions(db);
            w.f.run(() -> {
                w.repository.storeResource(schema("second", "string"));
                w.repository.storeResource(schema("third", "string"));
                w.repository.storeResource(w.item("item"));
                return null;
            });
            before.merge("schemas", 1L, Long::sum);
            assertEquals(before, revisions(db));
        }
    }

    private static Map<String, Long> revisions(ScopeDatabase db) {
        var revisions = new TreeMap<String, Long>();
        db.jdbc.query("select list, revision from type_revision", row -> { revisions.put(row.getString(1), row.getLong(2)); });
        return revisions;
    }
}
