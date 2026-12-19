package org.chthonios.message.transport.im;

import org.chthonios.message.spi.MessageTransport;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Installs the instant message transport. */
@AutoConfiguration
public class ImConfiguration {
    /** Provides the instant message transport. */
    @Bean
    MessageTransport<InstantMessage> imTransport() {
        return new ImTransport();
    }
}
