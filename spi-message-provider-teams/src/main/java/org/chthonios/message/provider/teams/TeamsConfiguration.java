package org.chthonios.message.provider.teams;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.transport.im.InstantMessage;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Installs the Microsoft Teams provider. */
@AutoConfiguration
public class TeamsConfiguration {
    /** Provides the Teams provider factory. */
    @Bean
    MessageProviderFactory<InstantMessage> teamsFactory(HttpAdapters adapters) {
        return new TeamsFactory(adapters);
    }
}
