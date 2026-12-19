package org.chthonios;

import org.chthonios.iam.realm.user.PasswordHashes;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.ResolvableType;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks that the clients whose secrets are written in this repository exist only in the development profiles. */
class DevelopmentClientTest {

    private static final String CLIENTS = "chthonios.service.iam.realms.default.clients";

    @ParameterizedTest
    @ValueSource(strings = {"in-memory", "standalone", "compose", "ide-to-compose"})
    void theDevelopmentProfilesHaveIt(String profile) {
        withProfiles(profile, environment -> {
            List<Map<String, String>> clients = clients(environment);
            assertEquals(5, clients.size());
            assertEquals("iac", clients.getFirst().get("id"));
            assertEquals("iam:groups", clients.getFirst().get("scopes"));
            assertFalse(Boolean.parseBoolean(clients.getFirst().get("acts-for-users")));
            assertEquals("everyone", environment.getProperty("chthonios.service.iam.password-for-token"));
            assertEquals("true", environment.getProperty("chthonios.service.iac.basic-auth"));
            assertEquals("iac", environment.getProperty("chthonios.service.iac.client.id"));
            assertTrue("iac-dev-secret".equals(environment.getProperty("chthonios.service.iac.client.secret")));
            assertTrue(PasswordHashes.matches("iac-dev-secret", clients.getFirst().get("secret")));

            var directory = clients.get(1);
            assertEquals("user-directory", directory.get("id"));
            assertEquals("https://service-iam-v1.dev.chthonios.org", directory.get("audiences"));
            assertEquals("iam:directory", directory.get("scopes"));
            assertFalse(Boolean.parseBoolean(directory.get("acts-for-users")));
            assertEquals("user-directory", environment.getProperty("chthonios.service.user.directory.iam.client-id"));
            assertTrue("user-directory-dev-secret".equals(
                    environment.getProperty("chthonios.service.user.directory.iam.client-secret")));
            assertTrue(PasswordHashes.matches("user-directory-dev-secret", directory.get("secret")));

            // The user gateway's machine client for its IAM browser sign-ins, which may carry only user:self.
            var gateway = clients.get(2);
            assertEquals("user-gateway", gateway.get("id"));
            assertEquals("https://service-iam-v1.dev.chthonios.org", gateway.get("audiences"));
            assertNull(gateway.get("scopes"));
            assertFalse(Boolean.parseBoolean(gateway.get("acts-for-users")));
            assertEquals("user-gateway", environment.getProperty("chthonios.service.user.client.id"));
            assertTrue("user-gateway-dev-secret".equals(environment.getProperty("chthonios.service.user.client.secret")));
            assertTrue(PasswordHashes.matches("user-gateway-dev-secret", gateway.get("secret")));
            String application = "chthonios.service.iam.applications.user.";
            assertEquals("user-gateway", environment.getProperty(application + "machine-client"));
            assertEquals("user:self", environment.getProperty(application + "scopes"));
            assertEquals("https://service-user-v1.dev.chthonios.org", environment.getProperty(application + "audience"));
            assertEquals(environment.getProperty("chthonios.service.user.base-url"),
                    environment.getProperty(application + "public-root"));

            // A notification service's client, which resolves recipients and so reads people's addresses.
            var notify = clients.get(3);
            assertEquals("user-notify", notify.get("id"));
            assertEquals("https://service-user-v1.dev.chthonios.org", notify.get("audiences"));
            assertEquals("user:resolve", notify.get("scopes"));
            assertFalse(Boolean.parseBoolean(notify.get("acts-for-users")));
            assertTrue(PasswordHashes.matches("user-notify-dev-secret", notify.get("secret")));
            assertEquals("user-notify", environment.getProperty("chthonios.service.notify.clients.user.id"));
            assertTrue("user-notify-dev-secret".equals(environment.getProperty("chthonios.service.notify.clients.user.secret")));

            // api-notify's client for sending through api-message.
            var sender = clients.get(4);
            assertEquals("notify-message", sender.get("id"));
            assertEquals("https://service-message-v1.dev.chthonios.org", sender.get("audiences"));
            assertEquals("message:send", sender.get("scopes"));
            assertFalse(Boolean.parseBoolean(sender.get("acts-for-users")));
            assertEquals("notify-message", environment.getProperty("chthonios.service.notify.clients.message.id"));
            assertTrue("notify-message-dev-secret".equals(
                    environment.getProperty("chthonios.service.notify.clients.message.secret")));
            assertTrue(PasswordHashes.matches("notify-message-dev-secret", sender.get("secret")));
            assertEquals("native", environment.getProperty("chthonios.service.notify.default-providers.inbox"));
            assertEquals("primary", environment.getProperty("chthonios.service.notify.default-providers.mail"));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"default", "docker", "amq", "amq-exclusive-reply-to"})
    void noOtherProfileHasIt(String profile) {
        withProfiles(profile, environment -> {
            assertTrue(clients(environment).isEmpty());
            assertNull(environment.getProperty("chthonios.service.iam.applications.user.machine-client"));
            assertNull(environment.getProperty("chthonios.service.user.client.secret"));
            // Outside development the secrets come from protected settings.
            assertFalse("notify-message-dev-secret".equals(
                    environment.getProperty("chthonios.service.notify.clients.message.secret")));
            assertFalse("user-notify-dev-secret".equals(
                    environment.getProperty("chthonios.service.notify.clients.user.secret")));
        });
    }

    /** Teams ships commented out: nothing of it is live, and uncommenting the block registers the next client. */
    @ParameterizedTest
    @ValueSource(strings = {"application-standalone.properties", "compose-platform.properties"})
    void teamsIsCommentedOut(String file) throws IOException {
        var text = new ClassPathResource(file).getContentAsString(StandardCharsets.UTF_8);
        var live = new Properties();
        live.load(new StringReader(text));
        assertTrue(live.stringPropertyNames().stream().noneMatch(key -> key.contains("teams")));
        assertFalse(live.containsValue("user-identities"));
        long clients = live.stringPropertyNames().stream().filter(key -> key.matches("\\Q" + CLIENTS + "\\E\\[\\d+]\\.id")).count();

        var block = new Properties();
        block.load(new StringReader(text.lines().filter(line -> line.startsWith("#chthonios."))
                .map(line -> line.substring(1)).collect(Collectors.joining("\n"))));
        String client = CLIENTS + "[" + clients + "].";
        assertEquals("user-identities", block.getProperty(client + "id"));
        assertEquals("iam:identities", block.getProperty(client + "scopes"));
        assertTrue(PasswordHashes.matches("user-identities-dev-secret", block.getProperty(client + "secret")));
        String link = "chthonios.service.user.links.teams.";
        assertEquals("user-identities", block.getProperty(link + "client-id"));
        assertEquals("user-identities-dev-secret", block.getProperty(link + "client-secret"));
        String provider = "chthonios.service.message.transports.im.providers." + block.getProperty(link + "message-provider") + ".";
        assertEquals("teams", block.getProperty(provider + "type"));
        assertEquals(block.getProperty(link + "tenant-id"), block.getProperty(provider + "tenant-id"));
        assertTrue(block.getProperty(provider + "service-url").startsWith(block.getProperty(
                "chthonios.adapter.http.adapters." + block.getProperty(provider + "adapter") + ".base-url") + "/"));
        assertEquals("/v1.0", block.getProperty(
                "chthonios.adapter.http.adapters." + block.getProperty(link + "graph-adapter") + ".base-path"));
    }

    private static void withProfiles(String profile, Consumer<Environment> check) {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.profiles.active=" + profile)
                .run(context -> check.accept(context.getEnvironment()));
    }

    private static List<Map<String, String>> clients(Environment environment) {
        ResolvableType client = ResolvableType.forClassWithGenerics(Map.class, String.class, String.class);
        return Binder.get(environment).bind(CLIENTS,
                Bindable.<List<Map<String, String>>>of(ResolvableType.forClassWithGenerics(List.class, client)))
                .orElse(List.of());
    }
}
