package org.chthonios.iac;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iam.sdk.Iam;
import org.junit.jupiter.api.BeforeEach;

public class AbstractIacServiceTest {

    protected final ObjectMapper objectMapper;
    protected final YAMLFactory yamlFactory;
    protected final ResourceLoader resourceLoader;
    protected String bobToken;
    protected String benToken;
    protected String joeToken;
    protected String spaceCadetToken;

    public AbstractIacServiceTest(ObjectMapper objectMapper, YAMLFactory yamlFactory, ResourceLoader resourceLoader) {
        this.objectMapper = objectMapper;
        this.yamlFactory = yamlFactory;
        this.resourceLoader = resourceLoader;
    }

    protected Object fromJson(String json) throws Exception {
        return objectMapper.readValue(json, Object.class);
    }

    protected Object fromYaml(String yaml) throws Exception {
        var om = new ObjectMapper(yamlFactory);
        return om.readValue(yaml, Object.class);
    }

    @BeforeEach
    public void awaitStartup() throws Exception {
        resourceLoader.awaitStarted();
    }

    protected void setup(Iam iam) throws Exception {
        // Create some tokens
        // Bob is in DG-Admins group
        bobToken = iam.getAuthenticatedToken(null, "bob", "bobspassword", "uuid", null, null, null).getBody();
        // Ben is in the DG-Editors and DG-Developerss groups
        benToken = iam.getAuthenticatedToken(null, "ben", "benspassword", "jwt", null, null, null).getBody();
        // Joe is in the DG-Product group
        joeToken = iam.getAuthenticatedToken(null, "joe", "joespassword", "uuid", null, null, null).getBody();
        // Space Cadet is in no groups
        spaceCadetToken = iam.getAuthenticatedToken(null, "space cadet", "spacecadetspassword", "uuid", null, null, null).getBody();
    }
}
