package org.chthonios.user.link.gitlab;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.time.Clock;

/**
 * Supplies the {@code gitlab} link provider type, which reaches GitLab only through named {@code bus-http} adapters.
 *
 * @since 1.0.0
 */
@AutoConfiguration
public class GitLabLinkConfiguration {
    /** Provides the link provider factory for GitLab. */
    @Bean
    LinkProviderFactory gitlabLinkFactory(HttpAdapters adapters, Environment environment) {
        return new GitLabLinkFactory(adapters, Clock.systemUTC(), environment);
    }
}
