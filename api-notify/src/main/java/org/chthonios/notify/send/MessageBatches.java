package org.chthonios.notify.send;

import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.notify.plan.PlannedChannel;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Groups one round's attempts into api-message requests. Every request selects exactly one transport and one provider
 * instance explicitly, so api-message never falls back to its own defaults. Transports whose providers prepare one unit
 * per {@code to} target share a request of at most {@value #MAX_UNITS} distinct targets, where unit {@code n} is the
 * {@code n}th target; the others get one request per attempt with a single target, so one message never shows other
 * recipients' addresses.
 */
final class MessageBatches {
    static final int MAX_UNITS = 100;
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private MessageBatches() {}

    /** One channel to send for one recipient, with the provider instance resolved. */
    record Attempt(RecipientKey recipient, int channel, PlannedChannel planned, String provider, boolean fallback) {
        /** Returns the transport of the planned channel. */
        String transport() { return planned.transport(); }

        @Override public String toString() {
            return "Attempt[channel=" + channel + ", transport=" + planned.transport() + ", provider=" + provider
                    + ", fallback=" + fallback + "]";
        }
    }

    /** The attempt whose outcome api-message reports as {@code unit}. */
    record Slot(int unit, Attempt attempt) {}

    /** One api-message request for one transport and provider instance. */
    record Batch(String transport, String provider, List<Slot> slots, MessageRequest request) {
        @Override public String toString() {
            return "Batch[transport=" + transport + ", provider=" + provider + ", units=" + slots.size() + "]";
        }
    }

    /** Groups deliveries into as few messages as their transports allow. */
    static List<Batch> build(List<Attempt> attempts, NotifyContent content, Set<String> singleTargetTransports) {
        var groups = new LinkedHashMap<List<String>, List<Chunk>>();
        for (var attempt : attempts) {
            var chunks = groups.computeIfAbsent(List.of(attempt.transport(), attempt.provider()), k -> new ArrayList<>());
            boolean single = singleTargetTransports.contains(attempt.transport());
            // Multi-target: the first chunk with room that does not already hold this target.
            var open = single ? null : chunks.stream().filter(c -> c.accepts(attempt)).findFirst().orElse(null);
            if (open == null) {
                open = new Chunk();
                chunks.add(open);
            }
            open.add(attempt);
        }
        var batches = new ArrayList<Batch>();
        groups.forEach((key, chunks) -> chunks.forEach(chunk ->
                batches.add(batch(key.get(0), key.get(1), chunk.attempts, content))));
        return batches;
    }

    private static final class Chunk {
        final List<Attempt> attempts = new ArrayList<>();
        final Set<String> targets = new HashSet<>();

        /** Returns whether there is room for a delivery and its target is not already included. */
        boolean accepts(Attempt attempt) {
            return attempts.size() < MAX_UNITS && !targets.contains(attempt.planned().target());
        }

        /** Adds a delivery. */
        void add(Attempt attempt) {
            attempts.add(attempt);
            targets.add(attempt.planned().target());
        }
    }

    private static Batch batch(String transport, String provider, List<Attempt> chunk, NotifyContent content) {
        var slots = new ArrayList<Slot>();
        var targets = new HashSet<String>();
        ObjectNode branch = NODES.objectNode();
        var extension = content.extensions().get(transport);
        if (extension != null) extension.properties().forEach(field -> branch.set(field.getKey(), field.getValue().deepCopy()));
        var to = branch.putArray("to");
        for (var attempt : chunk) {
            if (!targets.add(attempt.planned().target())) throw new IllegalStateException("Duplicate target in batch");
            to.add(attempt.planned().target());
            slots.add(new Slot(slots.size() + 1, attempt));
        }
        branch.putObject("providers").putObject(provider);
        var transports = NODES.objectNode();
        transports.set(transport, branch);
        var request = new MessageRequest(Map.<String, JsonNode>of("content", NODES.stringNode(content.text()),
                "transports", transports));
        return new Batch(transport, provider, List.copyOf(slots), request);
    }
}
