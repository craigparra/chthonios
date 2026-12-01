package org.chthonios.cli.style;

import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link HtmlStyle} and {@link MrkdwnStyle} enums.
 *
 * <p>Verifies that {@code on()}/{@code off()} return the expected HTML tags or Mrkdwn markup,
 * and that {@code defaultHtmlColorScheme()} constructs without throwing.
 *
 * @since 1.0.0
 */
class StyleTest {

    // -----------------------------------------------------------------------
    // HtmlStyle — on() / off()
    // -----------------------------------------------------------------------

    @Test
    void htmlStyle_bold_on_producesStrongTag() {
        assertEquals("<strong>", HtmlStyle.bold.on());
    }

    @Test
    void htmlStyle_bold_off_producesClosingStrongTag() {
        assertEquals("</strong>", HtmlStyle.bold.off());
    }

    @Test
    void htmlStyle_italic_on_producesEmTag() {
        assertEquals("<em>", HtmlStyle.italic.on());
    }

    @Test
    void htmlStyle_italic_off_producesClosingEmTag() {
        assertEquals("</em>", HtmlStyle.italic.off());
    }

    @Test
    void htmlStyle_underline_on_producesUTag() {
        assertEquals("<u>", HtmlStyle.underline.on());
    }

    @Test
    void htmlStyle_underline_off_producesClosingUTag() {
        assertEquals("</u>", HtmlStyle.underline.off());
    }

    @Test
    void htmlStyle_fgRed_on_producesSpanWithRedColor() {
        assertEquals("<span style=\"color:red\">", HtmlStyle.fg_red.on());
    }

    @Test
    void htmlStyle_fgRed_off_producesClosingSpanTag() {
        assertEquals("</span>", HtmlStyle.fg_red.off());
    }

    @Test
    void htmlStyle_fgGreen_on_producesSpanWithGreenColor() {
        assertEquals("<span style=\"color:green\">", HtmlStyle.fg_green.on());
    }

    @Test
    void htmlStyle_fgBlue_on_producesSpanWithBlueColor() {
        assertEquals("<span style=\"color:blue\">", HtmlStyle.fg_blue.on());
    }

    @Test
    void htmlStyle_fgYellow_on_producesSpanWithYellowColor() {
        assertEquals("<span style=\"color:yellow\">", HtmlStyle.fg_yellow.on());
    }

    @Test
    void htmlStyle_bgBlack_on_producesSpanWithBlackBackground() {
        assertEquals("<span style=\"background-color:black\">", HtmlStyle.bg_black.on());
    }

    @Test
    void htmlStyle_bgRed_on_producesSpanWithRedBackground() {
        assertEquals("<span style=\"background-color:red\">", HtmlStyle.bg_red.on());
    }

    @Test
    void htmlStyle_faint_on_producesSpanWithFaintClass() {
        // faint uses tag="span", cssStyle="", cssClass="faint"
        String result = HtmlStyle.faint.on();
        assertTrue(result.contains("class=\"faint\""), "faint.on() should include class=\"faint\", got: " + result);
    }

    @Test
    void htmlStyle_reset_on_producesPlainSpanTag() {
        // reset has no tag override → defaults to "span", no cssStyle, no cssClass
        assertEquals("<span>", HtmlStyle.reset.on());
    }

    @Test
    void htmlStyle_reset_off_producesClosingSpanTag() {
        assertEquals("</span>", HtmlStyle.reset.off());
    }

    // -----------------------------------------------------------------------
    // HtmlStyle — defaultHtmlColorScheme()
    // -----------------------------------------------------------------------

    @Test
    void htmlStyle_defaultHtmlColorScheme_doesNotThrow() {
        assertDoesNotThrow(
                () -> HtmlStyle.defaultHtmlColorScheme(CommandLine.Help.Ansi.ON),
                "defaultHtmlColorScheme(ANSI.ON) must not throw"
        );
    }

    @Test
    void htmlStyle_defaultHtmlColorScheme_off_doesNotThrow() {
        assertDoesNotThrow(
                () -> HtmlStyle.defaultHtmlColorScheme(CommandLine.Help.Ansi.OFF),
                "defaultHtmlColorScheme(ANSI.OFF) must not throw"
        );
    }

    @Test
    void htmlStyle_defaultHtmlColorScheme_returnsNonNullScheme() {
        var scheme = HtmlStyle.defaultHtmlColorScheme(CommandLine.Help.Ansi.ON);
        assertTrue(scheme != null, "ColorScheme must not be null");
    }

    // -----------------------------------------------------------------------
    // MrkdwnStyle — on() / off()
    // -----------------------------------------------------------------------

    @Test
    void mrkdwnStyle_bold_on_returnsEmptyString() {
        // bold is constructed with MrkdwnStyle("") — markup field is ""
        assertEquals("", MrkdwnStyle.bold.on(),
                "Mrkdwn bold.on() should return empty string (Slack uses *bold* inline, picocli style token is empty)");
    }

    @Test
    void mrkdwnStyle_bold_off_returnsEmptyString() {
        assertEquals("", MrkdwnStyle.bold.off(),
                "Mrkdwn bold.off() should return empty string");
    }

    @Test
    void mrkdwnStyle_italic_on_returnsEmptyString() {
        // italic is constructed with MrkdwnStyle("") — same pattern
        assertEquals("", MrkdwnStyle.italic.on());
    }

    @Test
    void mrkdwnStyle_italic_off_returnsEmptyString() {
        assertEquals("", MrkdwnStyle.italic.off());
    }

    @Test
    void mrkdwnStyle_reset_on_returnsEmptyString() {
        // reset has no constructor arg → markup defaults to ""
        assertEquals("", MrkdwnStyle.reset.on());
    }

    @Test
    void mrkdwnStyle_reset_off_returnsEmptyString() {
        assertEquals("", MrkdwnStyle.reset.off());
    }

    @Test
    void mrkdwnStyle_faint_on_returnsEmptyString() {
        assertEquals("", MrkdwnStyle.faint.on());
    }

    @Test
    void mrkdwnStyle_underline_on_returnsEmptyString() {
        assertEquals("", MrkdwnStyle.underline.on());
    }

    // -----------------------------------------------------------------------
    // MrkdwnStyle — defaultHtmlColorScheme()
    // -----------------------------------------------------------------------

    @Test
    void mrkdwnStyle_defaultHtmlColorScheme_doesNotThrow() {
        assertDoesNotThrow(
                () -> MrkdwnStyle.defaultHtmlColorScheme(CommandLine.Help.Ansi.ON),
                "MrkdwnStyle.defaultHtmlColorScheme(ANSI.ON) must not throw"
        );
    }

    @Test
    void mrkdwnStyle_defaultHtmlColorScheme_off_doesNotThrow() {
        assertDoesNotThrow(
                () -> MrkdwnStyle.defaultHtmlColorScheme(CommandLine.Help.Ansi.OFF),
                "MrkdwnStyle.defaultHtmlColorScheme(ANSI.OFF) must not throw"
        );
    }

    @Test
    void mrkdwnStyle_defaultHtmlColorScheme_returnsNonNullScheme() {
        var scheme = MrkdwnStyle.defaultHtmlColorScheme(CommandLine.Help.Ansi.OFF);
        assertTrue(scheme != null, "MrkdwnStyle ColorScheme must not be null");
    }

    // -----------------------------------------------------------------------
    // Symmetry: on()/off() are symmetric for tag-based styles
    // -----------------------------------------------------------------------

    @Test
    void htmlStyle_onOffPairs_areSymmetric() {
        // For all HtmlStyle values, off() should start with "</"
        for (HtmlStyle style : HtmlStyle.values()) {
            String off = style.off();
            assertTrue(off.startsWith("</"),
                    style.name() + ".off() should be a closing tag, got: " + off);
        }
    }
}
