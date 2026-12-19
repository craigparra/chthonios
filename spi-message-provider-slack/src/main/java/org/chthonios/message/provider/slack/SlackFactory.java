package org.chthonios.message.provider.slack;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.spi.ProviderConfiguration;
import org.chthonios.message.transport.im.InstantMessage;
import tools.jackson.databind.node.ArrayNode;

import java.util.List;
import java.util.Set;

/** Creates Slack providers from their settings. */
record SlackFactory(HttpAdapters adapters) implements MessageProviderFactory<InstantMessage> {
    private static final List<Field> FIELDS = List.of(
            new Field("blocks", null, ArrayNode.class),
            new Field("threadTs", "thread-ts", String.class));

    @Override public String type() { return "slack"; }
    @Override public String transport() { return "im"; }
    @Override public Class<InstantMessage> attributes() { return InstantMessage.class; }
    @Override public List<Field> fields() { return FIELDS; }

    @Override public MessageProvider<InstantMessage> create(ProviderConfiguration config) {
        if (!config.settings().keySet().equals(Set.of("adapter"))) {
            throw new IllegalArgumentException("Expected a named HTTP adapter");
        }
        return new SlackProvider(adapters.get(config.settings().get("adapter")));
    }
}
