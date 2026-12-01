package org.chthonios.iac.conf;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

import static org.chthonios.core.conf.Components.IAC_API_VERSIONS_PACKAGE_MAP;
import static java.util.Map.entry;

@Configuration
/**
 * Spring {@link org.springframework.context.annotation.Configuration} that declares the
 * API version to Java package mapping used by the resource registry.

 * <p>Maps each API version string (e.g. {@code iac.chthonios.org/v1}) to the sub-package
 * within this module that contains the corresponding model classes (e.g. {@code model.core}).</p>
 *
 * @since 1.0.0
 */
public class ApiVersionPackageMapping {

    @Bean(IAC_API_VERSIONS_PACKAGE_MAP)
    Map<String, String> apiVersionPackageMap() {
        return Map.ofEntries(
                entry("iac.chthonios.org/v1", "model.core"),
                entry("rbac.chthonios.org/v1", "model.rbac")
        );
    }
}
