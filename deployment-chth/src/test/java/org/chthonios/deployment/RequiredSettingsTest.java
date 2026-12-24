package org.chthonios.deployment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A bundle has no default for its secrets or its address, so it refuses to start without them. */
class RequiredSettingsTest {

    private final MockEnvironment environment = new MockEnvironment()
            .withProperty("CHTHONIOS_BASE_URL", "https://example.org")
            .withProperty("CHTHONIOS_PASSPHRASE", "a")
            .withProperty("CHTHONIOS_IAM_KEYS_PASSPHRASE", "b")
            .withProperty("CHTHONIOS_IAC_CLIENT_SECRET", "c")
            .withProperty("CHTHONIOS_IAC_CLIENT_SECRET_HASH", "d");

    private void check() {
        new RequiredSettings(environment).postProcessBeanFactory(null);
    }

    @Test
    void startsWhenAllAreSet() {
        assertDoesNotThrow(this::check);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CHTHONIOS_BASE_URL", "CHTHONIOS_PASSPHRASE", "CHTHONIOS_IAM_KEYS_PASSPHRASE",
            "CHTHONIOS_IAC_CLIENT_SECRET", "CHTHONIOS_IAC_CLIENT_SECRET_HASH"})
    void refusesAMissingOrBlankValue(String variable) {
        for (var value : new String[]{"", "  "}) {
            environment.setProperty(variable, value);
            assertEquals("Set " + variable + " before starting.",
                    assertThrows(IllegalStateException.class, this::check).getMessage());
        }
        assertEquals("Set " + variable + " before starting.",
                assertThrows(IllegalStateException.class,
                        () -> new RequiredSettings(without(variable)).postProcessBeanFactory(null)).getMessage());
    }

    @Test
    void refusesTheWellKnownKeysPassphrase() {
        environment.setProperty("CHTHONIOS_IAM_KEYS_PASSPHRASE", "changeit");
        assertEquals("Set CHTHONIOS_IAM_KEYS_PASSPHRASE before starting.",
                assertThrows(IllegalStateException.class, this::check).getMessage());
    }

    private MockEnvironment without(String variable) {
        var others = new MockEnvironment();
        for (var name : RequiredSettings.VARIABLES) {
            if (!name.equals(variable)) others.setProperty(name, "x");
        }
        return others;
    }
}
