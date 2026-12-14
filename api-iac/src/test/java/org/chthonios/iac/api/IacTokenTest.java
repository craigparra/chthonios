package org.chthonios.iac.api;

import org.apache.camel.CamelContext;
import org.apache.camel.spi.CamelEvent;
import org.apache.camel.support.EventNotifierSupport;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.IacSecurity;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.chthonios.core.bus.Headers.IAM_OPERATION;
import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exercises realm sign-in and the IAC filter chain on the same server as IAM. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
class IacTokenTest extends AbstractIacServiceTest {

    @Autowired private MockMvc mvc;
    @Value(AUDIENCE_IAM) private String iamAudience;

    @Autowired
    IacTokenTest(ObjectMapper mapper, YAMLFactory yaml) {
        super(mapper, yaml);
    }

    @Test
    void browserCookieCannotOverrideAnExplicitBasicFailure() throws Exception {
        var reply = mvc.perform(get("/kinds/Namespace").accept("text/html")
                        .cookie(new jakarta.servlet.http.Cookie("iac-iac", "default." + "x".repeat(43)))
                        .header("Authorization", Iam.basic("bob", "incorrect")))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        assertTrue(reply.getHeaders("WWW-Authenticate").stream().anyMatch(value -> value.startsWith("Basic ")));
        assertTrue(reply.getHeaders("Location").isEmpty());
        assertTrue(reply.getHeaders("Set-Cookie").isEmpty());
    }

    @Test
    void aTokenForIamIsRefused() throws Exception {
        String token = token("bob", "bobspassword", iamAudience);
        mvc.perform(get("/kinds/Namespace").header("Authorization", Iam.bearer(token)))
                .andExpect(status().isForbidden());
    }

    @Test
    void iamCanAccompanyTheApplicationAudience() throws Exception {
        String token = token("bob", "bobspassword", iamAudience, iacAudience);
        mvc.perform(get("/kinds/Namespace").header("Authorization", Iam.bearer(token)))
                .andExpect(status().isOk());
    }

    @Test
    void aPatWithOneGroupGetsNoOtherGroupsAccess() throws Exception {
        String owner = token("ben", "benspassword", iamAudience, iacAudience);
        var reply = iam.call("default", "tokens.issue", Iam.bearer(owner), Map.of(
                "name", "editor", "audience", List.of(iacAudience), "groups", List.of("DG-Editors")));
        assertEquals(201, reply.status());
        String pat = reply.body().get("token").asString();
        bind("pat-allowed", "DG-Editors");
        bind("pat-denied", "DG-Developers");
        create("pat-allowed", pat, 1, 200);
        create("pat-denied", pat, 1, 403);
        create("pat-denied", owner, 1, 200);
    }

    @Test
    void aUserWithFiveThousandGroupsMatchesABinding(@Autowired @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate db,
                                                    @Autowired CamelContext camel) throws Exception {
        // A separate user ensures neither IAM nor IAC has already cached the groups of a fixture user.
        db.update("""
                insert into realm_users (realm, username_key, username, password_hash)
                values ('default', 'many', 'many', ?)
                """, PasswordHashes.hash("many-password"));
        db.update("""
                insert into realm_group_members (realm, group_name, username_key)
                select 'default', 'team-' || lpad(x, 4, '0'), 'many' from system_range(1, 5000)
                """);
        bind("many-groups", "team-5000");
        String token = token("many", "many-password", iacAudience);
        var calls = new AtomicInteger();
        var counter = new EventNotifierSupport() {
            @Override
            public void notify(CamelEvent event) {
                if (event instanceof CamelEvent.ExchangeSendingEvent sending
                        && "groups".equals(sending.getExchange().getMessage().getHeader(IAM_OPERATION))) {
                    calls.incrementAndGet();
                }
            }
        };
        camel.getManagementStrategy().addEventNotifier(counter);
        counter.start();
        try {
            create("many-groups", token, 100, 200);
            assertEquals(1, calls.get());
        } finally {
            camel.getManagementStrategy().removeEventNotifier(counter);
            counter.stop();
        }
    }

    @Test
    void aMissingClientSecretStopsStartUp() {
        assertRequired("chthonios.service.iac.client.secret", "chthonios.service.iac.client.id=iac");
    }

    @Test
    void aMissingClientIdStopsStartUp() {
        assertRequired("chthonios.service.iac.client.id", "chthonios.service.iac.client.secret=test");
    }

    private void assertRequired(String missing, String provided) {
        new ApplicationContextRunner().withUserConfiguration(IacSecurity.class)
                .withPropertyValues("chthonios.service.iam.base-url=http://localhost/iam", provided)
                .run(context -> {
                    Throwable failure = context.getStartupFailure();
                    assertNotNull(failure);
                    while (failure.getCause() != null) failure = failure.getCause();
                    assertTrue(failure.getMessage().contains(missing));
                });
    }

    private void bind(String namespace, String group) throws Exception {
        mvc.perform(post("/resources").header(IAM_PASSPHRASE, "changeit").contentType("application/yaml")
                .content("""
                        apiVersion: rbac.chthonios.org/v1
                        kind: Role
                        metadata: {namespace: %1$s, name: writer}
                        spec:
                          rules: [{apiGroups: [iac.chthonios.org], resources: [Template], verbs: [create]}]
                        ---
                        apiVersion: rbac.chthonios.org/v1
                        kind: RoleBinding
                        metadata: {namespace: %1$s, name: writer}
                        spec:
                          subjects: [{kind: Group, name: %2$s, apiGroup: rbac.chthonios.org}]
                          roleRef: {kind: Role, name: writer, apiGroup: rbac.chthonios.org}
                        """.formatted(namespace, group))).andExpect(status().isOk());
    }

    private void create(String namespace, String token, int count, int expected) throws Exception {
        String templates = IntStream.range(0, count).mapToObj(i -> """
                apiVersion: iac.chthonios.org/v1
                kind: Template
                metadata: {namespace: %s, name: example-%d}
                spec: {type: thymeleaf, mode: text, contentType: text/plain, definition: Hello}
                """.formatted(namespace, i)).collect(Collectors.joining("---\n"));
        var reply = mvc.perform(post("/resources").header("Authorization", Iam.bearer(token))
                        .contentType("application/yaml").accept("application/json").content(templates))
                .andExpect(status().is(expected)).andReturn().getResponse();
        if (expected == 200) {
            assertEquals(count, objectMapper.readTree(reply.getContentAsString()).at("/spec/items").size());
        }
    }
}
