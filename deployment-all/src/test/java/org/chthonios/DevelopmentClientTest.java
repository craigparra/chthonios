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

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks that the clients whose secrets are written in this repository exist only in the development profiles. */
class DevelopmentClientTest {

    private static final String CLIENTS = "chthonios.service.iam.realms.default.clients";

    @ParameterizedTest
    @ValueSource(strings = {"in-memory", "standalone", "compose", "ide-to-compose"})
    void theDevelopmentProfilesHaveIt(String profile) {
        withProfiles(profile, environment -> {
            List<Map<String, String>> clients = clients(environment);
            assertEquals(2, clients.size());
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
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"default", "docker", "amq", "amq-exclusive-reply-to"})
    void noOtherProfileHasIt(String profile) {
        withProfiles(profile, environment -> assertTrue(clients(environment).isEmpty()));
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
