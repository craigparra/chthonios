package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.sdk.ResourceEvent;
import org.chthonios.iac.service.*;
import org.chthonios.iac.service.controller.*;
import org.chthonios.iac.service.publication.*;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScopeWriterTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    static final String API = "iac.chthonios.org/v1";
    static final String KIND = "Resource";
    static final ResourceSelectors EMPTY = ResourceSelectors.emptySet();
    final ScopeGraphTest f = new ScopeGraphTest();
    final GenericApplicationContext context = new GenericApplicationContext();
    final ResourceEvent events = mock(ResourceEvent.class);
    DatabaseResourceRepository repository;
    ResourceLocalCache cache;
    ResourceService service;
    RepositoryParticipation writer;
    BasisService bases;
    ConditionalCommit commits;
    @FunctionalInterface interface DeleteProbe { void run() throws Exception; }
    DeleteProbe afterDelete = () -> {};

    ScopeDatabase setup(String engine) throws Exception {
        return setup(engine, true);
    }

    private ScopeDatabase setup(String engine, boolean configured) throws Exception {
        return connect(new ScopeDatabase(engine, false), configured);
    }

    ScopeDatabase connect(ScopeDatabase source, boolean configured) throws Exception {
        var db = f.connect(source);
        repository = (DatabaseResourceRepository) f.repository;
        var registry = (ResourceRegistry) ReflectionTestUtils.getField(repository, "resourceRegistry");
        registry.setApplicationContext(context);
        cache = new ResourceLocalCache(repository);
        var maintenance = new ScopeMaintenance(db.jdbc, f.limits, f.catalog, f.graph,
                new CandidateIndex(db.jdbc, f.limits, f.catalog));
        bases = new BasisService(f.coordinator, new ScopeStore(db.jdbc), f.authority, f.graph, f.limits,
                new BasisRecords(db.jdbc, f.limits, "service", "tenant", java.time.Duration.ofMinutes(15)));
        commits = new ConditionalCommit(f.catalog, bases);
        writer = new RepositoryParticipation(f.coordinator, f.catalog, maintenance, f.authority, db.jdbc, cache, commits);
        context.registerBean(ResourceLocalCache.class, () -> cache);
        context.registerBean(RepositoryParticipation.class, () -> writer);
        context.registerBean(API + "/namespace/controller", ResourceController.class,
                () -> new StoreAndForwardController(new NoopController(API, "Namespace"), repository));
        @EffectContract.Contained
        class NestedWriter extends NoopController {
            NestedWriter() { super(API, KIND); }
            public Resource createResource(Resource resource) throws Exception {
                if ("fail".equals(resource.getMetadata().getName())) {
                    cache.getNamespaceParents("one");
                    throw new Exception("abort batch");
                }
                return resource;
            }
            public Object execute(String ns, String name, String verb, Object input) throws Exception {
                return repository.storeResource(item("indirect"));
            }
        }
        @EffectContract.Contained
        class PatchingStore extends StoreAndForwardController {
            PatchingStore() { super(new NestedWriter(), repository); }
            @Override public Resource deleteResource(String ns, String name) throws Exception {
                Resource deleted = super.deleteResource(ns, name);
                afterDelete.run();
                return deleted;
            }
            @Override public Resource patchResource(String ns, String name, Object spec) throws Exception {
                var resource = repository.queryResource(API, KIND, ns, name);
                resource.setSpec(spec);
                return repository.storeResource(resource, false);
            }
        }
        context.registerBean(API + "/resource/controller", ResourceController.class, PatchingStore::new);
        var transactions = new ResourceServiceTransactions(registry, repository, f.mapper, events, null, f.authenticator, null);
        service = new ResourceService(registry, repository, f.mapper, events, null, f.authenticator, null, transactions);
        context.registerBean("resourceService", ResourceService.class, () -> service);
        context.refresh();
        ReflectionTestUtils.setField(repository, "queryLimit", 128);
        ReflectionTestUtils.setField(repository, "participation", context.getBeanProvider(RepositoryParticipation.class));
        for (var target : List.of(service, transactions)) {
            ReflectionTestUtils.setField(target, "participation", writer);
            ReflectionTestUtils.setField(target, "maxRetries", 2);
        }
        var rule = new Rule(new TypeKey(API, KIND), List.of("one"), List.of());
        if (configured) f.activate(f.define(f.a, new ScopeDefinition(new Select(List.of(rule)), List.of())));
        return db;
    }

    @AfterEach void clear() { context.close(); f.clear(); }

    Resource item(String name) {
        return new Resource(API, KIND, new ResourceMetadata(name, "one", new HashMap<>(), new HashMap<>()), Map.of("a",1));
    }
    Stamp state() { return f.catalog.stamp(f.a); }
    boolean namespaceExists() { return !f.db.jdbc.queryForList("select id from resources where kind='namespace'").isEmpty(); }
    int publications() { return mockingDetails(events).getInvocations().size(); }
    Set<String> committedMembers() {
        return Set.copyOf(f.db.jdbc.queryForList("select resource_id from scope_member where generation=?",
                String.class, Objects.requireNonNull(state().generation())));
    }
    String transition(Change c) {
        return c.before().map(i -> i.address().name()).orElse("") + ">" + c.after().map(i -> i.address().name()).orElse("");
    }

    @ParameterizedTest @MethodSource("engines")
    void allPaths(String engine) throws Exception {
        try (var db = setup(engine)) {
            var a = item("a");
            var b = item("b");
            var expectedImages = List.of(">a", ">b", "a>a", "b>b", "b>c", "c>");
            var captured = f.run(() -> {
                var batch = repository.storeResources(List.of(a,b));
                a.setSpec(Map.of("a",2));
                repository.storeResource(a, false);
                b.setSpec(Map.of("b",2));
                repository.updateWithIndexes(b,batch.getLast().id);
                repository.moveResource(API,"one",KIND,"b","two","c");
                repository.deleteResource(API,KIND,"two","c");
                return f.coordinator.current().changes().stream().map(this::transition).toList();
            });
            assertEquals(expectedImages, captured);
            var saved = repository.queryResource(API,KIND,"one","a");
            var expectedMembership = Set.of(saved.id);
            assertEquals(expectedMembership, committedMembers());
            assertEquals(0, publications());
            var before = state();
            repository.storeResource(a, false);
            repository.reIndex(db.jdbc.queryForMap("select * from resources where id=?", saved.id));
            assertEquals(before,state());
            a.setSpec(Map.of("a",3));
            repository.storeResource(a, false);
            assertNotEquals(before,state());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void batchFailure(String engine) throws Exception {
        try (var db = setup(engine)) {
            var before = state();
            var failure = assertThrows(Exception.class, () -> service.insertOrUpdate(List.of(item("a"),item("fail")),false,EMPTY));
            assertEquals("abort batch", failure.getMessage());
            assertFalse(namespaceExists());
            assertEquals(before, state());
            assertEquals(0, publications());
            assertNull(ReflectionTestUtils.invokeMethod(ReflectionTestUtils.getField(cache, "namespaces"), "loaded"));
            assertTrue(db.jdbc.queryForList("select id from resources").isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void servicePaths(String engine) throws Exception {
        try (var db = setup(engine)) {
            service.insertOrUpdate(List.of(item("a"),item("b")),false,EMPTY);
            assertTrue(namespaceExists());
            assertEquals(2, committedMembers().size());
            var revision = state();
            int count = publications();
            service.link(API,"one",KIND,"a",API,"one",KIND,"b","left","right",true,EMPTY);
            assertEquals(revision, state());
            assertEquals(count, publications());
            var names = f.run(() -> {
                service.link(API,"one",KIND,"a",API,"one",KIND,"b","left","right",false,EMPTY);
                assertEquals(count, publications());
                return f.coordinator.current().changes().stream()
                        .map(c -> c.after().orElseThrow().address().name()).distinct().toList();
            });
            assertEquals(List.of("a","b"), names);
            assertTrue(Resource.Annotations.getRelations(repository.queryResource(API,KIND,"one","b")).endsWith("/a/right"));
            assertNotEquals(revision, state());
            revision = state();
            service.label(API,"one",KIND,"a", Map.of("team","a"),false,EMPTY);
            assertNotEquals(revision, state());
            revision = state();
            service.annotate(API,"one",KIND,"a",Map.of("extra","1"),false,EMPTY);
            assertNotEquals(revision, state());
            revision = state();
            service.patch(API,"one",KIND,"a",Map.of("a",5),false);
            assertNotEquals(revision, state());
            revision = state();
            service.transform(API,"one",KIND,"a",false,EMPTY);
            assertEquals(revision, state());
            service.execute(API,"one",KIND,"a","indirect",null,false);
            assertEquals(3, committedMembers().size());
            service.move(API,"one",KIND,"a","two","moved");
            assertEquals(2, committedMembers().size());
            service.deleteCollection(API,"one",KIND,EMPTY,false,0,100);
            assertTrue(committedMembers().isEmpty());
            for (String kind : List.of("ResourceScope","ResourceScopeBinding","ResourceScopePolicy","ResourceScopePolicyBinding")) {
                assertThrows(org.chthonios.core.lang.BadRequestException.class,
                        () -> repository.moveResource(API,"one",kind.toLowerCase(Locale.ROOT),"a","two","b"));
            }
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void nestedFailureAndRetry(String engine) throws Exception {
        try (var db = setup(engine)) {
            var before = state();
            assertThrows(org.springframework.transaction.UnexpectedRollbackException.class, () -> f.run(() -> {
                service.create(item("a"));
                assertThrows(Exception.class, () -> service.create(item("fail")));
                return null;
            }));
            assertEquals(before, state());
            assertTrue(committedMembers().isEmpty());
            assertEquals(0,publications());
            var attempts = new ArrayList<List<Request>>();
            var original = item("a");
            f.run(() -> {
                var result = service.create(original);
                assertEquals(1, Resource.Annotations.get(result, Resource.Annotations.REVISION));
                attempts.add(f.coordinator.current().requests());
                if (attempts.size() == 1) throw new java.sql.SQLException("retry", "40001");
                return null;
            });
            assertEquals(2, attempts.size());
            assertEquals(attempts.getFirst(),attempts.getLast());
            assertEquals(1,publications());
            assertEquals(1, committedMembers().size());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void currentProducerAndCas(String engine) throws Exception {
        try (var db = setup(engine)) {
            var a = repository.storeResource(item("a"));
            var row = db.jdbc.queryForMap("select * from resources where id=?", a.id);
            a.setSpec(Map.of("a", 3));
            repository.storeResource(a,false);
            var before = state();
            repository.reIndex(row);
            assertEquals(before, state());
            assertEquals(Map.of("a",3), repository.queryResource(API,KIND,"one","a").getSpec());

            var policy = new ResourceIndexPolicy();
            policy.setApiVersion(API);
            policy.setKind("ResourceIndexPolicy");
            policy.setMetadata(new GlobalMetadata(KIND));
            policy.setSpec(new ResourceIndexPolicySpec(List.of(
                    new ResourceIndexPolicySpecItem("key","s0",new ExpressionSpec("groovy","unsafe")))));
            assertThrows(IllegalArgumentException.class, () -> f.run(() -> {
                repository.storeResource(policy);
                var image = writer.image(db.jdbc.queryForMap("select * from resources where id=?", a.id));
                assertTrue(image.index("key").isNull());
                repository.reIndex(row);
                return null;
            }));
            assertEquals(before,state());
            assertNull(cache.getResourceIndexPolicy(API,KIND));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void previewBindsCollectionAndActualTargets(String engine) throws Exception {
        try (var db = setup(engine)) {
            service.insertOrUpdate(List.of(item("a"),item("b")),false,EMPTY);
            var before = state();
            int announced = publications();
            var preview = new Request("preview","check",f.a, Optional.empty(),true);
            org.chthonios.core.lang.ThreadLocalState.headers.get().put(org.chthonios.core.bus.Headers.IAC_DRY_RUN,"true");
            var stale = item("a");
            Resource.Annotations.add(stale, Resource.Annotations.REVISION, 0);
            assertThrows(org.chthonios.core.lang.ConflictException.class, () -> service.insertOrUpdate(stale,true));
            var targets = f.coordinator.run(preview, () -> {
                service.deleteCollection(API,"one",KIND,EMPTY,true,0,100);
                assertEquals(0, db.jdbc.queryForObject("select count(*) from resources where kind='resource'",Integer.class));
                return f.coordinator.current().requests().stream().skip(1).map(Request::target).toList();
            });
            var type = new TypeKey(API,KIND);
            assertEquals(List.of(new Address(type,"one",""),new Address(type,"one","a"),
                    new Address(type,"one","b")),targets);
            assertEquals(before,state());
            assertEquals(announced,publications());
            assertEquals(2,committedMembers().size());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void persistedIndexes(String engine) throws Exception {
        try (var db = setup(engine)) {
            var policy = new ResourceIndexPolicy();
            policy.setApiVersion(API);
            policy.setKind("ResourceIndexPolicy");
            policy.setMetadata(new GlobalMetadata(KIND));
            policy.setSpec(new ResourceIndexPolicySpec(List.of(
                    new ResourceIndexPolicySpecItem("key","i0",new ExpressionSpec("groovy","value")))));
            repository.storeResource(policy);
            assertThrows(IllegalArgumentException.class, () -> repository.storeResource(item("a")));
            var trust = (IndexTrust) ReflectionTestUtils.getField(f.coordinator,"trust");
            trust.setApprovedProducers(Set.of(new IndexTrust.Approval("groovy","value",IndexTrust.VERSION)));
            ReflectionTestUtils.setField(f.catalog,"trust",trust);
            ReflectionTestUtils.setField(repository,"indexTrust",trust);
            f.catalog.checkProducers();
            var routes = mock(org.chthonios.iac.bus.ResourceOutputTransformerRoutes.class);
            when(routes.transform(eq("groovy(value)"),any(Resource.class),anyString())).thenReturn(2L,3L,3L);
            ReflectionTestUtils.setField(repository,"resourceOutputTransformerRoutes",routes);
            var a = repository.storeResource(item("a"));
            var revision = state();
            var captured = f.run(() -> {
                repository.reIndex(db.jdbc.queryForMap("select * from resources where id=?",a.id));
                return f.coordinator.current().changes().getFirst();
            });
            assertEquals(2L,captured.before().orElseThrow().index("key").asLong());
            assertEquals(3L,captured.after().orElseThrow().index("key").asLong());
            assertNotEquals(revision,state());
            revision = state();
            repository.reIndex(db.jdbc.queryForMap("select * from resources where id=?",a.id));
            assertEquals(revision,state());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void explicitDeliveryFollowsCommit(String engine) throws Exception {
        try (var db = setup(engine,false)) {
            var directory = mock(PublicationDirectory.class);
            var transport = mock(org.chthonios.knative.sdk.Knative.class);
            var publications = new ResourcePublications(f.mapper, "urn:test:iac");
            var publisher = new ExplicitPublisher(directory,f.authenticator,publications,db.jdbc,context,transport);
            var destination = new CloudEventDestination(new ResourceMetadata("reviews","one"),
                    new CloudEventDestinationSpec("test"));
            when(directory.resolve(new DestinationRef("one","reviews"))).thenReturn("test");
            var controller = new CloudEventDestinationController(new NoopController(API,PublishRequest.KIND) {
                @Override public Resource getResource(String namespace, String name) { return destination; }
            }, null, publisher, publications);
            context.getBeanFactory().registerSingleton(API + "/cloudeventdestination/controller",controller);
            var input = new PublishRequest("org.example.review","review",f.mapper.readTree("{}"),false);
            var attempts = new ArrayList<PublicationReceipt>();
            f.run(() -> {
                attempts.add((PublicationReceipt) service.execute(API,"one",PublishRequest.KIND,"reviews","publish",input,false));
                verifyNoInteractions(transport);
                if (attempts.size() == 1) throw new java.sql.SQLException("retry","40001");
                return null;
            });
            assertEquals(2,attempts.size());
            verify(transport).send(eq("test"),argThat(message -> message.id().equals(attempts.getLast().id())));
            assertEquals(1,publications());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void directInputsSurviveRetry(String engine) throws Exception {
        try (var db = setup(engine)) {
            var a = item("a");
            Resource.Annotations.add(a,"keep","yes");
            Resource.Annotations.add(a,"remove","gone");
            repository.storeResource(a);
            var update = item("a");
            Resource.Annotations.add(update,"remove",null);
            var create = item("new");
            var controller = context.getBean(API + "/resource/controller",ResourceController.class);
            var attempts = new ArrayList<Integer>();
            f.run(() -> {
                repository.storeResource(update,false);
                var result = controller.createResource(create);
                attempts.add((Integer) Resource.Annotations.get(result,Resource.Annotations.REVISION));
                if (attempts.size() == 1) throw new java.sql.SQLException("retry","40001");
                return null;
            });
            var saved = repository.queryResource(API,KIND,"one","a");
            assertAll(() -> assertEquals(List.of(1,1),attempts),
                    () -> assertEquals(Map.of("keep","yes"),saved.getMetadata().getAnnotations()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void failedPublicationDoesNotLeaveStaleRoles(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.protect("one");
            f.signIn("admin");
            assertNotNull(cache.getRole("one","root"));
            doThrow(new IllegalStateException("queue full")).when(events)
                    .publishEvent(any(Resource.class),anyString(),any(),any());
            var failure = assertThrows(IllegalStateException.class, () -> f.run(() -> {
                service.create(item("a"));
                repository.deleteResource(ScopeGraphTest.RBAC,"Role","one","root");
                return null;
            }));
            assertEquals("Failed to announce committed resource change",failure.getMessage());
            assertEquals(1,committedMembers().size());
            assertNull(cache.getRole("one","root"));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void directMoveChecksEachAddressWithoutScopes(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.run(() -> { f.catalog.delete(f.a); return null; });
            assertTrue(db.jdbc.queryForList("select 1 from scope_instance").isEmpty());
            var stored = repository.storeResource(item("a"));
            f.signIn("reader");
            for (String ns : List.of("one","two")) {
                f.protect(ns);
                assertThrows(org.chthonios.core.lang.UnauthorisedAccessException.class,
                        () -> repository.moveResource(API,"one",KIND,"a","two","b"));
                assertEquals(stored.id,repository.queryResource(API,KIND,"one","a").id);
            }
            f.signIn("admin");
            assertEquals(stored.id,repository.moveResource(API,"one",KIND,"a","two","b").id);
        }
    }
}
