package org.chthonios.message.transport.sms;

import org.chthonios.message.spi.MessageTransport;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class SmsConfiguration {
    @Bean
    MessageTransport<SmsMessage> smsTransport() {
        return new SmsTransport();
    }
}
