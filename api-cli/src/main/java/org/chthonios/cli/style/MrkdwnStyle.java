package org.chthonios.cli.style;

import picocli.CommandLine;

/**
 * Picocli ANSI style implementation for Slack Mrkdwn markup.
 *
 * <p>Maps ANSI escape codes to Slack Mrkdwn markup tokens (bold, italic, underline, etc.)
 * to produce correctly formatted CLI output for the Slack channel.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public enum MrkdwnStyle implements CommandLine.Help.Ansi.IStyle {
    reset(), bold(""), faint(), italic(""), underline(), blink(), reverse();

    private String markup = "";

    MrkdwnStyle() {
    }

    MrkdwnStyle(String markup) {
        this.markup = markup;
    }

    /**
     * Builds the default Mrkdwn colour scheme for picocli help output.
     *
     * @param ansi the ANSI mode
     * @return the configured {@code ColorScheme} with Mrkdwn styling
     */
    public static CommandLine.Help.ColorScheme defaultHtmlColorScheme(CommandLine.Help.Ansi ansi) {

        var cs = new CommandLine.Help.ColorScheme.Builder(ansi)
                .commands(MrkdwnStyle.bold)
                .options(MrkdwnStyle.italic)
                .parameters(MrkdwnStyle.underline)
                .optionParams(MrkdwnStyle.italic)
                .errors(MrkdwnStyle.bold)
                .stackTraces(MrkdwnStyle.italic).build();
        return cs;
    }

    @Override
    /**
     * Returns the Mrkdwn opening markup for this style.
     *
     * @return the opening markup string
     */
    public String on() {
        return this.markup;
    }

    @Override
    public String off() {
        return this.markup;
    }
}
