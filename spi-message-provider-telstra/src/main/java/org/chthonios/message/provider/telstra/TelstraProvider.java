package org.chthonios.message.provider.telstra;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.message.spi.Delivery;
import org.chthonios.message.spi.DeliveryOutcome;
import org.chthonios.message.spi.DeliveryTarget;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.ProviderContext;
import org.chthonios.message.transport.sms.SmsMessage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Sends SMS messages through Telstra. */
record TelstraProvider(HttpAdapter adapter, int maxRecipients) implements MessageProvider<SmsMessage> {
    private static final HttpRequestContext POST = new HttpRequestContext(Map.of("Content-Type", "application/json"),
            null, "POST", "/messages", null);
    private static final Pattern SENDER = Pattern.compile("[a-zA-Z0-9]{1,11}");
    private static final Pattern NATIONAL = Pattern.compile("04[0-9]{8}");
    private static final Pattern UUID = Pattern.compile("(?i)[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    private static final Set<String> BEFORE_SUBMISSION = Set.of(
            "INVALID_REQUEST", "REPRESENTATION", "SIZE", "CAPACITY", "AUTHENTICATION", "CONNECT");
    private static final Set<String> ACCEPTED = Set.of("queued", "sent", "delivered");
    private static final DeliveryOutcome FAILED = new DeliveryOutcome("failed", null, "rejected");
    private static final DeliveryOutcome UNKNOWN = new DeliveryOutcome("unknown", null, "unconfirmed");

    @Override public List<Delivery> prepare(SmsMessage message, ProviderContext context) {
        var numbers = message.to();
        if (numbers.size() > maxRecipients || numbers.stream().anyMatch(number ->
                !number.startsWith("+") && !NATIONAL.matcher(number).matches())) {
            throw new IllegalArgumentException("Invalid Telstra recipients");
        }
        if (message.from() == null || !SENDER.matcher(message.from()).matches()) {
            throw new IllegalArgumentException("Expected Telstra sender");
        }
        var body = JsonNodeFactory.instance.objectNode()
                .put("from", message.from()).put("messageContent", message.content());
        if (numbers.size() == 1) body.put("to", numbers.getFirst());
        else numbers.forEach(body.putArray("to")::add);
        var tags = context.fields().get("tags");
        if (tags != null) {
            if (!tags.isArray() || tags.size() > 10) throw new IllegalArgumentException("Invalid Telstra tags");
            for (var tag : tags) {
                if (!tag.isString() || tag.stringValue().isBlank()) {
                    throw new IllegalArgumentException("Invalid Telstra tag");
                }
            }
            if (!tags.isEmpty()) body.set("tags", tags);
        }
        var request = POST.withJson(body);
        var correlation = context.correlationId();
        return List.of(new Delivery() {
            @Override public DeliveryTarget target() { return null; }

            @Override public DeliveryOutcome execute() {
                try {
                    return outcome(adapter.request(request, correlation).getBody(), numbers);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return UNKNOWN;
                } catch (Exception lost) {
                    return UNKNOWN;
                }
            }
        });
    }

    private static DeliveryOutcome outcome(HttpResponseContext reply, List<String> numbers) {
        var status = reply.status();
        if (status == null) return BEFORE_SUBMISSION.contains(reply.failure().code()) ? FAILED : UNKNOWN;
        if (status >= 400 && status < 500 && status != 408) return FAILED;
        if (reply.failure() != null || status < 200 || status >= 300) return UNKNOWN;
        var body = reply.body();
        if (body == null || body.has("errors") || !body.path("status").isString()
                || !ACCEPTED.contains(body.get("status").stringValue())) return UNKNOWN;

        // A group has one outcome. Require the full destination echo and one distinct UUID per recipient.
        var destinations = body.path("to");
        var ids = body.path("messageId");
        int count = numbers.size();
        if (!matchesCount(destinations, count) || !matchesCount(ids, count)) return UNKNOWN;
        var references = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < count; i++) {
            var destination = destinations.isArray() ? destinations.get(i) : destinations;
            var id = ids.isArray() ? ids.get(i) : ids;
            if (!destination.isString() || !numbers.get(i).equals(destination.stringValue()) || !id.isString()
                    || !UUID.matcher(id.stringValue()).matches() || !references.add(id.stringValue())) return UNKNOWN;
        }
        return new DeliveryOutcome("accepted", count == 1 ? references.first() : null, null);
    }

    private static boolean matchesCount(JsonNode node, int count) {
        return node.isArray() ? node.size() == count : count == 1 && node.isString();
    }
}
