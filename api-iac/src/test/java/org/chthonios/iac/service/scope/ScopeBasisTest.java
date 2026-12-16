package org.chthonios.iac.service.scope;

import java.time.*;
import java.util.*;
import org.chthonios.core.auth.GroupLookup;
import org.chthonios.core.auth.ServiceToken;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.service.ResourceAuthenticator;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRegistry;
import org.springframework.test.util.ReflectionTestUtils;
import static org.mockito.Mockito.*;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import tools.jackson.dataformat.yaml.YAMLMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.junit.jupiter.api.Assertions.*;

class ScopeBasisTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final ScopeGraphTest f = new ScopeGraphTest();
    final Address a = f.a, b = f.b;

    @AfterEach void clear() { f.clear(); }

    BasisService replica(String issuer, String domain, Duration ttl) {
        return new BasisService(f.coordinator, new ScopeStore(f.db.jdbc), f.authority, f.graph, f.limits,
                new BasisRecords(f.db.jdbc, f.limits, issuer, domain, ttl));
    }

    BasisService service() { return replica("service", "tenant", Duration.ofMinutes(15)); }

    Basis acquire() throws Exception {
        f.signIn("reviewer");
        f.activate(f.define(a, f.select("one")));
        f.activate(f.define(b, f.select("two")));
        return service().acquire(Set.of(b, a));
    }

    List<Stamp> verify(String token) throws Exception {
        return f.run(() -> service().verify(token, Set.of(a)));
    }

    // Unmatched verbs are open. The wildcard binding reserves every other verb for admin.
    void consumer(String verbs) {
        f.protect("default");
        var yaml = new YAMLMapper();
        f.insert(ScopeGraphTest.RBAC, "Role", "", "consumer", yaml.readValue("""
                metadata: {name: consumer}
                spec:
                  rules: [{apiGroups: ['*'], resources: ['*'], verbs: [%s]}]
                """.formatted(verbs), Role.class).getSpec(), null);
        f.insert(ScopeGraphTest.RBAC, "RoleBinding", "", "consumer", yaml.readValue("""
                metadata: {name: consumer}
                spec:
                  subjects: [{kind: User, name: consumer, apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: consumer, apiGroup: rbac.chthonios.org}
                """, RoleBinding.class).getSpec(), null);
        f.signIn("consumer");
    }

    @ParameterizedTest @MethodSource("engines")
    void revokedGroupCannotRefreshObservation(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var basis = acquire();
            consumer("observe,condition");
            var binding = new YAMLMapper().readValue("""
                    metadata: {name: consumer}
                    spec:
                      subjects: [{kind: Group, name: peers, apiGroup: rbac.chthonios.org}]
                      roleRef: {kind: Role, name: consumer, apiGroup: rbac.chthonios.org}
                    """, RoleBinding.class);
            db.jdbc.update("update resources set spec=? where kind='rolebinding' and name='consumer'",
                    f.mapper.writeValueAsBytes(binding.getSpec()));
            var iam = mock(Iam.class);
            var tokens = mock(ServiceToken.class);
            when(tokens.get("default")).thenReturn("service");
            var members = new ArrayList<>(List.of("peers"));
            var query = Map.of("subject", "consumer");
            when(iam.call("default", "groups", Iam.bearer("service"), query)).thenAnswer(_ ->
                    new Iam.Reply(200, f.mapper.valueToTree(Map.of("subject", "consumer", "groups", members))));
            var groups = new GroupLookup(iam, tokens);
            var registry = (ResourceRegistry) ReflectionTestUtils.getField(f.repository, "resourceRegistry");
            var auth = new ResourceAuthenticator(registry, new ResourceLocalCache(f.repository), null, f.mapper, groups);
            f.authority = new ScopeAuthority(db.jdbc, f.graph, auth, new ScopeFences(db.jdbc, db.readiness), f.limits);
            var caller = new AuthenticationDetails("default", "consumer", List.of(), List.of("iac:write"),
                    null, List.of(), Long.MAX_VALUE);
            assertEquals(Set.of("peers"), groups.groups(caller));
            assertEquals(basis.entries(), service().acquire(Set.of(a, b)).entries());
            assertEquals(basis.entries(), f.run(() -> service().observe(basis.token())));
            assertEquals(basis.entries(), verify(basis.token()));

            members.clear();
            assertThrows(InvalidBasis.class, () -> f.run(() -> service().observe(basis.token())));
            assertThrows(InvalidBasis.class, () -> service().acquire(Set.of(a, b)));
            assertThrows(InvalidBasis.class, () -> verify(basis.token()));
            assertEquals(Set.of("peers"), groups.groups(caller));
            // One ordinary cached lookup plus one fresh check per vector, including both entries.
            org.mockito.Mockito.verify(iam, times(7)).call("default", "groups", Iam.bearer("service"), query);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void transfer(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var basis = acquire();
            assertEquals(List.of(a,b), basis.entries().stream().map(Stamp::scope).toList());
            assertFalse(db.jdbc.queryForMap("select * from scope_basis").toString().contains(basis.token()));
            consumer("observe,condition");
            assertEquals(basis.entries(), verify(basis.token()));
            assertThrows(UnauthorisedAccessException.class, () -> f.run(() -> {
                f.authority.require(a, "enumerate");
                return null;
            }));
            consumer("observe");
            assertEquals(basis.entries(), f.run(() -> service().observe(basis.token())));
            assertThrows(UnauthorisedAccessException.class, () -> verify(basis.token()));
            f.signIn("other");
            var denied = assertThrows(UnauthorisedAccessException.class, () -> verify(basis.token()));
            db.jdbc.update("update scope_instance set revision=?", UUID.randomUUID());
            assertEquals(denied.getMessage(), assertThrows(UnauthorisedAccessException.class,
                    () -> verify(basis.token())).getMessage());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void replacement(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var basis = acquire();
            f.run(() -> { f.catalog.delete(a); return null; });
            f.activate(f.define(a, f.select("one")));
            assertThrows(InvalidBasis.class, () -> verify(basis.token()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void revocation(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            f.signIn("reviewer");
            f.define(a, f.select("one"));
            f.define(b, f.ref(b,a));
            f.grant(new ScopeGrant(a,b));
            f.activate(f.catalog.stamp(a));
            f.activate(f.catalog.stamp(b));
            var basis = service().acquire(Set.of(b));
            f.protect("one");
            assertThrows(UnauthorisedAccessException.class, () -> service().acquire(Set.of(b)));
            assertThrows(InvalidBasis.class, () -> f.run(() -> service().verify(basis.token(), Set.of())));
            f.signIn("admin");
            db.jdbc.update("update scope_instance set active_generation=null where name='a'");
            assertThrows(InvalidBasis.class, () -> service().acquire(Set.of(b)));
            assertThrows(InvalidBasis.class, () -> f.run(() -> service().verify(basis.token(), Set.of())));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void expiry(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var valid = acquire();
            var shortLived = replica("service", "tenant", Duration.ofMillis(10)).acquire(Set.of(a));
            while (Instant.now().isBefore(shortLived.expiresAt())) Thread.sleep(1);
            assertThrows(InvalidBasis.class, () -> verify(shortLived.token()));
            service().acquire(Set.of(a));
            assertEquals(2, db.jdbc.queryForObject("select count(*) from scope_basis", Integer.class));
            assertEquals(valid.entries(), verify(valid.token()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void forgery(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var basis = acquire();
            assertThrows(InvalidBasis.class, () -> verify("wrong"));
            String token = basis.token();
            assertThrows(InvalidBasis.class, () -> verify((token.startsWith("a") ? "b" : "a") + token.substring(1)));
            db.jdbc.update("update scope_basis set expires_at=expires_at+1");
            assertThrows(InvalidBasis.class, () -> verify(token));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void unknownIssuerAndRestoreRotation(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var basis = acquire();
            for (var other : List.of(replica("restored","tenant",Duration.ofHours(1)),
                    replica("service","other",Duration.ofHours(1)), replica("","",Duration.ofHours(1)))) {
                assertThrows(InvalidBasis.class, () -> f.run(() -> other.verify(basis.token(), Set.of())));
            }
            assertThrows(InvalidBasis.class, () -> replica("","",Duration.ofHours(1)).acquire(Set.of(a)));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void missingRequiredEntry(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var basis = acquire();
            assertThrows(InvalidBasis.class, () -> f.run(() -> service().verify(basis.token(), Set.of(f.c))));
            assertThrows(InvalidBasis.class, () -> service().acquire(Set.of()));
            f.limits.setInput(1);
            assertThrows(InvalidBasis.class, () -> service().acquire(Set.of(a,b)));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void alteredVector(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var basis = acquire();
            assertThrows(InvalidBasis.class, () -> f.run(() ->
                    service().verify(basis.token(), Set.of(a), basis.entries().reversed())));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void staleExtra(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var basis = acquire();
            db.jdbc.update("update scope_instance set revision=? where name='b'", UUID.randomUUID());
            assertThrows(InvalidBasis.class, () -> verify(basis.token()));
            var next = service().acquire(Set.of(a));
            db.jdbc.update("update scope_fence set epoch=epoch+1 where fence_key='partition:all'");
            assertThrows(InvalidBasis.class, () -> verify(next.token()));
            assertThrows(InvalidBasis.class, () -> service().acquire(Set.of(a)));
        }
    }
}
