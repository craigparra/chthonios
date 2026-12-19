package org.chthonios.message.transport.sms;

import java.util.List;
import java.util.regex.Pattern;

/** National or international destinations, an optional sender and literal text. */
public record SmsMessage(List<String> to, String from, String content) {
    private static final Pattern NUMBER = Pattern.compile("[0-9]+|\\+[1-9][0-9]{1,14}");

    /** Requires valid phone numbers, content and, when given, a valid sender. */
    public SmsMessage {
        if (to == null || to.isEmpty() || to.stream().anyMatch(number ->
                number == null || !NUMBER.matcher(number).matches())) {
            throw new IllegalArgumentException("Expected SMS destinations");
        }
        if (from != null && (from.isBlank() || from.chars().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("Invalid SMS sender");
        }
        if (content == null || content.isBlank()) throw new IllegalArgumentException("Expected SMS content");
        to = List.copyOf(to);
    }

    @Override public String toString() { return "SmsMessage"; }
}
