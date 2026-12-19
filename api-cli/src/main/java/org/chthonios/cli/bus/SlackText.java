package org.chthonios.cli.bus;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a reply into the sections that Slack accepts: at most 50 in a message, each up to 3000 characters.
 *
 * @since 1.0.0
 */
final class SlackText {

    private static final int MAX_SECTIONS = 50;
    private static final int MAX_LENGTH = 3000;
    private static final String FENCE = "```";
    private static final String CUT = "The rest of this reply is too long for Slack. Use --limit and --offset, or ask for less.";

    private SlackText() {
    }

    /**
     * @param text       plain text, which is escaped so that Slack shows it literally
     * @param fixedWidth whether to show the text in a code block
     * @return the mrkdwn text of each section, with at least one section
     */
    static List<String> sections(String text, boolean fixedWidth) {
        String fence = fixedWidth ? FENCE : "";
        int room = MAX_LENGTH - 2 * fence.length();
        var sections = new ArrayList<String>();
        var section = new StringBuilder();
        // A fence inside the text would end the code block early.
        for (String line : (fixedWidth ? text.replace(FENCE, "'''") : text).split("\n", -1)) {
            String escaped = escape(line);
            if (!section.isEmpty() && section.length() + 1 + escaped.length() > room) flush(sections, section, fence);
            if (!section.isEmpty()) section.append('\n');
            if (escaped.length() <= room) {
                section.append(escaped);
                continue;
            }
            line.codePoints().forEach(point -> {
                String character = escape(Character.toString(point));
                if (section.length() + character.length() > room) flush(sections, section, fence);
                section.append(character);
            });
        }
        if (!section.isEmpty()) flush(sections, section, fence);
        if (sections.isEmpty()) return List.of("(no output)");
        if (sections.size() <= MAX_SECTIONS) return sections;
        var kept = new ArrayList<>(sections.subList(0, MAX_SECTIONS - 1));
        kept.add(CUT);
        return kept;
    }

    private static void flush(List<String> sections, StringBuilder section, String fence) {
        if (!section.toString().isBlank()) sections.add(fence + section + fence);
        section.setLength(0);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
