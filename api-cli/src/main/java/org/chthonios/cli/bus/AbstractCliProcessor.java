package org.chthonios.cli.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.apache.camel.Exchange;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.DurationUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import picocli.CommandLine;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Abstract base processor for all Chthonios CLI channel processors.
 *
 * <p>Extends {@link org.chthonios.core.bus.AbstractProcessor} with shared
 * CLI response formatting logic for the console, Slack, and web channels,
 * using Thymeleaf templates to render channel-appropriate output.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public abstract class AbstractCliProcessor extends AbstractProcessor {

    @Autowired
    protected SpringTemplateEngine templateEngine;

    /**
     * {@inheritDoc}
     *
     * <p>Default no-op implementation; concrete processors override this method.
     *
     * @param exchange the Camel exchange
     * @throws Exception if processing fails
     */
    public void process(Exchange exchange) throws Exception {
        // ignore
    }

    /**
     * Extracts Chthonios headers (those prefixed with {@code x-chth}) from the exchange.
     *
     * @param exchange the Camel exchange
     * @return an ordered map of Chthonios header key-value pairs
     * @throws Exception if header extraction fails
     */
    protected Map<String, String> getHeaders(Exchange exchange) throws Exception {
        var headers = new LinkedHashMap<String, String>();
        ;
        exchange.getIn().getHeaders().forEach((key, value) -> {
            if (key.startsWith("x-chth")) {
                headers.put(key, value.toString());
            }

        });
        return headers;
    }

    /**
     * Formats a plain-text response for the given channel.
     *
     * @param channel the target channel ({@code console}, {@code slack}, or web)
     * @param text    the plain-text response body
     * @return the formatted channel response string
     * @throws Exception if template processing fails
     */
    protected String formatChannelResponse(String channel, String text) throws Exception {
        return formatChannelResponse(channel, text, false);
    }

    /**
     * Formats a response for the given channel, optionally wrapping help text.
     *
     * <p>For Slack, JSON block-kit payloads are passed through as-is;
     * plain text is wrapped in a block-kit template. For web, an HTML template is applied.
     *
     * @param channel the target channel ({@code console}, {@code slack}, or web)
     * @param text    the response body
     * @param help    {@code true} for formatted help. Only trusted picocli help may supply HTML on the web.
     * @return the formatted channel response string
     * @throws Exception if template processing fails
     */
    protected String formatChannelResponse(String channel, String text, boolean help) throws Exception {
        String output = text == null ? "" : text;
        if ("console".equalsIgnoreCase(channel)) return output;
        output = output.replace("\u001B[0m", "");
        if ("slack".equalsIgnoreCase(channel)) {
            // return json as-is, assume is a slack block-kit from template
            if (!help && output.trim().startsWith("{")) return output;
            return slack(help ? output.replace(">.\n", "").replace(">.", "") : output, help);
        }
        return web(help ? output : HtmlUtils.htmlEscape(output, StandardCharsets.UTF_8.name()));
    }

    /**
     * Formats resource text, which is untrusted, in a fixed-width layout.
     *
     * @param channel the target channel ({@code console}, {@code slack}, or web)
     * @param text    the resource text
     * @return the formatted channel response string
     * @throws Exception if template processing fails
     */
    protected String formatData(String channel, String text) throws Exception {
        if ("console".equalsIgnoreCase(channel)) return text;
        return "slack".equalsIgnoreCase(channel) ? slack(text, true)
                : web(HtmlUtils.htmlEscape(text, StandardCharsets.UTF_8.name()));
    }

    /**
     * Formats what a service returned. The terminal gets it as is, to print or convert.
     *
     * @param channel the target channel ({@code console}, {@code slack}, or web)
     * @param body    the service's reply
     * @return the reply for the channel
     * @throws Exception if the reply cannot be written
     */
    protected Object formatResult(String channel, Object body) throws Exception {
        if ("console".equalsIgnoreCase(channel)) return body == null ? "" : body;
        if (body == null || "".equals(body)) return formatChannelResponse(channel, "No value.");
        return formatData(channel, body instanceof String text ? text : pretty(body));
    }

    /** Whether the caller wants the command's own layout rather than JSON or YAML. */
    protected static boolean isText(String format) {
        return format == null || format.isEmpty() || "text".equals(format) || "text/plain".equals(format);
    }

    /** Formats a value as indented JSON. */
    protected String pretty(Object body) {
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(body);
    }

    /** The text of a file. The HTTP layer has already parsed one that arrived as JSON or YAML. */
    protected String text(Object content) throws Exception {
        return content == null ? "" : content instanceof String text ? text : toJSON(content);
    }

    /** The argument or the file's text, or null when the caller gave neither. */
    protected String input(String argument, String file, Object content) throws Exception {
        if (argument != null && file != null) throw new BadRequestException("Use an argument or a file, not both.");
        return file == null ? argument : text(content);
    }

    /** Refuses options that the operation would silently ignore. */
    protected static void checkOptions(CommandLine.ParseResult parsed, Object operation, Set<String> used)
            throws BadRequestException {
        for (var option : parsed.matchedOptions()) {
            if (!used.contains(option.longestName()) && !"--output".equals(option.longestName())) {
                throw new BadRequestException(operation + " doesn't take " + String.join("/", option.names()) + ".");
            }
        }
    }

    /**
     * Reads a time as epoch milliseconds.
     *
     * @param option the option's name, for the error
     * @param given  an ISO 8601 time, a duration such as {@code 1h30m}, or epoch milliseconds
     * @param past   whether a duration counts back from now
     * @return epoch milliseconds, or null when nothing was given
     * @throws BadRequestException if the time has any other form
     */
    protected static String time(String option, String given, boolean past) throws BadRequestException {
        if (given == null) return null;
        try {
            if (given.matches("\\d+")) return String.valueOf(Long.parseLong(given));
            if (given.matches("(\\d+[smhdw])+")) {
                var duration = DurationUtils.toDuration(given);
                var now = Instant.now();
                return String.valueOf((past ? now.minus(duration) : now.plus(duration)).toEpochMilli());
            }
            return String.valueOf(Instant.parse(given).toEpochMilli());
        } catch (DateTimeException | ArithmeticException | NumberFormatException e) {
            throw new BadRequestException("Invalid " + option + ": " + given
                    + ". Use a time such as 2026-01-31T09:00:00Z, a duration such as 1h30m, or epoch milliseconds.");
        }
    }

    /** Parses {@code KEY=VALUE} arguments in the order given. Refuses a missing key and a key given twice. */
    protected static Map<String, String> pairs(List<String> given) throws BadRequestException {
        var pairs = new LinkedHashMap<String, String>();
        for (String pair : given) {
            int equals = pair.indexOf('=');
            if (equals < 1) throw new BadRequestException("Invalid pair: " + pair + ". Use KEY=VALUE.");
            if (pairs.put(pair.substring(0, equals), pair.substring(equals + 1)) != null) {
                throw new BadRequestException("Given twice: " + pair.substring(0, equals));
            }
        }
        return pairs;
    }

    private String web(String html) {
        Context context = new Context();
        context.setVariable("html", html);
        return templateEngine.process("html/index.html.txt", context);
    }

    private String slack(String text, boolean fixedWidth) throws Exception {
        var blocks = SlackText.sections(text, fixedWidth).stream()
                .map(section -> Map.of("type", "section", "text", Map.of("type", "mrkdwn", "text", section)))
                .toList();
        Context context = new Context();
        context.setVariable("blocks", toJSON(blocks));
        return templateEngine.process("json/index.json.txt", context);
    }
}
