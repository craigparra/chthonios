package org.chthonios.message.transport.sms;

import org.chthonios.message.spi.MessageTransport;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Installs the SMS transport. */
@AutoConfiguration
public class SmsConfiguration {
    /** Provides the SMS transport. */
    @Bean
    MessageTransport<SmsMessage> smsTransport() {
        return new SmsTransport();
    }
}
