package org.chthonios;

import com.hazelcast.core.HazelcastInstance;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.chthonios.cache.conf.LoopbackHazelcast;
import org.chthonios.cache.sdk.Cache;
import org.chthonios.core.model.user.DirectoryPage;
import org.chthonios.core.model.user.OrgNode;
import org.chthonios.core.model.user.UserCard;
import org.chthonios.core.model.user.UserProfile;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Users;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.spi.SourcePrincipal;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.core.type.TypeReference;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.junit.jupiter.api.Assertions.*;

/** The user directory over the embedded directory and IAM, in the bundle and as separate processes over JMS. */
@Tag("system")
class UserDirectoryCompositionTest {
    private static final String IAM = "https://service-iam-v1.dev.chthonios.org";
    private static final String USER = "https://service-user-v1.dev.chthonios.org";
    private static final String PEOPLE = "ou=people,dc=dev,dc=chthonios,dc=org";
    private static final String GROUPS = "ou=groups,dc=dev,dc=chthonios,dc=org";
    private static final String LDAP_ADMIN = "cn=admin,dc=dev,dc=chthonios,dc=org";
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    // The api-user process gets only its own modules and their reactor dependencies.
    private static final Set<String> USER_MODULES = Set.of("api-user", "spi-user", "spi-user-directory-ldap",
            "spi-user-directory-iam", "api-cache", "api-encryption", "core", "core-api");
    // The shipped development directory, with DG-Super as a groupOfUniqueNames, and people of the test's own.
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
            title: Engineering Lead
            l: Melbourne
            telephoneNumber: +61 3 5550 0001
            manager: uid=chthonios,%1$s

            dn: uid=bob,%1$s
            objectclass: top
            objectclass: person
            objectclass: organizationalPerson
            objectclass: inetOrgPerson
            cn: Bob Brown
            sn: Brown
            uid: bob
            displayName: Bob Brown
            manager: uid=alice,%1$s

            dn: cn=engineering,%2$s
            objectclass: top
            objectclass: groupOfNames
            cn: engineering
            member: uid=alice,%1$s
            member: uid=bob,%1$s

            dn: uid=carol,%1$s
            objectclass: top
            objectclass: person
            objectclass: organizationalPerson
            objectclass: inetOrgPerson
            cn: Carol Directory
            sn: Directory
            uid: carol
            displayName: Carol Directory
            """.formatted(PEOPLE, GROUPS);

    @TempDir Path home;

    private static String shipped() {
        try (var ldif = UserDirectoryCompositionTest.class.getResourceAsStream("/ldap/chthonios.ldif")) {
            return new String(Objects.requireNonNull(ldif, "shipped LDIF").readAllBytes(), StandardCharsets.UTF_8)
                    .stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void standaloneDirectoryAndProfile() throws Exception {
        List<UserCard> search;
        try (var bundle = bundle(home.resolve("bundle"))) {
            addDatabaseUser(bundle.getBean(Iam.class));
            var page = explore(bundle);
            search = page.cards();
            assertTrue(subjects(search).containsAll(List.of("alice", "dbuser")));
            // Reads never refresh a realm that has a snapshot, so a newer one comes from the scheduled refresh.
            var users = bundle.getBean(Users.class);
            var headers = reader(bundle.getBean(Iam.class));
            DirectoryPage later = page;
            for (long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                 !later.snapshotAt().isAfter(page.snapshotAt()) && System.nanoTime() < deadline; ) {
                Thread.sleep(200);
                later = users.search(null, null, null, null, headers).getBody();
            }
            assertTrue(later.snapshotAt().isAfter(page.snapshotAt()), "No scheduled refresh");
            assertFalse(later.stale());
            assertEquals(search, later.cards());
        }

        List<UserCard> separateProcessSearch;
        String broker = "tcp://127.0.0.1:" + TestSocketUtils.findAvailableTcpPort();
        var jms = home.resolve("jms");
        var server = new EmbeddedActiveMQ().setConfiguration(new ConfigurationImpl().setPersistenceEnabled(false)
                .setBindingsDirectory(jms.resolve("bindings").toString())
                .setJournalDirectory(jms.resolve("journal").toString())
                .setPagingDirectory(jms.resolve("paging").toString())
                .setLargeMessagesDirectory(jms.resolve("large").toString())
                .setSecurityEnabled(false).setJMXManagementEnabled(false).addAcceptorConfiguration("local", broker));
        server.start();
        try (var platform = new Platform(home.resolve("platform"), broker)) {
            // Before api-user starts, so that its first snapshot already has the user.
            addDatabaseUser(platform.context.getBean(Iam.class));
            try (var user = new UserProcess(home.resolve("user"), platform, broker)) {
                separateProcessSearch = explore(platform.context).cards();
                assertTrue(user.process.isAlive());
            }
        } finally {
            server.stop();
        }
        assertEquals(search, separateProcessSearch);
    }

    /** Adds users to IAM's database through the administration API, one of them named as a directory user. */
    private static void addDatabaseUser(Iam iam) throws Exception {
        var admin = token(iam, IAM, "iam:admin");
        var created = iam.call("default", "admin.users.put", Iam.bearer(admin), Map.of("username", "dbuser",
                "password", "db-only", "displayName", "Dee Bee", "email", "dbuser@example.test"));
        assertEquals(201, created.status());
        var shadowing = iam.call("default", "admin.users.put", Iam.bearer(admin), Map.of("username", "carol",
                "password", "carol-db", "displayName", "Carol Database"));
        assertEquals(201, shadowing.status());
    }

    /** Searches, walks the tree and reads profiles for a directory person and an IAM database person. */
    private static DirectoryPage explore(ConfigurableApplicationContext context) throws Exception {
        var iam = context.getBean(Iam.class);
        var users = context.getBean(Users.class);
        var headers = reader(iam);
        DirectoryPage search = null;
        for (long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos(); System.nanoTime() < deadline; ) {
            search = users.search(null, null, null, null, headers).getBody();
            if (search != null && subjects(search.cards()).contains("dbuser")) break;
            Thread.sleep(250);
        }
        assertNotNull(search, "The directory never loaded");
        assertTrue(subjects(search.cards()).containsAll(List.of("alice", "dbuser")));
        assertEquals(List.of("alice", "dbuser"),
                subjects(users.search("example.test", null, null, null, headers).getBody().cards()));
        var alice = card(search.cards(), "alice");
        assertEquals("Alice Anderson", alice.displayName());
        assertEquals("chthonios", alice.manager());
        assertEquals("Dee Bee", card(search.cards(), "dbuser").displayName());

        var tree = users.tree(null, headers).getBody();
        var top = node(tree, "chthonios").orElseThrow();
        var lead = node(top, "alice").orElseThrow();
        assertEquals(List.of("bob"), lead.reports().stream().map(report -> report.card().subject()).toList());
        assertTrue(tree.reports().stream().anyMatch(root -> root.card().subject().equals("dbuser")));

        for (String subject : List.of("alice", "dbuser")) {
            UserProfile profile = users.profile(subject, headers).getBody();
            assertNotNull(profile, subject);
            assertEquals(subject, profile.subject());
            assertEquals("person", profile.kind());
            assertEquals(subject, profile.card().subject());
            assertEquals("ok", status(profile, "directory"));
        }
        assertEquals(List.of("engineering"), users.profile("alice", headers).getBody().groups());
        assertEquals(List.of("DG-Super"), users.profile("chthonios", headers).getBody().groups());

        // IAM signs carol in from its database ahead of the directory, so her own card is the database one.
        var carol = Map.of("Authorization", Iam.bearer(iam.call("default", "token", Iam.basic("carol", "carol-db"),
                Map.of("grant_type", "client_credentials", "resource", USER, "scope", "user:self")).body()
                .get("access_token").stringValue()));
        UserProfile me = users.me(carol).getBody();
        assertNotNull(me);
        assertEquals("Carol Database", me.card().displayName());
        assertEquals("Carol Database", card(search.cards(), "carol").displayName());

        // The snapshot is shared through the cache service, encrypted with the configured settings.
        Environment environment = context.getEnvironment();
        DirectorySnapshot shared = context.getBean(Cache.class).get("user-directory",
                environment.getRequiredProperty("chthonios.service.user.cache.secret"),
                environment.getRequiredProperty("chthonios.service.user.cache.salt"),
                environment.getRequiredProperty("chthonios.service.user.cache.iterations"), "default",
                new TypeReference<DirectorySnapshot>() {}).getBody();
        assertNotNull(shared);
        assertTrue(shared.principals().values().stream().map(SourcePrincipal::subject).toList()
                .containsAll(List.of("alice", "bob", "chthonios", "dbuser")));
        return search;
    }

    private static Map<String, String> reader(Iam iam) throws Exception {
        return Map.of("Authorization", Iam.bearer(token(iam, USER, "user:directory user:profile")));
    }

    private static String token(Iam iam, String resource, String scope) throws Exception {
        var reply = iam.call("default", "token", Iam.basic("chthonios", "chthonios"),
                Map.of("grant_type", "client_credentials", "resource", resource, "scope", scope));
        assertEquals(200, reply.status(), scope);
        return reply.body().get("access_token").stringValue();
    }

    private static List<String> subjects(List<UserCard> cards) {
        return cards.stream().map(UserCard::subject).toList();
    }

    private static UserCard card(List<UserCard> cards, String subject) {
        return cards.stream().filter(card -> card.subject().equals(subject)).findFirst().orElseThrow();
    }

    private static Optional<OrgNode> node(OrgNode tree, String subject) {
        return tree.reports().stream().filter(node -> node.card().subject().equals(subject)).findFirst();
    }

    private static String status(UserProfile profile, String section) {
        return profile.sections().stream().filter(result -> result.name().equals(section)).findFirst()
                .orElseThrow().status();
    }

    /** Realm grants for both runs: the directory's DG-Super administers IAM and reads the user directory, and
     * every user reads their own profile. */
    private static List<String> grants() {
        String grants = "chthonios.service.iam.realms.default.grants";
        return List.of(grants + "[0].group=DG-Super", grants + "[0].audience=" + IAM, grants + "[0].scopes=iam:admin",
                grants + "[1].group=DG-Super", grants + "[1].audience=" + USER,
                grants + "[1].scopes=user:directory,user:profile",
                grants + "[2].group=system:authenticated", grants + "[2].audience=" + USER,
                grants + "[2].scopes=user:self");
    }

    /** The bundle as shipped with the standalone profile: embedded directory and IAM, and its own user settings. */
    private static ConfigurableApplicationContext bundle(Path home) throws IOException {
        var ldif = Files.createDirectories(home.resolve("data/ldif/1")).resolve("chthonios.ldif");
        Files.writeString(ldif, LDIF);
        var args = new ArrayList<>(List.of("--spring.profiles.active=standalone", "--server.address=127.0.0.1",
                "--server.port=" + TestSocketUtils.findAvailableTcpPort(), "--management.server.port=0",
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(), "--chthonios.home=" + home,
                "--chthonios.passphrase=test-only", "--camel.main.run-controller=false", "--logging.level.root=WARN",
                // A short lifetime makes the scheduled refresh due within the test.
                "--chthonios.service.user.cache.ttl=PT4S", "--chthonios.service.user.directory-retry=PT0.5S"));
        grants().forEach(grant -> args.add("--" + grant));
        return new SpringApplication(Application.class).run(args.toArray(String[]::new));
    }

    /** IAM, the cache service and the embedded directory in this JVM, reached by the api-user process over JMS. */
    private static final class Platform implements AutoCloseable {
        final ConfigurableApplicationContext context;
        final int port = TestSocketUtils.findAvailableTcpPort();
        final int ldap = TestSocketUtils.findAvailableTcpPort();
        final Path ldif;

        Platform(Path home, String broker) throws IOException {
            ldif = Files.createDirectories(home).resolve("directory.ldif");
            Files.writeString(ldif, LDIF);
            var env = new MockEnvironment();
            common(home, port, "platform").forEach((key, value) -> env.setProperty(key.toString(), value.toString()));
            env.setProperty("spring.artemis.mode", "native");
            env.setProperty("spring.artemis.broker-url", broker);
            env.setProperty("chthonios.service.iam.base-url", "http://127.0.0.1:" + port + "/iam");
            env.setProperty("chthonios.service.iam.keys.passphrase", "test-only");
            env.setProperty("chthonios.adapter.ldap.active-directory", "false");
            for (String service : List.of("cache", "cli", "datastore", "encryption", "iac", "iam", "jwt")) {
                env.setProperty("chthonios.service." + service + ".api.path", service);
            }
            env.setProperty("chthonios.service.iam.db.jdbc-url", "jdbc:h2:mem:" + UUID.randomUUID()
                    + ";INIT=CREATE SCHEMA IF NOT EXISTS iam\\;SET SCHEMA iam");
            for (String grant : grants()) {
                env.setProperty(grant.substring(0, grant.indexOf('=')), grant.substring(grant.indexOf('=') + 1));
            }
            String client = "chthonios.service.iam.realms.default.clients[0].";
            env.setProperty(client + "id", "user-directory");
            env.setProperty(client + "secret", PasswordHashes.hash("directory-only"));
            env.setProperty(client + "audiences", IAM);
            env.setProperty(client + "scopes", "iam:directory");
            // The cache service without ZooKeeper or a Hazelcast cluster.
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
                                () -> LoopbackHazelcast.newInstance("user-directory"));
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

    /** api-user in its own JVM with only its own modules, an empty working directory and no environment. */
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
            // No group base, as in the Compose profiles: the source looks where IAM does by default.
            String user = "chthonios.service.user.";
            config.setProperty(user + "realms.default.directory", "iam,ldap");
            config.setProperty(user + "directory.ldap.anchor-field", "entryUUID");
            config.setProperty(user + "directory.iam.client-id", "user-directory");
            config.setProperty(user + "directory.iam.client-secret", "directory-only");
            config.setProperty(user + "directory-retry", "PT1S");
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
                else if (USER_MODULES.contains(ROOT.relativize(path).getName(0).toString())) {
                    // Its own application.properties comes first.
                    if (path.startsWith(ROOT.resolve("api-user"))) own.addFirst(item);
                    else own.add(item);
                }
            }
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
