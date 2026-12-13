package org.chthonios.policy.bus;

import org.chthonios.policy.config.TestConf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;

/**
 * Checks that the policy gateway does not start with an algorithm that would let it accept unsigned tokens.
 *
 * @since 1.0.0
 */
class PolicyAlgorithmTest {

    private static final String PROPERTY = "chthonios.gateway.policy.reserved.issuer.algorithm";

    @ParameterizedTest
    @ValueSource(strings = {"none", "RSA256"})
    void doesNotStartWithoutASigningAlgorithm(String algorithm) {
        assertThatThrownBy(() -> {
            try (var started = new SpringApplicationBuilder(TestConf.class).profiles(PROFILE_IN_MEMORY)
                    .run("--server.port=0", "--" + PROPERTY + "=" + algorithm)) {
                // Closes the application if it starts when it should not.
            }
        }).rootCause().hasMessageStartingWith("Set " + PROPERTY + " to a signing algorithm, not '" + algorithm + "'.");
    }
}
