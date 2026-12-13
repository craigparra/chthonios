package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.conf.Components.IAC_RESOURCE_SERVICE;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
public class DocumentTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceService resourceService;
    private final ResourceRegistry resourceRegistry;

    public DocumentTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory, @Autowired MockMvc mvc,
                         @Autowired @Qualifier(IAC_RESOURCE_SERVICE) ResourceService resourceService,
                         @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory);
        this.mvc = mvc;
        this.resourceService = resourceService;
        this.resourceRegistry = resourceRegistry;
    }

    @Test
    public void simpleApplyDocumentSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Document
                metadata:
                  namespace: test-docs
                  name: hw.text
                spec:
                  encoding: 'UTF-8'
                  contentType: 'text/plain'
                  size: 11
                  data: 'Hello world'
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

    }

    @Test
    public void simpleUploadDocumentSucceeds() throws Exception {
        MockMultipartFile mpf = new MockMultipartFile(
                "document",         // Name of the request parameter in the controller (@RequestParam("file"))
                "testfile.txt",       // Original filename
                "text/plain",         // Content type
                "test content".getBytes() // File content as bytes
        );

        mvc.perform(MockMvcRequestBuilders.multipart("/documents/test-docs")
                        .file(mpf)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

    }

    @Test
    public void simpleUploadToStoreSucceeds() throws Exception {
        MockMultipartFile mpf = new MockMultipartFile(
                "document",     // Name of the request parameter in the controller (@RequestParam("file"))
                "testfile.txt",       // Original filename
                "text/plain",         // Content type
                "test content".getBytes() // File content as bytes
        );

        mvc.perform(MockMvcRequestBuilders.multipart("/documents/test-store")
                        .file(mpf)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

    }


    @Test
    public void deleteUploadedDocumentSucceeds() throws Exception {
        uploadThenDelete("test-docs", "to-delete.txt");
    }

    @Test
    public void deleteUploadedDocumentInStoreSucceeds() throws Exception {
        uploadThenDelete("test-store", "to-delete-in-store.txt");
    }

    private void uploadThenDelete(String namespace, String name) throws Exception {
        MockMultipartFile mpf = new MockMultipartFile("document", name, "text/plain", "delete me".getBytes());
        mvc.perform(MockMvcRequestBuilders.multipart("/documents/" + namespace)
                        .file(mpf)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
        mvc.perform(MockMvcRequestBuilders.get("/documents/" + namespace + "/" + name)
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/" + namespace + "/Document/" + name)
                        .param("apiVersion", "iac.chthonios.org/v1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/" + namespace + "/Document/" + name)
                        .param("apiVersion", "iac.chthonios.org/v1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isNotFound());
    }

    @Test
    public void simpleUploadToStoreWithFolderSucceeds() throws Exception {
        MockMultipartFile mpf = new MockMultipartFile(
                "document",     // Name of the request parameter in the controller (@RequestParam("file"))
                "afolder/asubfolder/testfile2.txt",       // Original filename
                "text/plain",         // Content type
                "test content".getBytes() // File content as bytes
        );

        mvc.perform(MockMvcRequestBuilders.multipart("/documents/test-store")
                        .file(mpf)
                        .header("x-chth-iam-passphrase", "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

    }

    /** ~1.5 MB of HTML with multi-byte UTF-8 characters, so a byte-level round trip is meaningful. */
    private static byte[] largeHtml(int targetBytes) {
        var sb = new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\"><title>big</title></head><body>\n");
        int i = 0;
        while (sb.length() < targetBytes) {
            sb.append("<p id=\"p").append(i++).append("\">Café — naïve façade ✓ lorem ipsum dolor sit amet</p>\n");
        }
        sb.append("</body></html>\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void uploadGetDelete(String namespace, String name, byte[] content) throws Exception {
        var mpf = new MockMultipartFile("document", name, "text/html", content);
        mvc.perform(MockMvcRequestBuilders.multipart("/documents/" + namespace)
                        .file(mpf)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var body = mvc.perform(MockMvcRequestBuilders.get("/documents/" + namespace + "/" + name)
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andReturn().getResponse().getContentAsByteArray();
        assertArrayEquals(content, body, "downloaded document differs from upload");

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/" + namespace + "/Document/" + name)
                        .param("apiVersion", "iac.chthonios.org/v1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void largeInlineDocumentRoundTrips() throws Exception {
        // test-docs matches no store pattern, so this goes to the default store: base64 inline in the resource.
        var html = largeHtml(1_500_000);
        assertTrue(html.length > 1_500_000);
        uploadGetDelete("test-docs", "large-inline.html", html);
    }

    @Test
    public void largeDocumentInStoreWithoutMaxSizeRoundTrips() throws Exception {
        // The 'file' store sets no max.size, so it inherits the default store's limit (previously a hard-coded 50 KB).
        uploadGetDelete("test-store", "large-in-store.html", largeHtml(1_500_000));
    }

    @Test
    public void documentAtStoreMaxSizeSucceeds() throws Exception {
        mvc.perform(MockMvcRequestBuilders.multipart("/documents/tiny-store")
                        .file(new MockMultipartFile("document", "at-limit.txt", "text/plain", new byte[1024]))
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void documentOverStoreMaxSizeIsRejected() throws Exception {
        mvc.perform(MockMvcRequestBuilders.multipart("/documents/tiny-store")
                        .file(new MockMultipartFile("document", "over-limit.txt", "text/plain", new byte[1025]))
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isBadRequest());

        // Nothing should have been stored.
        mvc.perform(MockMvcRequestBuilders.get("/namespaces/tiny-store/Document/over-limit.txt")
                        .param("apiVersion", "iac.chthonios.org/v1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isNotFound());
    }

    private ResultActions upload(String namespace, String name, String content) throws Exception {
        return upload(namespace, name, content, IAM_PASSPHRASE, "changeit");
    }

    private ResultActions upload(String namespace, String name, String content, String credentialHeader, String credential) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.multipart("/documents/" + namespace)
                .file(new MockMultipartFile("document", name, "text/plain", content.getBytes(StandardCharsets.UTF_8)))
                .header(credentialHeader, credential)
                .accept("application/json"));
    }

    private void expectDownload(String namespace, String name, String content) throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/documents/" + namespace + "/" + name)
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk())
                .andExpect(content().string(content));
    }

    private void deleteRbac(String kind, String namespace, String name) throws Exception {
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/" + namespace + "/" + kind + "/" + name)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    private static Set<Path> filesUnder(String folder) throws Exception {
        try (var paths = Files.walk(Path.of(folder))) {
            return paths.filter(Files::isRegularFile).collect(Collectors.toSet());
        }
    }

    @Test
    public void refusedUploadLeavesTheDocument() throws Exception {
        upload("guarded-store", "keep.txt", "one").andExpect(status().isOk());
        var stored = filesUnder("./build/guarded-store");

        // Once a binding covers the namespace, only its subject may create or update documents there.
        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content("""
                                apiVersion: rbac.chthonios.org/v1
                                kind: Role
                                metadata:
                                  namespace: guarded-store
                                  name: document-writer
                                spec:
                                  rules:
                                    - apiGroups: ["iac.chthonios.org"]
                                      resources: ["Document"]
                                      verbs: ["create", "update"]
                                ---
                                apiVersion: rbac.chthonios.org/v1
                                kind: RoleBinding
                                metadata:
                                  namespace: guarded-store
                                  name: document-writer
                                spec:
                                  subjects:
                                    - kind: User
                                      name: someone-else
                                      apiGroup: rbac.chthonios.org
                                  roleRef:
                                    kind: Role
                                    name: document-writer
                                    apiGroup: rbac.chthonios.org
                                """)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
        try {
            // The passphrase may do anything, so the refused upload comes from an ordinary user.
            var bob = "Basic " + Base64.getEncoder().encodeToString("bob:bobspassword".getBytes(StandardCharsets.UTF_8));
            upload("guarded-store", "keep.txt", "two", "Authorization", bob).andExpect(status().is4xxClientError());
            expectDownload("guarded-store", "keep.txt", "one");
            assertEquals(stored, filesUnder("./build/guarded-store"));
        } finally {
            // The test context is shared, so the binding must not outlive this test.
            deleteRbac("rolebindings", "guarded-store", "document-writer");
            deleteRbac("roles", "guarded-store", "document-writer");
        }
    }

    @Test
    public void replacedDocumentDownloadsTheNewContent() throws Exception {
        var before = filesUnder("./build/test-store");
        upload("test-store", "replace.txt", "one").andExpect(status().isOk());
        var replaced = filesUnder("./build/test-store");
        replaced.removeAll(before);
        assertEquals(1, replaced.size());
        upload("test-store", "replace.txt", "two").andExpect(status().isOk());
        expectDownload("test-store", "replace.txt", "two");

        // The replaced content is deleted by the writer's own thread, so wait for it.
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (Files.exists(replaced.iterator().next()) && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertFalse(Files.exists(replaced.iterator().next()), "the replaced content is removed");
        expectDownload("test-store", "replace.txt", "two");
    }

    private ResultActions apply(String contentType, String content) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post("/resources")
                .content(content)
                .contentType(contentType)
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json"));
    }

    private String documentJson(String namespace, String name) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get("/namespaces/" + namespace + "/Document/" + name)
                        .param("apiVersion", "iac.chthonios.org/v1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    public void reappliedYamlKeepsTheStoredContent() throws Exception {
        upload("test-store", "again.txt", "one").andExpect(status().isOk());
        apply("application/yaml", """
                apiVersion: iac.chthonios.org/v1
                kind: Document
                metadata:
                  namespace: test-store
                  name: again.txt
                  labels:
                    reviewed: 'yes'
                spec:
                  contentType: text/plain
                """).andExpect(status().isOk());
        expectDownload("test-store", "again.txt", "one");
        assertEquals("yes", objectMapper.readTree(documentJson("test-store", "again.txt")).at("/metadata/labels/reviewed").asString());
    }

    private void expectContentAndTypeAfterApplying(String name, String spec, String type) throws Exception {
        upload("test-store", name, "one").andExpect(status().isOk());
        apply("application/yaml", """
                apiVersion: iac.chthonios.org/v1
                kind: Document
                metadata:
                  namespace: test-store
                  name: %s
                %s
                """.formatted(name, spec)).andExpect(status().isOk());
        mvc.perform(MockMvcRequestBuilders.get("/documents/test-store/" + name)
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(type))
                .andExpect(content().string("one"));
    }

    @Test
    public void yamlWithoutASpecKeepsTheContentAndItsType() throws Exception {
        expectContentAndTypeAfterApplying("no-spec.txt", "", "text/plain");
    }

    @Test
    public void yamlWithAnEmptySpecKeepsTheContentAndItsType() throws Exception {
        expectContentAndTypeAfterApplying("empty-spec.txt", "spec: {}", "text/plain");
    }

    @Test
    public void yamlWithAnotherContentTypeChangesOnlyTheType() throws Exception {
        expectContentAndTypeAfterApplying("other-type.txt", "spec: {contentType: text/markdown}", "text/markdown");
    }

    @Test
    public void yamlFromBeforeAReplacementKeepsTheCurrentContent() throws Exception {
        upload("test-store", "restored.txt", "one").andExpect(status().isOk());
        var saved = (ObjectNode) objectMapper.readTree(documentJson("test-store", "restored.txt"));
        upload("test-store", "restored.txt", "two").andExpect(status().isOk());

        // This profile keeps replaced content for 0s. Put it back, as it is there for a while with any other retention.
        var replaced = Path.of("./build/test-store/test-store/restored.txt.content-" + saved.at("/spec/contentId").asString());
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (Files.exists(replaced) && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertFalse(Files.exists(replaced), "the replaced content is removed");
        Files.writeString(replaced, "one");

        // With its old revision the document would be refused as out of date.
        ((ObjectNode) saved.get("metadata")).remove("annotations");
        apply("application/json", saved.toString()).andExpect(status().isOk());
        expectDownload("test-store", "restored.txt", "two");
    }

    private ResultActions applyDocument(String name, String spec) throws Exception {
        return apply("application/yaml", """
                apiVersion: iac.chthonios.org/v1
                kind: Document
                metadata:
                  namespace: test-store
                  name: %s
                spec: %s
                """.formatted(name, spec));
    }

    /** Expects a document not to read or delete the content of another one, but to be updated and deleted itself. */
    private void expectNoAccessToAnother(String name, String spec, String other) throws Exception {
        applyDocument(name, spec).andExpect(status().isOk());
        var download = mvc.perform(MockMvcRequestBuilders.get("/documents/test-store/" + name)
                        .header(IAM_PASSPHRASE, "changeit"))
                .andReturn().getResponse();
        assertNotEquals(200, download.getStatus());
        assertNotEquals("one", download.getContentAsString());
        applyDocument(name, "{contentType: text/markdown}").andExpect(status().isOk());
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-store/Document/" + name)
                        .param("apiVersion", "iac.chthonios.org/v1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
        mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-store/Document/" + name)
                        .param("apiVersion", "iac.chthonios.org/v1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isNotFound());
        expectDownload("test-store", other, "one");
    }

    @Test
    public void aPathCannotCompleteTheNameOfAnotherDocument() throws Exception {
        upload("test-store", "joined-ab.txt", "one").andExpect(status().isOk());
        var id = objectMapper.readTree(documentJson("test-store", "joined-ab.txt")).at("/spec/contentId").asString();
        expectNoAccessToAnother("b.txt", "{contentType: text/plain, size: 3, path: joined-a, contentId: " + id + "}", "joined-ab.txt");
    }

    @Test
    public void aNameCannotBeTheContentKeyOfAnotherDocument() throws Exception {
        upload("test-store", "key.txt", "one").andExpect(status().isOk());
        var id = objectMapper.readTree(documentJson("test-store", "key.txt")).at("/spec/contentId").asString();
        expectNoAccessToAnother("key.txt.content-" + id, "{contentType: text/plain, size: 3}", "key.txt");
    }

    /** Reads, updates and deletes a document whose content was stored before uploads had content IDs. */
    private void useOldDocument(String name, String file, String spec) throws Exception {
        var stored = Path.of("./build/test-store/test-store").resolve(file);
        Files.createDirectories(stored.getParent());
        Files.writeString(stored, "old");
        applyDocument(name, spec).andExpect(status().isOk());
        expectDownload("test-store", name, "old");
        applyDocument(name, "{contentType: text/markdown}").andExpect(status().isOk());
        expectDownload("test-store", name, "old");
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-store/Document/" + name)
                        .param("apiVersion", "iac.chthonios.org/v1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
        assertFalse(Files.exists(stored));
    }

    @Test
    public void anOldDocumentNamedWithAUuidStaysUsable() throws Exception {
        var name = "backup.0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11";
        useOldDocument(name, name, "{contentType: text/plain, size: 3, store: file, path: ''}");
    }

    @Test
    public void anOldDocumentWithAPathWithoutASeparatorStaysUsable() throws Exception {
        useOldDocument("old-b.txt", "old-a/old-b.txt", "{contentType: text/plain, size: 3, store: file, path: old-a}");
    }

    @Test
    public void aDocumentWithoutASizeDownloadsWithoutALength() throws Exception {
        var stored = Path.of("./build/test-store/test-store/sized/unsized.txt");
        Files.createDirectories(stored.getParent());
        Files.writeString(stored, "content");
        applyDocument("unsized.txt", "{contentType: text/plain, size: 3, path: nowhere/}").andExpect(status().isOk());
        applyDocument("unsized.txt", "{path: sized/}").andExpect(status().isOk());
        mvc.perform(MockMvcRequestBuilders.get("/documents/test-store/unsized.txt")
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Content-Length"))
                .andExpect(content().string("content"));
    }

    @Test
    public void missingBytesAreNotFound() throws Exception {
        upload("test-store", "missing-bytes.txt", "one").andExpect(status().isOk());
        // Only this name's files: other tests keep documents in the same folder.
        try (var paths = Files.walk(Path.of("./build/test-store"))) {
            for (var file : paths.filter(Files::isRegularFile)
                    .filter(f -> f.getFileName().toString().startsWith("missing-bytes.txt.content-")).toList()) {
                Files.delete(file);
            }
        }
        mvc.perform(MockMvcRequestBuilders.get("/documents/test-store/missing-bytes.txt")
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isNotFound());
    }
}
