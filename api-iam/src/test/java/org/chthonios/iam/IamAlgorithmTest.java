package org.chthonios.iam;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;

/**
 * Checks that IAM does not start with an algorithm that cannot sign its tokens.
 *
 * @since 1.0.0
 */
class IamAlgorithmTest {

    private static final String PROPERTY = "chthonios.service.iam.reserved.issuer.algorithm";

    @ParameterizedTest
    @ValueSource(strings = {"none", "RSA256"})
    void doesNotStartWithoutASigningAlgorithm(String algorithm) {
        assertThatThrownBy(() -> {
            try (var started = new SpringApplicationBuilder(Application.class).profiles(PROFILE_IN_MEMORY)
                    .run("--server.port=0", "--" + PROPERTY + "=" + algorithm)) {
                // Closes the application if it starts when it should not.
            }
        }).rootCause().hasMessageStartingWith("Set " + PROPERTY + " to a signing algorithm, not '" + algorithm + "'.");
    }
}
