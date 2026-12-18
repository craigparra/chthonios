package org.chthonios.message.transport.mail;

import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.message.spi.MessageTransport;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class MailConfiguration {
    @Bean
    MessageTransport<MailRequest> mailTransport() {
        return new MailTransport();
    }
}
