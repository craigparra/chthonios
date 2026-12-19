package org.chthonios.message.transport.mail;

import org.chthonios.core.model.mail.MailInput;
import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageContext;
import org.chthonios.message.spi.MessageTransport;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.List;
import java.util.Map;

/** Turns message fields into mail. */
final class MailTransport implements MessageTransport<MailRequest> {
    private static final List<Field> FIELDS = List.of(
            new Field("to", null, String[].class),
            new Field("cc", null, String[].class),
            new Field("bcc", null, String[].class),
            new Field("from", null, String.class),
            new Field("replyTo", "reply-to", String.class),
            new Field("subject", null, String.class),
            new Field("content", null, String.class),
            new Field("html", null, Boolean.class),
            new Field("attachmentsId", "attachments-id", String.class));

    @Override public String name() { return "mail"; }
    @Override public Class<MailRequest> attributes() { return MailRequest.class; }
    @Override public List<Field> fields() { return FIELDS; }

    @Override public MailRequest resolve(MessageContext input) {
        // The gateway already merged headers. Only the selected adapter knows its default sender.
        var body = JsonNodeFactory.instance.objectNode();
        body.setAll(input.fields());
        return MailInput.resolve(body, Map.of(), null);
    }
}
