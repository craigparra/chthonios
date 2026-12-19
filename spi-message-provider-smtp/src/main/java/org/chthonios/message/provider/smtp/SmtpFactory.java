package org.chthonios.message.provider.smtp;

import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.sdk.MailAdapters;
import org.chthonios.core.sdk.MailAddresses;
import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.spi.ProviderConfiguration;

import java.util.List;
import java.util.Set;

/** Creates SMTP providers from their settings. */
record SmtpFactory(MailAdapters adapters, MailAddresses addresses) implements MessageProviderFactory<MailRequest> {
    @Override public String type() { return "smtp"; }
    @Override public String transport() { return "mail"; }
    @Override public Class<MailRequest> attributes() { return MailRequest.class; }
    @Override public List<Field> fields() { return List.of(); }

    @Override public MessageProvider<MailRequest> create(ProviderConfiguration config) {
        if (!config.settings().keySet().equals(Set.of("adapter"))) {
            throw new IllegalArgumentException("Expected a named mail adapter");
        }
        var endpoint = addresses.resolve(config.settings().get("adapter"));
        return new SmtpProvider(adapters, endpoint.name());
    }
}
