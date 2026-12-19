package org.chthonios.message.provider.slack;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.transport.im.InstantMessage;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Installs the Slack provider. */
@AutoConfiguration
public class SlackConfiguration {
    /** Provides the Slack provider factory. */
    @Bean
    MessageProviderFactory<InstantMessage> slackFactory(HttpAdapters adapters) {
        return new SlackFactory(adapters);
    }
}
