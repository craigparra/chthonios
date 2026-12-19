package org.chthonios.user.link.slack;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Supplies the {@code slack} link provider type, which reaches Slack through a named {@code bus-http} adapter.
 *
 * @since 1.0.0
 */
@AutoConfiguration
public class SlackLinkConfiguration {
    /** Provides the link provider factory for Slack. */
    @Bean
    LinkProviderFactory slackLinkFactory(HttpAdapters adapters) {
        return new SlackLinkFactory(adapters);
    }
}
