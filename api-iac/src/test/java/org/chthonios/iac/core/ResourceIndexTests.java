package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.bus.ResourceIndexRoutes;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceIndexPolicy;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.operator.ResourceLogOperator;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.apache.camel.ProducerTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
public class ResourceIndexTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceLogOperator resourceLogOperator;
    private final ResourceRegistry resourceRegistry;
    private final ResourceIndexRoutes resourceIndexRoutes;

    public ResourceIndexTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory, @Autowired MockMvc mvc,
                              @Autowired ResourceLogOperator resourceLogOperator,
                              @Autowired ResourceRegistry resourceRegistry,
                              @Autowired ResourceIndexRoutes resourceIndexRoutes) {
        super(objectMapper, yamlFactory);
        this.mvc = mvc;
        this.resourceLogOperator = resourceLogOperator;
        this.resourceRegistry = resourceRegistry;
        this.resourceIndexRoutes = resourceIndexRoutes;
    }

    @Autowired
    ProducerTemplate template;
//    @Test
    public void dothefile() throws Exception {
        var e = template.request("direct:fileread", exchange -> {
            //
        });
    }


    private static final String API_VERSION = "reindex.test/v1";
    private static final String IAC = "iac.chthonios.org/v1";

    @Autowired
    DatabaseResourceRepository repository;
    @Autowired
    ResourceLocalCache resourceLocalCache;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAC)
    JdbcTemplate jdbcTemplate;

    private void apply(String yaml) throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(yaml)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    private void delete(String name) throws Exception {
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/reindex/Gadget/" + name)
                        .param("apiVersion", API_VERSION)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    private void upload(String namespace, String name, byte[] content) throws Exception {
        mvc.perform(MockMvcRequestBuilders.multipart("/documents/" + namespace)
                        .file(new MockMultipartFile("document", name, "text/plain", content))
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    /** An index policy for Gadget that keeps the colour in the given column. */
    private static String policy(String column) {
        return """
                apiVersion: iac.chthonios.org/v1
                kind: ResourceIndexPolicy
                metadata:
                  name: reindex-test-v1-Gadget
                spec:
                  apiVersion: reindex.test/v1
                  items:
                    - name: colour
                      column: %s
                      expression:
                        lang: groovy
                        expression: "body?.spec?.colour"
                """.formatted(column);
    }

    private static String gadget(String name, String colour) {
        return """
                apiVersion: reindex.test/v1
                kind: Gadget
                metadata:
                  namespace: reindex
                  name: %s
                  labels:
                    shade: %s
                  annotations:
                    reindex.test/note: %s
                spec:
                  colour: %s
                """.formatted(name, colour, colour, colour);
    }

    /** Returns a resource's row as the indexer's query streams it. */
    private Map<String, Object> row(String apiVersion, String kind, String namespace, String name) {
        return jdbcTemplate.queryForMap("select * from resources where api_version = ? and kind = ? and namespace = ? and name = ?",
                apiVersion, kind, namespace, name);
    }

    private Map<String, Object> gadgetRow(String name) {
        return row(API_VERSION, "gadget", "reindex", name);
    }

    @SuppressWarnings("unchecked")
    private static String indexedColour(Resource resource) {
        return ((Map<String, Object>) Resource.Annotations.get(resource, Resource.Annotations.INDEXES)).get("colour").toString();
    }

    @BeforeEach
    public void applyGadgetDefinition() throws Exception {
        apply("""
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata:
                  name: reindex-test-v1-Gadget
                spec:
                  apiVersion: 'reindex.test/v1'
                  kind: Gadget
                  verbs: ['create', 'update', 'delete', 'get', 'list']
                ---
                """ + policy("s0"));
    }

    @Test
    public void reIndexingAnOldRowKeepsTheNewerChange() throws Exception {
        apply(gadget("updated", "red"));
        var old = gadgetRow("updated");
        apply(gadget("updated", "blue"));
        var revision = gadgetRow("updated").get("revision");
        assertNotEquals(old.get("revision"), revision);

        repository.reIndex(old);

        var row = gadgetRow("updated");
        var stored = repository.mapRowToResource(row);
        assertEquals(Map.of("colour", "blue"), stored.getSpec());
        assertEquals("blue", stored.getMetadata().getLabels().get("shade"));
        assertEquals("blue", stored.getMetadata().getAnnotations().get("reindex.test/note"));
        assertEquals(revision.toString(), Resource.Annotations.getString(stored, Resource.Annotations.REVISION));
        assertEquals(revision, row.get("revision"));
        assertEquals("blue", row.get("s0"));
        assertEquals("blue", indexedColour(stored));
    }

    /** An update is saved twice, and only the second save changes the revision. */
    @Test
    public void reIndexingAnOldRowKeepsAChangeWithTheSameRevision() throws Exception {
        apply(gadget("half-updated", "red"));
        var old = gadgetRow("half-updated");
        var update = repository.mapRowToResource(old);
        update.setSpec(Map.of("colour", "blue"));
        repository.storeResource(update);
        assertEquals(old.get("revision"), gadgetRow("half-updated").get("revision"));

        repository.reIndex(old);

        var row = gadgetRow("half-updated");
        assertEquals(Map.of("colour", "blue"), repository.mapRowToResource(row).getSpec());
        assertEquals("blue", row.get("s0"));
    }

    /** A move changes the namespace and name in a statement of its own, before anything else. */
    @Test
    public void reIndexingAnOldRowKeepsAMove() throws Exception {
        apply(gadget("before-move", "red"));
        var old = gadgetRow("before-move");
        var caller = ThreadLocalState.headers.get();
        try {
            ThreadLocalState.headers.set(new java.util.HashMap<>(Map.of(IAM_PASSPHRASE, "changeit")));
            repository.moveResource(API_VERSION, "reindex", "Gadget", "before-move", "reindex", "After-Move");
        } finally {
            ThreadLocalState.headers.set(caller);
        }
        try {
            repository.reIndex(old);

            var row = gadgetRow("after-move");
            assertEquals(old.get("id"), row.get("id"));
            assertEquals("After-Move", row.get("name_val"));
        } finally {
            jdbcTemplate.update("delete from resources where id = ?", old.get("id"));
        }
    }

    @Test
    public void reIndexingAnOldDocumentRowKeepsTheNewContent() throws Exception {
        upload("test-store", "reindexed.txt", "one".getBytes(StandardCharsets.UTF_8));
        var old = row(IAC, "document", "test-store", "reindexed.txt");
        var replaced = (DocumentSpec) repository.mapRowToResource(old).getSpec();
        var replacedFile = Path.of("./build/test-store/test-store/reindexed.txt.content-" + replaced.getContentId());
        assertTrue(Files.exists(replacedFile));
        upload("test-store", "reindexed.txt", "two".getBytes(StandardCharsets.UTF_8));
        var current = (DocumentSpec) repository.mapRowToResource(row(IAC, "document", "test-store", "reindexed.txt")).getSpec();
        assertNotEquals(replaced.getContentId(), current.getContentId());

        // The replaced content is deleted by the writer's own thread, so wait for it.
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (Files.exists(replacedFile) && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertFalse(Files.exists(replacedFile), "the replaced content is removed");

        repository.reIndex(old);

        var stored = (DocumentSpec) repository.mapRowToResource(row(IAC, "document", "test-store", "reindexed.txt")).getSpec();
        assertEquals(current.getContentId(), stored.getContentId());
        mvc.perform(MockMvcRequestBuilders.get("/documents/test-store/reindexed.txt")
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk())
                .andExpect(content().string("two"));
    }

    @Test
    public void reIndexingAnUnchangedRowUsesTheCurrentPolicy() throws Exception {
        apply(gadget("unchanged", "red"));
        var before = gadgetRow("unchanged");
        assertEquals("red", before.get("s0"));
        assertNull(before.get("s1"));

        // Stored directly, as the API would also start a re-index on another thread.
        var changed = new ObjectMapper(yamlFactory).readValue(policy("s1")
                .replace("name: colour", "name: paint").replace("?.colour", "?.colour?.toUpperCase()"), ResourceIndexPolicy.class);
        repository.storeResource(changed, false);
        resourceLocalCache.onChange(changed, "update");

        repository.reIndex(before);

        var row = gadgetRow("unchanged");
        assertEquals("RED", row.get("s1"));
        var stored = repository.mapRowToResource(row);
        assertEquals(Map.of("paint", "RED"), Resource.Annotations.get(stored, Resource.Annotations.INDEXES));
        assertEquals(before.get("revision"), row.get("revision"));
        assertEquals(Map.of("colour", "red"), stored.getSpec());
    }

    /** H2 limits a binary value to 1 MB, but not a BLOB, so a large spec must still compare equal to itself. */
    @Test
    public void reIndexingALargeUnchangedRowRefreshesItsColumns() throws Exception {
        upload("test-docs", "reindexed-large.txt", new byte[1_500_000]);
        var id = row(IAC, "document", "test-docs", "reindexed-large.txt").get("id");
        jdbcTemplate.update("update resources set revision = null where id = ?", id);

        repository.reIndex(row(IAC, "document", "test-docs", "reindexed-large.txt"));

        assertEquals(1L, row(IAC, "document", "test-docs", "reindexed-large.txt").get("revision"));
    }

    @Test
    public void reIndexingADeletedRowIsSkipped() throws Exception {
        apply(gadget("deleted", "red"));
        var old = gadgetRow("deleted");
        delete("deleted");

        repository.reIndex(old);

        assertTrue(jdbcTemplate.queryForList("select id from resources where id = ?", old.get("id")).isEmpty());
        assertEquals(List.of(), jdbcTemplate.queryForList("select id from resources where api_version = ? and name = ?", API_VERSION, "deleted"));
    }

}
