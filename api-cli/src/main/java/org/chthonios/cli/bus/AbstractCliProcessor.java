package org.chthonios.cli.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.apache.camel.Exchange;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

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
