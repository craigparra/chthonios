package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.service.ResourceRegistry;
import org.apache.commons.lang3.ObjectUtils;
import org.junit.jupiter.api.Assertions;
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
@ActiveProfiles("unit-test")
public class CoreResourceTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceRegistry resourceRegistry;

    public CoreResourceTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                             @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc,
                             @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
        this.resourceRegistry = resourceRegistry;
    }

    @Test
    public void secureListApiGroupsSucceeds() throws Exception {
        var resp = mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/api-groups")
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json")
        )
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resultList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertTrue(ObjectUtils.isNotEmpty(resultList.getSpec().getItems()));
    }

    @Test
    public void secureListResourceSchemasSucceeds() throws Exception {
        var resp = mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/resource-schemas")
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json")
        )
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resultList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertTrue(ObjectUtils.isNotEmpty(resultList.getSpec().getItems()));
    }
}
