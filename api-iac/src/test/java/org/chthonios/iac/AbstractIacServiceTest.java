package org.chthonios.iac;

import org.chthonios.iac.conf.ResourceInitialiser;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iam.sdk.Iam;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.conf.Properties.CHTHONIOS_PASSPHRASE;

/**
 * Base class for IAC service tests.
 *
 * <p>The application primes the core resources and the {@code chthonios} Cryptograph on startup
 * ({@link ResourceInitialiser}), with {@code chthonios.passphrase} from the
 * {@code in-memory} profile. This class adds the test fixtures on top, once per JVM: the RBAC roles and
 * role bindings the tests authorise against. The in-memory database outlives each Spring context, so
 * later contexts find them already loaded.</p>
 */
public class AbstractIacServiceTest {

    private static volatile boolean fixturesLoaded = false;

    protected final ObjectMapper objectMapper;
    protected final YAMLFactory yamlFactory;
    protected String bobToken;
    protected String benToken;
    protected String joeToken;
    protected String spaceCadetToken;

    @Autowired private Resources resources;
    @Autowired private ResourceLocalCache resourceLocalCache;
    @Value(CHTHONIOS_PASSPHRASE) private String passphrase;
    @Value("classpath:rbac/roles.yaml") private Resource roles;
    @Value("classpath:rbac/role-bindings.yaml") private Resource roleBindings;

    public AbstractIacServiceTest(ObjectMapper objectMapper, YAMLFactory yamlFactory) {
        this.objectMapper = objectMapper;
        this.yamlFactory = yamlFactory;
    }

    protected Object fromJson(String json) throws Exception {
        return objectMapper.readValue(json, Object.class);
    }

    protected Object fromYaml(String yaml) throws Exception {
        var om = new ObjectMapper(yamlFactory);
        return om.readValue(yaml, Object.class);
    }

    @BeforeEach
    public void loadFixtures() throws Exception {
        synchronized (AbstractIacServiceTest.class) {
            if (fixturesLoaded) return;
            apply(roles);
            apply(roleBindings);
            resourceLocalCache.clear();
            fixturesLoaded = true;
        }
    }

    private void apply(Resource resource) throws Exception {
        var items = objectMapper.readValues(yamlFactory.createParser(resource.getContentAsString(StandardCharsets.UTF_8)), Object.class).readAll();
        ThreadLocalState.clear();
        resources.insertOrUpdate(new HashMap<>(Map.of(IAM_PASSPHRASE, passphrase)), new CreateResourcesRequest(items), false);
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
