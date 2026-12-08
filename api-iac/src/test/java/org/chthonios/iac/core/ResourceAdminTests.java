package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
public class ResourceAdminTests extends AbstractIacServiceTest {

    private final MockMvc mvc;

    public ResourceAdminTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory, @Autowired MockMvc mvc) {
        super(objectMapper, yamlFactory);
        this.mvc = mvc;
    }

    @Test
    public void getNamespaceSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: admin-ns-1
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/namespaces/admin-ns-1")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void listKindredResourcesSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: admin-ns-2
                  name: admin-widget-2
                spec:
                  width: 10
                  height: 20
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/kinds/Resource/resources")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void listKindredResourcesWithNameSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: admin-ns-3
                  name: admin-widget-3
                spec:
                  width: 10
                  height: 20
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/kinds/Resource/admin-widget-3")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void deleteNamespacedResourceSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: admin-ns-4
                  name: admin-widget-4
                spec:
                  width: 10
                  height: 20
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/admin-ns-4/Resource/admin-widget-4")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void deleteNamespaceRemovesContentsAndNamespace() throws Exception {
        for (var content : new String[]{"""
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: admin-ns-del
                """, """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: admin-ns-del
                  name: admin-widget-del
                spec:
                  width: 10
                  height: 20
                """}) {
            mvc.perform(MockMvcRequestBuilders.post("/resources")
                            .content(content)
                            .contentType("application/yaml")
                            .header(IAM_PASSPHRASE, "changeit")
                            .accept("application/json"))
                    .andExpect(status().isOk());
        }

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/admin-ns-del")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/admin-ns-del/Resource/admin-widget-del")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isNotFound());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/namespaces/admin-ns-del")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isNotFound());
    }

    @Test
    public void deleteDefaultNamespaceIsRejected() throws Exception {
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/default")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    public void listNamespacedResourcesByKindSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: admin-ns-5
                  name: admin-widget-5
                spec:
                  width: 10
                  height: 20
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/admin-ns-5/Resource")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }
}
