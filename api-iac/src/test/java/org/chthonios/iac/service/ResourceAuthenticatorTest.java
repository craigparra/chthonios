package org.chthonios.iac.service;

import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.HashMap;
import java.util.List;

import static org.chthonios.core.bus.Headers.IAM_AUTH_SUBJECT;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Which namespaces a role binding protects when it's the only one for its kind. The integration tests can't show
 * this: their {@code super} binding in the default namespace covers every kind everywhere.
 */
class ResourceAuthenticatorTest {

    private final ObjectMapper yaml = new YAMLMapper();
    private ResourceAuthenticator authenticator;

    @BeforeEach
    void setUp() throws Exception {
        var repository = mock(ResourceRepository.class);
        when(repository.queryKindredResources(Namespace.class)).thenReturn(List.of(
                namespace("root", null), namespace("topic", "root"), namespace("topic-sub", "topic"),
                namespace("topic-sub-leaf", "topic-sub"), namespace("other", null)));
        when(repository.queryKindredResources(Role.class)).thenReturn(List.of(yaml.readValue("""
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata: {namespace: topic, name: reader}
                spec:
                  rules:
                    - {apiGroups: [context.chthonios.org], resources: [Statement], verbs: [get, list]}
                """, Role.class)));
        when(repository.queryKindredResources(RoleBinding.class)).thenReturn(List.of(yaml.readValue("""
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata: {namespace: topic, name: reader}
                spec:
                  subjects: [{kind: User, name: bob, apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: reader, apiGroup: rbac.chthonios.org}
                """, RoleBinding.class)));
        var registry = mock(ResourceRegistry.class);
        when(registry.getCanonicalKind(anyString())).thenAnswer(i -> i.getArgument(0));
        authenticator = new ResourceAuthenticator(registry, new ResourceLocalCache(repository), mock(EncryptionService.class), new ObjectMapper());
    }

    @AfterEach
    void clearThreadLocalState() {
        ThreadLocalState.clear();
    }

    private Namespace namespace(String name, String parent) throws Exception {
        return yaml.readValue("""
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: %s
                  annotations: {%s}
                """.formatted(name, parent == null ? "" : "iac.chthonios.org/parent-resource: iac.chthonios.org/v1/default/Namespace/" + parent), Namespace.class);
    }

    private void get(String namespace, String subject) throws Exception {
        ThreadLocalState.clear();
        var headers = new HashMap<String, String>();
        if (subject != null) headers.put(IAM_AUTH_SUBJECT, subject);
        ThreadLocalState.headers.set(headers);
        authenticator.authenticateResource("context.chthonios.org/v1", "Statement", namespace, "x", "get");
    }

    @ParameterizedTest
    @ValueSource(strings = {"topic", "topic-sub", "topic-sub-leaf", "Topic", "Topic-Sub", "TOPIC-SUB-LEAF"})
    void aBindingProtectsItsNamespaceAndEveryDescendant(String namespace) {
        assertThrows(InvalidCredentialException.class, () -> get(namespace, null));
        assertThrows(UnauthorisedAccessException.class, () -> get(namespace, "alice"));
        assertDoesNotThrow(() -> get(namespace, "bob"));
    }

    @Test
    void aBindingLeavesParentsAndUnrelatedNamespacesOpen() {
        assertDoesNotThrow(() -> get("root", null));
        assertDoesNotThrow(() -> get("other", null));
    }
}
