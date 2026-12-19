package org.chthonios.message.transport.im;

import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageContext;
import org.chthonios.message.spi.MessageTransport;

import java.util.ArrayList;
import java.util.List;

/** Turns message fields into instant messages. */
final class ImTransport implements MessageTransport<InstantMessage> {
    private static final List<Field> FIELDS = List.of(
            new Field("to", null, String[].class),
            new Field("content", null, String.class));

    @Override public String name() { return "im"; }
    @Override public Class<InstantMessage> attributes() { return InstantMessage.class; }
    @Override public List<Field> fields() { return FIELDS; }

    @Override public InstantMessage resolve(MessageContext input) {
        var fields = input.fields();
        var to = fields.get("to");
        var content = fields.get("content");
        if (to == null || !to.isArray() || content == null || !content.isString()) {
            throw new IllegalArgumentException("Expected IM channels and text");
        }
        var channels = new ArrayList<String>();
        for (var channel : to) {
            if (!channel.isString()) throw new IllegalArgumentException("Expected channel name");
            channels.add(channel.stringValue());
        }
        return new InstantMessage(channels, content.stringValue());
    }
}
