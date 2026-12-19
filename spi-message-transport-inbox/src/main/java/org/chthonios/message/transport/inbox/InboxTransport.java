package org.chthonios.message.transport.inbox;

import org.chthonios.core.model.inbox.Notification;
import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageContext;
import org.chthonios.message.spi.MessageTransport;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Turns message fields into inbox notifications. */
final class InboxTransport implements MessageTransport<InboxContent> {
    private static final List<Field> FIELDS = List.of(
            new Field("to", null, String[].class),
            new Field("content", null, String.class),
            new Field("subject", null, String.class),
            new Field("data", null, JsonNode.class));

    @Override public String name() { return "inbox"; }
    @Override public Class<InboxContent> attributes() { return InboxContent.class; }
    @Override public List<Field> fields() { return FIELDS; }

    @Override public InboxContent resolve(MessageContext input) {
        var fields = input.fields();
        var to = fields.get("to");
        var content = fields.get("content");
        var subject = fields.get("subject");
        var data = fields.get("data");
        if (!Set.of("to", "content", "subject", "data").containsAll(fields.keySet())
                || to == null || !to.isArray() || content == null || !content.isString()
                || subject != null && !subject.isString() || data != null && data.isNull()) {
            throw new IllegalArgumentException("Invalid inbox fields");
        }
        var targets = new ArrayList<String>();
        for (var target : to) {
            if (!target.isString()) throw new IllegalArgumentException("Expected inbox target");
            targets.add(target.stringValue());
        }
        return new InboxContent(targets, new Notification(content.stringValue(),
                subject == null ? null : subject.stringValue(), data));
    }
}
