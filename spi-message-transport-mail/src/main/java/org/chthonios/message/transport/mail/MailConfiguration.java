package org.chthonios.message.transport.mail;

import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.message.spi.MessageTransport;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Installs the mail transport. */
@AutoConfiguration
public class MailConfiguration {
    /** Provides the mail transport. */
    @Bean
    MessageTransport<MailRequest> mailTransport() {
        return new MailTransport();
    }
}
