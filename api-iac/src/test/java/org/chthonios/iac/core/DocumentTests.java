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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

}
