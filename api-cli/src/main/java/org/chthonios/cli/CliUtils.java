package org.chthonios.cli;

import java.util.ArrayList;
import java.util.List;

// GitLab Duo prompt: write a java fragment that converts a plain string into an array of unix like arguments, preserving spaces inside quotes
/**
 * Utility class providing helper methods for Chthonios CLI processing.
 *
 * <p>Contains logic for parsing Unix-style command-line strings into argument arrays,
 * preserving whitespace inside single- and double-quoted tokens.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class CliUtils {
    /**
     * Parses a plain command-line string into an array of Unix-style arguments.
     *
     * <p>Whitespace inside single- or double-quoted tokens is preserved.
     * Escaped quote characters (backslash-prefixed) are handled correctly.
     *
     * @param commandLine the raw command-line string to parse
     * @return an array of argument tokens
     */
    public static String[] parseCommandLine(String commandLine) {
        List<String> arguments = new ArrayList<>();
        StringBuilder currentArgument = new StringBuilder();
        boolean insideQuotes = false;
        char quoteChar = 0;

        for (int i = 0; i < commandLine.length(); i++) {
            char c = commandLine.charAt(i);

            if ((c == '"' || c == '\'') && (i == 0 || commandLine.charAt(i - 1) != '\\')) {
                // Handle quotes (not escaped)
                if (insideQuotes && c == quoteChar) {
                    // Closing quote
                    insideQuotes = false;
                    quoteChar = 0;
                } else if (!insideQuotes) {
                    // Opening quote
                    insideQuotes = true;
                    quoteChar = c;
                } else {
                    // Different quote character inside quotes, treat as literal
                    currentArgument.append(c);
                }
            } else if (Character.isWhitespace(c) && !insideQuotes) {
                // Space outside quotes - end of argument
                if (!currentArgument.isEmpty()) {
                    arguments.add(currentArgument.toString());
                    currentArgument.setLength(0);
                }
            } else {
                // Regular character or escaped quote
                if (c == '\\' && i + 1 < commandLine.length() &&
                        (commandLine.charAt(i + 1) == '"' || commandLine.charAt(i + 1) == '\'')) {
                    // Skip the backslash for escaped quotes
                    continue;
                }
                currentArgument.append(c);
            }
        }

        // Add the last argument if there is one
        if (!currentArgument.isEmpty()) {
            arguments.add(currentArgument.toString());
        }

        return arguments.toArray(new String[0]);
    }
}
