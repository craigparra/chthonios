package org.chthonios;

import com.hazelcast.core.HazelcastInstance;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.chthonios.cache.conf.LoopbackHazelcast;
import org.chthonios.core.model.notify.DeliveryLine;
import org.chthonios.core.model.notify.GroupTarget;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.core.model.notify.NotifyReport;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.notify.RecipientReport;
import org.chthonios.core.model.user.ChannelChoice;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Notifications;
import org.chthonios.core.sdk.Users;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.mail.bus.SmtpCapture;
import org.chthonios.notify.send.Dispatcher;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.NOTIFY_STATUS;
import static org.chthonios.core.bus.Headers.USER_STATUS;
import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.chthonios.mail.bus.SmtpCapture.Mode.ACCEPT;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Notifications composed into the bundle with api-user, api-message (inbox and SMTP to a loopback server), the inbox
 * and IAM, and then with api-notify as a separate process over JMS. The standalone profile's own clients, example
 * type and default providers carry the bundled run.
 */
@Tag("system")
class NotifyCompositionTest {
    private static final String IAM = "https://service-iam-v1.dev.chthonios.org";
    private static final String USER = "https://service-user-v1.dev.chthonios.org";
    private static final String INBOX = "https://service-inbox-v1.dev.chthonios.org";
    private static final String MESSAGE = "https://service-message-v1.dev.chthonios.org";
    private static final String PEOPLE = "ou=people,dc=dev,dc=chthonios,dc=org";
    private static final String GROUPS = "ou=groups,dc=dev,dc=chthonios,dc=org";
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final Set<String> NOTIFY_MODULES = Set.of("api-notify", "core", "core-api");
    private static final String CLIENTS = "chthonios.service.iam.realms.default.clients";
    private static final String TYPE = "deploy/failed";
    private static final String TEXT = "Deploy 412 of checkout failed";
    private static final String SUBJECT = "Deploy failed";
    private static final List<String> PEOPLE_NOTIFIED = List.of("alice", "bob", "carol");
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String LDIF = shipped() + "\n\n" + """
            dn: uid=alice,%1$s
            objectclass: top
            objectclass: person
            objectclass: organizationalPerson
            objectclass: inetOrgPerson
            cn: Alice Anderson
            sn: Anderson
            uid: alice
            displayName: Alice Anderson
            mail: alice@example.test
            userPassword: alice-only

            dn: uid=bob,%1$s
            objectclass: top
            objectclass: person
            objectclass: organizationalPerson
            objectclass: inetOrgPerson
            cn: Bob Brown
            sn: Brown
            uid: bob
            displayName: Bob Brown
            mail: bob@example.test
            userPassword: bob-only

            dn: uid=carol,%1$s
            objectclass: top
            objectclass: person
            objectclass: organizationalPerson
            objectclass: inetOrgPerson
            cn: Carol Clark
            sn: Clark
            uid: carol
            displayName: Carol Clark
            mail: carol@example.test
            userPassword: carol-only

            dn: cn=engineering,%2$s
            objectclass: top
            objectclass: groupOfUniqueNames
            cn: engineering
            uniqueMember: uid=alice,%1$s
            uniqueMember: uid=bob,%1$s
            uniqueMember: uid=carol,%1$s
            """.formatted(PEOPLE, GROUPS);

    @TempDir Path home;

    private static String shipped() {
        try (var ldif = NotifyCompositionTest.class.getResourceAsStream("/ldap/chthonios.ldif")) {
            return new String(Objects.requireNonNull(ldif, "shipped LDIF").readAllBytes(), UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void notifyThroughTheGateway() throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var bundle = bundle(home.resolve("bundle"), smtp)) {
            // NotifyClients' one Dispatcher, whose in-flight cap spans every notification.
            assertEquals(1, bundle.getBeansOfType(Dispatcher.class).size());
            // The development client the standalone profile ships for resolving recipients.
            notifyAndCheck(bundle, port(bundle), smtp, "user-notify", "user-notify-dev-secret");
        }

        String broker = "tcp://127.0.0.1:" + TestSocketUtils.findAvailableTcpPort();
        var jms = home.resolve("jms");
        var server = new EmbeddedActiveMQ().setConfiguration(new ConfigurationImpl().setPersistenceEnabled(false)
                .setBindingsDirectory(jms.resolve("bindings").toString())
                .setJournalDirectory(jms.resolve("journal").toString())
                .setPagingDirectory(jms.resolve("paging").toString())
                .setLargeMessagesDirectory(jms.resolve("large").toString())
                .setSecurityEnabled(false).setJMXManagementEnabled(false).addAcceptorConfiguration("local", broker));
        server.start();
        try (var smtp = new SmtpCapture(ACCEPT);
             var platform = new Platform(home.resolve("platform"), broker, smtp);
             var notify = new NotifyProcess(home.resolve("notify"), platform, broker)) {
            assertTrue(platform.context.getBeansOfType(Dispatcher.class).isEmpty(), "notify runs only in its process");
            notifyAndCheck(platform.context, platform.port, smtp, "resolver", "resolver-only");
            assertTrue(notify.process.isAlive());
        } finally {
            server.stop();
        }
    }

    /**
     * alice prefers mail for {@code deploy/failed}; the caller notifies alice and {@code engineering} expanded
     * (alice, bob, carol) at {@code critical}, whose defaults are inbox then mail and whose floor is inbox. alice gets
     * her mail and the floor's inbox message; bob and carol get the inbox message.
     */
    private static void notifyAndCheck(ConfigurableApplicationContext context, int port, SmtpCapture smtp,
                                       String resolver, String resolverSecret) throws Exception {
        var iam = context.getBean(Iam.class);
        var users = context.getBean(Users.class);
        var notifications = context.getBean(Notifications.class);
        awaitDirectory(users, Map.of("Authorization", Iam.bearer(token(iam, resolver, resolverSecret, USER,
                "user:resolve"))));

        var alice = Map.of("Authorization", Iam.bearer(token(iam, "alice", "alice-only", USER, "user:self")));
        var choice = new TypePreference(List.of(new ChannelChoice("mail", null)), false);
        var saved = users.savePreferences(0, new UserPreferences(Map.of(TYPE, choice), 0), alice);
        assertEquals("200", saved.getHeader(USER_STATUS));

        var caller = Map.of("Authorization", Iam.bearer(token(iam, "chthonios", "chthonios", USER, "user:notify")),
                CORRELATION_ID, "deploy-412");
        var extensions = Map.<String, JsonNode>of(
                "mail", JSON.createObjectNode().put("subject", SUBJECT),
                "inbox", JSON.createObjectNode().put("subject", SUBJECT));
        var reply = notifications.notify(new NotifyRequest(TYPE, "critical", new NotifyContent(TEXT, extensions),
                List.of("alice"), List.of(new GroupTarget("engineering", true))), caller);
        assertEquals("200", reply.getHeader(NOTIFY_STATUS));
        assertEquals("deploy-412", reply.getHeader(CORRELATION_ID));
        NotifyReport report = reply.getBody();
        assertNotNull(report);
        assertEquals(List.of(), report.refused());
        var recipients = report.recipients().stream().sorted(Comparator.comparing(RecipientReport::subject)).toList();
        assertEquals(PEOPLE_NOTIFIED, recipients.stream().map(RecipientReport::subject).toList());
        for (var recipient : recipients) {
            assertNull(recipient.group());
            assertEquals(List.of(), recipient.skipped(), recipient.subject());
            assertFalse(recipient.floorUnmet(), recipient.subject());
            var expected = recipient.subject().equals("alice") ? List.of("mail:primary", "inbox:native")
                    : List.of("inbox:native");
            assertEquals(expected, recipient.deliveries().stream()
                    .map(line -> line.transport() + ":" + line.provider()).toList(), recipient.subject());
            for (DeliveryLine line : recipient.deliveries()) {
                assertEquals("accepted", line.status(), recipient.subject() + " " + line.transport());
                assertFalse(line.fallback());
            }
        }
        assertTrue(report.successful());

        // One email, to alice alone.
        assertEquals(1, smtp.dataCount());
        assertEquals(List.of("alice@example.test"), smtp.envelopeRecipients());
        assertEquals(SUBJECT, smtp.message().getSubject());

        // One inbox message for each person, from the gateway's inbox client.
        try (var client = HttpClient.newBuilder().proxy(ProxySelector.of(null)).build()) {
            for (String person : PEOPLE_NOTIFIED) {
                var reader = token(iam, person, person + "-only", INBOX, "inbox:read");
                var response = client.send(HttpRequest.newBuilder(
                                URI.create("http://127.0.0.1:" + port + "/inbox/me/messages"))
                        .timeout(Duration.ofSeconds(10)).header("Authorization", Iam.bearer(reader)).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, response.statusCode(), person);
                var messages = JSON.readTree(response.body()).required("messages");
                assertEquals(1, messages.size(), person);
                var message = messages.get(0).required("message");
                assertEquals("client:inbox-sender", message.required("source").asString());
                assertEquals(TEXT, message.required("notification").required("content").asString());
            }
        }
    }

    /** Waits until the directory has loaded the three people. */
    private static void awaitDirectory(Users users, Map<String, String> resolver) throws Exception {
        var probe = new ResolveRequest(PEOPLE_NOTIFIED, List.of(), null);
        ResolveReply loaded = null;
        for (long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos(); System.nanoTime() < deadline; ) {
            try {
                loaded = users.resolve(probe, resolver).getBody();
                if (loaded != null && loaded.refused().isEmpty()) return;
            } catch (Exception notYet) {
                // The directory has not loaded yet.
            }
            Thread.sleep(250);
        }
        fail("The directory never loaded: " + loaded);
    }

    private static String token(Iam iam, String id, String secret, String resource, String scope) throws Exception {
        var reply = iam.call("default", "token", Iam.basic(id, secret),
                Map.of("grant_type", "client_credentials", "resource", resource, "scope", scope));
        assertEquals(200, reply.status(), id + " " + scope);
        return reply.body().get("access_token").stringValue();
    }

    private static int port(ConfigurableApplicationContext context) {
        return Integer.parseInt(Objects.requireNonNull(context.getEnvironment().getProperty("server.port")));
    }

    /** Realm grants for both runs: DG-Super may notify; everyone reads their own profile and inbox. */
    private static List<String> grants() {
        String grants = "chthonios.service.iam.realms.default.grants";
        return List.of(grants + "[0].group=DG-Super", grants + "[0].audience=" + USER,
                grants + "[0].scopes=user:notify",
                grants + "[1].group=system:authenticated", grants + "[1].audience=" + USER,
                grants + "[1].scopes=user:self",
                grants + "[2].group=system:authenticated", grants + "[2].audience=" + INBOX,
                grants + "[2].scopes=inbox:read");
    }

    /**
     * api-message's inbox instance {@code native} (signing in as {@code inbox-sender}) and SMTP instance
     * {@code primary}, the inbox's grant to that client for the three people, and the mail adapter.
     */
    private static Map<String, String> messageSettings(SmtpCapture smtp) {
        var settings = new LinkedHashMap<String, String>();
        String message = "chthonios.service.message.";
        settings.put(message + "inbox-clients[0].realm", "default");
        settings.put(message + "inbox-clients[0].id", "inbox-sender");
        settings.put(message + "inbox-clients[0].secret", "sender-only");
        settings.put(message + "transports.inbox.providers.native.type", "chthonios");
        settings.put(message + "transports.inbox.providers.native.realm", "default");
        settings.put(message + "transports.inbox.providers.native.client", "inbox-sender");
        settings.put(message + "transports.mail.providers.primary.type", "smtp");
        settings.put(message + "transports.mail.providers.primary.adapter", "corporate");
        String adapter = "chthonios.adapter.mail.adapters.corporate.";
        settings.put(adapter + "host", "127.0.0.1");
        settings.put(adapter + "port", Integer.toString(smtp.port()));
        settings.put(adapter + "from", "alerts@example.org");
        String inbox = "chthonios.service.inbox.";
        settings.put(inbox + "personal[0].realm", "default");
        settings.put(inbox + "personal[0].subjects", String.join(",", PEOPLE_NOTIFIED));
        settings.put(inbox + "personal[0].senders", "client:inbox-sender");
        settings.put(inbox + "stream.cursor-key",
                Base64.getEncoder().encodeToString(UUID.randomUUID().toString().getBytes(UTF_8)));
        return settings;
    }

    /**
     * The bundle as shipped with the standalone profile, plus the realm's grants, the gateway's instances and the
     * inbox's grant. A Spring list is replaced whole, so the realm's clients are the profile's own plus
     * {@code inbox-sender}.
     */
    private ConfigurableApplicationContext bundle(Path home, SmtpCapture smtp) throws IOException {
        var ldif = Files.createDirectories(home.resolve("data/ldif/1")).resolve("chthonios.ldif");
        Files.writeString(ldif, LDIF);
        int port = TestSocketUtils.findAvailableTcpPort();
        var args = new ArrayList<>(List.of("--spring.profiles.active=standalone", "--server.address=127.0.0.1",
                "--server.port=" + port, "--management.server.port=0", "--chthonios.base-url=http://localhost:" + port,
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(), "--chthonios.home=" + home,
                "--chthonios.passphrase=test-only", "--camel.main.run-controller=false", "--logging.level.root=WARN"));
        var profile = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-standalone.properties"));
        int shipped = 0;
        for (String key : profile.stringPropertyNames()) {
            if (!key.startsWith(CLIENTS + "[")) continue;
            args.add("--" + key + "=" + profile.getProperty(key));
            shipped = Math.max(shipped, Integer.parseInt(key.substring(CLIENTS.length() + 1, key.indexOf(']'))) + 1);
        }
        String sender = CLIENTS + "[" + shipped + "].";
        args.addAll(List.of("--" + sender + "id=inbox-sender", "--" + sender + "secret=" + PasswordHashes.hash("sender-only"),
                "--" + sender + "audiences=" + INBOX, "--" + sender + "scopes=inbox:deliver"));
        grants().forEach(grant -> args.add("--" + grant));
        messageSettings(smtp).forEach((key, value) -> args.add("--" + key + "=" + value));
        return new SpringApplication(Application.class).run(args.toArray(String[]::new));
    }

    /**
     * IAM, the cache service, the embedded directory, api-user, api-message, the inbox and the mail adapter in this
     * JVM over JMS, without api-notify.
     */
    private static final class Platform implements AutoCloseable {
        final ConfigurableApplicationContext context;
        final int port = TestSocketUtils.findAvailableTcpPort();

        Platform(Path home, String broker, SmtpCapture smtp) throws IOException {
            var ldif = Files.createDirectories(home).resolve("directory.ldif");
            Files.writeString(ldif, LDIF);
            var env = new MockEnvironment();
            common(home, port, "platform").forEach((key, value) -> env.setProperty(key.toString(), value.toString()));
            env.setProperty("spring.artemis.mode", "native");
            env.setProperty("spring.artemis.broker-url", broker);
            env.setProperty("chthonios.service.iam.base-url", "http://127.0.0.1:" + port + "/iam");
            env.setProperty("chthonios.service.iam.keys.passphrase", "test-only");
            env.setProperty("chthonios.service.iam.password-for-token", "everyone");
            env.setProperty("chthonios.adapter.ldap.active-directory", "false");
            for (String service : List.of("cache", "cli", "datastore", "encryption", "iac", "iam", "jwt")) {
                env.setProperty("chthonios.service." + service + ".api.path", service);
            }
            env.setProperty("chthonios.service.iam.db.jdbc-url", "jdbc:h2:mem:" + UUID.randomUUID()
                    + ";INIT=CREATE SCHEMA IF NOT EXISTS iam\\;SET SCHEMA iam");
            for (String service : List.of("inbox", "user")) {
                env.setProperty("spring.datasource." + service + ".jdbc-url", "jdbc:h2:mem:" + service + "-" + UUID.randomUUID());
                env.setProperty("spring.datasource." + service + ".username", "sa");
                env.setProperty("spring.datasource." + service + ".password", "");
            }
            for (String grant : grants()) {
                env.setProperty(grant.substring(0, grant.indexOf('=')), grant.substring(grant.indexOf('=') + 1));
            }
            client(env, 0, "user-directory", "directory-only", IAM, "iam:directory");
            client(env, 1, "resolver", "resolver-only", USER, "user:resolve");
            client(env, 2, "sender", "sender-to-gateway", MESSAGE, "message:send");
            client(env, 3, "inbox-sender", "sender-only", INBOX, "inbox:deliver");
            String user = "chthonios.service.user.";
            env.setProperty(user + "realms.default.directory", "iam,ldap");
            env.setProperty(user + "directory.ldap.anchor-field", "entryUUID");
            env.setProperty(user + "directory.iam.client-id", "user-directory");
            env.setProperty(user + "directory.iam.client-secret", "directory-only");
            env.setProperty(user + "directory-retry", "PT1S");
            env.setProperty(user + "cache.secret", "composition-only");
            env.setProperty(user + "cache.salt", "composition-salt");
            env.setProperty(user + "cache.iterations", "1");
            messageSettings(smtp).forEach(env::setProperty);
            env.setProperty("camel.component.master.enabled", "false");
            env.setProperty("chthonios.camel.master.enabled", "false");
            env.setProperty("chthonios.service.cache.namespace.recycle.quartz.uri", "quartz:private?cron=");
            context = new SpringApplicationBuilder(org.chthonios.iam.Application.class,
                    org.chthonios.cache.Application.class, org.chthonios.user.Application.class,
                    org.chthonios.message.Application.class, org.chthonios.inbox.Application.class,
                    org.chthonios.mail.Application.class).environment(env)
                    .initializers(applicationContext -> applicationContext.addBeanFactoryPostProcessor(factory -> {
                        var registry = (BeanDefinitionRegistry) factory;
                        if (registry.containsBeanDefinition("zooKeeperClusterService")) {
                            registry.removeBeanDefinition("zooKeeperClusterService");
                        }
                        registry.removeBeanDefinition(CACHE_HZ_REMOTE_INSTANCE);
                        var local = new RootBeanDefinition(HazelcastInstance.class,
                                () -> LoopbackHazelcast.newInstance("notify-composition"));
                        local.setDestroyMethodName("shutdown");
                        registry.registerBeanDefinition(CACHE_HZ_REMOTE_INSTANCE, local);
                    }))
                    .run("--spring.config.location=classpath:/application-in-memory.properties,"
                                    + "classpath:/application-amq.properties",
                            "--spring.profiles.active=amq",
                            "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(),
                            "--spring.ldap.embedded.ldif=file:" + ldif,
                            "--spring.autoconfigure.exclude=org.springframework.boot.ldap.autoconfigure.LdapAutoConfiguration");
        }

        private static void client(MockEnvironment env, int index, String id, String secret, String audience,
                                   String scope) {
            String key = CLIENTS + "[" + index + "].";
            env.setProperty(key + "id", id);
            env.setProperty(key + "secret", PasswordHashes.hash(secret));
            env.setProperty(key + "audiences", audience);
            env.setProperty(key + "scopes", scope);
        }

        @Override public void close() {
            context.close();
        }
    }

    /** api-notify in its own JVM with only its own modules, an empty working directory and no environment. */
    private static final class NotifyProcess implements AutoCloseable {
        final Process process;

        NotifyProcess(Path home, Platform platform, String broker) throws Exception {
            var directory = Files.createDirectories(home);
            var config = common(home, TestSocketUtils.findAvailableTcpPort(), "notify");
            config.setProperty("spring.profiles.active", "amq");
            config.setProperty("spring.artemis.mode", "native");
            config.setProperty("spring.artemis.broker-url", broker);
            config.setProperty("spring.autoconfigure.exclude",
                    "org.springframework.boot.ldap.autoconfigure.LdapAutoConfiguration");
            config.setProperty("chthonios.service.iam.base-url", "http://127.0.0.1:" + platform.port + "/iam");
            config.setProperty("spring.datasource.notify.jdbc-url", "jdbc:h2:mem:notify-" + UUID.randomUUID());
            config.setProperty("spring.datasource.notify.username", "sa");
            String notify = "chthonios.service.notify.";
            config.setProperty(notify + "realms.default.types[" + TYPE + "].defaults.critical", "inbox,mail");
            config.setProperty(notify + "realms.default.types[" + TYPE + "].floors.critical", "inbox");
            config.setProperty(notify + "clients.user.id", "resolver");
            config.setProperty(notify + "clients.user.secret", "resolver-only");
            config.setProperty(notify + "clients.message.id", "sender");
            config.setProperty(notify + "clients.message.secret", "sender-to-gateway");
            config.setProperty(notify + "default-providers.inbox", "native");
            config.setProperty(notify + "default-providers.mail", "primary");
            try (var stream = Files.newOutputStream(directory.resolve("fixture.properties"))) {
                config.store(stream, null);
            }
            var log = directory.resolve("startup.log");
            var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Duser.home=" + directory, "-Xmx256m", "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1",
                    "-cp", classpath(), "org.chthonios.notify.Application",
                    "--spring.config.additional-location=file:./fixture.properties",
                    "--logging.level.org.chthonios.notify.Application=INFO")
                    .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
            builder.environment().clear();
            process = builder.start();
            long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
            while (!Files.readString(log).contains("Started Application in ")) {
                if (!process.isAlive() || System.nanoTime() >= deadline
                        || Files.readString(log).contains("Application run failed")) {
                    close();
                    throw new IOException("api-notify failed to start:\n" + Files.readString(log));
                }
                Thread.sleep(100);
            }
        }

        private static String classpath() {
            List<String> own = new ArrayList<>();
            List<String> dependencies = new ArrayList<>();
            for (String item : System.getProperty("surefire.test.class.path").split(File.pathSeparator)) {
                Path path = Path.of(item).toAbsolutePath().normalize();
                if (!path.startsWith(ROOT)) dependencies.add(item);
                else if (NOTIFY_MODULES.contains(ROOT.relativize(path).getName(0).toString())) {
                    if (path.startsWith(ROOT.resolve("api-notify"))) own.addFirst(item);
                    else own.add(item);
                }
            }
            assertTrue(own.stream().anyMatch(item -> Path.of(item).startsWith(ROOT.resolve("api-notify"))),
                    "api-notify is on its own class path");
            return String.join(File.pathSeparator, Stream.concat(own.stream(), dependencies.stream()).toList());
        }

        @Override public void close() throws InterruptedException {
            process.destroy();
            if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
        }
    }

    private static Properties common(Path home, int port, String name) {
        var config = new Properties();
        config.setProperty("server.address", "127.0.0.1");
        config.setProperty("server.port", Integer.toString(port));
        config.setProperty("management.server.address", "127.0.0.1");
        config.setProperty("management.server.port", "0");
        config.setProperty("spring.mvc.servlet.load-on-startup", "1");
        config.setProperty("spring.main.banner-mode", "off");
        config.setProperty("server.shutdown", "immediate");
        config.setProperty("logging.level.org.apache.activemq.audit", "OFF");
        config.setProperty("logging.level.root", "WARN");
        config.setProperty("camel.main.run-controller", "false");
        config.setProperty("camel.component.jms.receive-timeout", "100");
        config.setProperty("camel.component.jms.concurrent-consumers", "1");
        config.setProperty("camel.component.jms.max-concurrent-consumers", "2");
        config.setProperty("chthonios.home", home.toString());
        config.setProperty("chthonios.passphrase", "test-only");
        config.setProperty("chthonios.service.health.category", name);
        config.setProperty("chthonios.service.versions.audience", name);
        config.setProperty("chthonios.service.replyto.suffix", name + ".1");
        return config;
    }
}
