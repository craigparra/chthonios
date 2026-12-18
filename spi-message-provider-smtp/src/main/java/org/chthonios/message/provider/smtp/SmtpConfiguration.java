package org.chthonios.message.provider.smtp;

import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.sdk.MailAdapters;
import org.chthonios.core.sdk.MailAddresses;
import org.chthonios.message.spi.MessageProviderFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class SmtpConfiguration {
    @Bean
    MessageProviderFactory<MailRequest> smtpFactory(MailAdapters adapters, MailAddresses addresses) {
        return new SmtpFactory(adapters, addresses);
    }
}
