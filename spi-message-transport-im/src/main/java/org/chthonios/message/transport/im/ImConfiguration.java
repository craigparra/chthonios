package org.chthonios.message.transport.im;

import org.chthonios.message.spi.MessageTransport;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class ImConfiguration {
    @Bean
    MessageTransport<InstantMessage> imTransport() {
        return new ImTransport();
    }
}
