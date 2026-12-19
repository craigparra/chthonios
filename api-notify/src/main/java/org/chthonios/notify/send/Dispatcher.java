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

import java.time.Clock;
import java.time.Instant;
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
import java.util.concurrent.Semaphore;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.MESSAGE_STATUS;

/**
 * Sends planned channels through api-message in at most two rounds and reports per recipient.
 * <p>
 * Round 1 sends each recipient's primary channel and, when the primary's transport is not in the floor, the first floor
 * channel as well (the floor delivery). Round 2 runs once: after a {@code failed} primary, the next channel not yet
 * attempted; after a {@code failed} floor delivery (or a failed primary whose transport is in the floor), the next floor
 * channel not yet attempted. When both rules pick the same channel it is sent once. Nothing follows {@code unknown}.
 * Within a round at most {@value #CONCURRENCY} requests are in flight, and across all notifications at most
 * {@code max-in-flight}. Each round fetches one bearer, shared by its requests, and fetches another only when that one
 * is about to expire.
 * <p>
 * A lost reply leaves every unit of its request {@code unknown}, as does a reply whose units (count, numbers,
 * transport, provider or a reported target) do not match the request.
 * A refusal before dispatch, a refused grant and a channel with no provider instance are {@code failed}. Addresses,
 * content, tokens and references are never logged.
 */
public final class Dispatcher {
    static final int CONCURRENCY = 4;
    static final String NO_PROVIDER = "no-provider";
    static final String NO_GRANT = "no-grant";
    static final String REFUSED = "refused";
    static final long EXPIRY_MARGIN_SECONDS = 10;
    // api-message statuses that mean nothing was dispatched (docs/messaging/message.md "Replies and duplicate risk").
    private static final Set<String> BEFORE_DISPATCH = Set.of("400", "401", "403", "503");

    /** api-message's send, as {@code Messages.send(MessageRequest, Map)}. */
    @FunctionalInterface
    public interface Sender {
        /** Sends one message to the message service. */
        RemoteExchange<DeliveryReport> send(MessageRequest request, Map<String, String> headers) throws Exception;
    }

    /** A bearer token for api-message ({@code message:send}) in the realm, such as {@link ClientGrant#grant}. */
    @FunctionalInterface
    public interface Tokens {
        /** Returns a token for sending in a realm. */
        ClientGrant.Bearer bearer(String realm, String correlationId) throws Exception;
    }

    /**
     * One recipient's delivery lines in attempt order, and whether its floor was met: true when there is no floor or
     * some attempted line on a floor transport did not end {@code failed}.
     */
    public record Outcome(List<DeliveryLine> lines, boolean floorMet) {
        /** Copies the delivery lines. */
        public Outcome {
            lines = List.copyOf(lines);
        }
    }

    private final Sender sender;
    private final Tokens tokens;
    private final Set<String> singleTargetTransports;
    private final Map<String, String> defaultProviders;
    private final Semaphore inFlight;
    private final Clock clock;

    /** Creates the dispatcher with the system clock. */
    public Dispatcher(Sender sender, Tokens tokens, NotifySettings settings) {
        this(sender, tokens, settings, Clock.systemUTC());
    }

    Dispatcher(Sender sender, Tokens tokens, NotifySettings settings, Clock clock) {
        if (sender == null || tokens == null || settings == null || clock == null) {
            throw new IllegalArgumentException("Missing dispatcher dependency");
        }
        this.sender = sender;
        this.tokens = tokens;
        this.singleTargetTransports = settings.singleTargetTransports();
        this.defaultProviders = settings.defaultProviders();
        this.inFlight = new Semaphore(settings.maxInFlight(), true);
        this.clock = clock;
    }

    /**
     * Sends a notification to every recipient, trying the next channel where one fails. Returns each recipient's
     * outcome.
     */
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
        var bearer = new RoundBearer(realm, correlationId);
        var futures = new ArrayList<Future<Map<Attempt, DeliveryLine>>>();
        try (var pool = Executors.newFixedThreadPool(Math.min(CONCURRENCY, batches.size()))) {
            for (var batch : batches) futures.add(pool.submit(() -> deliver(bearer, batch, correlationId)));
        }
        for (int i = 0; i < batches.size(); i++) {
            var future = futures.get(i);
            // A batch that never completed (the caller was interrupted) may or may not have been sent.
            lines.putAll(future.state() == Future.State.SUCCESS ? future.resultNow() : all(batches.get(i), "unknown", null));
        }
        return lines;
    }

    private Map<Attempt, DeliveryLine> deliver(RoundBearer bearer, Batch batch, String correlationId) {
        try {
            inFlight.acquire();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return all(batch, "unknown", null);
        }
        try {
            String token = bearer.token();
            if (token == null) return all(batch, "failed", NO_GRANT);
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
        } finally {
            inFlight.release();
        }
    }

    /**
     * One round's bearer, shared by its requests. It is fetched on first use and again only when it is within
     * {@value #EXPIRY_MARGIN_SECONDS} seconds (or half its lifetime, if shorter) of expiring. A refused grant is not
     * retried within the round.
     */
    private final class RoundBearer {
        private final String realm;
        private final String correlationId;
        private String token;
        private Instant renewAt;
        private boolean refused;

        RoundBearer(String realm, String correlationId) {
            this.realm = realm;
            this.correlationId = correlationId;
        }

        /** The token, or null when the grant was refused. */
        synchronized String token() {
            if (refused) return null;
            if (token != null && clock.instant().isBefore(renewAt)) return token;
            token = null;
            try {
                var bearer = tokens.bearer(realm, correlationId);
                if (bearer == null) throw new IllegalStateException("Missing bearer");
                long margin = Math.min(EXPIRY_MARGIN_SECONDS, bearer.expiresIn() / 2);
                renewAt = clock.instant().plusSeconds(bearer.expiresIn() - margin);
                token = bearer.token();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                refused = true;
            } catch (Exception unavailable) {
                refused = true;
            }
            return token;
        }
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
                    || !batch.transport().equals(result.transport()) || !batch.provider().equals(result.provider())
                    || result.target() != null
                    && !result.target().equals(batch.slots().get(result.unit() - 1).attempt().planned().target())) {
                return all(batch, "unknown", null);
            }
        }
        // Every slot must have its own unit number in the reply.
        if (byUnit.size() != batch.slots().size()
                || batch.slots().stream().anyMatch(slot -> !byUnit.containsKey(slot.unit()))) {
            return all(batch, "unknown", null);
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

        /** Returns whether a channel counts towards the required transports. */
        boolean inFloor(int index) { return plan.floor().contains(plan.channels().get(index).transport()); }

        /** Returns the channels to try first: the preferred one, and the first required one if that differs. */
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

        /** Returns the channels to try after a failure. */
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

        /**
         * Returns the deliveries so far and whether a required transport was reached. An unknown result counts as
         * reached.
         */
        Outcome outcome() {
            boolean floorMet = plan.floor().isEmpty() || lines.entrySet().stream()
                    .anyMatch(e -> inFloor(e.getKey()) && !"failed".equals(e.getValue().status()));
            return new Outcome(new ArrayList<>(lines.values()), floorMet);
        }
    }
}
