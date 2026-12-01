package org.chthonios.cli.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.apache.camel.Exchange;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.chthonios.core.conf.Properties.SERVLET_CONTEXT_PATH;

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
    @Value(SERVLET_CONTEXT_PATH)
    String contextPath;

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
     * @param help    {@code true} to apply help-text formatting (e.g., code fences for Slack)
     * @return the formatted channel response string
     * @throws Exception if template processing fails
     */
    protected String formatChannelResponse(String channel, String text, boolean help) throws Exception {
        if ("console".equalsIgnoreCase(channel)) {
            return text;
        } else if ("slack".equalsIgnoreCase(channel)) {
            // return json as-is, assume is a slack block-kit from template
            if (text.trim().startsWith("{")) {
                return text.replace("\u001B[0m", "");
            }
            // return json wrapped in a block-kit expression
            Context context = new Context();
            var ticks = "";
            if (help) ticks = "```";
            context.setVariable("text", toJSON(ticks + text.replace("\u001B[0m", "") + ticks));
            var out = this.templateEngine.process("json/index.json.txt", context);
            out = out.replace(">.\n", "").replace(">.", "");
            return out;
        }

        Context context = new Context();
        context.setVariable("contextPath", contextPath);
        context.setVariable("text", text);
        var out = this.templateEngine.process("html/index.html.txt", context);
        out = out.replace(">.\n", "").replace(">.", "").replace("\u001B[0m", "");
        return out;
    }
}
