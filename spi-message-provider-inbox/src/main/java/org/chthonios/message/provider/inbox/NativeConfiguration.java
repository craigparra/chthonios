package org.chthonios.message.provider.inbox;

import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Inbox;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.transport.inbox.InboxContent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.util.List;

/** Installs the provider that delivers to Chthonios inboxes. */
@AutoConfiguration
public class NativeConfiguration {
    /** Provides the inbox provider factory, with a client for each realm. */
    @Bean
    MessageProviderFactory<InboxContent> nativeInboxFactory(Inbox inbox, Iam iam, Environment environment,
            @Value("${chthonios.service.inbox.audience:https://service-inbox-v1.dev.chthonios.org}") String audience) {
        var binder = new Binder(ConfigurationPropertySources.get(environment), value -> {
            if (!(value instanceof String text)) return value;
            try {
                return environment.resolveRequiredPlaceholders(text);
            } catch (IllegalArgumentException unresolved) {
                // Reject the credential as missing without exposing its value in a binding exception.
                return "";
            }
        });
        var clients = binder.bind("chthonios.service.message.inbox-clients",
                Bindable.listOf(NativeFactory.Client.class)).orElse(List.of());
        return new NativeFactory(inbox, iam, audience, clients);
    }
}
