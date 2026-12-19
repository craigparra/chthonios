package org.chthonios.message.provider.telstra;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.transport.sms.SmsMessage;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Installs the Telstra provider. */
@AutoConfiguration
public class TelstraConfiguration {
    /** Provides the Telstra provider factory. */
    @Bean
    MessageProviderFactory<SmsMessage> telstraFactory(HttpAdapters adapters) {
        return new TelstraFactory(adapters);
    }
}
