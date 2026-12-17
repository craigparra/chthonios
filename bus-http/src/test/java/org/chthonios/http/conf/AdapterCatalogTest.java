package org.chthonios.http.conf;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.auth.AuthenticationFactory;
import org.chthonios.http.auth.AuthorizationLease;
import org.chthonios.http.auth.BackendAuthentication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AdapterCatalogTest {
    private static final String PREFIX = "chthonios.adapter.http.adapters.";
    private static final String OAUTH = "oauth2-client-credentials";
    private final AtomicInteger bindings = new AtomicInteger();
    private final AtomicInteger tokenCalls = new AtomicInteger();
    private final AuthenticationFactory factory = new AuthenticationFactory() {
        @Override public String type() { return OAUTH; }

        @Override public BackendAuthentication create(Map<String, String> settings) {
            bindings.incrementAndGet();
            if (settings.containsKey("client-secret")) throw new IllegalStateException(settings.toString());
            assertEquals(Map.of("client-id", "shared"), settings);
            return new BackendAuthentication() {
                @Override public AuthorizationLease acquire(long deadlineNanos) {
                    tokenCalls.incrementAndGet();
                    return new AuthorizationLease("Bearer demo");
                }

                @Override public void rejected(AuthorizationLease used) {}
            };
        }
    };

    private MockEnvironment authenticated() {
        return new MockEnvironment().withProperty(PREFIX + "a.base-url", "https://a.example.org")
                .withProperty(PREFIX + "a.authentication.type", OAUTH)
                .withProperty(PREFIX + "a.authentication.client-id", "shared");
    }

    private AdapterCatalog withFactory(MockEnvironment env) {
        return new AdapterCatalog(env, new HttpAddresses(env), List.of(factory));
    }

    @Test
    void bindAuthenticationOnce() throws Exception {
        var env = authenticated().withProperty(PREFIX + "b.base-url", "https://b.example.org")
                .withProperty(PREFIX + "b.authentication.type", OAUTH)
                .withProperty(PREFIX + "b.authentication.client-id", "shared");
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(env);
            context.registerBean(AuthenticationFactory.class, () -> factory);
            context.register(HttpAddresses.class, AdapterCatalog.class);
            context.refresh();
            var catalog = context.getBean(AdapterCatalog.class);
            var first = catalog.require("a");
            var second = catalog.require("b");
            assertNotSame(first.authentication(), second.authentication());
            assertSame(first.authentication(), catalog.require("a").authentication());
            assertEquals(2, bindings.get());
            assertEquals(0, tokenCalls.get());
            var lease = first.authentication().acquire(Long.MAX_VALUE);
            assertEquals("Bearer demo", lease.authorization());
            assertFalse(lease.toString().contains("demo"));
        }
    }

    @Test
    void rejectsMissingUnknownAndDuplicateAuthenticationTypes() {
        var missing = new MockEnvironment().withProperty(PREFIX + "a.base-url", "https://a.example.org")
                .withProperty(PREFIX + "a.authentication.client-id", "shared");
        assertThrows(IllegalArgumentException.class, () -> withFactory(missing));
        assertThrows(IllegalArgumentException.class, () -> catalog(authenticated()));
        assertThrows(IllegalArgumentException.class, () -> withFactory(authenticated()
                .withProperty(PREFIX + "a.authentication.TYPE", OAUTH)));
        var env = new MockEnvironment();
        assertThrows(IllegalArgumentException.class, () ->
                new AdapterCatalog(env, new HttpAddresses(env), List.of(factory, factory)));
    }

    private void authorizationConflict() {
        withFactory(authenticated().withProperty(PREFIX + "a.overrides[0].path", "/unused")
                .withProperty(PREFIX + "a.overrides[0].headers.aUtHoRiZaTiOn", "Basic demo"));
    }

    @Test
    void rejectsConflictingHeadersAndUnprotectedOrigins() {
        assertThrows(IllegalArgumentException.class, this::authorizationConflict);
        assertThrows(IllegalArgumentException.class, () -> withFactory(authenticated()
                .withProperty(PREFIX + "a.headers.Authorization", "Basic demo")));
        assertThrows(IllegalArgumentException.class, () -> withFactory(authenticated()
                .withProperty(PREFIX + "a.base-url", "http://a.example.org")));
    }

    @Test
    void redactsAuthenticationBindingFailures() {
        String secret = "synthetic-secret-marker";
        var failure = assertThrows(IllegalArgumentException.class, () -> withFactory(authenticated()
                .withProperty(PREFIX + "a.authentication.client-secret", secret)));
        assertEquals(1, bindings.get());
        var report = new StringWriter();
        failure.printStackTrace(new PrintWriter(report));
        String bindError = report.toString();
        assertFalse(bindError.contains(secret));
    }

    private AdapterCatalog catalog(MockEnvironment env) {
        return new AdapterCatalog(env, new HttpAddresses(env));
    }

    private AdapterCatalog load(String extension) throws IOException {
        var env = new MockEnvironment().withProperty("version", "v4");
        for (String key : List.of("GITLAB_TOKEN", "SLACK_TOKEN", "SNOW_BASIC", "JIRA_BASIC")) {
            env.setProperty(key, "demo");
        }
        var resource = new ClassPathResource("adapters." + extension);
        var loader = extension.equals("yml") ? new YamlPropertySourceLoader() : new PropertiesPropertySourceLoader();
        loader.load("example", resource).forEach(env.getPropertySources()::addLast);
        return catalog(env);
    }

    @ParameterizedTest
    @ValueSource(strings = {"yml", "properties"})
    void fourDeclarations(String extension) throws IOException {
        var catalog = load(extension);
        assertEquals(List.of("gitlab", "jira", "servicenow", "slack"),
                catalog.all().stream().map(AdapterDefinition::name).toList());
        var gitlab = catalog.require("gitlab");
        assertEquals("gitlab", gitlab.routeId());
        assertEquals("adapter-gitlab", gitlab.endpoints().service());
        assertEquals("https://gitlab.example.org", gitlab.origin().toString());
        assertEquals(new AdapterDefinition.Limits(100, 8, 1048576, 8388608,
                Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofSeconds(10)), gitlab.limits());
        assertFalse(catalog.all().toString().contains("demo"));
        assertThrows(UnsupportedOperationException.class, catalog.all()::clear);
        assertThrows(IllegalArgumentException.class, () -> catalog.require("missing"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"yml", "properties"})
    void wholeMapReplacement(String extension) throws Exception {
        var catalog = load(extension);
        var gitlab = catalog.require("gitlab");
        assertNull(gitlab.authentication().acquire(Long.MAX_VALUE).authorization());
        assertEquals(Map.of("Authorization","Bearer demo"), gitlab.select("/graphql").headers());
        assertEquals("/api", gitlab.select("graphql").basePath());
        assertEquals("/api/v4", gitlab.select("/graphql/").basePath());
        assertEquals(Map.of("PRIVATE-TOKEN", "demo"), gitlab.select("/Graphql").headers());
        assertTrue(gitlab.reservedHeaders().containsAll(List.of("private-token", "AUTHORIZATION")));
        assertThrows(UnsupportedOperationException.class, gitlab.select("/graphql").headers()::clear);
        var jira = catalog.require("jira");
        assertEquals("Basic demo", jira.select("/graphql").headers().get("Authorization"));
        assertEquals("/gateway/api", jira.select("/graphql").basePath());
        var cleared = catalog.require("slack").select("/public");
        assertTrue(cleared.headers().isEmpty());
    }

    @Test
    void invalidCatalogIsAtomic() {
        String secretMarker = "test-secret-marker";
        for (String invalid : List.of("route-id=a", "base-url=https://user@example.org",
                "base-url=https://example.org/path", "base-url=https://example.org?",
                "base-url=ftp://example.org", "base-url=https://example.org:65536",
                "consumer-uri=direct:bus-http.a.execute?block=true",
                "consumer-uri=direct:shared?block=false", "batch-consumer-uri=direct:shared?block=false",
                "consumer-uri=direct:shared.BATCH", "base-path=/%2e%2e/private",
                "overrides[1].path=/graphql", "overrides[0].path=//example.org",
                "base-path=https://example.org", "overrides[0].path=urn:example", "base-path= ",
                "overrides[0].clear-headers=true", "headers.Token= ", "headers.Token=${unresolved}",
                "headers.Token=Bearer ${blank}", "headers.Token=value\nsecond",
                "max-body-bytes=2147483647", "max-message-bytes=2147483648", "max-batch-size=0",
                "max-concurrency=0", "capacity-timeout=0s", "response-timeout=-1s",
                "connect-timeout=" + secretMarker)) {
            var env = new MockEnvironment().withProperty("blank", "")
                    .withProperty(PREFIX + "a.base-url", "https://a.example.org")
                    .withProperty(PREFIX + "a.consumer-uri", "direct:shared?block=true")
                    .withProperty(PREFIX + "b.base-url", "https://b.example.org")
                    .withProperty(PREFIX + "b.overrides[0].path", "graphql")
                    .withProperty(PREFIX + "b.overrides[0].headers.Token", secretMarker);
            env.setActiveProfiles("standalone");
            String[] pair = invalid.split("=", 2);
            env.setProperty(PREFIX + "b." + pair[0], pair[1]);
            var failure = assertThrows(IllegalArgumentException.class, () -> catalog(env), invalid);
            var failureReport = new StringWriter();
            failure.printStackTrace(new PrintWriter(failureReport));
            assertFalse(failureReport.toString().contains(secretMarker));
        }
    }

    @Test
    void invalidUnicodeConfigurationFailsAtStartup() {
        var env = new MockEnvironment().withProperty(PREFIX + "a.base-url", "https://example.org");
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () ->
                        catalog(env.withProperty(PREFIX + "a.headers.X-Note", "日本"))),
                () -> assertThrows(IllegalArgumentException.class, () ->
                        catalog(new MockEnvironment().withProperty(PREFIX + "a.base-url", "https://example.org")
                                .withProperty(PREFIX + "a.base-path", "/\udc00"))),
                () -> assertThrows(IllegalArgumentException.class, () ->
                        catalog(new MockEnvironment().withProperty(PREFIX + "a.base-url", "https://example.org")
                                .withProperty(PREFIX + "a.overrides[0].path", "中")
                                .withProperty(PREFIX + "a.overrides[1].path", "/%E4%B8%AD"))));
    }

    @Test
    void preservedEmptyMapReplacesHeaders() {
        var env = new MockEnvironment().withProperty(PREFIX + "x.base-url", "https://example.org/")
                .withProperty(PREFIX + "x.headers.Token", "demo");
        env.getPropertySources().addFirst(new MapPropertySource("empty",
                Map.of(PREFIX + "x.overrides[0].path", "/clear", PREFIX + "x.overrides[0].headers", Map.of())));
        var definition = catalog(env).require("x");
        assertTrue(definition.select("/clear").headers().isEmpty());
        assertEquals("demo", definition.select("/").headers().get("token"));
    }

    @Test
    void duplicateHeaderNamesFail() {
        var env = new MockEnvironment().withProperty(PREFIX + "x.base-url", "https://example.org/")
                .withProperty(PREFIX + "x.headers.Token", "demo")
                .withProperty(PREFIX + "x.headers.tOkEn", "duplicate");
        assertThrows(IllegalArgumentException.class, () -> catalog(env));
    }

    @Test
    void encodedAuthorityFailsWithOrWithoutLeadingSlash() {
        for (String field : List.of("base-path", "overrides[0].path")) {
            for (String path : List.of("%2Fexample.org", "/%2Fexample.org")) {
                var env = new MockEnvironment().withProperty(PREFIX + "x.base-url", "https://example.org")
                        .withProperty(PREFIX + "x." + field, path);
                assertThrows(IllegalArgumentException.class, () -> catalog(env), field + "=" + path);
            }
        }
    }

    @Test
    void encodedSlashInsideIdentifierIsPreserved() {
        var env = new MockEnvironment().withProperty(PREFIX + "x.base-url", "https://example.org")
                .withProperty(PREFIX + "x.overrides[0].path", "projects/group%2Frepo")
                .withProperty(PREFIX + "x.overrides[0].base-path", "api/group%2Frepo");
        var definition = catalog(env).require("x");
        assertEquals("/api/group%2Frepo", definition.select("/projects/group%2Frepo").basePath());
        assertEquals("/", definition.select("/projects/group/repo").basePath());
    }

    @Test
    void invalidNameFails() {
        for (String name : List.of("Upper", "1bad", "bad_name", "x.y")) {
            var env = new MockEnvironment().withProperty(PREFIX + name + ".base-url", "https://example.org");
            assertThrows(IllegalArgumentException.class, () -> catalog(env), name);
        }
    }

    @Test
    void localConsumersAndProducersCanMatchButCannotConsumeReplies() {
        var env = new MockEnvironment().withProperty(PREFIX + "one.base-url", "https://example.org")
                .withProperty(PREFIX + "one.consumer-uri", "jms:queue:Q")
                .withProperty("chthonios.adapter.http.clients.one.sdk-uri", "jms:queue:Q?requestTimeout=30000");
        assertEquals(1, catalog(env).all().size());
        env.setActiveProfiles("amq-exclusive-reply-to");
        env.setProperty("chthonios.service.replyto.suffix", "node");
        assertEquals(1, catalog(env).all().size());
        env.setProperty(PREFIX + "one.batch-consumer-uri", "jms:queue:PRIVILEGED.QUEUE.ADAPTER.ONE.REP.V1.node");
        assertThrows(IllegalArgumentException.class, () -> catalog(env));
    }

    @Test
    void localReplyCannotConflictWithAnotherAdapter() {
        var env = new MockEnvironment().withProperty(PREFIX + "one.base-url", "https://example.org")
                .withProperty(PREFIX + "one.consumer-uri", "jms:queue:A?replyToType=Exclusive&replyTo=R")
                .withProperty(PREFIX + "one.batch-consumer-uri", "jms:queue:B?replyToType=Exclusive&replyTo=S")
                .withProperty(PREFIX + "two.base-url", "https://example.org")
                .withProperty(PREFIX + "two.consumer-uri", "jms:queue:S");
        assertThrows(IllegalArgumentException.class, () -> catalog(env));
    }

    @Test
    void conventionChecksLocalConsumers() {
        var env = new MockEnvironment().withProperty(PREFIX + "one.base-url", "https://example.org")
                .withProperty(PREFIX + "one.consumer-uri", "jms:queue:PRIVILEGED.QUEUE.ADAPTER.OTHER.REP.V1.node")
                .withProperty("chthonios.service.replyto.suffix", "node");
        env.setActiveProfiles("amq-exclusive-reply-to");
        var addresses = new HttpAddresses(env);
        // Another bean may obtain a convention handle before the catalog is constructed.
        var early = new HttpAdapters(addresses) {
            @Override public ProducerTemplate getProducer() {
                return fail("Conflicting request reached the transport");
            }
        }.get("other");
        new AdapterCatalog(env, addresses);
        var request = new HttpRequestContext(null, null, "GET", "/", null);
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> addresses.client("other")),
                () -> assertThrows(IllegalArgumentException.class, () -> early.request(request)),
                () -> assertThrows(IllegalArgumentException.class, () -> early.parallelRequest(List.of(request))));
    }

    @Test
    void clientsAreInert() {
        var env = new MockEnvironment();
        assertTrue(catalog(env).all().isEmpty());
        var clientOnly = catalog(env.withProperty("chthonios.adapter.http.clients.a.service-name", "custom"));
        assertEquals(0, clientOnly.all().size());
    }
}
