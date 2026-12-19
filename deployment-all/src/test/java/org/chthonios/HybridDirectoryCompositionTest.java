package org.chthonios;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.hazelcast.core.HazelcastInstance;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.chthonios.cache.conf.LoopbackHazelcast;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.UserCard;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Notifications;
import org.chthonios.core.sdk.Users;
import org.chthonios.iam.realm.user.ExternalIdentities;
import org.chthonios.iam.realm.user.PasswordHashes;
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
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.NOTIFY_STATUS;
import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A hybrid realm that reads {@code iam}, {@code ldap} and {@code graph}, with Slack and Jira links: first the bundle,
 * then api-user in its own process over JMS. One loopback server stands in for Microsoft Graph, Slack and Jira.
 */
@Tag("system")
class HybridDirectoryCompositionTest {
    private static final String IAM = "https://service-iam-v1.dev.chthonios.org";
    private static final String USER = "https://service-user-v1.dev.chthonios.org";
    private static final String MESSAGE = "https://service-message-v1.dev.chthonios.org";
    private static final String PEOPLE = "ou=people,dc=dev,dc=chthonios,dc=org";
    private static final String REALM = "chthonios.service.iam.realms.default.";
    private static final String CLIENTS = REALM + "clients";
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    // The api-user process gets only its own modules and their reactor dependencies.
    private static final Set<String> USER_MODULES = Set.of("api-user", "spi-user", "spi-user-directory-ldap",
            "spi-user-directory-iam", "spi-user-directory-graph", "spi-user-link-slack", "spi-user-link-jira",
            "api-cache", "api-encryption", "core", "core-api");
    private static final String TYPE = "deploy/failed";
    private static final String TEXT = "Deploy 412 of checkout failed";
    private static final String TENANT = "11111111-2222-4333-8444-555555555555";
    private static final String ISSUER = "https://login.microsoftonline.com/" + TENANT + "/v2.0";
    private static final String ALICE = "0f8fad5b-d9cb-469f-a165-000000000001";
    private static final String CLOUD = "0f8fad5b-d9cb-469f-a165-000000000002";
    private static final String TEAM = "0f8fad5b-d9cb-469f-a165-000000000101";
    private static final String SLACK = "U123ABC";
    private static final String JIRA = "557058:f5b131bc-0001-4a2b-9c3d-1234567890ab";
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
            title: Engineering Lead
            mail: alice@example.test
            """.formatted(PEOPLE);

    @TempDir Path home;

    private static String shipped() {
        try (var ldif = HybridDirectoryCompositionTest.class.getResourceAsStream("/ldap/chthonios.ldif")) {
            return new String(Objects.requireNonNull(ldif, "shipped LDIF").readAllBytes(), UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void hybridRealm() throws Exception {
        var vendors = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
        vendors.start();
        try {
            stub(vendors);
            try (var bundle = bundle(home.resolve("bundle"), vendors)) {
                explore(bundle, signIn(bundle), vendors);
            }

            vendors.resetRequests();
            String broker = "tcp://127.0.0.1:" + TestSocketUtils.findAvailableTcpPort();
            var jms = home.resolve("jms");
            var server = new EmbeddedActiveMQ().setConfiguration(new ConfigurationImpl().setPersistenceEnabled(false)
                    .setBindingsDirectory(jms.resolve("bindings").toString())
                    .setJournalDirectory(jms.resolve("journal").toString())
                    .setPagingDirectory(jms.resolve("paging").toString())
                    .setLargeMessagesDirectory(jms.resolve("large").toString())
                    .setSecurityEnabled(false).setJMXManagementEnabled(false)
                    .addAcceptorConfiguration("local", broker));
            server.start();
            try (var platform = new Platform(home.resolve("platform"), broker, vendors)) {
                var cloud = signIn(platform.context);
                try (var user = new UserProcess(home.resolve("user"), platform, broker)) {
                    explore(platform.context, cloud, vendors);
                    assertTrue(user.process.isAlive());
                }
            } finally {
                server.stop();
            }
        } finally {
            vendors.stop();
        }
    }

    /**
     * Records what IAM records when both people sign in through Entra. Alice is synchronised from the directory and
     * may sign in this way too, which gives her a second subject that must not show up beside her own.
     *
     * @return the subject IAM gave the cloud-only person
     */
    private static String signIn(ConfigurableApplicationContext context) {
        var identities = context.getBean(ExternalIdentities.class);
        identities.resolve("default", URI.create(ISSUER), "pairwise-alice", claims(ALICE));
        return identities.resolve("default", URI.create(ISSUER), "pairwise-cloud", claims(CLOUD)).subject();
    }

    private static Map<String, Object> claims(String oid) {
        return Map.of("tid", TENANT, "oid", oid, "groups", List.of());
    }

    private static void explore(ConfigurableApplicationContext context, String cloud, WireMockServer vendors)
            throws Exception {
        var iam = context.getBean(Iam.class);
        var users = context.getBean(Users.class);
        var admin = person(iam, "user:directory user:profile user:links:admin");
        var resolver = client(iam, "resolver", "resolver-only", "user:resolve");

        var cards = awaitDirectory(users, admin, cloud);
        var alice = cards.stream().filter(card -> String.valueOf(card.displayName()).startsWith("Alice")).toList();
        assertEquals(1, alice.size());
        assertEquals("alice", alice.getFirst().subject());
        assertEquals("Alice Anderson", alice.getFirst().displayName());
        assertEquals("Engineering Lead", alice.getFirst().title());
        var guest = cards.stream().filter(card -> card.subject().equals(cloud)).findFirst().orElseThrow();
        assertEquals("Cloud One", guest.displayName());
        assertEquals("cloud1@example.test", guest.email());
        assertEquals(List.of("Platform Team"), users.profile(cloud, admin).getBody().groups());

        // Slack finds alice by email, which is only a suggestion to administrators and never an address.
        var before = users.profile("alice", admin).getBody();
        assertEquals(List.of(), before.links());
        assertEquals(1, before.unverified().size());
        assertEquals(SLACK, before.unverified().getFirst().externalId());
        assertEquals(List.of(), im(users, resolver));

        assertEquals("verified", users.assertLink("alice", "slack", SLACK, admin).getBody().status());
        assertEquals("verified", users.assertLink("alice", "jira", JIRA, admin).getBody().status());
        assertEquals(List.of("engineering:" + SLACK), im(users, resolver));
        var after = users.profile("alice", admin).getBody();
        assertEquals(List.of(), after.unverified());
        assertEquals(JSON.readTree("{\"displayName\":\"Alice in Jira\",\"active\":false}"), link(after.links(), "jira").summary());
        assertEquals("ali", link(after.links(), "slack").summary().get("displayName").stringValue());

        var reply = context.getBean(Notifications.class).notify(new NotifyRequest(TYPE, "critical",
                new NotifyContent(TEXT, Map.of()), List.of("alice"), List.of()), person(iam, "user:notify"));
        assertEquals("200", reply.getHeader(NOTIFY_STATUS));
        var recipient = reply.getBody().recipients().getFirst();
        assertEquals("alice", recipient.subject());
        assertEquals(List.of("im:engineering:accepted"), recipient.deliveries().stream()
                .map(line -> line.transport() + ":" + line.provider() + ":" + line.status()).toList());
        vendors.verify(1, postRequestedFor(urlPathEqualTo("/api/chat.postMessage"))
                .withRequestBody(matchingJsonPath("$.channel", equalTo(SLACK)))
                .withRequestBody(matchingJsonPath("$.text", equalTo(TEXT))));
    }

    private static List<UserCard> awaitDirectory(Users users, Map<String, String> reader, String cloud)
            throws Exception {
        for (long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos(); System.nanoTime() < deadline; ) {
            var page = users.search(null, null, null, null, reader).getBody();
            if (page != null && page.cards().stream().anyMatch(card -> card.subject().equals(cloud))) {
                return page.cards();
            }
            Thread.sleep(250);
        }
        return fail("The directory never listed the cloud-only person");
    }

    private static List<String> im(Users users, Map<String, String> resolver) throws Exception {
        var reply = users.resolve(new ResolveRequest(List.of("alice"), List.of(), null), resolver).getBody();
        assertEquals(1, reply.recipients().size());
        assertTrue(reply.recipients().getFirst().imComplete());
        return reply.recipients().getFirst().addresses().im().stream()
                .map(address -> address.provider() + ":" + address.target()).toList();
    }

    private static LinkView link(List<LinkView> links, String instance) {
        return links.stream().filter(link -> link.instance().equals(instance)).findFirst().orElseThrow();
    }

    private static Map<String, String> person(Iam iam, String scope) throws Exception {
        return client(iam, "chthonios", "chthonios", scope);
    }

    private static Map<String, String> client(Iam iam, String id, String secret, String scope) throws Exception {
        var reply = iam.call("default", "token", Iam.basic(id, secret),
                Map.of("grant_type", "client_credentials", "resource", USER, "scope", scope));
        assertEquals(200, reply.status(), id + " " + scope);
        return Map.of("Authorization", Iam.bearer(reply.body().get("access_token").stringValue()));
    }

    private static void stub(WireMockServer vendors) {
        var graph = equalTo("Bearer graph-token");
        vendors.stubFor(get(urlPathEqualTo("/v1.0/users")).withHeader("Authorization", graph).willReturn(okJson("""
                {"value":[
                 {"id":"%s","displayName":"Alice From Graph","accountEnabled":true,"onPremisesSyncEnabled":true},
                 {"id":"%s","displayName":"Cloud One","accountEnabled":true,"onPremisesSyncEnabled":null,
                  "mail":"cloud1@example.test","businessPhones":[]}]}""".formatted(ALICE, CLOUD))));
        vendors.stubFor(get(urlPathEqualTo("/v1.0/groups")).withHeader("Authorization", graph).willReturn(okJson(
                "{\"value\":[{\"id\":\"" + TEAM + "\",\"displayName\":\"Platform Team\"}]}")));
        vendors.stubFor(get(urlPathEqualTo("/v1.0/groups/" + TEAM + "/transitiveMembers/microsoft.graph.user"))
                .withHeader("Authorization", graph)
                .willReturn(okJson("{\"value\":[{\"id\":\"" + CLOUD + "\"}]}")));
        var slack = equalTo("Bearer slack-token");
        var found = okJson("{\"ok\":true,\"user\":{\"id\":\"" + SLACK + "\",\"name\":\"alice\",\"deleted\":false,"
                + "\"profile\":{\"display_name\":\"ali\"}}}");
        vendors.stubFor(get(urlPathEqualTo("/api/users.info")).withQueryParam("user", equalTo(SLACK))
                .withHeader("Authorization", slack).willReturn(found));
        vendors.stubFor(get(urlPathEqualTo("/api/users.lookupByEmail"))
                .withQueryParam("email", equalTo("alice@example.test")).withHeader("Authorization", slack)
                .willReturn(found));
        vendors.stubFor(post("/api/chat.postMessage").withHeader("Authorization", slack)
                .willReturn(okJson("{\"ok\":true,\"ts\":\"1700000000.000042\"}")));
        vendors.stubFor(get(urlPathEqualTo("/rest/api/3/user")).withQueryParam("accountId", equalTo(JIRA))
                .withHeader("Authorization", equalTo("Basic jira-token")).willReturn(okJson(
                        "{\"accountId\":\"" + JIRA + "\",\"active\":false,\"displayName\":\"Alice in Jira\"}")));
    }

    /** What IAM, the gateways and the HTTP adapters need in both runs. The clients are numbered from {@code first}. */
    private static Map<String, String> platformSettings(int first, WireMockServer vendors) {
        var settings = new LinkedHashMap<String, String>();
        settings.put(REALM + "grants[0].group", "DG-Super");
        settings.put(REALM + "grants[0].audience", USER);
        settings.put(REALM + "grants[0].scopes", "user:notify,user:directory,user:profile,user:links:admin");
        iamClient(settings, first, "user-graph", "graph-only", IAM, "iam:identities,iam:directory");
        iamClient(settings, first + 1, "resolver", "resolver-only", USER, "user:resolve");
        String entra = REALM + "providers.entra.";
        settings.put(entra + "issuer-uri", ISSUER);
        settings.put(entra + "client-id", "iam");
        settings.put(entra + "groups-from", "claim");
        settings.put(entra + "admission.allow-all", "true");
        String slack = "chthonios.service.message.transports.im.providers.engineering.";
        settings.put(slack + "type", "slack");
        settings.put(slack + "adapter", "slack");
        String type = "chthonios.service.notify.realms.default.types[" + TYPE + "].";
        settings.put(type + "defaults.critical", "im");
        settings.put(type + "floors.critical", "im");
        adapter(settings, "entra-graph", vendors, "/v1.0", "Bearer graph-token");
        adapter(settings, "slack", vendors, "/api", "Bearer slack-token");
        adapter(settings, "jira", vendors, "/rest/api/3", "Basic jira-token");
        return settings;
    }

    private static void iamClient(Map<String, String> settings, int index, String id, String secret, String audience,
                                  String scopes) {
        String client = CLIENTS + "[" + index + "].";
        settings.put(client + "id", id);
        settings.put(client + "secret", PasswordHashes.hash(secret));
        settings.put(client + "audiences", audience);
        settings.put(client + "scopes", scopes);
    }

    private static void adapter(Map<String, String> settings, String name, WireMockServer vendors, String path,
                                String authorization) {
        String adapter = "chthonios.adapter.http.adapters." + name + ".";
        settings.put(adapter + "base-url", vendors.baseUrl());
        settings.put(adapter + "base-path", path);
        settings.put(adapter + "headers.Authorization", authorization);
    }

    /** The hybrid realm's own settings for api-user. */
    private static Map<String, String> userSettings() {
        var settings = new LinkedHashMap<String, String>();
        String user = "chthonios.service.user.";
        settings.put(user + "realms.default.directory", "iam,ldap,graph");
        settings.put(user + "realms.default.links", "slack,jira");
        settings.put(user + "directory.graph.adapter", "entra-graph");
        settings.put(user + "directory.graph.tenant-id", TENANT);
        settings.put(user + "directory.graph.iam-provider", "entra");
        settings.put(user + "directory.graph.client-id", "user-graph");
        settings.put(user + "directory.graph.client-secret", "graph-only");
        settings.put(user + "links.slack.type", "slack");
        settings.put(user + "links.slack.adapter", "slack");
        settings.put(user + "links.slack.message-provider", "engineering");
        settings.put(user + "links.jira.type", "jira");
        settings.put(user + "links.jira.adapter", "jira");
        // A short lifetime makes a scan due soon after the first sign-ins.
        settings.put(user + "cache.ttl", "PT4S");
        settings.put(user + "directory-retry", "PT0.5S");
        return settings;
    }

    /**
     * The bundle as shipped with the standalone profile, plus the hybrid realm. A Spring list is replaced whole, so
     * the realm's clients are the profile's own plus the test's.
     */
    private static ConfigurableApplicationContext bundle(Path home, WireMockServer vendors) throws IOException {
        var ldif = Files.createDirectories(home.resolve("data/ldif/1")).resolve("chthonios.ldif");
        Files.writeString(ldif, LDIF);
        var settings = new LinkedHashMap<String, String>();
        var profile = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-standalone.properties"));
        int shipped = 0;
        for (String key : profile.stringPropertyNames()) {
            if (!key.startsWith(CLIENTS + "[")) continue;
            settings.put(key, profile.getProperty(key));
            shipped = Math.max(shipped, Integer.parseInt(key.substring(CLIENTS.length() + 1, key.indexOf(']'))) + 1);
        }
        settings.putAll(platformSettings(shipped, vendors));
        settings.putAll(userSettings());
        var args = new ArrayList<>(List.of("--spring.profiles.active=standalone", "--server.address=127.0.0.1",
                "--server.port=" + TestSocketUtils.findAvailableTcpPort(), "--management.server.port=0",
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(), "--chthonios.home=" + home,
                "--chthonios.passphrase=test-only", "--camel.main.run-controller=false", "--logging.level.root=WARN"));
        settings.forEach((key, value) -> args.add("--" + key + "=" + value));
        return new SpringApplication(Application.class).run(args.toArray(String[]::new));
    }

    /** Everything but api-user in this JVM, over JMS. */
    private static final class Platform implements AutoCloseable {
        final ConfigurableApplicationContext context;
        final int port = TestSocketUtils.findAvailableTcpPort();
        final int ldap = TestSocketUtils.findAvailableTcpPort();

        Platform(Path home, String broker, WireMockServer vendors) throws IOException {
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
            env.setProperty("spring.datasource.notify.jdbc-url", "jdbc:h2:mem:notify-" + UUID.randomUUID());
            env.setProperty("spring.datasource.notify.username", "sa");
            env.setProperty("spring.datasource.notify.password", "");
            var settings = platformSettings(0, vendors);
            iamClient(settings, 2, "user-directory", "directory-only", IAM, "iam:directory");
            iamClient(settings, 3, "sender", "sender-only", MESSAGE, "message:send");
            settings.forEach(env::setProperty);
            String notify = "chthonios.service.notify.clients.";
            env.setProperty(notify + "user.id", "resolver");
            env.setProperty(notify + "user.secret", "resolver-only");
            env.setProperty(notify + "message.id", "sender");
            env.setProperty(notify + "message.secret", "sender-only");
            env.setProperty("camel.component.master.enabled", "false");
            env.setProperty("chthonios.camel.master.enabled", "false");
            env.setProperty("chthonios.service.cache.namespace.recycle.quartz.uri", "quartz:private?cron=");
            context = new SpringApplicationBuilder(org.chthonios.iam.Application.class,
                    org.chthonios.cache.Application.class, org.chthonios.message.Application.class,
                    org.chthonios.notify.Application.class, org.chthonios.http.Application.class).environment(env)
                    .initializers(applicationContext -> applicationContext.addBeanFactoryPostProcessor(factory -> {
                        var registry = (BeanDefinitionRegistry) factory;
                        if (registry.containsBeanDefinition("zooKeeperClusterService")) {
                            registry.removeBeanDefinition("zooKeeperClusterService");
                        }
                        registry.removeBeanDefinition(CACHE_HZ_REMOTE_INSTANCE);
                        var local = new RootBeanDefinition(HazelcastInstance.class,
                                () -> LoopbackHazelcast.newInstance("hybrid-composition"));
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
            config.setProperty("chthonios.adapter.ldap.username", "cn=admin,dc=dev,dc=chthonios,dc=org");
            config.setProperty("chthonios.adapter.ldap.password", "ldap");
            config.setProperty("chthonios.adapter.ldap.active-directory", "false");
            config.setProperty("chthonios.adapter.ldap.user.searchbase", PEOPLE);
            config.setProperty("chthonios.adapter.ldap.user.searchfield", "uid");
            // No group base, as in the Compose profiles: the source looks where IAM does by default.
            String user = "chthonios.service.user.";
            config.setProperty(user + "directory.ldap.anchor-field", "entryUUID");
            config.setProperty(user + "directory.iam.client-id", "user-directory");
            config.setProperty(user + "directory.iam.client-secret", "directory-only");
            config.setProperty(user + "cache.secret", "composition-only");
            config.setProperty(user + "cache.salt", "composition-salt");
            config.setProperty(user + "cache.iterations", "1");
            userSettings().forEach(config::setProperty);
            config.setProperty("spring.datasource.user.jdbc-url", "jdbc:h2:mem:user-" + UUID.randomUUID());
            config.setProperty("spring.datasource.user.username", "sa");
            config.setProperty("spring.datasource.user.password", "");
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
