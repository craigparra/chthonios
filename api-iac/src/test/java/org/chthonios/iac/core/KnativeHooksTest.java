package org.chthonios.iac.core;

import org.apache.camel.ProducerTemplate;
import org.apache.camel.spring.SpringCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.bus.ExpressionRoutes;
import org.chthonios.iac.bus.PredicateRoutes;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.rbac.*;
import org.chthonios.iac.sdk.ResourceKnativeEvent;
import org.chthonios.iac.service.*;
import org.chthonios.iac.service.controller.*;
import org.chthonios.iac.service.operator.RouteOperator;
import org.chthonios.iac.service.operator.RuleSessionExecutionOperator;
import org.chthonios.iac.service.publication.*;
import org.chthonios.knative.model.Publication;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.support.TestPropertySourceUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.util.*;
import java.util.concurrent.*;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnativeHooksTest {
    private static final String API = "iac.chthonios.org/v1";
    private static final String SOURCE = "urn:test:iac";
    private static final String TYPE = "knative/iac.lrs.create.lvmcreation";
    private static final String RULE = """
            package launch.rules
            import org.chthonios.iac.model.core.Resource
            rule "send" when $lrs : Resource() then
                knative.sendCloudEventTo("sales/ledger", cloudEventSource, "%s", null, $lrs);
            end
            """.formatted(TYPE);
    private static final String GROOVY = """
            exchange.getProperty('knative').sendCloudEventTo('sales/ledger',
                exchange.getProperty('cloudEventSource'), '%s', null, body)
            return true
            """.formatted(TYPE);
    private final AnnotationConfigApplicationContext app = new AnnotationConfigApplicationContext();
    private final ObjectMapper mapper = new ObjectMapper();
    private final ResourceRegistry registry = mock(ResourceRegistry.class);
    private final ResourceRepository repo = mock(ResourceRepository.class);
    private final ResourceLocalCache cache = mock(ResourceLocalCache.class);
    private final ResourceService service = mock(ResourceService.class);
    private final PublicationSettings settings = new PublicationSettings();
    private final List<Publication> accepted = new CopyOnWriteArrayList<>();
    private final BlockingQueue<String> results = new LinkedBlockingQueue<>();
    private final RuleSession session = new RuleSession(metadata(), new RuleSessionSpec());
    private final Resource resource = new Resource("test.org/v1", "LaunchResourceSet", metadata(), Map.of("step", 1));
    private SpringCamelContext camel;
    private ProducerTemplate template;
    private RuleSessionExecutionOperator operator;

    private static ResourceMetadata metadata() {
        return new ResourceMetadata("launch", "sales", Map.of("launch", "active"), new HashMap<>());
    }

    @BeforeEach
    void fixture() throws Exception {
        var role = new Role();
        role.setSpec(new RoleSpec(List.of(new ResourceRule(List.of("publish"), List.of("CloudEventDestination"),
                List.of("ledger"), List.of("iac.chthonios.org")))));
        var binding = new RoleBinding();
        binding.setMetadata(metadata());
        binding.setSpec(new RoleBindingSpec(List.of(new ResourceRef("User", "alice", "rbac.chthonios.org")),
                new ResourceRef("Role", "publisher", "rbac.chthonios.org")));
        when(cache.getRoleBindingsForKind(API, "CloudEventDestination")).thenReturn(List.of(binding));
        when(cache.getRole("sales", "publisher")).thenReturn(role);
        when(registry.getCanonicalKind("CloudEventDestination")).thenReturn("CloudEventDestination");
        when(registry.convertResourceType(any(Object.class))).thenAnswer(call -> call.getArgument(0));
        when(registry.getResourceRepository()).thenReturn(repo);
        when(repo.queryResource(API, "RuleSet", "sales", "launch")).thenReturn(new RuleSet(metadata(), RULE));
        settings.setDefaultDestination("sales/ledger");
        var directory = mock(PublicationDirectory.class);
        when(directory.resolve(new DestinationRef("sales", "ledger"))).thenReturn("test");
        var transport = mock(Knative.class);
        doAnswer(call -> accepted.add(call.getArgument(1))).when(transport).send(eq("test"), any());
        var publisher = new ExplicitPublisher(directory, new ResourceAuthenticator(registry, cache, null, mapper, null),
                new ResourcePublications(mapper, SOURCE), mock(JdbcTemplate.class), app, transport);
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(app,
                "chthonios.service.iac.knative.producer.source=" + SOURCE);
        var beans = app.getBeanFactory();
        beans.registerSingleton("resourceService", service);
        beans.registerSingleton("resourceRepository", repo);
        beans.registerSingleton("resourceRegistry", registry);
        beans.registerSingleton("results", results);
        beans.registerSingleton("publicationSettings", settings);
        beans.registerSingleton("explicitPublisher", publisher);
        app.registerBean(ResourceKnativeEvent.BEAN_NAME, ResourceKnativeEvent.class);
        app.refresh();
        camel = new SpringCamelContext(app);
        camel.start();
        template = camel.createProducerTemplate();
        beans.registerSingleton("producerTemplate", template);
    }

    @AfterEach
    void close() throws Exception {
        ThreadLocalState.headers.remove();
        if (operator != null) operator.unloadRuleSession(session);
        if (template != null) template.close();
        if (camel != null) camel.close();
        app.close();
    }

    enum Hook { RULE_SET, RULE_SESSION, INLINE, REFERENCED, EXPRESSION, PREDICATE, ROUTE }

    @FunctionalInterface
    interface Invocation { void run() throws Exception; }

    @ParameterizedTest
    @EnumSource(Hook.class)
    void firesThroughEveryHook(Hook hook) throws Exception {
        var invocation = prepare(hook);
        assertDenied(hook, invocation);
        caller("alice");
        invocation.run();
        assertEquals(1, accepted.size());
        var sent = accepted.getFirst();
        assertEquals(SOURCE, sent.source());
        assertEquals(TYPE, sent.type());
        assertEquals("trace-alice", sent.correlationId());
        assertEquals(mapper.valueToTree(resource), sent.data());
        assertEquals(hook == Hook.RULE_SESSION ? "event-alice" : null, sent.extensions().get("x-chth-causation-id"));
        assertEquals(switch (hook) {
            case RULE_SESSION, INLINE, REFERENCED -> "create";
            case RULE_SET -> "fire";
            default -> null;
        }, sent.extensions().get("ce-verb"));

        accepted.clear();
        assertDenied(hook, invocation);
    }

    @ParameterizedTest
    @EnumSource(value = Hook.class, mode = EnumSource.Mode.EXCLUDE, names = "RULE_SESSION")
    void synchronousWorkflowPreviewValidatesWithoutSending(Hook hook) throws Exception {
        var invocation = prepare(hook);
        var outer = ThreadLocalState.headers.get();
        outer.put(IAC_DRY_RUN, "true");
        assertDenied(hook, invocation);
        caller("alice");
        invocation.run();
        assertTrue(accepted.isEmpty());
        assertSame(outer, ThreadLocalState.headers.get());
        assertEquals("true", outer.get(IAC_DRY_RUN));
    }

    private void assertDenied(Hook hook, Invocation invocation) throws Exception {
        caller("bob");
        if (hook == Hook.RULE_SESSION) {
            fireNative("denied");
        } else {
            Throwable error = assertThrows(Exception.class, invocation::run);
            while (error.getCause() != null) error = error.getCause();
            assertTrue(error.getMessage().contains("Unauthorised operation (publish)"), error.toString());
        }
        assertTrue(accepted.isEmpty());
    }

    private void caller(String user) {
        var auth = new AuthenticationDetails("default", user, List.of(), List.of("iac:write"), null, List.of(), 0);
        ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS, mapper.writeValueAsString(auth));
        ThreadLocalState.headers.get().put(IAM_AUTH_SUBJECT, user);
        ThreadLocalState.putCorrelationId("trace-" + user);
    }

    private Invocation prepare(Hook hook) throws Exception {
        return switch (hook) {
            case RULE_SET -> {
                var controller = new RuleSetController(API, "RuleSet", repo, registry, app, app.getEnvironment());
                yield () -> controller.execute("sales", "launch", "fire", resource);
            }
            case RULE_SESSION -> {
                loadSession("""
                        import org.chthonios.iac.model.core.ResourceEventContext
                        rule "launch" when
                          $ctx : ResourceEventContext($lrs: resource, verb == "create")
                        then
                          $ctx.setId("forged");
                          $ctx.setVerb("forged");
                          $ctx.setSubject("alice");
                          org.chthonios.core.lang.ThreadLocalState.headers.get().clear();
                          try {
                            knative.sendCloudEvent(cloudEventSource, "%s", $ctx, $lrs);
                            applicationContext.getBean("results", java.util.Queue.class).add("sent");
                          } catch (org.chthonios.core.lang.UnauthorisedAccessException denied) {
                            applicationContext.getBean("results", java.util.Queue.class).add("denied");
                          }
                        end
                        """.formatted(TYPE));
                yield () -> fireNative("sent");
            }
            case INLINE, REFERENCED -> {
                var action = new CustomResourceAction();
                if (hook == Hook.INLINE) action.setRuleSet(RULE);
                else action.setRuleSetRef("launch");
                var advice = new CustomResourceAdvice();
                advice.setAdvice(CustomResourceAdvice.Advice.before);
                advice.setVerbs(List.of("create"));
                advice.setActions(List.of(action));
                var spec = new CustomResourceDefinitionSpec();
                spec.setAdvice(List.of(advice));
                when(cache.getCustomResourceDefinition(resource)).thenReturn(new CustomResourceDefinition(metadata(), spec));
                var delegate = mock(ResourceController.class);
                when(delegate.createResource(resource)).thenReturn(resource);
                var controller = new CustomResourceAdviceController(delegate, cache, template, mapper, null, registry, app);
                yield () -> controller.createResource(resource);
            }
            case EXPRESSION -> {
                var routes = app.getBeanFactory().createBean(ExpressionRoutes.class);
                camel.addRoutes(routes);
                yield () -> assertEquals(true, routes.evaluate("groovy", GROOVY, resource));
            }
            case PREDICATE -> {
                var routes = app.getBeanFactory().createBean(PredicateRoutes.class);
                camel.addRoutes(routes);
                yield () -> assertTrue(routes.matches("groovy", GROOVY, resource));
            }
            case ROUTE -> {
                assertSame(app.getBean(ResourceKnativeEvent.class), camel.getRegistry().lookupByName("knative"));
                var route = new Route(metadata(), new RouteSpec("launch", "yaml", """
                        - route:
                            id: launch
                            from:
                              uri: direct:launch
                              steps:
                                - bean:
                                    ref: knative
                                    method: "sendCloudEventTo('sales/ledger', '%s', '%s', null, ${body})"
                        """.formatted(SOURCE, TYPE)));
                new RouteOperator(repo, camel, new YAMLFactory()).createResource(route);
                yield () -> template.requestBody("direct:launch", resource);
            }
        };
    }

    private void loadSession(String drl) throws Exception {
        var rule = new RuleSet(metadata(), drl);
        when(repo.queryKindredResources(RuleSession.class)).thenReturn(List.of(session));
        new RuleSetCompiler(mock(ResourceController.class), repo).createResource(rule);
        when(repo.queryNamespaceResources(eq(API), eq("RuleSet"), eq("sales"), any(ResourceSelectors.class)))
                .thenReturn(List.of(rule));
        var watcher = new RuleSessionExecutionOperator(repo, service, app.getEnvironment());
        watcher.setApplicationContext(app);
        watcher.setObjectMapper(mapper);
        watcher.loadRuleSession(session);
        operator = watcher;
    }

    private void fireNative(String expected) throws Exception {
        var exchange = new DefaultExchange(camel);
        var user = ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT);
        exchange.getIn().setHeader(IAC_EVENT_ID, "event-" + user);
        exchange.getIn().setHeader(IAC_EVENT_TIMESTAMP, "1234");
        exchange.getIn().setHeader(IAC_EVENT_VERB, "create");
        exchange.getIn().setHeader(IAM_AUTH_SUBJECT, user);
        exchange.getIn().setBody(mapper.convertValue(resource, Resource.class));
        operator.process(exchange);
        assertEquals(expected, results.poll(5, TimeUnit.SECONDS));
    }

    @Test
    void contextOnlyOverloadUsesTheMatchedResource() throws Exception {
        loadSession("""
                import org.chthonios.iac.model.core.ResourceEventContext
                global org.chthonios.iac.sdk.ResourceKnativeEvent knative;
                rule "launch" when $ctx : ResourceEventContext() then
                  knative.sendCloudEvent(cloudEventSource, "launch", $ctx);
                  applicationContext.getBean("results", java.util.Queue.class).add("sent");
                end
                """);
        caller("alice");
        fireNative("sent");
        assertEquals(mapper.valueToTree(resource), accepted.getFirst().data());
    }

    @Test
    void ambiguousAndMissingOriginsFailClosedEvenOnAnOpenDestination() throws Exception {
        when(cache.getRoleBindingsForKind(API, "CloudEventDestination")).thenReturn(List.of());
        loadSession("""
                import org.chthonios.iac.model.core.ResourceEventContext
                rule "unrelated" when then
                  try {
                    knative.sendCloudEvent(cloudEventSource, "review", null, "unrelated");
                  } catch (org.chthonios.core.lang.UnauthorisedAccessException denied) {
                    applicationContext.getBean("results", java.util.Queue.class).add("unbound");
                  }
                end
                rule "first" when ResourceEventContext(subject == "alice") then
                  applicationContext.getBean("results", java.util.Queue.class).add("first");
                  throw new IllegalStateException("test failed rule");
                end
                rule "mixed" when
                  $a : ResourceEventContext(subject == "alice")
                  $b : ResourceEventContext(subject == "bob")
                then
                  try {
                    knative.sendCloudEvent(cloudEventSource, "review", $a);
                  } catch (org.chthonios.core.lang.UnauthorisedAccessException denied) {
                    applicationContext.getBean("results", java.util.Queue.class).add("ambiguous");
                  }
                end
                """);
        assertEquals("unbound", results.poll(5, TimeUnit.SECONDS));
        caller("alice");
        fireNative("first");
        caller("bob");
        fireNative("ambiguous");
        assertTrue(accepted.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ResourceEventContext(verb == \"reinserted\", $payload : resource)",
            "$payload : Resource(kind == \"Reinserted\")"
    })
    void reinsertedFactsCannotBorrowAnotherCallersGrant(String pattern) throws Exception {
        loadSession("""
                import org.chthonios.iac.model.core.Resource
                import org.chthonios.iac.model.core.ResourceEventContext
                rule "retain" when ResourceEventContext(subject == "alice") then
                  applicationContext.getBean("results", java.util.Queue.class).add("retained");
                end
                rule "reinsert" when
                  $bob : ResourceEventContext(subject == "bob", verb == "create", $original : resource)
                  $r : Resource(this == $original)
                then
                  delete($bob);
                  delete($r);
                  $bob.setVerb("reinserted");
                  $r.setKind("Reinserted");
                  insert($bob);
                  insert($r);
                end
                rule "join" when
                  $alice : ResourceEventContext(subject == "alice")
                  %s
                then
                  try {
                    knative.sendCloudEvent(cloudEventSource, "review", $alice, $payload);
                    applicationContext.getBean("results", java.util.Queue.class).add("sent");
                  } catch (org.chthonios.core.lang.UnauthorisedAccessException denied) {
                    applicationContext.getBean("results", java.util.Queue.class).add("denied");
                  }
                end
                """.formatted(pattern));
        caller("alice");
        fireNative("retained");
        caller("bob");
        fireNative("denied");
        assertTrue(accepted.isEmpty());
    }

    @Test
    void resourceOnlyMatchAlsoCarriesTheNativeCause() throws Exception {
        loadSession("""
                import org.chthonios.iac.model.core.Resource
                rule "resource" when $r : Resource() then
                  knative.sendCloudEvent(cloudEventSource, "review", null, $r);
                  applicationContext.getBean("results", java.util.Queue.class).add("sent");
                end
                """);
        caller("alice");
        fireNative("sent");
        assertEquals("event-alice", accepted.getFirst().extensions().get("x-chth-causation-id"));
    }

    @Test
    void sameEventResourceAndContextShareOneOrigin() throws Exception {
        session.getSpec().setKinds(Map.of("test.org/v1/LaunchResourceSet", List.of("create")));
        loadSession("""
                import org.chthonios.iac.model.core.Resource
                import org.chthonios.iac.model.core.ResourceEventContext
                rule "joined" when
                  $r : Resource()
                  $ctx : ResourceEventContext(resource == $r)
                then
                  knative.sendCloudEvent(cloudEventSource, "review", $ctx);
                  delete($ctx);
                  delete($r);
                  applicationContext.getBean("results", java.util.Queue.class).add("sent");
                end
                """);
        caller("alice");
        fireNative("sent");
        assertEquals("event-alice", accepted.getFirst().extensions().get("x-chth-causation-id"));
    }

    @Test
    void ordinaryRuleRunsWithoutADestination() throws Exception {
        settings.setDefaultDestination(null);
        when(repo.queryResource(API, "RuleSet", "sales", "launch")).thenReturn(new RuleSet(metadata(), """
                import org.chthonios.iac.model.core.Resource
                rule "local" when $r : Resource() then $r.setKind("Changed"); end
                """));
        prepare(Hook.RULE_SET).run();
        assertEquals("Changed", resource.getKind());
        assertTrue(accepted.isEmpty());
    }
}
