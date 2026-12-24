package org.chthonios.iac.conf;

import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.Ready;
import org.chthonios.datastore.sdk.Datastore;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.Cryptograph;
import org.chthonios.iac.model.core.CryptographSpec;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.model.core.ResultList;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.service.ResourceLocalCache;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link ResourceInitialiser}: priming an empty database, and leaving a primed one alone.
 */
class ResourceInitialiserTests {

    private final StubCache cache = new StubCache();
    private final StubResources resources = new StubResources();
    private final StubDatastore datastore = new StubDatastore();
    private final StubRoot root = new StubRoot();

    private ResourceInitialiser primer(String passphrase) {
        return primer(passphrase, false);
    }

    private ResourceInitialiser primer(String passphrase, boolean primed) {
        var primer = new ResourceInitialiser(cache, resources, new ObjectMapper(), new YAMLFactory(),
                new StubReady(), datastore, root, primed);
        ReflectionTestUtils.setField(primer, "passphrase", passphrase);
        return primer;
    }

    @Test
    void emptyDatabaseIsPrimedWithTheConfiguredPassphrase() throws Exception {
        primer("my-passphrase").run();

        assertEquals(0, datastore.calls, "no mnemonic is generated when a passphrase is configured");
        var cryptograph = (Cryptograph) resources.requests.getFirst().getResources();
        assertEquals(ResourceInitialiser.CRYPTOGRAPH_NAME, cryptograph.getMetadata().getName());
        assertEquals("my-passphrase", cryptograph.getSpec().getKey());
        assertTrue(resources.headers.stream().allMatch(h -> "my-passphrase".equals(h.get(IAM_PASSPHRASE))));
        assertPrimerKindsLoaded();
        assertTrue(cache.cleared);
    }

    @Test
    void emptyDatabaseIsPrimedWithAGeneratedPassphrase() throws Exception {
        primer("").run();

        assertEquals(4, datastore.calls);
        var cryptograph = (Cryptograph) resources.requests.getFirst().getResources();
        assertEquals("word-pair-1-word-pair-2-word-pair-3-word-pair-4", cryptograph.getSpec().getKey());
        assertTrue(resources.headers.stream().allMatch(h -> cryptograph.getSpec().getKey().equals(h.get(IAM_PASSPHRASE))));
        assertPrimerKindsLoaded();
    }

    @Test
    void primedDatabaseWithMatchingPassphraseLoadsNothing() throws Exception {
        cache.cryptograph = cryptograph("my-passphrase");

        primer("my-passphrase").run();

        assertTrue(resources.requests.isEmpty());
    }

    @Test
    void primedDatabaseWithoutPassphraseLoadsNothing() throws Exception {
        cache.cryptograph = cryptograph("my-passphrase");

        primer("").run();

        assertTrue(resources.requests.isEmpty());
        assertEquals(0, datastore.calls);
    }

    @Test
    void primedDatabaseWithAnotherPassphraseStartsAndLoadsNothing() throws Exception {
        cache.cryptograph = cryptograph("my-passphrase");

        assertDoesNotThrow(() -> primer("not-my-passphrase").run());
        assertTrue(resources.requests.isEmpty());
        assertEquals(0, datastore.calls);
    }

    @Test
    void aPrimedDatabaseGetsOnlyItsCryptograph() throws Exception {
        cache.bindings = Map.of("*/*", List.of(new RoleBinding()));

        primer("my-passphrase", true).run();

        assertEquals(List.of("my-passphrase"), root.keys);
        assertTrue(resources.requests.isEmpty());
        assertTrue(cache.cleared);
    }

    @Test
    void aPrimedDatabaseWithACryptographIsLeftAlone() throws Exception {
        cache.bindings = Map.of("*/*", List.of(new RoleBinding()));
        cache.cryptograph = cryptograph("my-passphrase");

        primer("my-passphrase", true).run();

        assertTrue(root.keys.isEmpty());
        assertTrue(resources.requests.isEmpty());
    }

    @Test
    void aPrimedDatabaseWithoutRoleBindingsStopsTheServer() {
        var e = assertThrows(IllegalStateException.class, () -> primer("my-passphrase", true).run());

        assertEquals("chthonios.service.iac.primed is set, but the database has no role bindings.", e.getMessage());
        assertTrue(root.keys.isEmpty());
    }

    @Test
    void aPrimedDatabaseNeedsAPassphrase() {
        cache.bindings = Map.of("*/*", List.of(new RoleBinding()));

        var e = assertThrows(IllegalStateException.class, () -> primer("", true).run());

        assertEquals("chthonios.service.iac.primed is set, but chthonios.passphrase is empty.", e.getMessage());
        assertTrue(root.keys.isEmpty());
        assertEquals(0, datastore.calls, "no passphrase is generated");
    }

    @Test
    void rolesLoadLastSoTheirKindsExist() {
        assertEquals(List.of("role", "role-binding"),
                ResourceInitialiser.PRIMER_KINDS.subList(ResourceInitialiser.PRIMER_KINDS.size() - 2,
                        ResourceInitialiser.PRIMER_KINDS.size()));
    }

    /** The cryptograph, then one request per primer kind, in order, carrying every file of that kind. */
    private void assertPrimerKindsLoaded() throws Exception {
        var kinds = resources.requests.stream().skip(1)
                .map(r -> (List<?>) r.getResources())
                .map(items -> ((Map<?, ?>) items.getFirst()).get("kind"))
                .toList();
        assertEquals(List.of("ApiGroup", "ResourceSchema", "Namespace", "Aliases", "ResourceLogPolicy", "ResourceIndexPolicy"), kinds);
        var loaded = ((List<?>) resources.requests.get(2).getResources()).stream()
                .map(item -> ((Map<?, ?>) ((Map<?, ?>) item).get("metadata")).get("name").toString())
                .sorted().toList();
        var expected = new ArrayList<String>();
        var mapper = new ObjectMapper(new YAMLFactory());
        for (var file : new PathMatchingResourcePatternResolver()
                .getResources("classpath*:org/chthonios/iac/resource-schema/*.yaml")) {
            try (var input = file.getInputStream(); var docs = mapper.readerFor(JsonNode.class).<JsonNode>readValues(input)) {
                while (docs.hasNext()) {
                    var doc = docs.next();
                    expected.add(doc.path("metadata").path("name").asString());
                }
            }
        }
        assertEquals(expected.stream().sorted().toList(), loaded, "every resource schema document");
        for (var kind : List.of("CloudEventDestination", "ResourcePublicationPolicy", "ResourcePublicationPolicyBinding")) {
            var name = "iac-chthonios-org-v1-" + kind;
            assertTrue(loaded.containsAll(List.of(name, name + "-update")), kind);
        }
    }

    /** An existing Cryptograph; the primer only checks that it is there. */
    private Cryptograph cryptograph(String key) {
        var spec = new CryptographSpec(key, "passphrase", "salt", 1);
        return new Cryptograph(new ResourceMetadata(ResourceInitialiser.CRYPTOGRAPH_NAME, null), spec);
    }

    static class StubCache extends ResourceLocalCache {
        Cryptograph cryptograph;
        boolean cleared;
        Map<String, List<RoleBinding>> bindings = Map.of();

        StubCache() {
            super(null);
        }

        @Override
        public Cryptograph getCryptograph(String name) {
            return cryptograph;
        }

        @Override
        public Map<String, List<RoleBinding>> getRoleBindingsKindXRefMap() {
            return bindings;
        }

        @Override
        public void clear() {
            cleared = true;
        }
    }

    static class StubResources extends Resources {
        final List<CreateResourcesRequest> requests = new ArrayList<>();
        final List<Map<String, String>> headers = new ArrayList<>();

        @Override
        public RemoteExchange<ResultList> insertOrUpdate(Map<String, String> headers, CreateResourcesRequest request, boolean dryRun) {
            this.headers.add(Map.copyOf(headers));
            this.requests.add(request);
            return new RemoteExchange<>();
        }
    }

    static class StubDatastore extends Datastore {
        int calls;

        @Override
        public RemoteExchange<String> mnemonic(String salt) {
            return new RemoteExchange<>("word-pair-" + (++calls));
        }
    }

    static class StubRoot extends RootCryptograph {
        final List<String> keys = new ArrayList<>();

        StubRoot() {
            super(null, null, null);
        }

        @Override
        public void create(String key) {
            keys.add(key);
        }
    }

    static class StubReady extends Ready {
        @Override
        public void awaitLeaderElections() {
        }
    }
}
