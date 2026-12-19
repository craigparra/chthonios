package org.chthonios.notify.send;

import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.core.model.notify.DeliveryLine;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.notify.conf.NotifySettings;
import org.chthonios.notify.plan.PlannedChannel;
import org.chthonios.notify.plan.RecipientPlan;
import org.chthonios.notify.send.MessageBatches.Attempt;
import org.chthonios.notify.send.MessageBatches.Batch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.MESSAGE_STATUS;

/**
 * Sends planned channels through api-message in at most two rounds and reports per recipient.
 * <p>
 * Round 1 sends each recipient's primary channel and, when the primary's transport is not in the floor, the first floor
 * channel as well (the floor delivery). Round 2 runs once: after a {@code failed} primary, the next channel not yet
 * attempted; after a {@code failed} floor delivery (or a failed primary whose transport is in the floor), the next floor
 * channel not yet attempted. When both rules pick the same channel it is sent once. Nothing follows {@code unknown}.
 * Within a round at most {@value #CONCURRENCY} requests are in flight.
 * <p>
 * A lost reply leaves every unit of its request {@code unknown}, as does a reply whose units do not match the request.
 * A refusal before dispatch, a refused grant and a channel with no provider instance are {@code failed}. Addresses,
 * content, tokens and references are never logged.
 */
public final class Dispatcher {
    static final int CONCURRENCY = 4;
    static final String NO_PROVIDER = "no-provider";
    static final String NO_GRANT = "no-grant";
    static final String REFUSED = "refused";
    // api-message statuses that mean nothing was dispatched (docs/api-message.md "Replies and duplicate risk").
    private static final Set<String> BEFORE_DISPATCH = Set.of("400", "401", "403", "503");

    /** api-message's send, as {@code Messages.send(MessageRequest, Map)}. */
    @FunctionalInterface
    public interface Sender {
        RemoteExchange<DeliveryReport> send(MessageRequest request, Map<String, String> headers) throws Exception;
    }

    /** A bearer token for api-message ({@code message:send}) in the realm, fetched for each request. */
    @FunctionalInterface
    public interface Tokens {
        String bearer(String realm, String correlationId) throws Exception;
    }

    /**
     * One recipient's delivery lines in attempt order, and whether its floor was met: true when there is no floor or
     * some attempted line on a floor transport did not end {@code failed}.
     */
    public record Outcome(List<DeliveryLine> lines, boolean floorMet) {
        public Outcome {
            lines = List.copyOf(lines);
        }
    }

    private final Sender sender;
    private final Tokens tokens;
    private final Set<String> singleTargetTransports;
    private final Map<String, String> defaultProviders;

    public Dispatcher(Sender sender, Tokens tokens, NotifySettings settings) {
        if (sender == null || tokens == null || settings == null) throw new IllegalArgumentException("Missing dispatcher dependency");
        this.sender = sender;
        this.tokens = tokens;
        this.singleTargetTransports = settings.singleTargetTransports();
        this.defaultProviders = settings.defaultProviders();
    }

    public Map<RecipientKey, Outcome> send(String realm, List<RecipientPlan> plans, NotifyContent content,
                                           String correlationId) {
        if (plans == null || content == null || correlationId == null || correlationId.isBlank()) {
            throw new IllegalArgumentException("Invalid dispatch");
        }
        var recipients = new LinkedHashMap<RecipientKey, Progress>();
        for (var plan : plans) {
            if (plan == null || recipients.putIfAbsent(RecipientKey.of(plan), new Progress(plan)) != null) {
                throw new IllegalArgumentException("Invalid recipient plans");
            }
        }

        var first = new ArrayList<Attempt>();
        recipients.forEach((key, progress) -> progress.firstRound().forEach(i -> first.add(attempt(key, progress, i, false))));
        var outcomes = run(realm, first, content, correlationId);
        record(recipients, outcomes);

        if (!Thread.currentThread().isInterrupted()) {
            var second = new ArrayList<Attempt>();
            recipients.forEach((key, progress) -> progress.fallbackRound().forEach(i -> second.add(attempt(key, progress, i, true))));
            record(recipients, run(realm, second, content, correlationId));
        }

        var report = new LinkedHashMap<RecipientKey, Outcome>();
        recipients.forEach((key, progress) -> report.put(key, progress.outcome()));
        return report;
    }

    private Attempt attempt(RecipientKey key, Progress progress, int index, boolean fallback) {
        PlannedChannel planned = progress.plan.channels().get(index);
        String provider = planned.provider();
        if (provider == null || provider.isBlank()) provider = defaultProviders.get(planned.transport());
        if (provider != null && provider.isBlank()) provider = null;
        return new Attempt(key, index, planned, provider, fallback);
    }

    /** Records a round's lines; each recipient's lines stay in round order, then channel order within a round. */
    private static void record(Map<RecipientKey, Progress> recipients, Map<Attempt, DeliveryLine> outcomes) {
        outcomes.entrySet().stream().sorted(Comparator.comparingInt(e -> e.getKey().channel()))
                .forEach(e -> recipients.get(e.getKey().recipient()).lines.put(e.getKey().channel(), e.getValue()));
    }

    /** Sends one round and returns a line for every attempt. */
    private Map<Attempt, DeliveryLine> run(String realm, List<Attempt> attempts, NotifyContent content, String correlationId) {
        var lines = new LinkedHashMap<Attempt, DeliveryLine>();
        var sendable = new ArrayList<Attempt>();
        for (var attempt : attempts) {
            if (attempt.provider() == null) {
                lines.put(attempt, new DeliveryLine(attempt.transport(), null, "failed", null, NO_PROVIDER, attempt.fallback()));
            } else {
                sendable.add(attempt);
            }
        }
        var batches = MessageBatches.build(sendable, content, singleTargetTransports);
        if (batches.isEmpty()) return lines;
        var futures = new ArrayList<Future<Map<Attempt, DeliveryLine>>>();
        try (var pool = Executors.newFixedThreadPool(Math.min(CONCURRENCY, batches.size()))) {
            for (var batch : batches) futures.add(pool.submit(() -> deliver(realm, batch, correlationId)));
        }
        for (int i = 0; i < batches.size(); i++) {
            var future = futures.get(i);
            // A batch that never completed (the caller was interrupted) may or may not have been sent.
            lines.putAll(future.state() == Future.State.SUCCESS ? future.resultNow() : all(batches.get(i), "unknown", null));
        }
        return lines;
    }

    private Map<Attempt, DeliveryLine> deliver(String realm, Batch batch, String correlationId) {
        String token;
        try {
            token = tokens.bearer(realm, correlationId);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return all(batch, "failed", NO_GRANT);
        } catch (Exception unavailable) {
            return all(batch, "failed", NO_GRANT);
        }
        if (token == null || token.isBlank()) return all(batch, "failed", NO_GRANT);
        RemoteExchange<DeliveryReport> reply;
        try {
            reply = sender.send(batch.request(), Map.of("Authorization", "Bearer " + token, CORRELATION_ID, correlationId));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return all(batch, "unknown", null);
        } catch (Exception lost) {
            return all(batch, "unknown", null);
        }
        return outcomes(batch, reply);
    }

    /** Maps a reply to the batch's slots by unit number, or leaves them all unknown when it does not match. */
    private static Map<Attempt, DeliveryLine> outcomes(Batch batch, RemoteExchange<DeliveryReport> reply) {
        var report = reply == null ? null : reply.getBody();
        String status = reply == null ? null : reply.getHeader(MESSAGE_STATUS);
        if (report == null) return all(batch, "unknown", null);
        if (BEFORE_DISPATCH.contains(status) && report.deliveries().isEmpty()) return all(batch, "failed", REFUSED);
        if (!"200".equals(status) || report.deliveries().size() != batch.slots().size()) return all(batch, "unknown", null);
        var byUnit = new HashMap<Integer, DeliveryResult>();
        for (var result : report.deliveries()) {
            if (result.unit() > batch.slots().size() || byUnit.putIfAbsent(result.unit(), result) != null
                    || !batch.transport().equals(result.transport()) || !batch.provider().equals(result.provider())) {
                return all(batch, "unknown", null);
            }
        }
        var lines = new LinkedHashMap<Attempt, DeliveryLine>();
        for (var slot : batch.slots()) {
            var result = byUnit.get(slot.unit());
            var attempt = slot.attempt();
            lines.put(attempt, new DeliveryLine(attempt.transport(), batch.provider(), result.status(), result.reference(),
                    result.error(), attempt.fallback()));
        }
        return lines;
    }

    private static Map<Attempt, DeliveryLine> all(Batch batch, String status, String error) {
        var lines = new LinkedHashMap<Attempt, DeliveryLine>();
        for (var slot : batch.slots()) {
            var attempt = slot.attempt();
            lines.put(attempt, new DeliveryLine(attempt.transport(), batch.provider(), status, null, error, attempt.fallback()));
        }
        return lines;
    }

    /** One recipient's plan and its lines so far, keyed by channel index in attempt order. */
    private static final class Progress {
        final RecipientPlan plan;
        final Map<Integer, DeliveryLine> lines = new LinkedHashMap<>();
        private int floorDelivery = -1;

        Progress(RecipientPlan plan) { this.plan = plan; }

        boolean inFloor(int index) { return plan.floor().contains(plan.channels().get(index).transport()); }

        List<Integer> firstRound() {
            if (plan.channels().isEmpty()) return List.of();
            if (inFloor(0)) {
                floorDelivery = 0;
                return List.of(0);
            }
            for (int i = 1; i < plan.channels().size(); i++) {
                if (inFloor(i)) {
                    floorDelivery = i;
                    return List.of(0, i);
                }
            }
            return List.of(0);
        }

        List<Integer> fallbackRound() {
            var next = new TreeSet<Integer>();
            if (failed(0)) next(false).ifPresent(next::add);
            if (floorDelivery >= 0 && failed(floorDelivery)) next(true).ifPresent(next::add);
            return List.copyOf(next);
        }

        private boolean failed(int index) {
            var line = lines.get(index);
            return line != null && "failed".equals(line.status());
        }

        private Optional<Integer> next(boolean floorOnly) {
            for (int i = 1; i < plan.channels().size(); i++) {
                if (!lines.containsKey(i) && (!floorOnly || inFloor(i))) return Optional.of(i);
            }
            return Optional.empty();
        }

        Outcome outcome() {
            boolean floorMet = plan.floor().isEmpty() || lines.entrySet().stream()
                    .anyMatch(e -> inFloor(e.getKey()) && !"failed".equals(e.getValue().status()));
            return new Outcome(new ArrayList<>(lines.values()), floorMet);
        }
    }
}
