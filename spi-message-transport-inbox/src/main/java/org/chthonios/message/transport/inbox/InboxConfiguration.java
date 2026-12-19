package org.chthonios.message.transport.inbox;

import org.chthonios.message.spi.MessageTransport;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Installs the inbox transport. */
@AutoConfiguration
public class InboxConfiguration {
    /** Provides the inbox transport. */
    @Bean
    MessageTransport<InboxContent> inboxTransport() {
        return new InboxTransport();
    }
}
