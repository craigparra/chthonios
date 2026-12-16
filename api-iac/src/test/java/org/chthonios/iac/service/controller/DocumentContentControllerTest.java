package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.document.DocumentStore;
import org.chthonios.iac.service.document.DocumentWriter;
import org.chthonios.iac.service.document.FileStore;
import org.chthonios.iac.service.document.MinioStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DocumentContentController}, with the document controllers it wraps, a real writer and file
 * store, and a mock repository. Replaced content is kept for an hour, so it is always still there.
 */
class DocumentContentControllerTest {

    private static final String TEXT = "text/plain";

    @TempDir
    Path dir;

    org.chthonios.iac.model.core.DocumentStore file;
    DocumentStore documents;
    DocumentWriter writer;
    ResourceController controller;

    /** The documents the repository holds, by namespace and name. Like the database, it ignores case. */
    final Map<String, Document> stored = new HashMap<>();
    /** The content ID of each save, in order. */
    final List<String> savedContentIds = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        file = new org.chthonios.iac.model.core.DocumentStore("file");
        file.setType("file");
        file.setMatchPattern("stored");
        file.setFolder(dir.toString());
        file.setMaxSize(1000);
        var inline = new org.chthonios.iac.model.core.DocumentStore("default");
        inline.setType("crdb");
        inline.setMaxSize(1000);
        var registry = new ResourceRegistry(new ObjectMapper(), Map.of("iac.chthonios.org/v1", "model.core"));
        documents = new DocumentStore(Map.of("file", file, "default", inline), mock(MinioStore.class), new FileStore(), registry);

        var repository = mock(ResourceRepository.class);
        when(repository.queryResource(anyString(), anyString(), anyString(), anyString())).thenAnswer(i -> {
            var document = stored.get(key(i.getArgument(2), i.getArgument(3)));
            if (document == null) throw new ResourceNotFoundException("none");
            return copy(document);
        });
        when(repository.storeUpdate(any())).thenCallRealMethod();
        when(repository.storeResource(any())).thenAnswer(i -> store(i.getArgument(0)));
        when(repository.storeResource(any(), anyBoolean())).thenAnswer(i -> store(i.getArgument(0)));

        writer = new DocumentWriter(documents, repository, Duration.ofHours(1));
        controller = new DocumentContentController(
                new DocumentController(
                        new StoreAndForwardController(new NoopController("iac.chthonios.org/v1", "Document"), repository),
                        writer),
                documents, writer, repository, registry);
    }

    @AfterEach
    void tearDown() {
        writer.destroy();
    }

    private static String key(String namespace, String name) {
        return (namespace + "/" + name).toLowerCase();
    }

    private Document store(Document document) {
        stored.put(key(document.getMetadata().getNamespace(), document.getMetadata().getName()), copy(document));
        savedContentIds.add(document.getSpec() == null ? null : document.getSpec().getContentId());
        return document;
    }

    private static Document copy(Document document) {
        var metadata = document.getMetadata();
        return new Document(new ResourceMetadata(metadata.getName(), metadata.getNamespace()), copy(document.getSpec()));
    }

    private static DocumentSpec copy(DocumentSpec spec) {
        if (spec == null) return null;
        var copy = new DocumentSpec(spec.getContentType(), spec.getEncoding(), spec.getStore(), spec.getPath(), spec.getSize(), spec.getData());
        copy.setContentId(spec.getContentId());
        copy.setSha256(spec.getSha256());
        return copy;
    }

    /** Saves a document as the resource service does, and forgets the saves before it. */
    private Object save(Document document) throws Exception {
        savedContentIds.clear();
        var exists = stored.containsKey(key(document.getMetadata().getNamespace(), document.getMetadata().getName()));
        return exists ? controller.updateResource(copy(document)) : controller.createResource(copy(document));
    }

    private Document upload(String name, String content) throws Exception {
        writer.write(new MockMultipartFile("document", name, TEXT, content.getBytes(StandardCharsets.UTF_8)),
                "stored", TEXT, "UTF-8", this::save);
        return stored(name.substring(name.lastIndexOf('/') + 1));
    }

    private void apply(String name, DocumentSpec spec) throws Exception {
        save(new Document(new ResourceMetadata(name, "stored"), spec));
    }

    private Document stored(String name) {
        return copy(stored.get(key("stored", name)));
    }

    private String content(String name) throws Exception {
        try (var in = documents.get(stored(name))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static DocumentSpec inline(String content) {
        return new DocumentSpec(TEXT, "UTF-8", "default", "", content.length(), content);
    }

    @Test
    void reappliedYamlKeepsTheContentInBothSaves() throws Exception {
        var uploaded = upload("folder/a.txt", "one").getSpec();
        var spec = new DocumentSpec();
        spec.setContentType("text/markdown");
        apply("a.txt", spec);

        assertEquals("one", content("a.txt"));
        var kept = stored("a.txt").getSpec();
        assertEquals("text/markdown", kept.getContentType());
        assertEquals("file", kept.getStore());
        assertEquals("folder/", kept.getPath());
        assertEquals(uploaded.getContentId(), kept.getContentId());
        assertEquals(uploaded.getSha256(), kept.getSha256());
        assertEquals(3, kept.getSize());
        assertEquals(List.of(uploaded.getContentId(), uploaded.getContentId()), savedContentIds);
    }

    @Test
    void reappliedYamlWithoutASpecKeepsTheContent() throws Exception {
        upload("folder/a.txt", "one");
        apply("a.txt", null);
        assertEquals("one", content("a.txt"));
    }

    @Test
    void anUntypedResourceKeepsTheContent() throws Exception {
        // Scripts and output transformers can give the resource service a plain resource of this kind.
        upload("a.txt", "one");
        controller.updateResource(new Resource("iac.chthonios.org/v1", "Document", new ResourceMetadata("a.txt", "stored"),
                Map.of("contentType", "text/markdown", "path", "folder/")));
        assertEquals("one", content("a.txt"));
        assertEquals("text/markdown", stored("a.txt").getSpec().getContentType());
    }

    @Test
    void yamlFromBeforeAReplacementKeepsTheCurrentContent() throws Exception {
        var one = upload("a.txt", "one");
        upload("a.txt", "two");
        assertTrue(documents.exists(one));
        save(one);
        assertEquals("two", content("a.txt"));
    }

    @Test
    void yamlWithTheLocationOfAnotherDocumentKeepsTheContent() throws Exception {
        upload("a.txt", "one");
        var other = upload("folder/b.txt", "two").getSpec();
        apply("a.txt", other);
        assertEquals("one", content("a.txt"));
        assertEquals("two", content("b.txt"));
    }

    @Test
    void yamlThatNamesAnInlineStoreButHoldsNoDataKeepsTheContent() throws Exception {
        upload("a.txt", "one");
        var spec = new DocumentSpec();
        spec.setStore("default");
        apply("a.txt", spec);
        assertEquals("one", content("a.txt"));
    }

    @Test
    void yamlInAnotherCaseKeepsTheContent() throws Exception {
        // The repository finds the same document, but its content is kept under the name it was uploaded with.
        upload("a.txt", "one");
        save(new Document(new ResourceMetadata("A.TXT", "Stored"), new DocumentSpec()));
        var metadata = stored("a.txt").getMetadata();
        assertEquals("stored/a.txt", metadata.getNamespace() + "/" + metadata.getName());
        assertEquals("one", content("a.txt"));
    }

    @Test
    void yamlKeepsTheContentOfADocumentFromBeforeContentIds() throws Exception {
        legacyDocument("a.txt", "one");
        var spec = new DocumentSpec();
        spec.setContentId("6f0e1f6c-7a0b-4b52-9c4e-0d6f3f6f8a11");
        spec.setSha256("not its hash");
        apply("a.txt", spec);
        assertEquals("one", content("a.txt"));
        assertNull(stored("a.txt").getSpec().getContentId());
        assertNull(stored("a.txt").getSpec().getSha256());
    }

    private void legacyDocument(String name, String content) throws IOException {
        var target = dir.resolve("stored/folder").resolve(name);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content);
        stored.put(key("stored", name), new Document(new ResourceMetadata(name, "stored"),
                new DocumentSpec(TEXT, null, "file", "folder/", content.length(), null)));
    }

    @Test
    void anUploadReplacesTheContent() throws Exception {
        var one = upload("a.txt", "one").getSpec();
        var two = upload("folder/A.txt", "two");
        assertEquals("two", content("a.txt"));
        assertEquals("A.txt", two.getMetadata().getName());
        assertEquals(List.of(two.getSpec().getContentId(), two.getSpec().getContentId()), savedContentIds);
        assertNotEquals(one.getContentId(), two.getSpec().getContentId());
    }

    @Test
    void anUploadCanReplaceAnExternalDocumentByAnInlineOne() throws Exception {
        upload("a.txt", "one");
        file.setMatchPattern("elsewhere");
        upload("a.txt", "two");
        assertEquals("two", content("a.txt"));
        assertEquals("default", stored("a.txt").getSpec().getStore());
        assertNull(stored("a.txt").getSpec().getContentId());

        // An empty upload has data too: none.
        file.setMatchPattern("stored");
        upload("a.txt", "three");
        file.setMatchPattern("elsewhere");
        upload("a.txt", "");
        assertEquals("", content("a.txt"));
    }

    @Test
    void anUploadCanReplaceAnInlineDocumentByAnExternalOne() throws Exception {
        file.setMatchPattern("elsewhere");
        upload("a.txt", "one");
        assertEquals("one", stored("a.txt").getSpec().getData());
        file.setMatchPattern("stored");
        upload("a.txt", "two");
        assertEquals("two", content("a.txt"));
        assertEquals("file", stored("a.txt").getSpec().getStore());
        assertNotNull(stored("a.txt").getSpec().getContentId());
    }

    @Test
    void yamlWithInlineContentReplacesAnExternalDocument() throws Exception {
        upload("a.txt", "one");
        apply("a.txt", inline("two"));
        assertEquals("two", content("a.txt"));
    }

    @Test
    void yamlWithInlineContentReplacesAnInlineDocument() throws Exception {
        file.setMatchPattern("elsewhere");
        upload("a.txt", "one");
        apply("a.txt", inline("two"));
        assertEquals("two", content("a.txt"));
    }

    @Test
    void yamlFromBeforeASwitchToInlineKeepsTheInlineContent() throws Exception {
        var external = upload("folder/a.txt", "one");
        file.setMatchPattern("elsewhere");
        var inline = upload("a.txt", "two").getSpec();
        save(external);
        assertEquals("two", content("a.txt"));
        var kept = stored("a.txt").getSpec();
        assertEquals("default", kept.getStore());
        assertEquals("", kept.getPath());
        assertNull(kept.getContentId());
        assertEquals(inline.getSha256(), kept.getSha256());
        assertEquals("UTF-8", kept.getEncoding());
    }

    @Test
    void yamlWithoutContentKeepsAnInlineDocument() throws Exception {
        file.setMatchPattern("elsewhere");
        upload("a.txt", "one");
        apply("a.txt", null);
        assertEquals("one", content("a.txt"));
        apply("a.txt", new DocumentSpec());
        assertEquals("one", content("a.txt"));
        assertEquals(TEXT, stored("a.txt").getSpec().getContentType());
    }

    @Test
    void yamlCannotChangeHowKeptInlineDataIsDecoded() throws Exception {
        apply("a.txt", new DocumentSpec(TEXT, "base64", "default", "", 3, "b25l"));
        var spec = new DocumentSpec();
        spec.setEncoding("UTF-8");
        apply("a.txt", spec);
        assertEquals("one", content("a.txt"));
    }

    @Test
    void yamlKeepsTheTypeAndEncodingItDoesNotGive() throws Exception {
        upload("a.txt", "one");
        stored.get(key("stored", "a.txt")).getSpec().setEncoding("UTF-8");
        apply("a.txt", null);
        assertEquals(TEXT, stored("a.txt").getSpec().getContentType());
        assertEquals("UTF-8", stored("a.txt").getSpec().getEncoding());
        apply("a.txt", new DocumentSpec("text/markdown", "base64", null, null, 0, null));
        assertEquals("text/markdown", stored("a.txt").getSpec().getContentType());
        assertEquals("base64", stored("a.txt").getSpec().getEncoding());
        assertEquals("one", content("a.txt"));
    }

    @Test
    void yamlCanSetTheContentOfADocumentWithoutAny() throws Exception {
        // In a namespace of the file store, and then of the inline store.
        for (var pattern : List.of("stored", "elsewhere")) {
            file.setMatchPattern(pattern);
            stored.clear();
            apply("a.txt", null);
            apply("a.txt", inline("one"));
            assertEquals("one", content("a.txt"));

            stored.clear();
            Files.createDirectories(dir.resolve("stored/folder"));
            Files.writeString(dir.resolve("stored/folder/a.txt"), "two");
            apply("a.txt", new DocumentSpec());
            apply("a.txt", new DocumentSpec(TEXT, null, "file", "folder/", 3, null));
            assertEquals("two", content("a.txt"));
        }
    }

    @Test
    void uploadedContentThatIsOutOfReachKeepsItsLocation() throws Exception {
        var uploaded = upload("a.txt", "one").getSpec();
        var bytes = dir.resolve("stored/a.txt.content-" + uploaded.getContentId());
        Files.delete(bytes);
        apply("a.txt", new DocumentSpec());
        Files.writeString(bytes, "one");
        assertEquals("one", content("a.txt"));
    }

    @Test
    void aLegacyDocumentThatIsOutOfReachKeepsItsLocation() throws Exception {
        legacyDocument("a.txt", "one");
        stored.get(key("stored", "a.txt")).getSpec().setEncoding("UTF-8");
        var away = dir.resolveSibling(dir.getFileName() + "-away");
        Files.move(dir, away);
        try {
            apply("a.txt", null);
            apply("a.txt", new DocumentSpec());
            save(new Document(new ResourceMetadata("A.TXT", "Stored"), new DocumentSpec()));
        } finally {
            Files.move(away, dir);
        }
        assertEquals("one", content("a.txt"));
        var kept = stored("a.txt");
        assertEquals("stored/a.txt", kept.getMetadata().getNamespace() + "/" + kept.getMetadata().getName());
        assertEquals("file", kept.getSpec().getStore());
        assertEquals("folder/", kept.getSpec().getPath());
        assertEquals(3, kept.getSpec().getSize());
        assertEquals(TEXT, kept.getSpec().getContentType());
        assertEquals("UTF-8", kept.getSpec().getEncoding());
    }

    @Test
    void yamlCanCorrectALocationThatHoldsNothing() throws Exception {
        Files.createDirectories(dir.resolve("stored/folder"));
        Files.writeString(dir.resolve("stored/folder/a.txt"), "one");
        // Nothing is there, the path is invalid, and the path is invalid with a content ID.
        var missing = new DocumentSpec(TEXT, null, "file", "elsewhere/", 5, null);
        var invalid = new DocumentSpec(TEXT, null, "file", "../folder/", 5, null);
        var invalidWithId = copy(invalid);
        invalidWithId.setContentId("6f0e1f6c-7a0b-4b52-9c4e-0d6f3f6f8a11");
        for (var wrong : List.of(missing, invalid, invalidWithId)) {
            stored.clear();
            apply("a.txt", wrong);
            // An update of something else is still possible, and changes no location.
            apply("a.txt", new DocumentSpec("text/markdown", null, null, null, 0, null));
            assertEquals(wrong.getPath(), stored("a.txt").getSpec().getPath());
            assertEquals(5, stored("a.txt").getSpec().getSize());
            // The size was that of other content.
            apply("a.txt", new DocumentSpec(null, null, null, "folder/", 0, null));
            assertEquals("one", content("a.txt"));
            assertEquals(0, stored("a.txt").getSpec().getSize());
            assertEquals("text/markdown", stored("a.txt").getSpec().getContentType());
        }
    }

    @Test
    void theStoredSizeIsOnlyKeptWithTheStoredLocation() throws Exception {
        var wrong = new DocumentSpec(TEXT, null, "file", "elsewhere/", 5, null);
        var withId = new DocumentSpec();
        withId.setContentId("6f0e1f6c-7a0b-4b52-9c4e-0d6f3f6f8a11");
        var sizes = new HashMap<DocumentSpec, Long>();
        sizes.put(new DocumentSpec(null, null, "file", "elsewhere/", 0, null), 5L);
        sizes.put(new DocumentSpec(null, null, "other", null, 0, null), 0L);
        sizes.put(new DocumentSpec(null, null, null, "", 0, null), 0L);
        sizes.put(new DocumentSpec(null, null, null, "", 7, null), 7L);
        sizes.put(withId, 0L);
        for (var entry : sizes.entrySet()) {
            stored.clear();
            apply("a.txt", wrong);
            apply("a.txt", entry.getKey());
            assertEquals(entry.getValue(), stored("a.txt").getSpec().getSize(), entry.getKey().toString());
        }
    }

    @Test
    void aDocumentDeletedSinceItWasFoundIsNotUpdated() {
        // The resource service then creates it instead, which is authorised as a create.
        assertThrows(ResourceNotFoundException.class, () -> controller.updateResource(
                new Document(new ResourceMetadata("a.txt", "stored"), new DocumentSpec())));
        assertTrue(stored.isEmpty());
    }
}
