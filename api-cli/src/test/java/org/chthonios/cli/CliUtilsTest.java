package org.chthonios.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link CliUtils#parseCommandLine(String)}.
 *
 * <p>Exercises the Unix-style tokeniser: simple args, double-quoted strings,
 * single-quoted strings, escaped quotes, empty input, single tokens, and mixed types.
 *
 * @since 1.0.0
 */
class CliUtilsTest {

    // -----------------------------------------------------------------------
    // Parameterised happy-path cases
    // -----------------------------------------------------------------------

    static Stream<Arguments> parseCommandLineCases() {
        return Stream.of(
                // simple space-separated args
                Arguments.of("simple space-separated",
                        "encrypt hello world",
                        new String[]{"encrypt", "hello", "world"}),

                // double-quoted string with embedded spaces
                Arguments.of("double-quoted with spaces",
                        "encrypt \"hello world\"",
                        new String[]{"encrypt", "hello world"}),

                // single-quoted string with embedded spaces
                Arguments.of("single-quoted with spaces",
                        "encrypt 'hello world'",
                        new String[]{"hello world"}.length == 1
                                ? new String[]{"encrypt", "hello world"}
                                : new String[]{"encrypt", "hello world"}),

                // multiple double-quoted tokens
                Arguments.of("multiple double-quoted tokens",
                        "\"foo bar\" \"baz qux\"",
                        new String[]{"foo bar", "baz qux"}),

                // single arg with no spaces
                Arguments.of("single arg",
                        "encrypt",
                        new String[]{"encrypt"}),

                // mixed: plain + double-quoted + plain
                Arguments.of("mixed plain and quoted",
                        "ctl encrypt \"my secret\" --passphrase pass123",
                        new String[]{"ctl", "encrypt", "my secret", "--passphrase", "pass123"}),

                // leading and trailing spaces are ignored
                Arguments.of("leading and trailing spaces",
                        "  encrypt  hello  ",
                        new String[]{"encrypt", "hello"}),

                // passphrase option with quoted value
                Arguments.of("passphrase option with quoted value",
                        "encrypt secretval -p \"my passphrase\"",
                        new String[]{"encrypt", "secretval", "-p", "my passphrase"})
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("parseCommandLineCases")
    void parseCommandLine_parameterized(String label, String input, String[] expected) {
        String[] actual = CliUtils.parseCommandLine(input);
        assertArrayEquals(expected, actual, "Failed case: " + label);
    }

    // -----------------------------------------------------------------------
    // Empty / blank input
    // -----------------------------------------------------------------------

    @Test
    void parseCommandLine_emptyString_returnsEmptyArray() {
        String[] result = CliUtils.parseCommandLine("");
        assertEquals(0, result.length, "Expected empty array for empty input");
    }

    @Test
    void parseCommandLine_whitespaceOnly_returnsEmptyArray() {
        String[] result = CliUtils.parseCommandLine("   ");
        assertEquals(0, result.length, "Expected empty array for whitespace-only input");
    }

    // -----------------------------------------------------------------------
    // Single-quoted strings
    // -----------------------------------------------------------------------

    @Test
    void parseCommandLine_singleQuotedWithSpaces_preservesSpaces() {
        String[] result = CliUtils.parseCommandLine("encrypt 'hello world'");
        assertArrayEquals(new String[]{"encrypt", "hello world"}, result);
    }

    @Test
    void parseCommandLine_singleQuotedWithDoubleQuoteInside_treatsAsLiteral() {
        // A double-quote inside single-quoted token is a literal character
        String[] result = CliUtils.parseCommandLine("echo 'say \"hi\"'");
        assertArrayEquals(new String[]{"echo", "say \"hi\""}, result);
    }

    // -----------------------------------------------------------------------
    // Escaped quotes
    // -----------------------------------------------------------------------

    @Test
    void parseCommandLine_escapedDoubleQuote_includesQuoteInToken() {
        // Backslash-escaped double quote: the backslash is stripped, quote is appended
        String[] result = CliUtils.parseCommandLine("encrypt it\\'s");
        // The backslash is consumed; the apostrophe/single-quote is included as a literal
        assertEquals(2, result.length);
        assertEquals("encrypt", result[0]);
        // The backslash is skipped, so the value becomes "it's" without a literal backslash
        assertEquals("it's", result[1]);
    }

    // -----------------------------------------------------------------------
    // Double-quoted string that contains a single-quote (treated as literal)
    // -----------------------------------------------------------------------

    @Test
    void parseCommandLine_doubleQuotedContainingSingleQuote_treatsAsLiteral() {
        String[] result = CliUtils.parseCommandLine("echo \"it's fine\"");
        assertArrayEquals(new String[]{"echo", "it's fine"}, result);
    }

    // -----------------------------------------------------------------------
    // Tab character as whitespace delimiter
    // -----------------------------------------------------------------------

    @Test
    void parseCommandLine_tabSeparated_splitsCorrectly() {
        String[] result = CliUtils.parseCommandLine("encrypt\thello");
        assertArrayEquals(new String[]{"encrypt", "hello"}, result);
    }
}
