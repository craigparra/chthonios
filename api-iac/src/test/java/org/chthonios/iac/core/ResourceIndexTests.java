package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iac.bus.ResourceIndexRoutes;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.operator.ResourceLogOperator;
import org.apache.camel.ProducerTemplate;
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
public class ResourceIndexTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceLogOperator resourceLogOperator;
    private final ResourceRegistry resourceRegistry;
    private final ResourceIndexRoutes resourceIndexRoutes;

    public ResourceIndexTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                              @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc,
                              @Autowired ResourceLogOperator resourceLogOperator,
                              @Autowired ResourceRegistry resourceRegistry,
                              @Autowired ResourceIndexRoutes resourceIndexRoutes) {
        super(objectMapper, yamlFactory, resourceLoader);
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



}
