package org.chthonios.deployment;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.env.Environment;

import java.util.List;

/**
 * Stops a bundle that lacks its address or a secret, before any other bean starts.
 *
 * <p>These have no default. The services' own defaults are public, so a server that others can reach must not use
 * them.</p>
 */
class RequiredSettings implements BeanFactoryPostProcessor, PriorityOrdered {

    /** The environment variables that {@code chthonios-deployment.properties} reads and gives no default. */
    static final List<String> VARIABLES = List.of(
            "CHTHONIOS_BASE_URL",
            "CHTHONIOS_PASSPHRASE",
            "CHTHONIOS_IAM_KEYS_PASSPHRASE",
            "CHTHONIOS_IAC_CLIENT_SECRET",
            "CHTHONIOS_IAC_CLIENT_SECRET_HASH");

    /** The default that several services ship with. */
    private static final String WELL_KNOWN = "changeit";

    private final Environment environment;

    RequiredSettings(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        for (var variable : VARIABLES) {
            var value = environment.getProperty(variable);
            if (StringUtils.isBlank(value) || WELL_KNOWN.equals(value)) {
                throw new IllegalStateException("Set " + variable + " before starting.");
            }
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
