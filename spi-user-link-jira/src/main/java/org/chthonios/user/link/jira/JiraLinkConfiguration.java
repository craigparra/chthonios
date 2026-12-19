package org.chthonios.user.link.jira;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Supplies the {@code jira} link provider type, which reaches Jira Cloud through a named {@code bus-http} adapter.
 *
 * @since 1.0.0
 */
@AutoConfiguration
public class JiraLinkConfiguration {
    /** Provides the link provider factory for Jira Cloud. */
    @Bean
    LinkProviderFactory jiraLinkFactory(HttpAdapters adapters) {
        return new JiraLinkFactory(adapters);
    }
}
