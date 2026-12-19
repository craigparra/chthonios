package org.chthonios.message.provider.inbox;

import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Inbox;
import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.spi.ProviderConfiguration;
import org.chthonios.message.transport.inbox.InboxContent;

import java.util.List;
import java.util.Set;

/** Creates providers that deliver to Chthonios inboxes. */
record NativeFactory(Inbox inbox, Iam iam, String audience, List<Client> clients)
        implements MessageProviderFactory<InboxContent> {
    /** The client that delivers to one realm's inboxes. */
    record Client(String realm, String id, String secret) {
        /** Returns whether the realm and credentials can be used. */
        boolean usable() {
            return realm.matches("[a-z0-9-]+") && !id.isBlank() && id.chars().allMatch(c -> c >= 32 && c <= 126)
                    && secret != null && !secret.isBlank();
        }

        @Override public String toString() { return "Inbox client"; }
    }

    @Override public String type() { return "chthonios"; }
    @Override public String transport() { return "inbox"; }
    @Override public Class<InboxContent> attributes() { return InboxContent.class; }
    @Override public List<Field> fields() { return List.of(); }

    @Override public MessageProvider<InboxContent> create(ProviderConfiguration config) {
        var settings = config.settings();
        if (!settings.keySet().equals(Set.of("realm", "client")) || audience.isBlank()) {
            throw new IllegalArgumentException("Expected inbox realm, client and audience");
        }
        String realm = settings.get("realm");
        String id = settings.get("client");
        var matches = clients.stream().filter(c -> realm.equals(c.realm()) && id.equals(c.id())).toList();
        if (matches.size() != 1 || !matches.getFirst().usable()) {
            throw new IllegalArgumentException("Expected one configured inbox client");
        }
        return new NativeProvider(inbox, iam, audience, matches.getFirst());
    }
}
