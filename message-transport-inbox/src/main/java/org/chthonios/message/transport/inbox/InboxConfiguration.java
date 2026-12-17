package org.chthonios.message.transport.inbox;

import org.chthonios.message.spi.MessageTransport;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class InboxConfiguration {
    @Bean
    MessageTransport<InboxContent> inboxTransport() {
        return new InboxTransport();
    }
}
