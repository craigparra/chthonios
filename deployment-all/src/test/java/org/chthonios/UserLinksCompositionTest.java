package org.chthonios;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.hazelcast.core.HazelcastInstance;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.chthonios.cache.conf.LoopbackHazelcast;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.model.user.UserProfile;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Users;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.ResolvableType;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertyResolver;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Linked accounts composed into the bundle with the embedded directory, IAM and a GitLab stand-in, and with api-user
 * as a separate process over JMS.
 */
@Tag("system")
class UserLinksCompositionTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String IAM = "https://service-iam-v1.dev.chthonios.org";
    private static final String USER = "https://service-user-v1.dev.chthonios.org";
    private static final String PEOPLE = "ou=people,dc=dev,dc=chthonios,dc=org";
    private static final String LDAP_ADMIN = "cn=admin,dc=dev,dc=chthonios,dc=org";
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final Set<String> USER_MODULES = Set.of("api-user", "spi-user", "spi-user-directory-ldap",
            "spi-user-directory-iam", "spi-user-link-gitlab", "api-cache", "api-encryption", "core", "core-api");
    // GitLab's own address as people's browsers and the ID token name it; the adapters reach the stand-in instead.
    private static final String GITLAB = "https://gitlab.example.org";
    private static final String CLIENT = "chthonios-links";
    private static final String CLIENT_BASIC = "Basic " + Base64.getEncoder()
            .encodeToString((CLIENT + ":synthetic-client-secret").getBytes(UTF_8));
    private static final String ADMIN_TOKEN = "synthetic-admin-token";
    private static final String BOB_PASSWORD = "bob-only";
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

            dn: uid=bob,%1$s
            objectclass: top
            objectclass: person
            objectclass: organizationalPerson
            objectclass: inetOrgPerson
            cn: Bob Brown
            sn: Brown
            uid: bob
            displayName: Bob Brown
            userPassword: %2$s
            """.formatted(PEOPLE, BOB_PASSWORD);

    @TempDir Path home;
    private final WireMockServer gitlab = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());

    private static String shipped() {
        try (var ldif = UserLinksCompositionTest.class.getResourceAsStream("/ldap/chthonios.ldif")) {
            return new String(Objects.requireNonNull(ldif, "shipped LDIF").readAllBytes(), UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @AfterEach void stopGitLab() {
        gitlab.stop();
    }

    @Test
    void assertAndConnectInTheBundle() throws Exception {
        gitlab.start();
        stubUser("101", "builder.gl");
        stubUser("202", "bob.gl");

        int port = TestSocketUtils.findAvailableTcpPort();
        try (var bundle = bundle(home.resolve("bundle"), port)) {
            requireTls(bundle.getEnvironment(), bundle.getEnvironment());
            addServiceAccount(bundle.getBean(Iam.class));
            administer(bundle);
            connect(bundle, "http://localhost:" + port);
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
        try (var platform = new Platform(home.resolve("platform"), broker, gitlab.port())) {
            // Before api-user starts, so that its first snapshot already has the account.
            addServiceAccount(platform.context.getBean(Iam.class));
            try (var user = new UserProcess(home.resolve("user"), platform, broker, gitlab.port())) {
                var userEnvironment = new MockEnvironment();
                user.config.forEach((key, value) -> userEnvironment.setProperty(key.toString(), value.toString()));
                requireTls(userEnvironment, platform.context.getEnvironment());
                administer(platform.context);
                assertTrue(user.process.isAlive());
            }
        } finally {
            server.stop();
        }
    }

    /** An administrator links a service account to its owner and to a GitLab account; its profile shows both. */
    private static void administer(ConfigurableApplicationContext context) throws Exception {
        var iam = context.getBean(Iam.class);
        var users = context.getBean(Users.class);
        var reader = Map.of("Authorization", Iam.bearer(token(iam, "user:directory user:profile")));
        var admin = Map.of("Authorization", Iam.bearer(token(iam, "user:links:admin")));
        UserProfile profile = null;
        for (long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos(); System.nanoTime() < deadline; ) {
            try {
                profile = users.profile("builder", reader).getBody();
                if (profile != null && "service".equals(profile.kind())) break;
            } catch (Exception notYet) {
                // The directory has not loaded the account yet.
            }
            Thread.sleep(250);
        }
        assertNotNull(profile, "The directory never loaded the service account");
        assertEquals("service", profile.kind());

        LinkView owner = users.assertLink("builder", "owner", "alice", admin).getBody();
        assertEquals("verified", owner.status());
        assertEquals("admin", owner.method());
        LinkView linked = users.assertLink("builder", "gitlab", "101", admin).getBody();
        assertEquals("verified", linked.status());

        profile = users.profile("builder", reader).getBody();
        assertNotNull(profile);
        assertEquals("Alice Anderson", profile.owner().summary().get("displayName").stringValue());
        assertEquals("alice", profile.owner().summary().get("subject").stringValue());
        var summary = link(profile.links(), "gitlab").summary();
        assertEquals("builder.gl", summary.get("username").stringValue());
        assertFalse(summary.has("id"), "summaries never carry the external ID");
        assertEquals("ok", status(profile, "owner"));
        assertEquals("ok", status(profile, "gitlab"));
    }

    /** bob connects his GitLab account in a browser, signing in to IAM in the bundle first. */
    private void connect(ConfigurableApplicationContext bundle, String origin) throws Exception {
        var browser = new Browser();
        var page = browser.get(origin + "/user/connect/default/gitlab");
        // Follow the gateway, IAM's authorization and sign-in pages, and back, until the browser is sent to GitLab.
        boolean signedIn = false;
        for (int hops = 0; hops < 12 && !(page.status() == 303 && page.location().startsWith(GITLAB)); hops++) {
            if (page.status() / 100 == 3) {
                page = browser.get(URI.create(origin).resolve(page.location()).toString());
            } else if (page.status() == 200 && page.body().contains("name=\"_csrf\"")) {
                var csrf = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(page.body());
                var action = Pattern.compile("<form[^>]*action=\"([^\"]+/login)\"").matcher(page.body());
                assertTrue(csrf.find() && action.find(), "IAM's sign-in form");
                signedIn = true;
                page = browser.post(URI.create(origin).resolve(action.group(1).replace("&amp;", "&")).toString(),
                        "_csrf=" + URLEncoder.encode(csrf.group(1), UTF_8) + "&username=bob&password=" + BOB_PASSWORD);
            } else {
                fail("Unexpected page " + page.status() + " during the connect");
            }
        }
        assertTrue(signedIn, "the connect signs bob in through IAM's own form");
        assertEquals(303, page.status());
        var authorize = query(page.location());
        assertTrue(page.location().startsWith(GITLAB + "/oauth/authorize?"));
        assertEquals(CLIENT, authorize.get("client_id"));
        assertEquals(origin + "/user/connect/default/gitlab/callback", authorize.get("redirect_uri"));
        assertEquals("S256", authorize.get("code_challenge_method"));

        // GitLab approves bob's account 202.
        var claims = JSON.createObjectNode().put("iss", GITLAB).put("sub", "202").put("aud", CLIENT)
                .put("exp", System.currentTimeMillis() / 1000 + 120).put("iat", System.currentTimeMillis() / 1000)
                .put("nonce", authorize.get("nonce"));
        String idToken = b64("{\"alg\":\"RS256\",\"kid\":\"k1\"}") + "." + b64(claims.toString()) + ".c2lnbmF0dXJl";
        gitlab.stubFor(post("/oauth/token").withHeader("Authorization", equalTo(CLIENT_BASIC))
                .withRequestBody(containing("code_verifier="))
                .willReturn(okJson(JSON.createObjectNode().put("access_token", "synthetic-access")
                        .put("token_type", "Bearer").put("id_token", idToken).toString())));
        var linked = browser.get(origin + "/user/connect/default/gitlab/callback?state="
                + URLEncoder.encode(authorize.get("state"), UTF_8) + "&code=synthetic-code");
        assertEquals(200, linked.status(), linked.body());
        assertTrue(linked.body().contains("Linked"));

        var iam = bundle.getBean(Iam.class);
        var bob = Map.of("Authorization", Iam.bearer(iam.call("default", "token", Iam.basic("bob", BOB_PASSWORD),
                Map.of("grant_type", "client_credentials", "resource", USER, "scope", "user:self")).body()
                .get("access_token").stringValue()));
        var mine = List.of(bundle.getBean(Users.class).links(bob).getBody());
        var view = link(mine, "gitlab");
        assertEquals("oauth", view.method());
        assertEquals("verified", view.status());
        assertNull(view.summary(), "link replies carry no summary");
        // bob's own profile shows the account GitLab proved.
        var me = bundle.getBean(Users.class).me(bob).getBody();
        assertNotNull(me);
        assertEquals("bob.gl", link(me.links(), "gitlab").summary().get("username").stringValue());
        assertEquals("ok", status(me, "gitlab"));
    }

    /**
     * The GitLab provider skips the ID token's signature, which is safe only over TLS. It refuses a plain-HTTP adapter
     * itself only when bus-http shares its process; over JMS it cannot see its adapters' origins. So every configured
     * GitLab instance's adapters must be HTTPS wherever bus-http runs; the loopback stand-in here is the only exception.
     *
     * @param links the environment that configures api-user's link instances
     * @param adapters the environment of the process that runs bus-http
     */
    private static void requireTls(ConfigurableEnvironment links, PropertyResolver adapters) {
        var type = ResolvableType.forClassWithGenerics(Map.class, ResolvableType.forClass(String.class),
                ResolvableType.forClassWithGenerics(Map.class, String.class, String.class));
        Map<String, Map<String, String>> instances = Binder.get(links)
                .bind("chthonios.service.user.links", Bindable.<Map<String, Map<String, String>>>of(type))
                .get();
        int gitlabs = 0, checked = 0;
        for (var instance : instances.entrySet()) {
            if (!"gitlab".equals(instance.getValue().get("type"))) continue;
            gitlabs++;
            for (String setting : List.of("adapter", "oauth-adapter")) {
                String adapter = Objects.requireNonNull(instance.getValue().get(setting), setting);
                var origin = URI.create(adapters.getRequiredProperty(
                        "chthonios.adapter.http.adapters." + adapter + ".base-url"));
                assertTrue("https".equals(origin.getScheme()) || "http".equals(origin.getScheme())
                        && "127.0.0.1".equals(origin.getHost()), instance.getKey() + " " + setting + " must be HTTPS");
                checked++;
            }
        }
        assertTrue(gitlabs > 0, "no GitLab instance configured");
        assertEquals(2 * gitlabs, checked);
    }

    private void stubUser(String id, String username) {
        gitlab.stubFor(get("/api/v4/users/" + id).withHeader("PRIVATE-TOKEN", equalTo(ADMIN_TOKEN))
                .willReturn(okJson("""
                        {"id":%s,"username":"%s","name":"%s","web_url":"%s/%s","state":"active",
                         "email":"%s@example.test"}""".formatted(id, username, username, GITLAB, username, username))));
    }

    /** A service account in IAM's database, which the directory reads as a service principal. */
    private static void addServiceAccount(Iam iam) throws Exception {
        var admin = iam.call("default", "token", Iam.basic("chthonios", "chthonios"),
                Map.of("grant_type", "client_credentials", "resource", IAM, "scope", "iam:admin"));
        assertEquals(200, admin.status());
        var created = iam.call("default", "admin.users.put", Iam.bearer(admin.body().get("access_token").stringValue()),
                Map.of("username", "builder", "password", "builder-only", "serviceAccount", true,
                        "displayName", "Build Robot"));
        assertEquals(201, created.status());
    }

    private static String token(Iam iam, String scope) throws Exception {
        var reply = iam.call("default", "token", Iam.basic("chthonios", "chthonios"),
                Map.of("grant_type", "client_credentials", "resource", USER, "scope", scope));
        assertEquals(200, reply.status(), scope);
        return reply.body().get("access_token").stringValue();
    }

    private static LinkView link(List<LinkView> links, String instance) {
        return links.stream().filter(view -> view.instance().equals(instance)).findFirst().orElseThrow();
    }

    private static String status(UserProfile profile, String section) {
        return profile.sections().stream().filter(result -> result.name().equals(section)).findFirst()
                .orElseThrow().status();
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(UTF_8));
    }

    private static Map<String, String> query(String url) {
        var values = new HashMap<String, String>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            String[] parts = pair.split("=", 2);
            values.put(parts[0], URLDecoder.decode(parts[1], UTF_8));
        }
        return values;
    }

    /** Realm grants for both runs: DG-Super administers IAM and links, and reads the directory. */
    private static List<String> grants() {
        String grants = "chthonios.service.iam.realms.default.grants";
        return List.of(grants + "[0].group=DG-Super", grants + "[0].audience=" + IAM, grants + "[0].scopes=iam:admin",
                grants + "[1].group=DG-Super", grants + "[1].audience=" + USER,
                grants + "[1].scopes=user:directory,user:profile,user:links:admin",
                grants + "[2].group=system:authenticated", grants + "[2].audience=" + USER,
                grants + "[2].scopes=user:self");
    }

    /** One GitLab instance in the default realm, reached through two adapters to the stand-in. */
    private static Map<String, String> gitlabSettings(int port) {
        var settings = new LinkedHashMap<String, String>();
        String links = "chthonios.service.user.links.gitlab.";
        settings.put(links + "type", "gitlab");
        settings.put(links + "adapter", "gitlab-api");
        settings.put(links + "oauth-adapter", "gitlab-oauth");
        settings.put(links + "client-id", CLIENT);
        settings.put(links + "authorize-url", GITLAB + "/oauth/authorize");
        settings.put(links + "issuer", GITLAB);
        settings.put("chthonios.service.user.realms.default.links", "gitlab");
        return settings;
    }

    private static Map<String, String> adapterSettings(int port) {
        var settings = new LinkedHashMap<String, String>();
        String adapters = "chthonios.adapter.http.adapters.";
        settings.put(adapters + "gitlab-api.base-url", "http://127.0.0.1:" + port);
        settings.put(adapters + "gitlab-api.base-path", "/api/v4");
        settings.put(adapters + "gitlab-api.headers.PRIVATE-TOKEN", ADMIN_TOKEN);
        // Within the profile section's PT5S budget.
        settings.put(adapters + "gitlab-api.response-timeout", "PT4S");
        settings.put(adapters + "gitlab-api.capacity-timeout", "PT1S");
        settings.put(adapters + "gitlab-oauth.base-url", "http://127.0.0.1:" + port);
        settings.put(adapters + "gitlab-oauth.headers.Authorization", CLIENT_BASIC);
        return settings;
    }

    /** The bundle as shipped with the standalone profile, plus the realm's grants and the GitLab instance. */
    private ConfigurableApplicationContext bundle(Path home, int port) throws IOException {
        var ldif = Files.createDirectories(home.resolve("data/ldif/1")).resolve("chthonios.ldif");
        Files.writeString(ldif, LDIF);
        var args = new ArrayList<>(List.of("--spring.profiles.active=standalone", "--server.address=127.0.0.1",
                "--server.port=" + port, "--management.server.port=0", "--chthonios.base-url=http://localhost:" + port,
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(), "--chthonios.home=" + home,
                "--chthonios.passphrase=test-only", "--camel.main.run-controller=false", "--logging.level.root=WARN"));
        grants().forEach(grant -> args.add("--" + grant));
        gitlabSettings(gitlab.port()).forEach((key, value) -> args.add("--" + key + "=" + value));
        adapterSettings(gitlab.port()).forEach((key, value) -> args.add("--" + key + "=" + value));
        return new SpringApplication(Application.class).run(args.toArray(String[]::new));
    }

    /** A browser: one cookie jar for the one origin, no automatic redirects. */
    private static final class Browser {
        private final Map<String, String> cookies = new LinkedHashMap<>();
        private final HttpClient client = HttpClient.newHttpClient();

        Page get(String url) throws Exception {
            return send(HttpRequest.newBuilder(URI.create(url)).header("Accept", "text/html").GET());
        }

        Page post(String url, String form) throws Exception {
            return send(HttpRequest.newBuilder(URI.create(url)).header("Accept", "text/html")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)));
        }

        private Page send(HttpRequest.Builder request) throws Exception {
            if (!cookies.isEmpty()) {
                request.header("Cookie", String.join("; ", cookies.entrySet().stream()
                        .map(cookie -> cookie.getKey() + "=" + cookie.getValue()).toList()));
            }
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            for (String header : response.headers().allValues("Set-Cookie")) {
                String pair = header.split(";", 2)[0];
                String name = pair.substring(0, pair.indexOf('='));
                String value = pair.substring(pair.indexOf('=') + 1);
                if (value.isEmpty() || header.toLowerCase(Locale.ROOT).contains("max-age=0")) cookies.remove(name);
                else cookies.put(name, value);
            }
            return new Page(response.statusCode(), response.headers().firstValue("Location").orElse(null),
                    response.body());
        }
    }

    private record Page(int status, String location, String body) {}

    /** IAM, the cache service, bus-http and the embedded directory in this JVM, reached by api-user over JMS. */
    private static final class Platform implements AutoCloseable {
        final ConfigurableApplicationContext context;
        final int port = TestSocketUtils.findAvailableTcpPort();
        final int ldap = TestSocketUtils.findAvailableTcpPort();

        Platform(Path home, String broker, int gitlab) throws IOException {
            var ldif = Files.createDirectories(home).resolve("directory.ldif");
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
            adapterSettings(gitlab).forEach(env::setProperty);
            env.setProperty("camel.component.master.enabled", "false");
            env.setProperty("chthonios.camel.master.enabled", "false");
            env.setProperty("chthonios.service.cache.namespace.recycle.quartz.uri", "quartz:private?cron=");
            cacheSettings().forEach(env::setProperty);
            context = new SpringApplicationBuilder(org.chthonios.iam.Application.class,
                    org.chthonios.cache.Application.class, org.chthonios.http.Application.class).environment(env)
                    .initializers(applicationContext -> applicationContext.addBeanFactoryPostProcessor(factory -> {
                        var registry = (BeanDefinitionRegistry) factory;
                        if (registry.containsBeanDefinition("zooKeeperClusterService")) {
                            registry.removeBeanDefinition("zooKeeperClusterService");
                        }
                        registry.removeBeanDefinition(CACHE_HZ_REMOTE_INSTANCE);
                        var local = new RootBeanDefinition(HazelcastInstance.class,
                                () -> LoopbackHazelcast.newInstance("user-links"));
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
        /** The configuration api-user starts with. */
        final Properties config;

        UserProcess(Path home, Platform platform, String broker, int gitlab) throws Exception {
            var directory = Files.createDirectories(home);
            config = common(home, TestSocketUtils.findAvailableTcpPort(), "user");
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
            // The adapters live in the platform; api-user only names them.
            gitlabSettings(gitlab).forEach(config::setProperty);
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
