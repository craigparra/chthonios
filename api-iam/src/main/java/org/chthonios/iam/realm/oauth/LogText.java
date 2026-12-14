package org.chthonios.iam.realm.oauth;

/**
 * Makes text that a caller chose, such as a username, safe to put in a log line.
 *
 * @since 1.0.0
 */
public final class LogText {

    private static final int MAX = 256;

    private LogText() {
    }

    /**
     * Writes out quotes and the characters that end a line, reorder text or cannot be seen, which could make one line
     * look like another. Put the result between single quotes.
     *
     * @param text the text
     * @return the text on one line, cut when it is longer than a name can be
     */
    public static String printable(String text) {
        StringBuilder result = new StringBuilder();
        text.codePoints().limit(MAX).forEach(c -> {
            boolean plain = switch (Character.getType(c)) {
                case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                     Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> false;
                default -> c != '\'' && c != '\\';
            };
            if (plain) {
                result.appendCodePoint(c);
            } else {
                result.append("\\u%04x".formatted(c));
            }
        });
        return result.toString();
    }
}
