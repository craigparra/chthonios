package org.chthonios;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nimbusds.jwt.SignedJWT;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.apache.camel.CamelContext;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.spi.CamelEvent;
import org.apache.camel.support.EventNotifierSupport;
import org.chthonios.core.lang.InteractiveLoginRequiredException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.BrowserIam;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.bus.watcher.AbstractLeaderElectedResourceEventWatcher;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.chthonios.iam.realm.user.UserSource;
import org.chthonios.iam.realm.user.UserSourceFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("system")
class InteractiveTopologyTest {
    private static final String REALM = "/iam/realms/default";
    private static final String AUDIENCE = "https://services.example.org/";
    private static final String IAM = "--chthonios.service.iam.";
    private static final String DEFAULT = IAM + "realms.default.";
    private final Map<String, String> secrets = Map.of("context", BrowserSecrets.random(), "compute", BrowserSecrets.random());
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path home;
    private boolean shared;
    private final String id = UUID.randomUUID().toString();
    private final String broker = "vm://" + TestSocketUtils.findAvailableTcpPort();
    private final int first = TestSocketUtils.findAvailableTcpPort();
    private final int second = TestSocketUtils.findAvailableTcpPort();
    private final String context = "http://localhost:" + first;
    private final String compute = "http://localhost:" + second;
    private final HttpClient machine = HttpClient.newHttpClient();
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

    private ConfigurableApplicationContext start(String app, int port) throws Exception {
        var args = new ArrayList<>(List.of(DEFAULT + "sources=file,db,corporate", "--chthonios.passphrase=fixture-privileged",
                "--logging.level.org.apache.activemq.artemis=ERROR", "--server.request.header.forwarded.strategy=framework",
                "--server.tomcat.threads.max=1", "--server.tomcat.threads.min-spare=1",
                "--chthonios.service.iac.internal.queue.id=internal", "--chthonios.service.iac.privileged.queue.id=privileged",
                "--server.port=" + port, "--server.address=127.0.0.1",
                "--management.server.port=0", "--management.server.address=127.0.0.1",
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(),
                "--chthonios.home=" + home.resolve(app), "--chthonios.base-url=http://localhost:" + port,
                "--chthonios.service.iac.base-url=http://localhost:" + port + "/iac",
                "--spring.artemis.mode=native", "--spring.artemis.broker-url=" + broker,
                "--camel.component.jms.concurrent-consumers=1", "--camel.component.jms.max-concurrent-consumers=1",
                "--camel.component.jms.async-consumer=false",
                "--camel.component.jms.request-timeout=5000", "--logging.level.root=WARN",
                IAM + "base-url=" + context + "/iam", DEFAULT + "interactive.remember-me=true"));
        for (String service : List.of("iac", "datastore", "iam")) {
            String db = service.equals("iam") ? id : id + app;
            args.add("--chthonios.service." + service + ".db.jdbc-url=jdbc:h2:mem:" + db + service
                    + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service + "\\;SET SCHEMA " + service);
        }
        PropertiesLoaderUtils.loadProperties(new ClassPathResource("interactive/" + app + ".properties"))
                .forEach((key, value) -> args.add("--" + key + "=" + value));
        if (shared) {
            args.removeIf(arg -> arg.startsWith("--chthonios.service.iac.audience="));
            args.add("--chthonios.service.iac.audience=" + AUDIENCE + "context");
        }
        args.add("--chthonios.service.iac.client.secret=" + secrets.get(app));
        int index = 0;
        for (String name : List.of("context", "compute")) {
            String client = DEFAULT + "clients[" + index + "].";
            String registration = IAM + "applications." + name + ".";
            String grant = DEFAULT + "grants[" + index++ + "].";
            boolean writer = "context".equals(name);
            args.addAll(List.of(client + "id=iac-" + name, client + "secret=" + PasswordHashes.hash(secrets.get(name)),
                    client + "audiences=https://service-iam-v1.dev.chthonios.org", client + "scopes=iam:groups",
                    registration + "public-root=" + (writer ? context : compute) + "/iac",
                    registration + "audience=" + AUDIENCE + (shared ? "context" : name),
                    registration + "machine-client=iac-" + name,
                    registration + "realms=default", grant + "user=chthonios", grant + "audience=" + AUDIENCE + name,
                    grant + "scopes=" + (writer ? "iac:read,iac:write" : "iac:read")));
        }
        if (shared) args.removeIf(arg -> arg.startsWith(DEFAULT + "grants[1]"));
        if ("compute".equals(app)) {
            args.add(IAM + "queue.realms.id=compute-iam");
            args.add(IAM + "queue.realms.uri=jms:queue:TEST.IAM");
            args.add(IAM + "queue.realms.uri.sdk=jms:queue:TEST.IAM");
        }
        return new SpringApplicationBuilder(Application.class, Corporate.class, Workers.class).profiles("in-memory")
                .run(args.toArray(String[]::new));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void oneLoginAndTwoAuthorisationDecisions(boolean shared) throws Exception {
        this.shared = shared;
        var server = new EmbeddedActiveMQ().setConfiguration(new ConfigurationImpl().setPersistenceEnabled(false)
                .setSecurityEnabled(false).setJMXManagementEnabled(false).addAcceptorConfiguration("test", broker));
        server.start();
        try (browser; machine; var a = start("context", first); var b = start("compute", second); var log = new CapturedLog()) {
            assertEquals(200, a.getBean(Iam.class).call("default", "jwks", null, Map.of()).status());
            assertEquals(200, b.getBean(Iam.class).call("default", "jwks", null, Map.of()).status());
            assertNotNull(a.getBean(MeterRegistry.class));
            assertEquals(303, submit(context, "/login", "&username=chthonios&password=test-only&remember=true"));
            var local = a.getBean(BrowserIam.class);
            var jms = b.getBean(BrowserIam.class);
            var contextWatch = watch(a, "context");
            var computeWatch = watch(b, "compute");
            seed(context);
            seed(compute);
            var firstTab = authorize(local, "context", compute);
            var secondTab = authorize(jms, "compute", context);
            var completed = jms.complete("default", secondTab.state(), secondTab.code(), secondTab.binding());
            assertEquals(200, completed.status());
            var other = completeHttp(firstTab, "context");
            assertEquals(firstTab.path(), other.get("path").asString());
            assertEquals(secondTab.path(), completed.body().get("path").asString());
            assertEquals(other.get("expires_at").asLong(), completed.body().get("expires_at").asLong());
            assertTrue(other.get("expires_at").asLong() > System.currentTimeMillis());
            var equivalent = completeHttp(authorize(jms, "compute", context), "compute");
            for (String key : List.of("path", "expires_at", "issuer")) {
                assertEquals(completed.body().get(key), equivalent.get(key));
            }
            assertFalse(completed.body().get("handle").equals(equivalent.get("handle")));
            String reader = completed.body().get("handle").asString();
            String writer = other.get("handle").asString();
            assertEquals(403, jms.resolve("default", writer).status());
            assertEquals(403, local.resolve("default", reader).status());
            assertEquals(400, local.complete("default", firstTab.state(), firstTab.code(), firstTab.binding()).status());
            assertEquals(400, jms.complete("default", secondTab.state(), secondTab.code(), secondTab.binding()).status());
            String readToken = verify(jms, reader, "compute", shared ? "iac:read iac:write" : "iac:read");
            String writeToken = verify(local, writer, "context", "iac:read iac:write");
            assertEquals(1, a.getBean(Corporate.class).logins.get() + b.getBean(Corporate.class).logins.get());
            assertEquals(200, write(context, writeToken, "context-only"));
            assertEquals(shared ? 200 : 403, write(compute, readToken, "compute-reader"));
            assertEquals(shared ? 200 : 403, write(compute, writeToken, "compute-reuse"));
            checkCommand(a, writeToken, "context");
            checkCommand(b, readToken, "compute");
            assertTrue(contextWatch.own.await(5, TimeUnit.SECONDS));
            assertTrue(computeWatch.own.await(5, TimeUnit.SECONDS));
            assertEquals(200, navigate(context, "context", writer));
            assertEquals(200, navigate(compute, "compute", reader));
            anonymousFollowUp(a, context, "context");
            anonymousFollowUp(b, compute, "compute");
            if (!shared) outages(b, reader);
            assertEquals(303, submit(compute, "/logout", ""));
            assertEquals(401, local.resolve("default", writer).status());
            if (!shared) b.getBean(CamelContext.class).getRouteController().startRoute("compute-iam");
            assertEquals(401, jms.resolve("default", reader).status());
            assertEquals(0, contextWatch.crossed.size() + computeWatch.crossed.size());
            a.getBean(Workers.class).verify("context");
            b.getBean(Workers.class).verify("compute");
            log.verify(List.of(secrets.get("context"), secrets.get("compute"), "test-only", "fixture-privileged",
                    reader, writer, readToken, writeToken,
                    firstTab.state(), firstTab.binding(), firstTab.code(), secondTab.state(), secondTab.code(),
                    secondTab.binding(), Iam.basic("iac-compute", secrets.get("compute")),
                    Iam.basic("iac-context", secrets.get("context"))));
        } finally {
            server.stop();
        }
    }

    private static final class CapturedLog extends ListAppender<ILoggingEvent> implements AutoCloseable {
        private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);

        CapturedLog() {
            start();
            root.addAppender(this);
        }

        void verify(List<String> secrets) {
            close();
            var lines = list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertTrue(lines.stream().anyMatch(line -> line.contains("source=corporate")));
            for (String event : List.of("login", "approval", "redemption", "callback", "resolve", "logout")) {
                assertTrue(lines.stream().anyMatch(line -> line.contains("event=" + event + " realm=default")), event);
            }
            for (String secret : secrets) {
                assertFalse(lines.stream().anyMatch(line -> line.contains(secret)), "Credential in application log");
            }
        }

        @Override
        public void close() {
            root.detachAppender(this);
            stop();
        }
    }

    static final class Corporate implements UserSource, UserSourceFactory {
        final AtomicInteger logins = new AtomicInteger();
        volatile boolean outage;

        public String name() { return "corporate"; }
        public UserSource create(String realm) { return this; }
        public Optional<RealmUser> find(String username) {
            return "chthonios".equals(username) ? Optional.of(new RealmUser(username, name(), false, null, null))
                    : Optional.empty();
        }
        public boolean passwordMatches(RealmUser user, String password) {
            logins.incrementAndGet();
            return "test-only".equals(password);
        }
        public Set<String> groups(RealmUser user) {
            if (outage) throw new SourceUnavailableException("group fixture offline");
            return Set.of("writers");
        }
    }

    // A trusted reverse proxy presents the same public issuer on both loopback replicas.
    private HttpRequest.Builder proxied(String url) {
        return HttpRequest.newBuilder(URI.create(url)).header("X-Forwarded-Host", "localhost:" + first);
    }

    private int submit(String root, String action, String fields) throws Exception {
        var page = browser.send(proxied(root + REALM + "/login").build(),
                HttpResponse.BodyHandlers.ofString());
        var token = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(page.body());
        assertTrue(token.find());
        return browser.send(proxied(root + REALM + action)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("_csrf=" + token.group(1) + fields)).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private record Tab(String state, String code, String binding, String path) {
        @Override public String toString() { return "Tab[]"; }
    }

    private Tab authorize(BrowserIam caller, String app, String replica) throws Exception {
        String binding = BrowserSecrets.random();
        String path = "/iac/namespaces/demo/Template/" + app + "-seed";
        var started = caller.start("default", app, path, binding);
        assertEquals(200, started.status());
        String url = started.body().get("authorization_url").asString();
        assertTrue(url.startsWith(context + REALM));
        var reply = browser.send(proxied(url.replace(context, replica)).build(),
                HttpResponse.BodyHandlers.discarding());
        assertEquals(303, reply.statusCode());
        var callback = URI.create(reply.headers().firstValue("Location").orElseThrow());
        var query = UriComponentsBuilder.fromUri(callback).build().getQueryParams();
        assertTrue(started.body().get("state").asString().equals(query.getFirst("state")));
        assertNotNull(query.getFirst("code"));
        return new Tab(query.getFirst("state"), query.getFirst("code"), binding, path);
    }

    private tools.jackson.databind.JsonNode completeHttp(Tab tab, String app) throws Exception {
        return http("complete", app, Map.of("state", tab.state(), "code", tab.code(), "binding", tab.binding()));
    }

    private tools.jackson.databind.JsonNode http(String operation, String app, Map<String, String> payload) throws Exception {
        var reply = machine.send(HttpRequest.newBuilder(URI.create(context + REALM + "/browser/" + operation))
                        .header("Authorization", Iam.basic("iac-" + app, secrets.get(app)))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, reply.statusCode());
        return JSON.readTree(reply.body());
    }

    private String verify(BrowserIam client, String handle, String app, String scope) throws Exception {
        var reply = client.resolve("default", handle);
        assertEquals(200, reply.status());
        String token = reply.body().get("access_token").asString();
        for (var jwt : List.of(token, http("resolve", app, Map.of("handle", handle)).get("access_token").asString())) {
            var claims = SignedJWT.parse(jwt).getJWTClaimsSet();
            assertEquals(List.of(AUDIENCE + (shared ? "context" : app)), claims.getAudience());
            assertEquals(context + REALM, claims.getIssuer());
            assertEquals("chthonios", claims.getSubject());
            assertEquals(scope, claims.getStringClaim("scope"));
            assertEquals("iac-browser-" + app, claims.getStringClaim("azp"));
            assertNull(claims.getClaim("groups"));
            long ttl = claims.getExpirationTime().getTime() - claims.getIssueTime().getTime();
            assertTrue(ttl > 0 && ttl <= 10000);
        }
        return token;
    }

    // Inspect the thread before the security chain and after its finally blocks, including
    // a second, anonymous request on the very same single-worker connector.
    static final class Workers implements Filter, Ordered {
        final Queue<String> leaks = new ConcurrentLinkedQueue<>();
        final Map<String, Thread> workers = new ConcurrentHashMap<>();
        final Queue<String> commands = new ConcurrentLinkedQueue<>();

        @Override
        public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }

        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            var http = (HttpServletRequest) request;
            String marker = http.getHeader("X-Test-Request");
            clean("servlet entry");
            try {
                chain.doFilter(request, response);
            } finally {
                clean("servlet exit");
                if (marker != null) workers.putIfAbsent("servlet-" + marker, Thread.currentThread());
            }
        }

        private void clean(String phase) {
            var headers = ThreadLocalState.headers.get();
            if (SecurityContextHolder.getContext().getAuthentication() != null
                    || AuthorizationServerContextHolder.getContext() != null
                    || headers.containsKey(IAM_AUTH_SUBJECT) || headers.containsKey(IAM_AUTH_DETAILS)
                    || headers.containsKey(IAM_TOKEN) || headers.containsKey(IAM_PASSPHRASE)) {
                leaks.add(phase);
            }
        }

        void observe(CamelContext camel) throws Exception {
            var monitor = new EventNotifierSupport() {
                @Override
                public void notify(CamelEvent event) {
                    if (!(event instanceof CamelEvent.ExchangeEvent activity)) return;
                    var exchange = activity.getExchange();
                    String route = exchange.getFromRouteId();
                    if (!"internal".equals(route) && !"privileged".equals(route) && !"compute-iam".equals(route)) return;
                    if (event instanceof CamelEvent.ExchangeCreatedEvent) {
                        clean(route + " entry");
                        var message = exchange.getMessage();
                        if ("compute-iam".equals(route)) {
                            String operation = message.getHeader(IAM_OPERATION, String.class);
                            if ("browser.resolve".equals(operation)
                                    || "groups".equals(operation) && message.getHeader(IAM_AUTHORIZATION) == null) {
                                exchange.setProperty("probe", operation);
                            }
                        } else if ("Template".equals(message.getHeader(IAC_KIND))) {
                            commands.add(route + "/" + message.getHeader(IAC_NAME));
                            exchange.setProperty("probe", message.getHeader(IAM_TOKEN) != null
                                    || message.getHeader(IAM_AUTH_SUBJECT) != null ? "signed" : "anonymous");
                        }
                    } else if (event instanceof CamelEvent.ExchangeCompletedEvent
                            || event instanceof CamelEvent.ExchangeFailedEvent) {
                        clean(route + " exit");
                        var marker = exchange.getProperty("probe", String.class);
                        if (marker != null) workers.putIfAbsent(route + "-" + marker, Thread.currentThread());
                    }
                }
            };
            camel.getManagementStrategy().addEventNotifier(monitor);
            monitor.start();
        }

        void verify(String app) {
            assertEquals(List.of(), List.copyOf(leaks));
            // SDK, CLI and the anonymous SDK retry must reach both consumers exactly once.
            for (String route : List.of("internal", "privileged")) {
                assertEquals(3, commands.stream().filter(c -> c.equals(route + "/" + app + "-seed")).count(),
                        commands::toString);
            }
            assertTrue(commands.stream().allMatch(c -> c.endsWith("/" + app + "-seed")), commands::toString);
            for (String route : List.of("servlet", "privileged")) {
                assertNotNull(workers.get(route + "-signed"), workers::toString);
                assertSame(workers.get(route + "-signed"), workers.get(route + "-anonymous"), route);
            }
            if ("compute".equals(app)) {
                assertNotNull(workers.get("compute-iam-browser.resolve"));
                assertSame(workers.get("compute-iam-browser.resolve"), workers.get("compute-iam-groups"));
            }
        }
    }

    private void anonymousFollowUp(ConfigurableApplicationContext node, String root, String app) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(root + "/iac/namespaces/demo/Template/" + app + "-seed"))
                .header("Accept", "application/json").header("X-Test-Request", "anonymous").build();
        assertEquals(401, machine.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
        var failure = assertThrows(RemoteException.class, () -> node.getBean(Resources.class).get(new HashMap<>(),
                "iac.chthonios.org/v1", "demo", "Template", app + "-seed", new ResourceSelectors()));
        assertEquals(InteractiveLoginRequiredException.class.getName(), failure.getRemoteExceptionName());
        assertEquals(401, node.getBean(Iam.class).call("default", "groups", null, Map.of()).status());
    }

    private record Watch(CountDownLatch own, Queue<String> crossed) {}

    private Watch watch(ConfigurableApplicationContext node, String app) throws Exception {
        var watch = new Watch(new CountDownLatch(1), new ConcurrentLinkedQueue<>());
        var topic = node.getEnvironment().getRequiredProperty("chthonios.service.iac.event.topic.uri");
        var watchers = node.getBeansOfType(AbstractLeaderElectedResourceEventWatcher.class).values();
        assertFalse(watchers.isEmpty());
        for (var watcher : watchers) {
            // Exercise the real, injected watcher without joining any external election service.
            ReflectionTestUtils.setField(watcher, "masterEnabled", true);
            try {
                assertEquals("master:" + app + "/" + watcher.getWatcherMasterGroup() + ":" + topic,
                        watcher.getEventsTopicUri());
            } finally {
                ReflectionTestUtils.setField(watcher, "masterEnabled", false);
            }
        }
        node.getBean(Workers.class).observe(node.getBean(CamelContext.class));
        node.getBean(CamelContext.class).addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                from(topic).routeId(app + "-observer").process(exchange -> {
                    var message = exchange.getMessage();
                    if ("Template".equals(message.getHeader(IAC_EVENT_KIND))) {
                        String name = message.getHeader(IAC_EVENT_NAME, String.class);
                        if (!name.startsWith(app + "-")) watch.crossed.add(name);
                        else watch.own.countDown();
                    }
                });
            }
        });
        return watch;
    }

    private void checkCommand(ConfigurableApplicationContext node, String token, String app) throws Exception {
        var headers = new HashMap<>(Map.of(IAM_TOKEN, token));
        var result = node.getBean(Resources.class).get(headers, "iac.chthonios.org/v1", "demo", "Template",
                app + "-seed", new ResourceSelectors());
        assertTrue(JSON.writeValueAsString(result.getBody()).contains(app + "-seed"));
        assertNull(result.getHeader(IAM_AUTH_SUBJECT));
        assertNull(result.getHeader(IAM_TOKEN));
        String root = app.equals("context") ? context : compute;
        var cli = HttpRequest.newBuilder(URI.create(root + "/cli/"))
                .header("Accept", "application/json").header(CLI_CHANNEL, "console").header(IAM_TOKEN, token);
        int index = 1;
        for (String arg : List.of("ctl", "get", "Template", app + "-seed", "-n", "demo", "-o", "json")) {
            cli.header(CLI_ARGS + index++, arg);
        }
        var response = browser.send(cli.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains(app + "-seed"));
        assertFalse(response.body().contains(token));
    }

    private int navigate(String root, String app, String handle) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var reply = client.send(HttpRequest.newBuilder(URI.create(root + "/iac/namespaces/demo/Template/" + app + "-seed"))
                    .header("Accept", "text/html").header("X-Test-Request", "signed").header("Cookie", "iac-" + app + "=default." + handle).build(),
                    HttpResponse.BodyHandlers.discarding());
            return reply.statusCode();
        }
    }

    private void outages(ConfigurableApplicationContext node, String reader) throws Exception {
        var registry = node.getBean(MeterRegistry.class);
        assertTrue(registry.get("iam.interactive.sql.utilization").gauge().value() >= 0);
        assertTrue(registry.get("iam.interactive.sql.pending").gauge().value() >= 0);
        node.getBean(Corporate.class).outage = true;
        node.getBean(GroupService.class).forget(node.getBean(Realms.class).find("default").orElseThrow());
        assertEquals(503, navigate(compute, "compute", reader));
        node.getBean(Corporate.class).outage = false;
        node.getBean(CamelContext.class).getRouteController().stopRoute("compute-iam");
        assertEquals(503, navigate(compute, "compute", reader));
        for (String status : List.of("success", "unavailable", "timeout")) {
            var timer = registry.get("iac.interactive.iam")
                    .tags("operation", "resolve", "application", "compute", "status", status).timer();
            assertEquals(3, timer.getId().getTags().size());
            assertTrue(timer.totalTime(TimeUnit.MILLISECONDS) > 0);
        }
    }

    private void seed(String root) throws Exception {
        var reply = browser.send(HttpRequest.newBuilder(URI.create(root + "/iac/resources"))
                .header("Content-Type", "application/yaml").header("Accept", "application/json")
                .header("x-chth-iam-passphrase", "fixture-privileged")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        apiVersion: iac.chthonios.org/v1
                        kind: Template
                        metadata: {namespace: demo, name: %s-seed}
                        spec: {type: thymeleaf, mode: text, contentType: text/plain, definition: Hello}
                        ---
                        apiVersion: rbac.chthonios.org/v1
                        kind: Role
                        metadata: {namespace: demo, name: writer}
                        spec:
                          rules: [{apiGroups: [iac.chthonios.org], resources: [Template], verbs: [create, get]}]
                        ---
                        apiVersion: rbac.chthonios.org/v1
                        kind: RoleBinding
                        metadata: {namespace: demo, name: writer}
                        spec:
                          subjects: [{kind: Group, name: writers, apiGroup: rbac.chthonios.org}]
                          roleRef: {kind: Role, name: writer, apiGroup: rbac.chthonios.org}
                        """.formatted(root.equals(context) ? "context" : "compute"))).build(),
                HttpResponse.BodyHandlers.discarding());
        assertEquals(200, reply.statusCode());
    }

    private int write(String root, String token, String name) throws Exception {
        return browser.send(HttpRequest.newBuilder(URI.create(root + "/iac/resources"))
                .header("Content-Type", "application/yaml").header("Accept", "application/json")
                .header("Authorization", Iam.bearer(token))
                .POST(HttpRequest.BodyPublishers.ofString("""
                        apiVersion: iac.chthonios.org/v1
                        kind: Template
                        metadata: {namespace: demo, name: %s}
                        spec: {type: thymeleaf, mode: text, contentType: text/plain, definition: Hello}
                        """.formatted(name))).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
