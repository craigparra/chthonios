package org.chthonios.iac.core;

import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iam.sdk.Iam;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.dataformat.yaml.YAMLFactory;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("unit-test")
public class ResourceQuerySelectorTests extends AbstractIacServiceTest  {

    private final MockMvc mvc;
    private final ResourceRegistry resourceRegistry;
    private final Iam iam;

    public ResourceQuerySelectorTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                          @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc,
                          @Autowired ResourceRegistry resourceRegistry, @Autowired Iam iam) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
        this.resourceRegistry = resourceRegistry;
        this.iam = iam;
    }

    @Test
    public void simpleFilteredKindredGetSucceeds() throws Exception {

        var result = mvc.perform(MockMvcRequestBuilders.get("/kinds/api-groups")
                        .queryParam("w", "state = pending")
                        .queryParam("where", "state like pending%")
                        .queryParam("w", "revision > 0")
                        .queryParam("w", "revision >= 0")
                        .queryParam("w", "revision < 10")
                        .queryParam("w", "revision <= 10")
                        .queryParam("w", "state in (internal,external)")
                        .queryParam("w", "state notin (one, two, three)")
                        .queryParam("w", "state not in (one, two, three)")
                        .queryParam("w", "state notlike four")
                        .queryParam("w", "state not like five")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

    }
}
