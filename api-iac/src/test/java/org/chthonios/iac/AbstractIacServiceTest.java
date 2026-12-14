package org.chthonios.iac;

import jakarta.servlet.ServletContext;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.conf.ResourceInitialiser;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.service.ResourceLocalCache;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockServletConfig;
import org.springframework.web.servlet.DispatcherServlet;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.conf.Properties.AUDIENCE_IAC;
import static org.chthonios.core.conf.Properties.CHTHONIOS_PASSPHRASE;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Base class for IAC service tests.
 *
 * <p>The application primes the core resources and the {@code chthonios} Cryptograph on startup
 * ({@link ResourceInitialiser}), with {@code chthonios.passphrase} from the
 * {@code in-memory} profile. This class adds the test fixtures on top, once per JVM: the RBAC roles and
 * role bindings the tests authorise against. The in-memory database outlives each Spring context, so
 * later contexts find them already loaded.</p>
 *
 * @since 1.0.0
 */
public class AbstractIacServiceTest {

    private static volatile boolean fixturesLoaded = false;

    protected final ObjectMapper objectMapper;
    protected final YAMLFactory yamlFactory;

    @Autowired private DispatcherServlet servlet;
    @Autowired private ServletContext context;
    @Autowired protected Iam iam;
    @Value(AUDIENCE_IAC) protected String iacAudience;
    @Autowired private Resources resources;
    @Autowired private ResourceLocalCache resourceLocalCache;
    @Value(CHTHONIOS_PASSPHRASE) private String passphrase;
    @Value("classpath:rbac/roles.yaml") private Resource roles;
    @Value("classpath:rbac/role-bindings.yaml") private Resource roleBindings;

    /** Uses the application mappers to load the fixtures and read replies. */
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

    /** Starts IAM's bus dispatcher and installs the shared roles and bindings. */
    @BeforeEach
    public void loadFixtures() throws Exception {
        synchronized (AbstractIacServiceTest.class) {
            // MockMvc starts its own servlet. IAM's in-process bus dispatch uses the application's servlet.
            if (servlet.getServletConfig() == null) servlet.init(new MockServletConfig(context));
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

    protected String token(String user, String password, String... audiences) throws Exception {
        var reply = iam.call("default", "token", Iam.basic(user, password),
                Map.of("grant_type", "client_credentials", "resource", audiences));
        assertEquals(200, reply.status());
        return reply.body().get("access_token").asString();
    }
}
