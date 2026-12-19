package org.chthonios;

import com.hazelcast.core.HazelcastInstance;
import jakarta.jms.JMSException;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.chthonios.cache.conf.LoopbackHazelcast;
import org.chthonios.iam.realm.Realms;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.chthonios.core.conf.Components.FLYWAY_IAM;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.CLI_BASIC_AUTH;
import static org.chthonios.core.conf.Properties.IAC_BASIC_AUTH;
import static org.junit.jupiter.api.Assertions.*;

/** Runs the packaged profile settings with private stores and loopback listeners. */
@Tag("system")
@ExtendWith(OutputCaptureExtension.class)
class InteractiveProfilesTest {
    private static final String BOOKMARK = "/iac/namespaces/smoke/Template/bookmarked";
    private static final String LOGIN = "/iam/realms/default/login";
    private static final String MIGRATIONS = "db/migration/iam/";
    @TempDir Path home;

    @Test
    void blankInstallCanSignInWithoutAnExternalProvider(CapturedOutput output) throws Exception {
        var defaults = new MockEnvironment();
        assertEquals("false", defaults.resolveRequiredPlaceholders(IAC_BASIC_AUTH));
        assertEquals("false", defaults.resolveRequiredPlaceholders(CLI_BASIC_AUTH));
        checkProfile("standalone", List.of(), output);
    }

    @Test
    void memoryStoresResetOnRestart(CapturedOutput output) throws Exception {
        var args = new ArrayList<String>();
        var settings = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-in-memory.properties"));
        // Give this test its own database names. Closing the last pool simulates JVM exit.
        for (String service : List.of("iam", "iac", "datastore")) {
            String key = "chthonios.service." + service + ".db.jdbc-url";
            String url = settings.getProperty(key).replace("mem:", "mem:" + UUID.randomUUID())
                    .replace(";DB_CLOSE_DELAY=-1", "");
            args.add("--" + key + "=" + url);
        }
        checkProfile("in-memory", args, output);
    }

    @Test
    void upgradeH2() throws Exception {
        upgrade("h2", "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=10", "sa", "sa");
    }

    private void upgrade(String dialect, String url, String user, String password) throws Exception {
        String path = MIGRATIONS + dialect;
        var original = new ClassPathResource(path + "/V1.0.0.001__schema.sql");
        assertEquals("659f33640df05327f97657d594024221e25b5c3e9c01a5d9c876a17668c1effc",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original.getContentAsByteArray())));
        var source = new DriverManagerDataSource(url, user, password);
        var config = Flyway.configure().dataSource(source).locations("classpath:" + path);
        assertEquals(1, config.target("1.0.0.001").load().migrate().migrationsExecuted);
        var jdbc = new JdbcTemplate(source);
        jdbc.update("insert into realm_groups (realm, name) values ('default', 'survivor')");
        var current = config.target("latest").load();
        assertEquals(10, current.migrate().migrationsExecuted);
        current.validate();
        assertEquals("survivor", jdbc.queryForObject("select name from realm_groups", String.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from browser_sessions", Integer.class));
    }

    private void checkProfile(String profile, List<String> extra, CapturedOutput output) throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        var root = URI.create("http://localhost:" + port);
        boolean postgres = profile.endsWith("compose");
        var args = new ArrayList<>(List.of("--spring.profiles.active=" + profile,
                "--server.port=" + port, "--server.address=127.0.0.1", "--management.server.port=0",
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(), "--chthonios.home=" + home,
                "--chthonios.passphrase=profile-fixture", "--logging.level.root=WARN"));
        args.addAll(extra);
        try (var browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            int start = output.length();
            try (var context = start(args, postgres)) {
                assertTrue(output.getAll().substring(start).contains("DO NOT USE IN PRODUCTION"));
                assertEquals(root + "/iam/realms/default", context.getBean(Realms.class).find("default").orElseThrow().issuer());
                assertEquals(11, context.getBean(FLYWAY_IAM, Flyway.class).info().applied().length);
                signIn(browser, root);
                assertEquals(1, sessions(context));
            }
            if (!postgres) {
                try (var restarted = start(args, false)) {
                    boolean persistent = profile.equals("standalone");
                    assertEquals(persistent ? 1 : 0, sessions(restarted));
                    if (persistent) assertEquals(200, get(browser, root.resolve(BOOKMARK)).statusCode());
                    else assertTrue(get(browser, root.resolve(LOGIN)).body().contains("name=\"password\""));
                }
            }
        }
    }

    private int sessions(ConfigurableApplicationContext context) {
        return context.getBean(JDBC_TEMPLATE_IAM, JdbcTemplate.class)
                .queryForObject("select count(*) from browser_sessions", Integer.class);
    }

    private ConfigurableApplicationContext start(List<String> args, boolean postgres) {
        var application = new SpringApplication(Application.class);
        if (postgres) {
            // Replace only remote cache and election infrastructure. Keep the real profile's JMS routes.
            application.addInitializers(context -> context.addBeanFactoryPostProcessor(factory -> {
                var registry = (BeanDefinitionRegistry) factory;
                registry.removeBeanDefinition("zooKeeperClusterService");
                registry.removeBeanDefinition(CACHE_HZ_REMOTE_INSTANCE);
                var local = new RootBeanDefinition(HazelcastInstance.class, () -> LoopbackHazelcast.newInstance("private"));
                local.setDestroyMethodName("shutdown");
                registry.registerBeanDefinition(CACHE_HZ_REMOTE_INSTANCE, local);
            }));
        }
        return application.run(args.toArray(String[]::new));
    }

    private HttpResponse<String> get(HttpClient browser, URI uri) throws Exception {
        return browser.send(HttpRequest.newBuilder(uri).header("Accept", "text/html").build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private URI redirect(HttpResponse<String> reply) {
        assertEquals(303, reply.statusCode(), reply.uri().getPath());
        var next = reply.uri().resolve(reply.headers().firstValue("Location").orElseThrow());
        assertEquals(reply.uri().getAuthority(), next.getAuthority());
        return next;
    }

    private void signIn(HttpClient browser, URI root) throws Exception {
        var seed = HttpRequest.newBuilder(root.resolve("/iac/resources"))
                .header("Content-Type", "application/yaml").header("Accept", "application/json")
                .header("x-chth-iam-passphrase", "profile-fixture")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        apiVersion: iac.chthonios.org/v1
                        kind: Template
                        metadata: {namespace: smoke, name: bookmarked}
                        spec: {type: thymeleaf, mode: text, contentType: text/plain, definition: LinkVerified}
                        ---
                        apiVersion: rbac.chthonios.org/v1
                        kind: Role
                        metadata: {namespace: smoke, name: readers}
                        spec:
                          rules: [{apiGroups: [iac.chthonios.org], resources: [Template], verbs: [get]}]
                        ---
                        apiVersion: rbac.chthonios.org/v1
                        kind: RoleBinding
                        metadata: {namespace: smoke, name: readers}
                        spec:
                          subjects: [{kind: User, name: chthonios, apiGroup: rbac.chthonios.org}]
                          roleRef: {kind: Role, name: readers, apiGroup: rbac.chthonios.org}
                        """)).build();
        assertEquals(200, browser.send(seed, HttpResponse.BodyHandlers.discarding()).statusCode());
        var page = get(browser, redirect(get(browser, root.resolve(BOOKMARK))));
        var csrf = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(page.body());
        assertTrue(csrf.find(), page.uri().getPath());
        var login = HttpRequest.newBuilder(root.resolve(LOGIN)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("_csrf=" + csrf.group(1) + "&username=chthonios&password=chthonios"))
                .build();
        var resume = redirect(browser.send(login, HttpResponse.BodyHandlers.ofString()));
        var callback = redirect(get(browser, resume));
        assertEquals("/iac/login/callback", callback.getPath());
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<String> redeem = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                var result = redirect(get(browser, callback));
                assertFalse("status=503".equals(result.getQuery()), "IAM unavailable during callback");
                return result.getPath();
            };
            var first = pool.submit(redeem);
            var second = pool.submit(redeem);
            assertEquals(List.of("/iac/login/failed", BOOKMARK), Stream.of(first.get(), second.get()).sorted().toList());
        }
        var resource = get(browser, root.resolve(BOOKMARK));
        assertEquals(200, resource.statusCode());
        assertTrue(resource.body().contains("LinkVerified"));
    }

    /** Only the release gate needs Docker. Each profile owns both containers and all of their state. */
    @TestFactory
    Stream<DynamicTest> postgresProfiles(CapturedOutput output) {
        if (!Boolean.getBoolean("iam.postgres.smoke")) return Stream.empty();
        return Stream.of("compose", "ide-to-compose").map(profile -> DynamicTest.dynamicTest(profile, () -> {
            System.out.println("Running interactive PostgreSQL smoke for " + profile);
            try (var postgres = Container.run("postgres:17", 5432, "POSTGRES_PASSWORD");
                 var broker = Container.run("apache/artemis:2.57.0-alpine", 61616, "ARTEMIS_PASSWORD")) {
                String base = "jdbc:postgresql://127.0.0.1:" + postgres.port() + "/postgres";
                var jdbc = new JdbcTemplate(new DriverManagerDataSource(base, "postgres", postgres.password));
                for (int attempt = 0; ; attempt++) {
                    try {
                        jdbc.execute("select 1");
                        break;
                    } catch (org.springframework.jdbc.CannotGetJdbcConnectionException unavailable) {
                        if (attempt >= 60) throw unavailable;
                        Thread.sleep(500);
                    }
                }
                // The datastore baseline grants privileges to the secondary deployment role.
                jdbc.execute("create role datastore_green");
                String brokerUrl = "tcp://127.0.0.1:" + broker.port();
                // A published port can accept TCP before the broker can open JMS sessions.
                for (int attempt = 0; ; attempt++) {
                    try (var factory = new ActiveMQConnectionFactory(brokerUrl);
                         var connection = factory.createConnection("artemis", broker.password)) {
                        connection.start();
                        break;
                    } catch (JMSException unavailable) {
                        if (attempt >= 30) throw unavailable;
                        Thread.sleep(500);
                    }
                }
                var args = new ArrayList<>(List.of("--spring.artemis.mode=native",
                        "--spring.artemis.broker-url=" + brokerUrl,
                        "--spring.artemis.password=" + broker.password,
                        "--camel.component.jms.concurrent-consumers=2", "--camel.component.jms.max-concurrent-consumers=2",
                        "--camel.component.master.enabled=false", "--chthonios.camel.master.enabled=false",
                        "--chthonios.service.cache.namespace.recycle.quartz.uri=quartz:private?cron=",
                        "--spring.ldap.embedded.base-dn=dc=dev,dc=chthonios,dc=org",
                        "--spring.ldap.embedded.credential.username=cn=admin,dc=dev,dc=chthonios,dc=org",
                        "--spring.ldap.embedded.credential.password=ldap", "--spring.ldap.embedded.ldif=classpath:ldap/chthonios.ldif",
                        "--chthonios.adapter.ldap.urls=ldap://localhost:${spring.ldap.embedded.port}"));
                for (String service : List.of("snapshot", "iam", "iac", "datastore", "inbox", "user", "notify")) {
                    String schema = service + "_" + UUID.randomUUID().toString().replace("-", "");
                    jdbc.execute("create schema " + schema);
                    String url = base + "?currentSchema=" + schema;
                    if (service.equals("snapshot")) {
                        upgrade("postgres", url, "postgres", postgres.password);
                    } else if (List.of("inbox", "user", "notify").contains(service)) {
                        String prefix = "--spring.datasource." + service + ".";
                        args.addAll(List.of(prefix + "username=postgres", prefix + "password=" + postgres.password,
                                prefix + "jdbc-url=" + url));
                    } else {
                        String prefix = "--chthonios.service." + service + ".db.";
                        args.addAll(List.of(prefix + "username=postgres", prefix + "password=" + postgres.password,
                                prefix + "jdbc-url=" + url));
                    }
                }
                checkProfile(profile, args, output);
            }
        }));
    }

    private record Container(String id, int internal, String password) implements AutoCloseable {
        static Container run(String image, int port, String variable) throws Exception {
            String password = UUID.randomUUID().toString();
            var command = new ProcessBuilder("docker", "run", "-d", "--rm", "--pull=never",
                    "-p", "127.0.0.1::" + port, "-e", variable, image);
            command.environment().put(variable, password);
            String id = docker(command);
            assertTrue(id.matches("[a-f0-9]{64}"));
            return new Container(id, port, password);
        }

        int port() throws Exception {
            String address = docker(new ProcessBuilder("docker", "port", id, internal + "/tcp"));
            assertTrue(address.matches("127[.]0[.]0[.]1:[0-9]+"));
            return Integer.parseInt(address.substring(address.indexOf(':') + 1));
        }

        private static String docker(ProcessBuilder command) throws Exception {
            var process = command.redirectError(ProcessBuilder.Redirect.INHERIT).start();
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                fail("Docker timed out");
            }
            assertEquals(0, process.exitValue());
            return process.inputReader().readAllAsString().strip();
        }

        @Override public void close() throws Exception {
            docker(new ProcessBuilder("docker", "rm", "-f", "-v", id));
        }
    }
}
