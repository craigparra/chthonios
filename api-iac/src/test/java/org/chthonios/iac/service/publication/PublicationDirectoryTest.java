package org.chthonios.iac.service.publication;

import org.apache.camel.cluster.CamelClusterMember;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.operator.PublicationConfigurationOperator;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
class PublicationDirectoryTest {
    private final DestinationRef analytics = new DestinationRef("default", "analytics");
    private final CloudEventDestination destination = new CloudEventDestination(
            new ResourceMetadata("analytics", "default"), new CloudEventDestinationSpec("remote"));
    private final ResourcePublicationPolicy policy = new ResourcePublicationPolicy(new GlobalMetadata("exports"),
            new ResourcePublicationPolicySpec(List.of(analytics), null, null));
    private final Resource statement = new Resource("context.chthonios.org/v1", "Statement", new ResourceMetadata("test", "orders"));
    private final ResourceRule create = new ResourceRule(List.of("create"), List.of("Statement"), null, List.of("context.chthonios.org"));
    private final PublicationSettings settings = new PublicationSettings();
    private final AtomicLong clock = new AtomicLong();
    private final AtomicInteger loads = new AtomicInteger();
    private final List<Resource> rows = new ArrayList<>();
    private final ResourceRegistry registry = mock(ResourceRegistry.class);
    private final PublicationDirectory.Connections connections = Set.of("local", "remote", "other")::contains;

    private ResourcePublicationPolicyBinding binding(String namespace, String name, ResourceRule rule) {
        return new ResourcePublicationPolicyBinding(new ResourceMetadata(name, namespace),
                new ResourcePublicationPolicyBindingSpec(new ResourceRef("ResourcePublicationPolicy", "exports", "iac.chthonios.org"), List.of(rule)));
    }

    private PublicationDirectory directory() throws Exception {
        when(registry.getCanonicalKind(anyString())).thenAnswer(call -> call.getArgument(0));
        return new PublicationDirectory(settings, new PublicationRules(registry), connections,
                () -> { loads.incrementAndGet(); return List.copyOf(rows); }, clock::get);
    }

    @Test
    void firstAndLastPolicy() throws Exception {
        var directory = directory();
        assertEquals(PublicationSettings.Mode.AUTO, settings.getMode());
        assertEquals(Duration.ofSeconds(30), settings.getRefreshInterval());
        assertEquals(Duration.ofSeconds(60), settings.getMaxAge());
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
        settings.setDefaultConnection("unknown");
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
        settings.setDefaultConnection("local");
        directory.invalidate();
        assertTrue(directory.select(statement, "create").isEmpty());
        directory.refresh();
        var selected = directory.select(statement, "create");
        assertEquals(Set.of("local"), Set.copyOf(selected.values()));
        assertThrows(IllegalStateException.class, () -> directory.resolve(selected.keySet().iterator().next()));

        rows.add(new CloudEventDestination(new ResourceMetadata("broken", "orders"), new CloudEventDestinationSpec("unconfigured")));
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
        rows.clear();
        rows.addAll(List.of(destination, policy));
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
        rows.add(binding("orders", "one", create));
        rows.add(binding("orders", "two", create));
        directory.refresh();
        assertEquals(Map.of(analytics, "remote"), directory.select(statement, "create"));
        assertTrue(directory.select(statement, "update").isEmpty());
        var second = new DestinationRef("ledger", "analytics");
        rows.add(new CloudEventDestination(new ResourceMetadata("analytics", "ledger"), new CloudEventDestinationSpec("other")));
        policy.getSpec().setDestinations(List.of(analytics, second));
        directory.refresh();
        assertEquals(Map.of(analytics, "remote", second, "other"), directory.select(statement, "create"));
        settings.setMode(PublicationSettings.Mode.DISABLED);
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
        assertEquals("remote", directory.resolve(analytics));
        settings.setMode(PublicationSettings.Mode.RESTRICTED);
        directory.refresh();
        assertEquals(2, directory.select(statement, "create").size());
        rows.removeIf(r -> r instanceof ResourcePublicationPolicyBinding || r == policy);
        directory.invalidate();
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
        settings.setMode(PublicationSettings.Mode.AUTO);
        directory.invalidate();
        assertTrue(directory.select(statement, "create").isEmpty());
        directory.refresh();
        assertEquals(Set.of("local"), Set.copyOf(directory.select(statement, "create").values()));
    }

    @Test
    void immutableNamesWildcardsAndGlobalScope() throws Exception {
        var rule = new ResourceRule(List.of("*"), List.of("*"), new ArrayList<>(List.of("test")), List.of("*"));
        rows.addAll(List.of(destination, policy, binding("orders", "local", rule), binding("default", "global", rule)));
        var directory = directory();
        directory.refresh();
        rule.getResourceNames().clear();
        policy.getSpec().setDestinations(List.of());
        destination.getSpec().setConnectionRef("other");
        clearInvocations(registry);
        for (int i = 0; i < 100; i++) {
            assertEquals(Map.of(analytics, "remote"), directory.select(statement, "send"));
            assertEquals(Map.of(analytics, "remote"), directory.select(new Namespace(new GlobalMetadata("test")), "delete"));
        }
        statement.getMetadata().setName("different");
        assertTrue(directory.select(statement, "send").isEmpty());
        statement.setMetadata(new ResourceMetadata("test", "child"));
        assertTrue(directory.select(statement, "send").isEmpty());
        assertEquals(1, loads.get());
        verifyNoInteractions(registry);
    }

    private PublicationSnapshot indexed(ResourceRule rule, int expectedEntries) throws Exception {
        when(registry.getCanonicalKind(anyString())).thenAnswer(call -> call.getArgument(0));
        var snapshot = new PublicationSnapshot(List.of(destination, policy, binding("orders", "terms", rule)),
                new PublicationRules(registry), settings, connections);
        // Count stored references as well as keys. A repeated term may otherwise amplify a single list.
        var index = (Map<?, ?>) ReflectionTestUtils.getField(snapshot, "index");
        assertNotNull(index);
        assertEquals(expectedEntries, index.values().stream().mapToInt(entries -> ((Collection<?>) entries).size()).sum());
        return snapshot;
    }

    @Test
    void identityKindPublicationOnlyMatchesItsConfiguredApiGroup() throws Exception {
        var groups = List.of("alpha.test", "beta.test", "rbac.chthonios.org");
        for (String kind : List.of("User", "Group")) {
            for (String selected : groups) {
                var rule = new ResourceRule(List.of("create"), List.of(kind), null, List.of(selected));
                var snapshot = indexed(rule, 3);
                for (String group : groups) {
                    var changed = new Resource(group + "/v1", kind, statement.getMetadata());
                    assertEquals(group.equals(selected) ? Map.of(analytics, "remote") : Map.of(),
                            snapshot.select(changed, "create"));
                }
            }
        }
    }

    @Test
    void repeatedAndWildcardAlternativesIndexOncePerDimension() throws Exception {
        var repeated = new ResourceRule(Collections.nCopies(32, "create"), Collections.nCopies(32, "Statement"),
                null, Collections.nCopies(32, "context.chthonios.org"));
        var exact = indexed(repeated, 3);
        assertEquals(Map.of(analytics, "remote"), exact.select(statement, "create"));
        assertTrue(exact.select(statement, "update").isEmpty());
        var many = Collections.nCopies(1024, "*");
        var wildcard = indexed(new ResourceRule(many, many, null, many), 3);
        assertEquals(Map.of(analytics, "remote"), wildcard.select(statement, "send"));
        var alternatives = List.of("irrelevant", "*", "other", "*");
        var any = indexed(new ResourceRule(alternatives, alternatives, alternatives, alternatives), 3);
        assertEquals(Map.of(analytics, "remote"), any.select(statement, "update"));
    }

    @Test
    void distinctAlternativesUseLinearSpaceAndRequireTheSameRule() throws Exception {
        var terms = java.util.stream.IntStream.range(0, 32).mapToObj(i -> "term" + i).toList();
        var snapshot = indexed(new ResourceRule(terms, terms, null, terms), 3 * terms.size());
        var changed = new Resource("term31/v1", "term17", statement.getMetadata());
        assertEquals(Map.of(analytics, "remote"), snapshot.select(changed, "term0"));
        assertTrue(snapshot.select(changed, "other").isEmpty());
        rows.addAll(List.of(destination, policy, binding("orders", "create", create),
                binding("orders", "others", new ResourceRule(terms, terms, null, terms))));
        var directory = directory();
        directory.refresh();
        assertTrue(directory.select(statement, "term0").isEmpty());
        assertTrue(directory.select(changed, "create").isEmpty());

        // Only exercise a billion combinations after the bounded check above has passed.
        var many = java.util.stream.IntStream.range(0, 1024).mapToObj(i -> "term" + i).toList();
        var large = indexed(new ResourceRule(many, many, null, many), 3 * many.size());
        assertEquals(Map.of(analytics, "remote"), large.select(changed, "term1023"));
    }

    @Test
    void expiryAndRevalidation() throws Exception {
        settings.setDefaultConnection("local");
        var directory = directory();
        directory.refresh();
        rows.addAll(List.of(policy, destination, binding("orders", "create", create)));
        clock.set(Duration.ofSeconds(60).toNanos());
        assertTrue(directory.select(statement, "create").isEmpty());
        directory.refresh();
        assertEquals(Map.of(analytics, "remote"), directory.select(statement, "create"));
        var update = new ResourceRule(List.of("update"), List.of("Statement"), null, List.of("context.chthonios.org"));
        policy.getSpec().setRules(List.of(update));
        rows.add(binding("orders", "update", update));
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
        assertEquals(Map.of(analytics, "remote"), directory.select(statement, "update"));
        rows.remove(destination);
        directory.refresh();
        assertTrue(directory.select(statement, "update").isEmpty());
        assertThrows(IllegalStateException.class, () -> directory.resolve(analytics));
        rows.remove(policy);
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
    }

    @Test
    void staleEmptyReadCannotWin() throws Exception {
        settings.setDefaultConnection("local");
        for (var action : List.of("invalidate", "leadership", "overlap")) {
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            rows.clear();
            var directory = new PublicationDirectory(settings, new PublicationRules(registry), connections, () -> {
                var read = List.copyOf(rows);
                if (read.isEmpty()) {
                    started.countDown();
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                }
                return read;
            }, clock::get);
            var slow = Thread.startVirtualThread(directory::refresh);
            assertTrue(started.await(5, TimeUnit.SECONDS));
            rows.addAll(List.of(destination, policy));
            switch (action) {
                case "invalidate" -> directory.invalidate();
                case "leadership" -> directory.leadershipChanged(false);
                case "overlap" -> directory.refresh();
            }
            release.countDown();
            assertTrue(slow.join(Duration.ofSeconds(5)));
            assertTrue(directory.select(statement, "create").isEmpty());
            if (action.equals("overlap")) assertEquals("remote", directory.resolve(analytics));
        }
    }

    @Test
    void failedOrSlowLoadsCannotProveAbsence() {
        settings.setDefaultConnection("local");
        var directory = new PublicationDirectory(settings, new PublicationRules(registry), connections, () -> {
            switch (loads.incrementAndGet()) {
                case 2 -> throw new IllegalStateException();
                case 3 -> clock.addAndGet(settings.getMaxAge().toNanos());
            }
            return List.of();
        }, clock::get);
        directory.refresh();
        assertFalse(directory.select(statement, "create").isEmpty());
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
        directory.refresh();
        assertTrue(directory.select(statement, "create").isEmpty());
    }

    @Test
    void localAndPeerChangesInvalidate() throws Exception {
        settings.setDefaultConnection("local");
        var directory = directory();
        var cache = new ResourceLocalCache(null, directory);
        var operator = new PublicationConfigurationOperator(cache, directory, settings);
        try (var camel = new DefaultCamelContext()) {
            for (var resource : List.of(destination, policy, binding("orders", "create", create))) {
                directory.refresh();
                cache.onChange(resource, "create");
                assertTrue(directory.select(statement, "create").isEmpty());
                directory.refresh();
                var event = new DefaultExchange(camel);
                event.getIn().setHeader(IAC_EVENT_API_VERSION, resource.getApiVersion());
                event.getIn().setHeader(IAC_EVENT_KIND, resource.getKind());
                event.getIn().setHeader(IAC_EVENT_VERB, "delete");
                event.getIn().setBody(resource);
                assertEquals(Boolean.TRUE, ReflectionTestUtils.invokeMethod(operator, "filter", event));
                operator.process(event);
                assertTrue(directory.select(statement, "create").isEmpty());
            }
        }
    }

    @Test
    void takeoverRefreshesBeforeGrantingNativeAccess() throws Exception {
        settings.setDefaultConnection("local");
        rows.add(destination);
        var directory = directory();
        var operator = new PublicationConfigurationOperator(new ResourceLocalCache(null, directory), directory, settings);
        operator.leadershipChanged(null, null);
        assertTrue(directory.select(statement, "create").isEmpty());
        assertEquals("remote", directory.resolve(analytics));
        rows.add(policy);
        var leader = mock(CamelClusterMember.class);
        when(leader.isLocal()).thenReturn(true);
        operator.leadershipChanged(null, leader);
        assertTrue(directory.select(statement, "create").isEmpty());
        rows.remove(policy);
        operator.leadershipChanged(null, null);
        assertTrue(directory.select(statement, "create").isEmpty());
        operator.leadershipChanged(null, leader);
        assertFalse(directory.select(statement, "create").isEmpty());
        operator.stopDirectory();
    }

    @Test
    void committedChangesCoalesceWhileAnObsoleteReadIsInFlight() throws Exception {
        settings.setDefaultConnection("local");
        var reading = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var replaced = new CountDownLatch(1);
        var directory = new PublicationDirectory(settings, new PublicationRules(registry), connections, () -> {
            int load = loads.incrementAndGet();
            if (load == 2) {
                reading.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException();
            }
            if (load == 3) replaced.countDown();
            return load < 3 ? List.of() : List.of(policy, destination);
        }, clock::get);
        var cache = new ResourceLocalCache(null, directory);
        try {
            directory.leadershipChanged(true);
            assertFalse(directory.select(statement, "create").isEmpty());
            cache.onChange(destination, "create");
            assertTrue(reading.await(5, TimeUnit.SECONDS));
            assertTrue(directory.select(statement, "create").isEmpty());
            for (int i = 0; i < 50; i++) cache.onChange(policy, "update");
            release.countDown();
            assertTrue(replaced.await(5, TimeUnit.SECONDS));
            org.awaitility.Awaitility.await().ignoreException(IllegalStateException.class).atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertEquals("remote", directory.resolve(analytics)));
            assertTrue(directory.select(statement, "create").isEmpty());
            assertEquals(3, loads.get());
        } finally {
            release.countDown();
            directory.stop();
        }
    }

    @Test
    void readsAllThreeKindsFromH2(@Autowired @Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc,
                                 @Autowired DatabaseResourceRepository repository,
                                 @Autowired PublicationRules rules, @Autowired ObjectMapper mapper) {
        var directory = new PublicationDirectory(settings, rules, Optional.of(connections), jdbc, repository);
        var prefix = UUID.randomUUID().toString();
        try {
            for (var resource : List.of(destination, policy, binding("orders", "create", create))) {
                var metadata = resource.getMetadata();
                jdbc.update("""
                        insert into resources (id, api_version, kind, kind_val, namespace, namespace_val, name, name_val, spec)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, prefix + resource.getKind(), resource.getApiVersion(), resource.getKind().toLowerCase(Locale.ROOT),
                        resource.getKind(), metadata.getNamespace(), metadata.getNamespace(), metadata.getName(),
                        metadata.getName(), mapper.writeValueAsBytes(resource.getSpec()));
            }
            directory.refresh();
            assertEquals(Map.of(analytics, "remote"), directory.select(statement, "create"));
            assertEquals("remote", directory.resolve(analytics));
        } finally {
            jdbc.update("delete from resources where id like ?", prefix + "%");
        }
    }
}
