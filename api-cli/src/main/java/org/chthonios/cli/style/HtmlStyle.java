package org.chthonios.cli.style;

import org.apache.commons.lang3.StringUtils;
import picocli.CommandLine;

/**
 * Picocli ANSI style implementation that maps ANSI escape codes to HTML tags.
 *
 * <p>Used to produce HTML-coloured CLI output for the web channel,
 * wrapping styled tokens in {@code <span>}, {@code <strong>}, {@code <em>}, and {@code <u>} elements.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public enum HtmlStyle implements CommandLine.Help.Ansi.IStyle {
    reset(), bold("strong"), faint("span", "", "faint"), italic("em"), underline("u"), blink(), reverse(),
    fg_black("span", "color:black"), fg_red("span", "color:red"), fg_green("span", "color:green"), fg_yellow("span", "color:yellow"), fg_blue("span", "color:blue"), fg_magenta("span", "color:magenta"), fg_cyan("span", "color:cyan"), fg_white("span", "color:white"),
    bg_black("span", "background-color:black"), bg_red("span", "background-color:red"), bg_green("span", "background-color:green"), bg_yellow("span", "background-color:yellow"), bg_blue("span", "background-color:blue"), bg_magenta("span", "background-color:magenta"), bg_cyan("span", "background-color:cyan"), bg_white("span", "background-color:white"),
    ;

    private String tag = "span";
    private String cssStyle = "";
    private String cssClass = "";

    HtmlStyle() {

    }

    HtmlStyle(String tag) {
        this.tag = tag;
    }

    HtmlStyle(String tag, String cssStyle) {
        this.tag = tag;
        this.cssStyle = cssStyle;
    }

    HtmlStyle(String tag, String cssStyle, String cssClass) {
        this.tag = tag;
        this.cssStyle = cssStyle;
        this.cssClass = cssClass;
    }

    /**
     * Builds the default HTML colour scheme for picocli help output.
     *
     * @param ansi the ANSI mode
     * @return the configured {@code ColorScheme} with HTML styling
     */
    public static CommandLine.Help.ColorScheme defaultHtmlColorScheme(CommandLine.Help.Ansi ansi) {
        var cs = new CommandLine.Help.ColorScheme.Builder(ansi)
                .commands(HtmlStyle.bold)
                .options(HtmlStyle.fg_yellow)
                .parameters(HtmlStyle.fg_yellow)
                .optionParams(HtmlStyle.italic)
                .errors(HtmlStyle.fg_red, HtmlStyle.bold)
                .stackTraces(HtmlStyle.italic).build();
        return cs;
    }

    @Override
    /**
     * Returns the HTML opening tag for this style.
     *
     * @return the HTML opening tag string
     */
    public String on() {
        return "<" + this.tag + (StringUtils.isNotEmpty(cssStyle) ? " style=\"" + cssStyle + "\"" : "") + (StringUtils.isNotEmpty(cssClass) ? " class=\"" + cssClass + "\"" : "") + ">";
    }

    @Override
    /**
     * Returns the HTML closing tag for this style.
     *
     * @return the HTML closing tag string
     */
    public String off() {
        return "</" + this.tag + ">";
    }
}
