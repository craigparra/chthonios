package org.chthonios.message.transport.sms;

import org.chthonios.message.spi.Field;
import org.chthonios.message.spi.MessageContext;
import org.chthonios.message.spi.MessageTransport;

import java.util.ArrayList;
import java.util.List;

/** Turns message fields into SMS messages. */
final class SmsTransport implements MessageTransport<SmsMessage> {
    private static final List<Field> FIELDS = List.of(
            new Field("to", null, String[].class),
            new Field("from", null, String.class),
            new Field("content", null, String.class));

    @Override public String name() { return "sms"; }
    @Override public Class<SmsMessage> attributes() { return SmsMessage.class; }
    @Override public List<Field> fields() { return FIELDS; }

    @Override public SmsMessage resolve(MessageContext input) {
        var fields = input.fields();
        var to = fields.get("to");
        var from = fields.get("from");
        var content = fields.get("content");
        if (to == null || !to.isArray() || content == null || !content.isString()
                || from != null && !from.isString()) {
            throw new IllegalArgumentException("Invalid SMS fields");
        }
        var numbers = new ArrayList<String>();
        for (var number : to) {
            if (!number.isString()) throw new IllegalArgumentException("Expected SMS destination");
            numbers.add(number.stringValue());
        }
        return new SmsMessage(numbers, from == null ? null : from.stringValue(), content.stringValue());
    }
}
