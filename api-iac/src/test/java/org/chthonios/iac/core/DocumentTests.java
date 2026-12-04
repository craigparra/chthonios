package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.conf.Components.IAC_RESOURCE_SERVICE;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("unit-test")
public class DocumentTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceService resourceService;
    private final ResourceRegistry resourceRegistry;

    public DocumentTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                         @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc,
                         @Autowired @Qualifier(IAC_RESOURCE_SERVICE) ResourceService resourceService,
                         @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory, resourceLoader);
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

        mvc.perform(MockMvcRequestBuilders.post("/apply")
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

}
