package org.chthonios.iac.service.publication;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.util.List;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
class PublicationRulesTest extends AbstractIacServiceTest {

    private static final String VERSION = "iac.chthonios.org/v1";
    private static final String DESTINATION = """
            apiVersion: iac.chthonios.org/v1
            kind: CloudEventDestination
            metadata: {namespace: default, name: analytics}
            spec: {connectionRef: analytics-http}
            """;
    private static final String POLICY = """
            apiVersion: iac.chthonios.org/v1
            kind: ResourcePublicationPolicy
            metadata: {name: external-analytics}
            spec:
              destinations:
                - {namespace: default, name: analytics}
              namespaces: [orders, ledger]
              rules:
                - apiGroups: [iac.chthonios.org]
                  resources: [Event]
                  verbs: [create, update]
                - apiGroups: [context.chthonios.org]
                  resources: [Statement]
                  verbs: [create, update]
            """;
    private static final String BINDING = """
            apiVersion: iac.chthonios.org/v1
            kind: ResourcePublicationPolicyBinding
            metadata: {namespace: orders, name: new-statements}
            spec:
              policyRef: {apiGroup: iac.chthonios.org, kind: ResourcePublicationPolicy, name: external-analytics}
              rules:
                - apiGroups: [context.chthonios.org]
                  resources: [Statement]
                  verbs: [create]
            """;
    private static final String GRANTS = """
            apiVersion: iac.chthonios.org/v1
            kind: Namespace
            metadata: {name: orders}
            ---
            apiVersion: iac.chthonios.org/v1
            kind: Namespace
            metadata: {name: ledger}
            ---
            apiVersion: rbac.chthonios.org/v1
            kind: Role
            metadata: {name: publication-admin}
            spec:
              rules:
                - apiGroups: [iac.chthonios.org]
                  resources: [CloudEventDestination, ResourcePublicationPolicy, ResourcePublicationPolicyBinding]
                  verbs: [create, update, delete, delete-collection]
            ---
            apiVersion: rbac.chthonios.org/v1
            kind: RoleBinding
            metadata: {name: publication-admin}
            spec:
              subjects: [{kind: User, name: platform, apiGroup: rbac.chthonios.org}]
              roleRef: {kind: Role, name: publication-admin, apiGroup: rbac.chthonios.org}
            ---
            apiVersion: rbac.chthonios.org/v1
            kind: Role
            metadata: {namespace: orders, name: publication-editor}
            spec:
              rules:
                - apiGroups: [iac.chthonios.org]
                  resources: [ResourcePublicationPolicyBinding]
                  verbs: [create, update]
            ---
            apiVersion: rbac.chthonios.org/v1
            kind: RoleBinding
            metadata: {namespace: orders, name: publication-editor}
            spec:
              subjects: [{kind: User, name: bob, apiGroup: rbac.chthonios.org}]
              roleRef: {kind: Role, name: publication-editor, apiGroup: rbac.chthonios.org}
            """;

    @Autowired private ResourceRegistry registry;
    @Autowired private MockMvc mvc;
    @Autowired private PublicationRules rules;

    PublicationRulesTest(@Autowired ObjectMapper mapper, @Autowired YAMLFactory yaml) {
        super(mapper, yaml);
    }

    @Test
    void narrowsButNeverWidens() throws Exception {
        ResourcePublicationPolicy policy = registry.convertResourceType(fromYaml(POLICY));
        ResourcePublicationPolicyBinding orders = registry.convertResourceType(fromYaml(BINDING));
        assertDoesNotThrow(() -> rules.validate(policy, orders));
        assertEquals(List.of(new DestinationRef("default", "analytics")), policy.getSpec().getDestinations());
        assertFalse(objectMapper.valueToTree(policy).path("metadata").has("namespace"));
        for (String invalid : List.of(
                BINDING.replace("Statement", "Document"),
                BINDING.replace("orders", "orders-child"),
                BINDING.replace("Statement", "'*'"),
                BINDING.replace("create", "'*'"),
                BINDING.replace("context.chthonios.org", "'*'"),
                BINDING.replace("context.chthonios.org", "context.chthonios.org, iac.chthonios.org")
                        .replace("Statement", "Statement, Event"))) {
            ResourcePublicationPolicyBinding binding = registry.convertResourceType(fromYaml(invalid));
            assertThrows(BadRequestException.class, () -> rules.validate(policy, binding));
        }
        policy.getSpec().getRules().getLast().setResourceNames(List.of("one", "two"));
        var rule = orders.getSpec().getRules().getFirst();
        for (var names : List.of(List.<String>of(), List.of("*"), List.of("one", "three"))) {
            rule.setResourceNames(names);
            assertThrows(BadRequestException.class, () -> rules.validate(policy, orders));
        }
        rule.setResourceNames(null);
        assertThrows(BadRequestException.class, () -> rules.validate(policy, orders));
        rule.setResourceNames(List.of("one"));
        assertDoesNotThrow(() -> rules.validate(policy, orders));
        policy.getSpec().setRules(null);
        policy.getSpec().setNamespaces(null);
        rule.setResources(List.of("*"));
        assertDoesNotThrow(() -> rules.validate(policy, orders));
    }

    @Test
    void matchesAllDimensionsUsingCanonicalKindsAndIgnoringLogScope() throws Exception {
        var event = new Resource(VERSION, "Event", new ResourceMetadata("one", "orders"));
        var rule = new ResourceRule(List.of("create"), List.of("Event"), List.of("one"),
                List.of("iac.chthonios.org"), ResourceRuleScope.Kind);
        assertTrue(rules.matches(rule, event, "create"));
        assertFalse(rules.matches(rule, event, "update"));
        event.setApiVersion("other.chthonios.org/v1");
        assertFalse(rules.matches(rule, event, "create"));
        event.setApiVersion(VERSION);
        event.setKind("Document");
        assertFalse(rules.matches(rule, event, "create"));
        event.setKind("events");
        event.getMetadata().setName("two");
        assertFalse(rules.matches(rule, event, "create"));
        rule.setResourceNames(List.of());
        assertTrue(rules.matches(rule, event, "create"));
        rule.setResources(List.of("*"));
        rule.setVerbs(List.of("*"));
        assertTrue(rules.matches(rule, event, "delete"));
    }

    @Test
    void rejectsMisplacedFieldsBeforeTypedConversionOnCreateAndUpdate() throws Exception {
        var destination = DESTINATION.replace("name: analytics", "name: envelope-target");
        var policy = POLICY.replace("name: analytics", "name: envelope-target")
                .replace("external-analytics", "envelope-policy");
        var binding = BINDING.replace("external-analytics", "envelope-policy")
                .replace("new-statements", "envelope-binding");
        var destinationOnly = policy.substring(0, policy.indexOf("  namespaces:"));
        var misplacedNamespaces = destinationOnly + "namespaces: [orders]\n";
        var misplacedRules = destinationOnly + "rules: [{apiGroups: [iac.chthonios.org], resources: [Event], verbs: [update]}]\n";

        // Exercise the single map and batch conversion paths, plus the real HTTP chain.
        assertThrows(BadRequestException.class, () -> registry.convertResourceType(fromYaml(misplacedRules)));
        assertThrows(BadRequestException.class, () -> registry.convertResourceTypes(
                List.of(fromYaml(destination), fromYaml(misplacedNamespaces))));
        assertRejectedBeforeAndAfterCreate(destination, destination + "url: https://example.invalid\n",
                destination + "credentials: {}\n");
        assertRejectedBeforeAndAfterCreate(policy, misplacedNamespaces, misplacedRules);
        assertRejectedBeforeAndAfterCreate(binding,
                binding + "destinations: [{namespace: default, name: envelope-target}]\n");
        read("default/ResourcePublicationPolicy/envelope-policy")
                .andExpect(jsonPath("$.spec.namespaces[1]").value("ledger"))
                .andExpect(jsonPath("$.spec.rules[1].resources[0]").value("Statement"))
                .andExpect(jsonPath("$.metadata.annotations['iac.chthonios.org/revision']").value(1));
        read("default/CloudEventDestination/envelope-target")
                .andExpect(jsonPath("$.metadata.annotations['iac.chthonios.org/revision']").value(1));
        read("orders/ResourcePublicationPolicyBinding/envelope-binding")
                .andExpect(jsonPath("$.metadata.annotations['iac.chthonios.org/revision']").value(1));
        for (var path : List.of("orders/ResourcePublicationPolicyBinding/envelope-binding",
                "default/ResourcePublicationPolicy/envelope-policy", "default/CloudEventDestination/envelope-target")) {
            mvc.perform(delete("/namespaces/" + path).param("apiVersion", VERSION)
                    .header(IAM_PASSPHRASE, "changeit")).andExpect(status().isOk());
        }
    }

    private void assertRejectedBeforeAndAfterCreate(String resource, String... malformed) throws Exception {
        for (var input : malformed) apply(input, null).andExpect(status().isBadRequest());
        apply(resource, null).andExpect(status().isOk());
        for (var input : malformed) apply(input, null).andExpect(status().isBadRequest());
    }

    private ResultActions apply(String yaml, String token) throws Exception {
        var request = post("/resources").contentType("application/yaml").content(yaml).accept("application/json");
        return mvc.perform(token == null ? request.header(IAM_PASSPHRASE, "changeit") : request.header(IAM_TOKEN, token));
    }

    private ResultActions read(String path) throws Exception {
        return mvc.perform(get("/namespaces/" + path).param("apiVersion", VERSION)
                .header(IAM_PASSPHRASE, "changeit").accept("application/json")).andExpect(status().isOk());
    }

    @Test
    void controllersStoreValidatedResourcesAndEnforceDelegationOnCreateAndUpdate() throws Exception {
        apply(GRANTS, null).andExpect(status().isOk());
        var editor = token("bob", "bobspassword", iacAudience);
        apply(POLICY, null).andExpect(status().isBadRequest());
        apply(BINDING, editor).andExpect(status().isBadRequest());
        apply(DESTINATION, null).andExpect(status().isOk());
        apply(POLICY, null).andExpect(status().isOk());
        apply(BINDING.replace("Statement", "Document"), editor).andExpect(status().isBadRequest());
        apply(BINDING, editor).andExpect(status().isOk());
        var redirected = DESTINATION.replace("analytics-http", "warehouse");
        var expanded = POLICY.replace("orders, ledger", "orders, ledger, audit");
        apply(redirected, editor).andExpect(status().isForbidden());
        apply(expanded, editor).andExpect(status().isForbidden());
        apply(BINDING.replace("orders", "ledger"), editor).andExpect(status().isForbidden());
        apply(BINDING.replace("orders", "default"), editor).andExpect(status().isForbidden());
        apply(redirected, null).andExpect(status().isOk());
        apply(expanded, null).andExpect(status().isOk());
        apply(BINDING.replace("[create]", "[update]"), editor).andExpect(status().isOk());

        for (var invalid : List.of(
                DESTINATION.replace("analytics-http", "https://example.invalid"),
                DESTINATION.replace("analytics-http", "analytics-http, url: https://example.invalid"),
                DESTINATION.replace("analytics-http", "analytics-http, credentials: {}"),
                POLICY.replace("name: analytics", "name: missing"),
                POLICY.replace("metadata: {name:", "metadata: {namespace: orders, name:"),
                POLICY.replace("namespace: default, ", ""),
                POLICY.replace("[orders, ledger]", "[]"),
                POLICY.replace("[orders, ledger]", "null"),
                POLICY.replace("[orders, ledger]", "[true]"),
                POLICY.substring(0, POLICY.indexOf("  rules:")) + "  rules: []",
                POLICY.substring(0, POLICY.indexOf("  destinations:")) + "  destinations: []",
                POLICY.replace("namespaces:", "namespces:"),
                POLICY.replace("resources: [Event]", "resources: []"),
                POLICY.replace("verbs: [create, update]", "verbs: [create, update]\n      resourceName: [one]"),
                BINDING.replace("external-analytics", "missing"),
                BINDING.replace("apiGroup: iac.chthonios.org", "apiGroup: other.chthonios.org"),
                BINDING.replace("kind: ResourcePublicationPolicy,", "kind: ResourceLogPolicy,"),
                BINDING.replace("apiGroup:", "namespace: orders, apiGroup:"),
                BINDING.replace("Statement", "Document"),
                BINDING.substring(0, BINDING.indexOf("  rules:")))) {
            apply(invalid, null).andExpect(status().isBadRequest());
        }
        read("default/cloud-event-destination/analytics")
                .andExpect(jsonPath("$.metadata.namespace").value("default"))
                .andExpect(jsonPath("$.metadata.annotations['iac.chthonios.org/revision']").value(2))
                .andExpect(jsonPath("$.spec.connectionRef").value("warehouse"));
        read("default/resource-publication-policy/external-analytics")
                .andExpect(jsonPath("$.metadata.namespace").doesNotExist())
                .andExpect(jsonPath("$.spec.namespaces[2]").value("audit"));
        read("orders/resource-publication-policy-binding/new-statements")
                .andExpect(jsonPath("$.spec.rules[0].verbs[0]").value("update"));
        var controller = registry.getController(VERSION, "ResourcePublicationPolicyBinding");
        assertThrows(BadRequestException.class, () -> controller.patchResource("orders", "new-statements", "invalid"));

        // A destination-only policy permits any selection, still subject to binding administration.
        apply(POLICY.substring(0, POLICY.indexOf("  namespaces:")), null).andExpect(status().isOk());
        var globalBinding = BINDING.replace("orders", "default");
        apply(globalBinding, editor).andExpect(status().isForbidden());
        apply(globalBinding, null).andExpect(status().isOk());
        apply(globalBinding.replace("[create]", "[update]"), null).andExpect(status().isOk());
        read("default/resource-publication-policy-binding/new-statements")
                .andExpect(jsonPath("$.metadata.namespace").value("default"))
                .andExpect(jsonPath("$.metadata.annotations['iac.chthonios.org/revision']").value(2));

        for (var path : List.of("default/ResourcePublicationPolicyBinding/new-statements",
                "orders/ResourcePublicationPolicyBinding/new-statements", "default/ResourcePublicationPolicy/external-analytics",
                "default/CloudEventDestination/analytics")) {
            mvc.perform(delete("/namespaces/" + path).param("apiVersion", VERSION)
                    .header(IAM_PASSPHRASE, "changeit")).andExpect(status().isOk());
        }
    }
}
