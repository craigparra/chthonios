package org.chthonios.message.provider.slack;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.message.spi.Delivery;
import org.chthonios.message.spi.DeliveryOutcome;
import org.chthonios.message.spi.DeliveryTarget;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.ProviderContext;
import org.chthonios.message.transport.im.InstantMessage;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Sends instant messages to Slack. */
record SlackProvider(HttpAdapter adapter) implements MessageProvider<InstantMessage> {
    private static final HttpRequestContext POST = new HttpRequestContext(Map.of("Content-Type", "application/json"),
            null, "POST", "/chat.postMessage", null);
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{1,20}\\.[0-9]{1,9}");
    private static final Set<String> BEFORE_SUBMISSION = Set.of(
            "INVALID_REQUEST", "REPRESENTATION", "SIZE", "CAPACITY", "AUTHENTICATION", "CONNECT");
    private static final DeliveryOutcome FAILED = new DeliveryOutcome("failed", null, "rejected");
    private static final DeliveryOutcome UNKNOWN = new DeliveryOutcome("unknown", null, "unconfirmed");

    @Override public List<Delivery> prepare(InstantMessage message, ProviderContext context) {
        var fields = context.fields();
        var blocks = fields.get("blocks");
        if (blocks != null) {
            if (!blocks.isArray()) throw new IllegalArgumentException("Expected Slack blocks");
            for (var block : blocks) {
                if (!block.isObject()) throw new IllegalArgumentException("Expected Slack block object");
            }
        }
        var thread = fields.get("threadTs");
        if (thread != null && (!thread.isString() || thread.stringValue().isBlank())) {
            throw new IllegalArgumentException("Expected Slack thread timestamp");
        }
        var correlation = context.correlationId();
        // Share the private field snapshot. Copy large blocks into requests only for admitted units.
        return message.to().stream().<Delivery>map(channel -> new Delivery() {
            @Override public DeliveryTarget target() { return null; }

            @Override public DeliveryOutcome execute() {
                var body = JsonNodeFactory.instance.objectNode().put("channel", channel).put("text", message.content());
                if (blocks != null) body.set("blocks", blocks);
                if (thread != null) body.set("thread_ts", thread);
                try {
                    return outcome(adapter.request(POST.withJson(body), correlation).getBody());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return UNKNOWN;
                } catch (Exception lost) {
                    return UNKNOWN;
                }
            }
        }).toList();
    }

    private static DeliveryOutcome outcome(HttpResponseContext reply) {
        var status = reply.status();
        if (status == null) return BEFORE_SUBMISSION.contains(reply.failure().code()) ? FAILED : UNKNOWN;
        if (status >= 400 && status < 500) return FAILED;
        if (reply.failure() != null) return UNKNOWN;
        var body = reply.body();
        if (body == null || !body.path("ok").isBoolean()) return UNKNOWN;
        if (!body.get("ok").booleanValue()) return FAILED;
        if (status < 200 || status >= 300) return UNKNOWN;
        var ts = body.path("ts");
        return new DeliveryOutcome("accepted",
                ts.isString() && TIMESTAMP.matcher(ts.stringValue()).matches() ? ts.stringValue() : null, null);
    }
}
