package org.chthonios.iac.service;

import org.chthonios.core.auth.GroupLookup;
import org.chthonios.core.auth.ServiceToken;
import org.chthonios.core.lang.InteractiveLoginRequiredException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.model.core.Aliases;
import org.chthonios.iac.model.core.Cryptograph;
import org.chthonios.iac.model.core.CryptographSpec;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.model.core.ResourceListSpec;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.model.core.ResourceRef;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.chthonios.iac.service.controller.ResourceController;
import org.chthonios.iac.service.controller.RoleBasedAuthenticationController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests scopes, direct matches and group lookups in isolation. Unlike the integration fixtures, the
 * bindings here leave some namespaces open.
 */
class ResourceAuthenticatorTest {

    private final ObjectMapper yaml = new YAMLMapper();
    private final ObjectMapper json = new ObjectMapper();
    private final GroupLookup groups = mock(GroupLookup.class);
    private final ResourceRepository repository = mock(ResourceRepository.class);
    private final EncryptionService encryption = mock(EncryptionService.class);
    private final ResourceRegistry registry = mock(ResourceRegistry.class);
    private ResourceAuthenticator authenticator;
    private final ResourceServiceTransactions transactions = mock(ResourceServiceTransactions.class);
    private ResourceService service;
    private Role role;
    private RoleBinding reader;

    @BeforeEach
    void setUp() throws Exception {
        when(repository.queryKindredResources(Namespace.class)).thenReturn(List.of(
                namespace("root", null), namespace("topic", "root"), namespace("topic-sub", "topic"),
                namespace("topic-sub-leaf", "topic-sub"), namespace("other", null)));
        role = yaml.readValue("""
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata: {namespace: topic, name: reader}
                spec:
                  rules:
                    - {apiGroups: [context.chthonios.org], resources: [Statement], verbs: [get, list]}
                """, Role.class);
        when(repository.queryKindredResources(Role.class)).thenReturn(List.of(role));
        reader = yaml.readValue("""
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata: {namespace: topic, name: reader}
                spec:
                  subjects: [{kind: User, name: bob, apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: reader, apiGroup: rbac.chthonios.org}
                """, RoleBinding.class);
        when(repository.queryKindredResources(RoleBinding.class)).thenReturn(List.of(reader));
        when(registry.getCanonicalKind(anyString())).thenAnswer(i -> i.getArgument(0));
        authenticator = new ResourceAuthenticator(registry, new ResourceLocalCache(repository), encryption, json, groups);
        service = new ResourceService(registry, repository, json, null, null, authenticator, null, transactions);
        ReflectionTestUtils.setField(service, "maxRetries", 1);
        var delegate = mock(ResourceController.class);
        when(delegate.getApiVersion()).thenReturn("context.chthonios.org/v1");
        when(delegate.getKind()).thenReturn("Statement");
        when(registry.getController("context.chthonios.org/v1", "Statement"))
                .thenReturn(new RoleBasedAuthenticationController(delegate, authenticator));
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
        if (subject != null) signIn("default", subject, "iac:read");
        check(namespace, "get");
    }

    private AuthenticationDetails signIn(String realm, String subject, String... scopes) {
        var auth = new AuthenticationDetails(realm, subject, List.of(), List.of(scopes), null, List.of(), Long.MAX_VALUE);
        ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS, json.writeValueAsString(auth));
        ThreadLocalState.headers.get().put(IAM_AUTH_SUBJECT, auth.name());
        return auth;
    }

    private void check(String namespace, String verb) throws Exception {
        authenticator.authenticateResource("context.chthonios.org/v1", "Statement", namespace, "x", verb);
    }

    private void bind(String kind, String name) {
        reader.getSpec().setSubjects(List.of(new ResourceRef(kind, name, "Cryptograph".equals(kind) ? "iac.chthonios.org" : "rbac.chthonios.org")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"User", "Group"})
    void customKindRulesMatchLowercaseRequestsOnlyInTheirOwnApiGroup(String kind) throws Exception {
        var rule = role.getSpec().getRules().getFirst();
        rule.setApiGroups(List.of("alpha.test"));
        rule.setResources(List.of(kind));
        signIn("default", "alice", "iac:read");
        assertThrows(UnauthorisedAccessException.class, () ->
                authenticator.authenticateResource("alpha.test/v1", kind.toLowerCase(), "topic", "x", "get"));
        authenticator.authenticateResource("custom.test/v1", kind, "topic", "x", "get");
        signIn("default", "bob", "iac:read");
        authenticator.authenticateResource("alpha.test/v1", kind.toLowerCase(), "topic", "x", "get");
    }

    @ParameterizedTest
    @ValueSource(strings = {"User", "Group"})
    void customResourceReferencesCannotGrantAccessEvenInStoredBindings(String kind) throws Exception {
        reader.getSpec().setSubjects(List.of(new ResourceRef(kind, "bob", "custom.test")));
        when(groups.groups(any())).thenReturn(Set.of("bob"));
        assertThrows(UnauthorisedAccessException.class, () -> get("topic", "bob"));
        verifyNoInteractions(groups);
    }

    @Test
    void aliasInRuleOrRequestCannotSkipTheBinding() throws Exception {
        var aliases = yaml.readValue("""
                apiVersion: iac.chthonios.org/v1
                kind: Aliases
                spec: {apiVersion: custom.test/v1, kind: User, names: [users]}
                """, Aliases.class);
        when(repository.queryKindredResources(Aliases.class)).thenReturn(List.of(aliases));
        when(registry.getCanonicalKind("users")).thenReturn("User");
        var rule = role.getSpec().getRules().getFirst();
        rule.setApiGroups(List.of("custom.test"));
        rule.setResources(List.of("users"));
        signIn("default", "alice", "iac:read");
        for (String kind : List.of("User", "users")) {
            assertThrows(UnauthorisedAccessException.class, () ->
                    authenticator.authenticateResource("custom.test/v1", kind, "topic", "x", "get"), kind);
        }
        authenticator.authenticateResource("alpha.test/v1", "user", "topic", "x", "get");
    }

    private void alsoBindGroups() throws Exception {
        var groupsFirst = yaml.readValue("""
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata: {namespace: topic, name: groups}
                spec:
                  subjects:
                    - {kind: Group, name: Ops, apiGroup: rbac.chthonios.org}
                    - {kind: Group, name: Editors, apiGroup: rbac.chthonios.org}
                  roleRef: {kind: Role, name: reader, apiGroup: rbac.chthonios.org}
                """, RoleBinding.class);
        when(repository.queryKindredResources(RoleBinding.class)).thenReturn(List.of(groupsFirst, reader));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "default"})
    void localGrantCannotOverrideDefaultNamespaceProtection(String target) throws Exception {
        var globalRole = yaml.convertValue(role, Role.class);
        globalRole.getMetadata().setNamespace("");
        var globalReader = yaml.convertValue(reader, RoleBinding.class);
        globalReader.getMetadata().setNamespace("");
        globalReader.getSpec().setSubjects(List.of(new ResourceRef("User", "admin", "rbac.chthonios.org")));
        when(repository.queryKindredResources(Role.class)).thenReturn(List.of(globalRole, role));
        when(repository.queryKindredResources(RoleBinding.class)).thenReturn(List.of(globalReader, reader));

        assertDoesNotThrow(() -> get("topic", "bob"));
        assertDoesNotThrow(() -> get(target, "admin"));
        assertThrows(UnauthorisedAccessException.class, () -> get(target, "bob"));
    }

    @Test
    void dryRunsAndMovesStillNeedWriteScope() {
        signIn("default", "alice", "iac:read");
        var selectors = ResourceSelectors.emptySet();
        String version = "context.chthonios.org/v1";
        assertAll(
                () -> assertThrows(UnauthorisedAccessException.class,
                        () -> service.insertOrUpdate(statements().getSpec().getItems().getFirst(), true)),
                () -> assertThrows(UnauthorisedAccessException.class,
                        () -> service.patch(version, "topic", "Statement", "x", Map.of(), true)),
                () -> assertThrows(UnauthorisedAccessException.class,
                        () -> service.delete(version, "topic", "Statement", "x", true, selectors)),
                () -> assertThrows(UnauthorisedAccessException.class,
                        () -> service.move(version, "topic", "Statement", "x", "other", "moved")));
        verifyNoInteractions(transactions);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readOnlyTokensNeverDispatchWritesOrPreviews(boolean dryRun) {
        signIn("default", "alice", "iac:read");
        var selectors = ResourceSelectors.emptySet();
        String version = "context.chthonios.org/v1";
        assertAll(
                () -> assertThrows(UnauthorisedAccessException.class,
                        () -> service.annotate(version, "topic", "Statement", "x", Map.of("key", "value"), dryRun, selectors)),
                () -> assertThrows(UnauthorisedAccessException.class,
                        () -> service.label(version, "topic", "Statement", "x", Map.of("key", "value"), dryRun, selectors)),
                () -> assertThrows(UnauthorisedAccessException.class,
                        () -> service.transform(version, "topic", "Statement", "x", dryRun, selectors)),
                () -> assertThrows(UnauthorisedAccessException.class,
                        () -> service.link(version, "topic", "Statement", "x", version, "topic", "Statement", "y",
                                "parent", "child", dryRun, selectors)));
        verifyNoInteractions(transactions, groups);
    }

    @Test
    void annotationAndLabelMapsPreserveAccessFailures() throws Exception {
        when(transactions.annotate(anyString(), anyString(), anyString(), anyString(), any(), anyBoolean(), any()))
                .thenThrow(new ServiceUnavailableException());
        when(transactions.label(anyString(), anyString(), anyString(), anyString(), any(), anyBoolean(), any()))
                .thenThrow(new UnauthorisedAccessException());
        var selectors = ResourceSelectors.emptySet();
        String version = "context.chthonios.org/v1";
        assertThrows(ServiceUnavailableException.class,
                () -> service.annotate(version, "topic", "Statement", "x", null, Map.of(), false, selectors));
        assertThrows(UnauthorisedAccessException.class,
                () -> service.label(version, "topic", "Statement", "x", null, Map.of(), false, selectors));
    }

    @Test
    void anEmptyListStillNeedsReadScope() throws Exception {
        signIn("default", "alice", "iam:groups");
        when(repository.queryNamespaceResources("topic", 0, 10))
                .thenReturn(new ResourceList(null, new ResourceListSpec(List.of())));
        assertThrows(UnauthorisedAccessException.class,
                () -> service.listNamespace("topic", ResourceSelectors.emptySet(), 0, 10));
    }

    @Test
    void aNamespaceListFiltersOrdinaryDenialsButPropagatesAnOutage() throws Exception {
        var alice = signIn("default", "alice", "iac:read");
        bind("Group", "Editors");
        var statement = new ResourceRepository.KindReference("context.chthonios.org/v1", "Statement");
        when(repository.queryNamespaceKinds("topic")).thenReturn(List.of(statement));
        when(repository.queryNamespaceResources(eq("topic"), eq(List.of(statement)), any(), eq(0), eq(10)))
                .thenReturn(new ResourceList(null, new ResourceListSpec(List.of())));
        when(groups.groups(alice)).thenReturn(Set.of()).thenThrow(new ServiceUnavailableException());
        var reply = (ResourceList) service.listNamespace("topic", ResourceSelectors.emptySet(), 0, 10);
        assertTrue(reply.getSpec().getItems().isEmpty());
        assertThrows(ServiceUnavailableException.class,
                () -> service.listNamespace("topic", ResourceSelectors.emptySet(), 0, 10));
    }

    @Test
    void mayListLooksForAGrantInEveryNamespaceThatHasOne() throws Exception {
        var globalRole = yaml.convertValue(role, Role.class);
        globalRole.getMetadata().setNamespace("");
        var globalReader = yaml.convertValue(reader, RoleBinding.class);
        globalReader.getMetadata().setNamespace("");
        globalReader.getSpec().setSubjects(List.of(new ResourceRef("User", "admin", "rbac.chthonios.org")));
        when(repository.queryKindredResources(Role.class)).thenReturn(List.of(globalRole, role));
        when(repository.queryKindredResources(RoleBinding.class)).thenReturn(List.of(globalReader, reader));
        String version = "context.chthonios.org/v1";

        signIn("default", "bob", "iac:read");
        assertTrue(authenticator.mayList(version, "Statement", null));
        assertTrue(authenticator.mayList(version, "Statement", "topic"));
        assertFalse(authenticator.mayList(version, "Statement", "other"));
        signIn("default", "alice", "iac:read");
        assertFalse(authenticator.mayList(version, "Statement", null));
        assertFalse(authenticator.mayList(version, "Statement", "topic"));
        // A rule for named resources is left to the check on each one.
        role.getSpec().getRules().getFirst().setResourceNames(List.of("x"));
        assertTrue(authenticator.mayList(version, "Statement", "topic"));
    }

    @Test
    void anEmptyDeleteCollectionStillNeedsWriteScope() throws Exception {
        var selectors = ResourceSelectors.emptySet();
        String version = "context.chthonios.org/v1";
        when(repository.queryNamespaceResources(version, "Statement", "topic", selectors, 0, 10))
                .thenReturn(new ResourceList(null, new ResourceListSpec(List.of())));
        signIn("default", "alice", "iac:read");
        assertThrows(UnauthorisedAccessException.class,
                () -> service.deleteCollection(version, "topic", "Statement", selectors, true, 0, 10));
    }

    @Test
    void aDeleteCollectionChecksEachItemsKindAndNamespace() throws Exception {
        var selectors = ResourceSelectors.emptySet();
        String version = "context.chthonios.org/v1";
        role.getSpec().getRules().getFirst().setVerbs(List.of("delete-collection"));
        when(repository.queryNamespaceResources(version, "Statement", "topic", selectors, 0, 10))
                .thenReturn(statements());
        signIn("default", "alice", "iac:write");
        assertThrows(UnauthorisedAccessException.class,
                () -> service.deleteCollection(version, "topic", "Statement", selectors, true, 0, 10));
    }

    private ResourceList statements() {
        var item = new Resource("context.chthonios.org/v1", "Statement", new ResourceMetadata("x", "topic"));
        return new ResourceList(null, new ResourceListSpec(List.of(item)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"get", "list"})
    void readNeedsAReadOrWriteScope(String verb) throws Exception {
        for (String namespace : List.of("topic", "other")) {
            signIn("default", "bob", "iam:groups");
            var refusal = assertThrows(UnauthorisedAccessException.class, () -> check(namespace, verb));
            assertTrue(refusal.getMessage().contains("iac:read"));
            signIn("default", "bob", "iac:read");
            check(namespace, verb);
            signIn("default", "bob", "iac:write");
            check(namespace, verb);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"create", "update", "delete", "patch", "publish"})
    void everyOtherVerbNeedsTheWriteScope(String verb) throws Exception {
        signIn("default", "bob", "iac:read");
        var refusal = assertThrows(UnauthorisedAccessException.class, () -> check("other", verb));
        assertTrue(refusal.getMessage().contains("iac:write"));
        signIn("default", "bob", "iac:write");
        check("other", verb);
    }

    @Test
    void groupsAreLookedUpOnlyWhenABindingNeedsThem() throws Exception {
        alsoBindGroups();
        get("topic", "bob");
        bind("Group", "system:authenticated");
        signIn("partners", "bob", "iac:read");
        check("topic", "list");
        bind("Group", "system:unauthenticated");
        var alice = signIn("default", "alice", "iac:write");
        check("topic", "create");
        verifyNoInteractions(groups);
        when(groups.groups(alice)).thenReturn(Set.of("EDITORS"));
        check("topic", "get");
        verify(groups).groups(alice);
    }

    @Test
    void anOutageRefusesAGroupBindingButNotAUserBinding() throws Exception {
        alsoBindGroups();
        var bob = signIn("default", "bob", "iac:read");
        when(groups.groups(bob)).thenThrow(new ServiceUnavailableException());
        check("topic", "get");
        verifyNoInteractions(groups);
        bind("User", "alice");
        assertThrows(ServiceUnavailableException.class, () -> check("topic", "get"));
        verify(groups).groups(bob);
    }

    @Test
    void aUserOfAnotherRealmIsNotTheUserOfThatNameHere() throws Exception {
        signIn("partners", "bob", "iac:read");
        ThreadLocalState.headers.get().put(IAM_AUTH_SUBJECT, "bob");
        assertThrows(UnauthorisedAccessException.class, () -> check("topic", "get"));
        bind("User", "partners:Bob");
        check("topic", "get");
        verifyNoInteractions(groups);
    }

    @Test
    void aQualifiedGroupOnlyGrantsAccessInItsOwnRealm() throws Exception {
        var iam = mock(Iam.class);
        var tokens = mock(ServiceToken.class);
        when(tokens.get(anyString())).thenReturn("service");
        var request = Map.of("subject", "bob");
        when(iam.call("default", "groups", Iam.bearer("service"), request))
                .thenReturn(new Iam.Reply(200, json.valueToTree(Map.of("subject", "bob", "groups", List.of("partners:Ops")))));
        when(iam.call("partners", "groups", Iam.bearer("service"), request))
                .thenReturn(new Iam.Reply(200, json.valueToTree(Map.of("subject", "bob", "groups", List.of("Ops")))));
        authenticator = new ResourceAuthenticator(registry, new ResourceLocalCache(repository), encryption, json,
                new GroupLookup(iam, tokens));
        bind("Group", "partners:Ops");
        signIn("partners", "bob", "iac:read");
        check("topic", "get");
        assertThrows(UnauthorisedAccessException.class, () -> get("topic", "bob"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"default", "partners"})
    void registeredClientIdsAreCaseSensitive(String realm) throws Exception {
        bind("User", "default".equals(realm) ? "client:Build" : "partners:client:Build");
        signIn(realm, "client:Build", "iac:read");
        check("topic", "get");
        signIn(realm, "client:build", "iac:read");
        assertThrows(UnauthorisedAccessException.class, () -> check("topic", "get"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"User", "Group"})
    void namesUseTheSameLowercaseAsIam(String kind) throws Exception {
        var alice = signIn("default", "alice", "iac:read");
        if ("Group".equals(kind)) when(groups.groups(alice)).thenReturn(Set.of("alice"));
        bind(kind, "ALICE");
        check("topic", "get");
        bind(kind, "ALıCE"); // Dotless i stays distinct when lowercased with Locale.ROOT.
        assertThrows(UnauthorisedAccessException.class, () -> check("topic", "get"));
    }

    @Test
    void cryptographOnlyNeverSuggestsLogin() throws Exception {
        bind("Cryptograph", "lock");
        assertThrowsExactly(InvalidCredentialException.class, () -> get("topic", null));
        assertThrows(UnauthorisedAccessException.class, () -> get("topic", "alice"));
        verifyNoInteractions(groups, encryption);
    }

    @Test
    void onlyApplicableIdentityRulesSuggestLogin() throws Exception {
        check("topic", "create");
        check("other", "get");
        bind("Group", "system:authenticated");
        assertThrows(InteractiveLoginRequiredException.class, () -> check("topic", "get"));
        bind("Group", "Editors");
        assertThrows(InteractiveLoginRequiredException.class, () -> check("topic", "get"));
        bind("Group", "system:unauthenticated");
        check("topic", "get");
        verifyNoInteractions(groups);
    }

    @ParameterizedTest
    @ValueSource(strings = {"client:Build", "partners:client:Build"})
    void machineOnlyBindingsCannotBeSatisfiedByLogin(String name) {
        bind("User", name);
        assertThrowsExactly(InvalidCredentialException.class, () -> get("topic", null));
    }

    @Test
    void anonymousAndPassphraseCallersAreAsBefore() throws Exception {
        alsoBindGroups();
        bind("Group", "system:unauthenticated");
        get("topic", null);
        bind("Cryptograph", "lock");
        when(repository.queryKindredResources(Cryptograph.class)).thenReturn(List.of(
                new Cryptograph(new ResourceMetadata("lock", "topic"), new CryptographSpec("key", null, "salt"))));
        when(encryption.digest("salt", 1, null, "test")).thenReturn("key");
        assertThrows(InteractiveLoginRequiredException.class, () -> get("topic", null));
        verifyNoInteractions(encryption);
        ThreadLocalState.headers.get().put(IAM_PASSPHRASE, "wrong");
        assertThrows(UnauthorisedAccessException.class, () -> check("topic", "get"));
        ThreadLocalState.headers.get().put(IAM_PASSPHRASE, "test");
        check("topic", "get");
        assertEquals("lock.topic", ThreadLocalState.headers.get().get(IAM_CRYPTOGRAPH));
        signIn("default", "alice", "iac:read");
        check("topic", "get");
        verifyNoInteractions(groups);
    }

    @ParameterizedTest
    @ValueSource(strings = {"topic", "topic-sub", "topic-sub-leaf", "Topic", "Topic-Sub", "TOPIC-SUB-LEAF"})
    void aBindingProtectsItsNamespaceAndEveryDescendant(String namespace) {
        assertThrows(InteractiveLoginRequiredException.class, () -> get(namespace, null));
        assertThrows(UnauthorisedAccessException.class, () -> get(namespace, "alice"));
        assertDoesNotThrow(() -> get(namespace, "bob"));
    }

    @Test
    void aBindingLeavesParentsAndUnrelatedNamespacesOpen() {
        assertDoesNotThrow(() -> get("root", null));
        assertDoesNotThrow(() -> get("other", null));
    }
}
