package org.chthonios;

import com.hazelcast.core.HazelcastInstance;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.chthonios.cache.conf.LoopbackHazelcast;
import org.chthonios.core.model.user.ChannelChoice;
import org.chthonios.core.model.user.GroupChannel;
import org.chthonios.core.model.user.GroupSelector;
import org.chthonios.core.model.user.ImTarget;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.model.user.Recipient;
import org.chthonios.core.model.user.Refusal;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Users;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.USER_STATUS;
import static org.chthonios.core.bus.Headers.USER_VERSION;
import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Preferences, group channels and recipient resolution composed into the bundle with the embedded directory and IAM,
 * and with api-user as a separate process over JMS. A notification service signs in as its own client.
 */
@Tag("system")
class UserResolveCompositionTest {
    private static final String IAM = "https://service-iam-v1.dev.chthonios.org";
    private static final String USER = "https://service-user-v1.dev.chthonios.org";
    private static final String PEOPLE = "ou=people,dc=dev,dc=chthonios,dc=org";
    private static final String GROUPS = "ou=groups,dc=dev,dc=chthonios,dc=org";
    private static final String LDAP_ADMIN = "cn=admin,dc=dev,dc=chthonios,dc=org";
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final Set<String> USER_MODULES = Set.of("api-user", "spi-user", "spi-user-directory-ldap",
            "spi-user-directory-iam", "api-cache", "api-encryption", "core", "core-api");
    /** Only the chat link fixture below is taken from this module into api-user's own process. */
    private static final Path FIXTURES = ROOT.resolve("deployment-all/target/test-classes");
    private static final String ALICE_PASSWORD = "alice-only";
    private static final String TYPE = "inbox/message";
    private static final TypePreference ALICE_CHOICE = new TypePreference(
            List.of(new ChannelChoice("im", "chat"), new ChannelChoice("mail", null)), false);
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
            userPassword: %3$s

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

            dn: cn=engineering,%2$s
            objectclass: top
            objectclass: groupOfUniqueNames
            cn: engineering
            uniqueMember: uid=alice,%1$s
            uniqueMember: uid=bob,%1$s

            dn: cn=big-team,%2$s
            objectclass: top
            objectclass: groupOfUniqueNames
            cn: big-team
            uniqueMember: uid=alice,%1$s
            uniqueMember: uid=bob,%1$s
            uniqueMember: uid=carol,%1$s

            dn: cn=all-staff,%2$s
            objectclass: top
            objectclass: groupOfUniqueNames
            objectclass: extensibleObject
            cn: all-staff
            mail: staff@example.test
            uniqueMember: uid=alice,%1$s
            uniqueMember: uid=bob,%1$s
            uniqueMember: uid=carol,%1$s
            """.formatted(PEOPLE, GROUPS, ALICE_PASSWORD);

    @TempDir Path home;

    private static String shipped() {
        try (var ldif = UserResolveCompositionTest.class.getResourceAsStream("/ldap/chthonios.ldif")) {
            return new String(Objects.requireNonNull(ldif, "shipped LDIF").readAllBytes(), UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void resolveInTheBundle() throws Exception {
        try (var bundle = bundle(home.resolve("bundle"))) {
            // The development client the standalone profile ships for notification services.
            resolve(bundle, "user-notify", "user-notify-dev-secret");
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
        try (var platform = new Platform(home.resolve("platform"), broker);
             var user = new UserProcess(home.resolve("user"), platform, broker)) {
            resolve(platform.context, "notifier", "notifier-only");
            assertTrue(user.process.isAlive());
        } finally {
            server.stop();
        }
    }

    /**
     * alice chooses chat then mail for inbox messages; an administrator links alice's chat account and gives
     * {@code all-staff} a chat channel; the notification client then resolves alice, {@code engineering} expanded,
     * {@code big-team} expanded and {@code all-staff} whole.
     */
    private static void resolve(ConfigurableApplicationContext context, String client, String secret)
            throws Exception {
        var iam = context.getBean(Iam.class);
        var users = context.getBean(Users.class);
        var notifyToken = iam.call("default", "token", Iam.basic(client, secret),
                Map.of("grant_type", "client_credentials", "resource", USER, "scope", "user:resolve"));
        assertEquals(200, notifyToken.status(), "the notification client signs in with user:resolve");
        var notify = Map.of("Authorization", Iam.bearer(notifyToken.body().get("access_token").stringValue()));
        var admin = Map.of("Authorization", Iam.bearer(token(iam, "user:links:admin")));
        var aliceToken = iam.call("default", "token", Iam.basic("alice", ALICE_PASSWORD),
                Map.of("grant_type", "client_credentials", "resource", USER, "scope", "user:self"));
        assertEquals(200, aliceToken.status());
        var alice = Map.of("Authorization", Iam.bearer(aliceToken.body().get("access_token").stringValue()));

        var probe = new ResolveRequest(List.of("alice"), List.of(new GroupSelector("all-staff", false)), null);
        ResolveReply loaded = null;
        for (long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos(); System.nanoTime() < deadline; ) {
            try {
                loaded = users.resolve(probe, notify).getBody();
                if (loaded != null && loaded.refused().isEmpty()) break;
            } catch (Exception notYet) {
                // The directory has not loaded yet.
            }
            Thread.sleep(250);
        }
        assertNotNull(loaded, "The directory never loaded");
        assertEquals(List.of(), loaded.refused());

        var stored = users.preferences(alice);
        assertEquals("0", stored.getHeader(USER_VERSION));
        var saved = users.savePreferences(0, new UserPreferences(Map.of(TYPE, ALICE_CHOICE), 0), alice);
        assertEquals("200", saved.getHeader(USER_STATUS));
        assertEquals(1, saved.getBody().version());

        LinkView link = users.assertLink("alice", "chat", "alice-chat", admin).getBody();
        assertNotNull(link);
        assertEquals("verified", link.status());
        var channel = users.assertGroupLink("all-staff", "chat", "#all-staff", admin);
        assertEquals("200", channel.getHeader(USER_STATUS));
        // A target the instance cannot post to is refused when asserted, not when resolved.
        assertEquals("400", users.assertGroupLink("engineering", "chat", "engineering", admin).getHeader(USER_STATUS));

        var reply = users.resolve(new ResolveRequest(List.of("alice"), List.of(
                new GroupSelector("engineering", true), new GroupSelector("big-team", true),
                new GroupSelector("all-staff", false)), TYPE), notify);
        assertEquals("200", reply.getHeader(USER_STATUS));
        var resolved = reply.getBody();
        assertFalse(resolved.stale());

        assertEquals(List.of("alice", "bob"), resolved.recipients().stream().map(Recipient::subject).sorted().toList(),
                "alice once, bob through engineering, and no one from the refused big-team");
        var aliceRecipient = recipient(resolved, "alice");
        assertEquals("user", aliceRecipient.via());
        assertEquals(List.of("alice@example.test"), aliceRecipient.addresses().mail());
        assertEquals(List.of(new ImTarget("chat", "@alice-chat")), aliceRecipient.addresses().im());
        assertEquals(List.of("user:alice"), aliceRecipient.addresses().inbox());
        assertEquals(ALICE_CHOICE, aliceRecipient.preference());
        var bob = recipient(resolved, "bob");
        assertEquals("group:engineering", bob.via());
        assertEquals(List.of("bob@example.test"), bob.addresses().mail());
        assertEquals(List.of(), bob.addresses().im());
        assertNull(bob.preference());

        assertEquals(List.of(new GroupChannel("all-staff", "mail", null, "staff@example.test"),
                new GroupChannel("all-staff", "im", "chat", "#all-staff")), resolved.channels());
        // Over the member limit the whole group is refused, never cut short.
        assertEquals(List.of(new Refusal("big-team", Refusal.TOO_MANY_MEMBERS)), resolved.refused());

        // alice's own token cannot resolve, even for herself.
        assertEquals("403", users.resolve(probe, alice).getHeader(USER_STATUS));
    }

    private static Recipient recipient(ResolveReply reply, String subject) {
        return reply.recipients().stream().filter(recipient -> recipient.subject().equals(subject)).findFirst()
                .orElseThrow();
    }

    private static String token(Iam iam, String scope) throws Exception {
        var reply = iam.call("default", "token", Iam.basic("chthonios", "chthonios"),
                Map.of("grant_type", "client_credentials", "resource", USER, "scope", scope));
        assertEquals(200, reply.status(), scope);
        return reply.body().get("access_token").stringValue();
    }

    /** Realm grants for both runs: DG-Super administers IAM and links; everyone has user:self. */
    private static List<String> grants() {
        String grants = "chthonios.service.iam.realms.default.grants";
        return List.of(grants + "[0].group=DG-Super", grants + "[0].audience=" + IAM, grants + "[0].scopes=iam:admin",
                grants + "[1].group=DG-Super", grants + "[1].audience=" + USER,
                grants + "[1].scopes=user:links:admin",
                grants + "[2].group=system:authenticated", grants + "[2].audience=" + USER,
                grants + "[2].scopes=user:self");
    }

    /** The chat link instance in the default realm, and a member limit that big-team exceeds and engineering does not. */
    private static Map<String, String> userSettings() {
        var settings = new LinkedHashMap<String, String>();
        settings.put("spring.main.sources", ChatLinks.class.getName());
        settings.put("chthonios.service.user.links.chat.type", ChatLinks.TYPE);
        settings.put("chthonios.service.user.realms.default.links", "chat");
        settings.put("chthonios.service.user.resolve.member-limit", "2");
        return settings;
    }

    /** The bundle as shipped with the standalone profile, plus the realm's grants and the chat instance. */
    private ConfigurableApplicationContext bundle(Path home) throws IOException {
        var ldif = Files.createDirectories(home.resolve("data/ldif/1")).resolve("chthonios.ldif");
        Files.writeString(ldif, LDIF);
        int port = TestSocketUtils.findAvailableTcpPort();
        var args = new ArrayList<>(List.of("--spring.profiles.active=standalone", "--server.address=127.0.0.1",
                "--server.port=" + port, "--management.server.port=0", "--chthonios.base-url=http://localhost:" + port,
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(), "--chthonios.home=" + home,
                "--chthonios.passphrase=test-only", "--camel.main.run-controller=false", "--logging.level.root=WARN"));
        grants().forEach(grant -> args.add("--" + grant));
        userSettings().forEach((key, value) -> args.add("--" + key + "=" + value));
        return new SpringApplication(Application.class).run(args.toArray(String[]::new));
    }

    /**
     * A link type standing in for the chat providers of later plans: it links by administrator only, gives a linked
     * account the address {@code @<id>}, and posts to channels named {@code #<name>}. It never calls out.
     */
    public static final class ChatLinks implements LinkProviderFactory {
        static final String TYPE = "chat";

        @Override public String type() { return TYPE; }

        @Override public LinkProvider create(SourceConfiguration config) {
            String name = config.name();
            return new LinkProvider() {
                @Override public String name() { return name; }

                @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN); }

                @Override public JsonNode summary(String externalId) {
                    return JsonMapper.shared().createObjectNode().put("kind", "chat account");
                }

                @Override public Optional<DeliveryAddress> address(String externalId) {
                    return Optional.of(new DeliveryAddress("im", name, "@" + externalId));
                }

                @Override public Optional<DeliveryAddress> channel(String target) {
                    return target.matches("#[a-z0-9-]{1,80}") ? Optional.of(new DeliveryAddress("im", name, target))
                            : Optional.empty();
                }
            };
        }
    }

    /** IAM, the cache service and the embedded directory in this JVM, reached by api-user over JMS. */
    private static final class Platform implements AutoCloseable {
        final ConfigurableApplicationContext context;
        final int port = TestSocketUtils.findAvailableTcpPort();
        final int ldap = TestSocketUtils.findAvailableTcpPort();

        Platform(Path home, String broker) throws IOException {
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
            for (String grant : grants()) {
                env.setProperty(grant.substring(0, grant.indexOf('=')), grant.substring(grant.indexOf('=') + 1));
            }
            String directory = "chthonios.service.iam.realms.default.clients[0].";
            env.setProperty(directory + "id", "user-directory");
            env.setProperty(directory + "secret", PasswordHashes.hash("directory-only"));
            env.setProperty(directory + "audiences", IAM);
            env.setProperty(directory + "scopes", "iam:directory");
            String notifier = "chthonios.service.iam.realms.default.clients[1].";
            env.setProperty(notifier + "id", "notifier");
            env.setProperty(notifier + "secret", PasswordHashes.hash("notifier-only"));
            env.setProperty(notifier + "audiences", USER);
            env.setProperty(notifier + "scopes", "user:resolve");
            env.setProperty("camel.component.master.enabled", "false");
            env.setProperty("chthonios.camel.master.enabled", "false");
            env.setProperty("chthonios.service.cache.namespace.recycle.quartz.uri", "quartz:private?cron=");
            cacheSettings().forEach(env::setProperty);
            context = new SpringApplicationBuilder(org.chthonios.iam.Application.class,
                    org.chthonios.cache.Application.class).environment(env)
                    .initializers(applicationContext -> applicationContext.addBeanFactoryPostProcessor(factory -> {
                        var registry = (BeanDefinitionRegistry) factory;
                        if (registry.containsBeanDefinition("zooKeeperClusterService")) {
                            registry.removeBeanDefinition("zooKeeperClusterService");
                        }
                        registry.removeBeanDefinition(CACHE_HZ_REMOTE_INSTANCE);
                        var local = new RootBeanDefinition(HazelcastInstance.class,
                                () -> LoopbackHazelcast.newInstance("user-resolve"));
                        local.setDestroyMethodName("shutdown");
                        registry.registerBeanDefinition(CACHE_HZ_REMOTE_INSTANCE, local);
                    }))
                    .run("--spring.config.location=classpath:/application-in-memory.properties,"
                                    + "classpath:/application-amq.properties",
                            "--spring.profiles.active=amq", "--spring.ldap.embedded.port=" + ldap,
                            "--spring.ldap.embedded.ldif=file:" + ldif,
                            "--spring.autoconfigure.exclude=org.springframework.boot.ldap.autoconfigure.LdapAutoConfiguration");
        }

        @Override public void close() {
            context.close();
        }
    }

    /** api-user in its own JVM with only its own modules and the chat fixture, an empty working directory and no
     * environment. */
    private static final class UserProcess implements AutoCloseable {
        final Process process;

        UserProcess(Path home, Platform platform, String broker) throws Exception {
            var directory = Files.createDirectories(home);
            var config = common(home, TestSocketUtils.findAvailableTcpPort(), "user");
            config.setProperty("spring.profiles.active", "amq");
            config.setProperty("spring.artemis.mode", "native");
            config.setProperty("spring.artemis.broker-url", broker);
            config.setProperty("spring.autoconfigure.exclude",
                    "org.springframework.boot.ldap.autoconfigure.LdapAutoConfiguration");
            config.setProperty("chthonios.service.iam.base-url", "http://127.0.0.1:" + platform.port + "/iam");
            config.setProperty("chthonios.adapter.ldap.urls", "ldap://127.0.0.1:" + platform.ldap);
            config.setProperty("chthonios.adapter.ldap.username", LDAP_ADMIN);
            config.setProperty("chthonios.adapter.ldap.password", "ldap");
            config.setProperty("chthonios.adapter.ldap.active-directory", "false");
            config.setProperty("chthonios.adapter.ldap.user.searchbase", PEOPLE);
            config.setProperty("chthonios.adapter.ldap.user.searchfield", "uid");
            String user = "chthonios.service.user.";
            config.setProperty(user + "realms.default.directory", "iam,ldap");
            config.setProperty(user + "directory.ldap.anchor-field", "entryUUID");
            config.setProperty(user + "directory.iam.client-id", "user-directory");
            config.setProperty(user + "directory.iam.client-secret", "directory-only");
            config.setProperty(user + "directory-retry", "PT1S");
            userSettings().forEach(config::setProperty);
            cacheSettings().forEach(config::setProperty);
            try (var stream = Files.newOutputStream(directory.resolve("fixture.properties"))) {
                config.store(stream, null);
            }
            var log = directory.resolve("startup.log");
            var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Duser.home=" + directory, "-Xmx256m", "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1",
                    "-cp", classpath(), "org.chthonios.user.Application",
                    // The packaged jar leaves this file out, so name it: the service then starts the same from either.
                    "--spring.config.additional-location=file:" + ROOT.resolve(
                            "api-user/src/main/resources/application.properties") + ",file:./fixture.properties",
                    "--logging.level.org.chthonios.user.Application=INFO")
                    .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
            builder.environment().clear();
            process = builder.start();
            long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
            while (!Files.readString(log).contains("Started Application in ")) {
                if (!process.isAlive() || System.nanoTime() >= deadline
                        || Files.readString(log).contains("Application run failed")) {
                    close();
                    throw new IOException("api-user failed to start:\n" + Files.readString(log));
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
                else if (path.equals(FIXTURES)) own.add(item);
                else if (USER_MODULES.contains(ROOT.relativize(path).getName(0).toString())) {
                    if (path.startsWith(ROOT.resolve("api-user"))) own.addFirst(item);
                    else own.add(item);
                }
            }
            assertTrue(own.contains(FIXTURES.toString()), "the chat link fixture is on api-user's class path");
            return String.join(File.pathSeparator, Stream.concat(own.stream(), dependencies.stream()).toList());
        }

        @Override public void close() throws InterruptedException {
            process.destroy();
            if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
        }
    }

    private static Map<String, String> cacheSettings() {
        return Map.of("chthonios.service.user.cache.secret", "composition-only",
                "chthonios.service.user.cache.salt", "composition-salt",
                "chthonios.service.user.cache.iterations", "1");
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
