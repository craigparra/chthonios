package org.chthonios.message.provider.telstra;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.spi.ProviderConfiguration;
import org.chthonios.message.transport.sms.SmsMessage;

import java.util.List;
import java.util.Set;

/** Creates Telstra providers from their settings. */
record TelstraFactory(HttpAdapters adapters) implements MessageProviderFactory<SmsMessage> {
    private static final List<Field> FIELDS = List.of(new Field("tags", null, String[].class));

    @Override public String type() { return "telstra"; }
    @Override public String transport() { return "sms"; }
    @Override public Class<SmsMessage> attributes() { return SmsMessage.class; }
    @Override public List<Field> fields() { return FIELDS; }

    @Override public MessageProvider<SmsMessage> create(ProviderConfiguration config) {
        var settings = config.settings();
        if (!settings.containsKey("adapter") || !Set.of("adapter", "max-recipients").containsAll(settings.keySet())) {
            throw new IllegalArgumentException("Invalid Telstra settings");
        }
        String limit = settings.getOrDefault("max-recipients", "500");
        if (!limit.matches("[1-9][0-9]{0,2}") || Integer.parseInt(limit) > 500) {
            throw new IllegalArgumentException("Invalid Telstra recipient limit");
        }
        return new TelstraProvider(adapters.get(settings.get("adapter")), Integer.parseInt(limit));
    }
}
