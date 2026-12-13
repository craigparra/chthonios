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
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks that the client whose secret is written in this repository exists only in the development profiles. */
class DevelopmentClientTest {

    private static final String CLIENTS = "chthonios.service.iam.realms.default.clients";

    @ParameterizedTest
    @ValueSource(strings = {"in-memory", "standalone"})
    void theDevelopmentProfilesHaveIt(String profile) {
        withProfiles(profile, environment -> {
            List<Map<String, String>> clients = clients(environment);
            assertEquals(1, clients.size());
            assertEquals("iac", clients.getFirst().get("id"));
            assertEquals("iam:groups", clients.getFirst().get("scopes"));
            assertEquals("true", clients.getFirst().get("acts-for-users"));
            assertTrue(PasswordHashes.matches("iac-dev-secret", clients.getFirst().get("secret")));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"default", "compose", "ide-to-compose", "docker", "amq", "amq-exclusive-reply-to"})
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
