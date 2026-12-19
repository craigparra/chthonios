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
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class DispatcherTest {
    private static final Map<String, String> DEFAULT_PROVIDERS = Map.of("mail", "smtp", "sms", "telstra", "inbox", "native");
    private static final NotifyContent TEXT = new NotifyContent("Deploy failed", Map.of());

    /** A fake api-message: records every request and answers through {@code reply}. */
    static final class FakeMessages implements Dispatcher.Sender {
        final List<MessageRequest> requests = Collections.synchronizedList(new ArrayList<>());
        final List<Map<String, String>> headers = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger maxInFlight = new AtomicInteger();
        volatile CountDownLatch arrived = new CountDownLatch(0);
        volatile CountDownLatch release = new CountDownLatch(0);
        final Reply reply;

        FakeMessages(Reply reply) { this.reply = reply; }

        @Override public RemoteExchange<DeliveryReport> send(MessageRequest request, Map<String, String> headers)
                throws Exception {
            requests.add(request);
            this.headers.add(headers);
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            try {
                arrived.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS), "released");
                return reply.apply(new Sent(request));
            } finally {
                inFlight.decrementAndGet();
            }
        }

        List<Sent> sent() { return requests.stream().map(Sent::new).toList(); }
    }

    interface Reply {
        RemoteExchange<DeliveryReport> apply(Sent sent) throws Exception;
    }

    /** One request as api-message would read it. */
    record Sent(MessageRequest request) {
        JsonNode branch() {
            var transports = request.fields().get("transports");
            assertEquals(1, transports.size(), "exactly one transport per request");
            return transports.get(transport());
        }

        String transport() { return request.fields().get("transports").propertyNames().iterator().next(); }

        String provider() {
            var providers = branch().get("providers");
            assertEquals(1, providers.size(), "exactly one provider per request");
            return providers.propertyNames().iterator().next();
        }

        List<String> to() {
            var to = new ArrayList<String>();
            branch().get("to").forEach(t -> to.add(t.stringValue()));
            return to;
        }
    }

    /** A reply giving each target the status {@code statusOf} chooses, in unit order. */
    static RemoteExchange<DeliveryReport> reply(Sent sent, Function<String, String> statusOf) {
        var results = new ArrayList<DeliveryResult>();
        var to = sent.to();
        for (int i = 0; i < to.size(); i++) {
            String status = statusOf.apply(to.get(i));
            results.add(new DeliveryResult(i + 1, sent.transport(), sent.provider(), null, status,
                    "accepted".equals(status) ? "ref-" + to.get(i) : null,
                    "accepted".equals(status) ? null : "failed".equals(status) ? "rejected" : "timeout"));
        }
        return status(200, new DeliveryReport(results.stream().allMatch(r -> "accepted".equals(r.status())), results));
    }

    static RemoteExchange<DeliveryReport> status(int status, DeliveryReport report) {
        var exchange = new RemoteExchange<DeliveryReport>(report);
        exchange.setHeader("x-chth-message-status", Integer.toString(status));
        return exchange;
    }

    static Dispatcher dispatcher(FakeMessages messages, Map<String, String> defaultProviders) {
        var settings = new NotifySettings(Map.of(), null, defaultProviders, null);
        return new Dispatcher(messages, (realm, correlation) -> new ClientGrant.Bearer("token-" + realm, 300), settings);
    }

    static RecipientPlan person(String subject, Set<String> floor, PlannedChannel... channels) {
        return new RecipientPlan(subject, null, List.of(channels), List.of(), false, floor);
    }

    static PlannedChannel ch(String transport, String provider, String target) {
        return new PlannedChannel(transport, provider, target);
    }

    static List<DeliveryLine> lines(Map<RecipientKey, Dispatcher.Outcome> report, String subject) {
        return report.get(new RecipientKey(subject, null)).lines();
    }

    static DeliveryLine line(Map<RecipientKey, Dispatcher.Outcome> report, String subject) {
        var lines = lines(report, subject);
        assertEquals(1, lines.size());
        return lines.get(0);
    }

    static List<String> statuses(Map<RecipientKey, Dispatcher.Outcome> report, String subject) {
        return lines(report, subject).stream().map(DeliveryLine::status).toList();
    }

    static boolean hasFallback(Map<RecipientKey, Dispatcher.Outcome> report, String subject) {
        return lines(report, subject).stream().anyMatch(DeliveryLine::fallback);
    }

    @Test
    void chunkMapAndFallback() throws Exception {
        var messages = new FakeMessages(sent -> {
            if (sent.to().contains("U150")) throw new IOException("Message exchange failed"); // second im chunk lost
            return reply(sent, target -> switch (target) {
                case "m1@example.org" -> "failed";
                case "m2@example.org" -> "unknown";
                default -> "accepted";
            });
        });
        var plans = new ArrayList<RecipientPlan>();
        IntStream.range(0, 250).forEach(i -> plans.add(person("im-" + i, Set.of(),
                ch("im", "slack-ops", "U" + i), ch("inbox", null, "user:im-" + i))));
        plans.add(person("mail-1", Set.of(), ch("mail", null, "m1@example.org"), ch("sms", null, "+61400000001")));
        plans.add(person("mail-2", Set.of(), ch("mail", null, "m2@example.org"), ch("sms", null, "+61400000002")));
        plans.add(person("mail-3", Set.of(), ch("mail", null, "m3@example.org")));

        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", plans, TEXT, "corr-1");

        var imChunkSizes = messages.sent().stream().filter(s -> "im".equals(s.transport()))
                .map(s -> s.to().size()).sorted(Comparator.reverseOrder()).toList();
        assertEquals(List.of(100, 100, 50), imChunkSizes);
        assertEquals("unknown", line(report, "im-150").status());
        assertFalse(hasFallback(report, "im-150"));
        assertEquals(List.of("failed", "accepted"), statuses(report, "mail-1"));
        assertTrue(lines(report, "mail-1").get(1).fallback());
        assertEquals(List.of("unknown"), statuses(report, "mail-2"));

        // Other chunks report normally and map by unit to the right recipient.
        var im42 = line(report, "im-42");
        assertEquals("accepted", im42.status());
        assertEquals("ref-U42", im42.reference());
        assertEquals("slack-ops", im42.provider());
        assertFalse(im42.fallback());
        assertEquals("ref-U249", line(report, "im-249").reference());
        assertEquals("unknown", line(report, "im-100").status());
        assertEquals("unknown", line(report, "im-199").status());
        assertEquals("accepted", line(report, "im-200").status());

        // Mail is one request per recipient; the fallback round sends only to mail-1.
        var mail = messages.sent().stream().filter(s -> "mail".equals(s.transport())).toList();
        assertEquals(3, mail.size());
        mail.forEach(s -> { assertEquals(1, s.to().size()); assertEquals("smtp", s.provider()); });
        var sms = messages.sent().stream().filter(s -> "sms".equals(s.transport())).toList();
        assertEquals(1, sms.size());
        assertEquals(List.of("+61400000001"), sms.get(0).to());
        assertEquals("telstra", sms.get(0).provider());
        assertEquals("telstra", lines(report, "mail-1").get(1).provider());
        assertEquals("rejected", lines(report, "mail-1").get(0).error());
        assertEquals(List.of("accepted"), statuses(report, "mail-3"));
        assertEquals(0, messages.sent().stream().filter(s -> "inbox".equals(s.transport())).count());
        assertEquals(3 + 3 + 1, messages.requests.size());
        assertTrue(report.values().stream().allMatch(Dispatcher.Outcome::floorMet));
    }

    @Test
    void explicitSelectionHeadersAndExtensions() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "accepted"));
        var mailFields = JsonNodeFactory.instance.objectNode().put("subject", "Release 42");
        var content = new NotifyContent("Deploy failed", Map.of("mail", mailFields));

        dispatcher(messages, DEFAULT_PROVIDERS).send("partner",
                List.of(person("alice", Set.of(), ch("mail", null, "a@example.org")),
                        person("bob", Set.of(), ch("inbox", null, "user:bob"))), content, "corr-2");

        assertEquals(2, messages.requests.size());
        for (int i = 0; i < 2; i++) {
            var fields = messages.requests.get(i).fields();
            assertEquals(Set.of("content", "transports"), fields.keySet());
            assertEquals("Deploy failed", fields.get("content").stringValue());
            assertEquals("Bearer token-partner", messages.headers.get(i).get("Authorization"));
            assertEquals("corr-2", messages.headers.get(i).get("x-chth-correlation-id"));
        }
        var mail = messages.sent().stream().filter(s -> "mail".equals(s.transport())).findFirst().orElseThrow();
        assertEquals("Release 42", mail.branch().get("subject").stringValue());
        assertTrue(mail.branch().get("providers").get("smtp").isEmpty());
        var inbox = messages.sent().stream().filter(s -> "inbox".equals(s.transport())).findFirst().orElseThrow();
        assertNull(inbox.branch().get("subject"));
        assertEquals("native", inbox.provider());
        assertEquals(List.of("user:bob"), inbox.to());
    }

    static List<RecipientPlan> mailPlans(String prefix, int count) {
        return IntStream.range(0, count).mapToObj(i -> person(prefix + i, Set.of(),
                ch("mail", null, prefix + i + "@example.org"))).toList();
    }

    @Test
    void atMostFourInFlight() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "accepted"));
        messages.arrived = new CountDownLatch(4);
        messages.release = new CountDownLatch(1);
        var dispatch = CompletableFuture.supplyAsync(() ->
                dispatcher(messages, DEFAULT_PROVIDERS).send("default", mailPlans("p", 12), TEXT, "corr-3"));

        assertTrue(messages.arrived.await(10, TimeUnit.SECONDS), "four requests run at once");
        assertEquals(4, messages.inFlight.get());
        messages.release.countDown();
        var report = dispatch.get(10, TimeUnit.SECONDS);

        assertEquals(12, messages.requests.size());
        assertEquals(4, messages.maxInFlight.get());
        assertEquals(12, report.size());
    }

    @Test
    void sharedLimitAcrossNotifications() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "accepted"));
        messages.arrived = new CountDownLatch(6);
        messages.release = new CountDownLatch(1);
        var dispatcher = new Dispatcher(messages, (realm, correlation) -> new ClientGrant.Bearer("t", 300),
                new NotifySettings(Map.of(), null, DEFAULT_PROVIDERS, 6));
        var dispatches = IntStream.range(0, 3).mapToObj(n -> CompletableFuture.supplyAsync(() ->
                dispatcher.send("default", mailPlans("n" + n + "-", 8), TEXT, "corr-" + n))).toList();

        assertTrue(messages.arrived.await(10, TimeUnit.SECONDS), "the shared limit is reached");
        assertEquals(6, messages.inFlight.get());
        messages.release.countDown();
        for (var dispatch : dispatches) assertEquals(8, dispatch.get(10, TimeUnit.SECONDS).size());

        assertEquals(24, messages.requests.size());
        assertEquals(6, messages.maxInFlight.get());
    }

    @Test
    void maxInFlightMustBePositive() {
        assertEquals(16, new NotifySettings(Map.of()).maxInFlight());
        assertThrows(IllegalArgumentException.class, () -> new NotifySettings(Map.of(), null, null, 0));
    }

    @Test
    void oneBearerPerRound() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> t.startsWith("f") ? "failed" : "accepted"));
        var calls = new AtomicInteger();
        var dispatcher = new Dispatcher(messages, (realm, correlation) ->
                new ClientGrant.Bearer("t" + calls.incrementAndGet(), 300), new NotifySettings(Map.of(), null, DEFAULT_PROVIDERS, null));
        var plans = new ArrayList<>(mailPlans("p", 6));
        plans.add(person("f", Set.of(), ch("mail", null, "f@example.org"), ch("sms", null, "+61400000001")));

        dispatcher.send("default", plans, TEXT, "corr-13");

        assertEquals(8, messages.requests.size());
        assertEquals(2, calls.get(), "one bearer for each of the two rounds");
        assertEquals(7, messages.headers.stream().filter(h -> "Bearer t1".equals(h.get("Authorization"))).count());
        assertEquals("Bearer t2", messages.headers.get(7).get("Authorization"));
    }

    @Test
    void bearerRefetchedWhenItExpiresDuringTheRound() throws Exception {
        var now = new AtomicReference<>(Instant.parse("2026-12-19T00:00:00Z"));
        var clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        var messages = new FakeMessages(sent -> {
            now.updateAndGet(t -> t.plusSeconds(40));   // each request takes 40 seconds
            return reply(sent, t -> "accepted");
        });
        var calls = new AtomicInteger();
        var dispatcher = new Dispatcher(messages, (realm, correlation) ->
                new ClientGrant.Bearer("t" + calls.incrementAndGet(), 60),
                new NotifySettings(Map.of(), null, DEFAULT_PROVIDERS, 1), clock);

        dispatcher.send("default", mailPlans("p", 3), TEXT, "corr-14");

        // t1 at 0s (valid to 60s), still used at 40s; at 80s it has expired, so t2.
        assertEquals(List.of("Bearer t1", "Bearer t1", "Bearer t2"),
                messages.headers.stream().map(h -> h.get("Authorization")).toList());
    }

    @Test
    void targetMismatchLeavesReplyUnknown() throws Exception {
        var messages = new FakeMessages(sent -> {
            var to = sent.to();
            var results = new ArrayList<DeliveryResult>();
            for (int i = 0; i < to.size(); i++) {   // swaps the targets of units 1 and 2
                String target = to.get(to.size() - 1 - i);
                results.add(new DeliveryResult(i + 1, sent.transport(), sent.provider(), target, "accepted", "r", null));
            }
            return status(200, new DeliveryReport(true, results));
        });
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", Set.of(), ch("im", "slack-ops", "U1"), ch("mail", null, "a@example.org")),
                person("b", Set.of(), ch("im", "slack-ops", "U2"))), TEXT, "corr-15");

        assertEquals(List.of("unknown"), statuses(report, "a"));
        assertEquals(List.of("unknown"), statuses(report, "b"));
        assertEquals(1, messages.requests.size());

        // A matching non-null target is accepted.
        var matching = new FakeMessages(sent -> {
            var results = new ArrayList<DeliveryResult>();
            for (int i = 0; i < sent.to().size(); i++) {
                results.add(new DeliveryResult(i + 1, sent.transport(), sent.provider(), sent.to().get(i), "accepted", "r", null));
            }
            return status(200, new DeliveryReport(true, results));
        });
        var ok = dispatcher(matching, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", Set.of(), ch("im", "slack-ops", "U1")), person("b", Set.of(), ch("im", "slack-ops", "U2"))),
                TEXT, "corr-16");
        assertEquals(List.of("accepted"), statuses(ok, "a"));
        assertEquals(List.of("accepted"), statuses(ok, "b"));
    }

    @Test
    void mismatchedReplyLeavesSlotsUnknown() throws Exception {
        var messages = new FakeMessages(sent -> {
            if ("im".equals(sent.transport())) {   // one unit missing
                var result = new DeliveryResult(1, "im", sent.provider(), null, "accepted", "r", null);
                return status(200, new DeliveryReport(true, List.of(result)));
            }
            if ("inbox".equals(sent.transport())) { // unit numbers off by one
                var result = new DeliveryResult(2, "inbox", sent.provider(), null, "failed", null, "rejected");
                return status(200, new DeliveryReport(false, List.of(result)));
            }
            return reply(sent, t -> "accepted");
        });
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", Set.of(), ch("im", "slack-ops", "U1"), ch("mail", null, "a@example.org")),
                person("b", Set.of(), ch("im", "slack-ops", "U2"), ch("mail", null, "b@example.org")),
                person("c", Set.of(), ch("inbox", null, "user:c"), ch("mail", null, "c@example.org"))), TEXT, "corr-4");

        assertEquals(List.of("unknown"), statuses(report, "a"));
        assertEquals(List.of("unknown"), statuses(report, "b"));
        assertEquals(List.of("unknown"), statuses(report, "c"));
        assertEquals(2, messages.requests.size());
    }

    @Test
    void replyLackingASlotsUnitIsUnknown() throws Exception {
        // Three inbox targets in one request; the reply numbers only units 1 and 3.
        var messages = new FakeMessages(sent -> status(200, new DeliveryReport(true, List.of(
                new DeliveryResult(1, "inbox", sent.provider(), null, "accepted", "r1", null),
                new DeliveryResult(3, "inbox", sent.provider(), null, "accepted", "r3", null)))));
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", Set.of(), ch("inbox", null, "user:a"), ch("mail", null, "a@example.org")),
                person("b", Set.of(), ch("inbox", null, "user:b"), ch("mail", null, "b@example.org")),
                person("c", Set.of(), ch("inbox", null, "user:c"), ch("mail", null, "c@example.org"))), TEXT, "corr-u");
        for (String subject : List.of("a", "b", "c")) assertEquals(List.of("unknown"), statuses(report, subject));
        assertEquals(1, messages.requests.size());
    }

    @Test
    void fallbackMovesBetweenInstancesOfOneTransport() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "smtp-a".equals(sent.provider()) ? "failed" : "accepted"));
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", Set.of(), ch("mail", "smtp-a", "a@example.org"), ch("mail", "smtp-b", "a@example.org"))),
                TEXT, "corr-i");
        assertEquals(List.of("smtp-a", "smtp-b"), lines(report, "a").stream().map(DeliveryLine::provider).toList());
        assertEquals(List.of("failed", "accepted"), statuses(report, "a"));
        assertTrue(lines(report, "a").get(1).fallback());
    }

    @Test
    void refusalFailsAndFallsBack() throws Exception {
        var messages = new FakeMessages(sent -> "mail".equals(sent.transport())
                ? status(400, new DeliveryReport(false, List.of())) : reply(sent, t -> "accepted"));
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", Set.of(), ch("mail", null, "a@example.org"), ch("inbox", null, "user:a"))), TEXT, "corr-5");

        assertEquals(List.of("failed", "accepted"), statuses(report, "a"));
        assertEquals("refused", lines(report, "a").get(0).error());
    }

    @Test
    void grantFailureFailsWithoutSending() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "accepted"));
        var dispatcher = new Dispatcher(messages, (realm, correlation) -> { throw new IOException("down"); },
                new NotifySettings(Map.of(), null, DEFAULT_PROVIDERS, null));
        var report = dispatcher.send("default", List.of(person("a", Set.of(), ch("mail", null, "a@example.org"))),
                TEXT, "corr-6");

        assertEquals(List.of("failed"), statuses(report, "a"));
        assertEquals("no-grant", lines(report, "a").get(0).error());
        assertEquals(0, messages.requests.size());
    }

    @Test
    void noProviderFailsAndFallsBack() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "accepted"));
        var report = dispatcher(messages, Map.of("inbox", "native")).send("default", List.of(
                person("a", Set.of(), ch("mail", null, "a@example.org"), ch("inbox", null, "user:a"))), TEXT, "corr-7");

        var lines = lines(report, "a");
        assertEquals(List.of("failed", "accepted"), statuses(report, "a"));
        assertEquals("mail", lines.get(0).transport());
        assertNull(lines.get(0).provider());
        assertEquals("no-provider", lines.get(0).error());
        assertTrue(lines.get(1).fallback());
        assertEquals(1, messages.requests.size());
        assertEquals("inbox", messages.sent().get(0).transport());
    }

    @Test
    void floorDeliveryAndFloorFallback() throws Exception {
        // mail preferred; floor sms or im. Round 1 sends mail and the floor's sms together.
        var messages = new FakeMessages(sent -> reply(sent, t -> switch (t) {
            case "a@example.org", "+61400000001", "b@example.org", "+61400000002", "U2" -> "failed";
            default -> "accepted";
        }));
        var floor = Set.of("sms", "im");
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", floor, ch("mail", null, "a@example.org"), ch("sms", null, "+61400000001"),
                        ch("im", "slack-ops", "U1")),
                person("b", floor, ch("mail", null, "b@example.org"), ch("sms", null, "+61400000002"),
                        ch("im", "slack-ops", "U2")),
                person("c", floor, ch("mail", null, "c@example.org"), ch("sms", null, "+61400000003"),
                        ch("im", "slack-ops", "U3"))), TEXT, "corr-8");

        // a: mail and sms fail; one im fallback serves both rules and is accepted.
        var a = lines(report, "a");
        assertEquals(List.of("mail", "sms", "im"), a.stream().map(DeliveryLine::transport).toList());
        assertEquals(List.of(false, false, true), a.stream().map(DeliveryLine::fallback).toList());
        assertEquals(List.of("failed", "failed", "accepted"), statuses(report, "a"));
        assertTrue(report.get(new RecipientKey("a", null)).floorMet());
        // b: every floor attempt failed.
        assertEquals(List.of("failed", "failed", "failed"), statuses(report, "b"));
        assertFalse(report.get(new RecipientKey("b", null)).floorMet());
        // c: both accepted in round 1, no fallback.
        assertEquals(List.of("accepted", "accepted"), statuses(report, "c"));
        assertTrue(report.get(new RecipientKey("c", null)).floorMet());
    }

    @Test
    void floorPrimaryFallsBackOnBothRules() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> t.startsWith("+") ? "failed" : "accepted"));
        var floor = Set.of("sms", "im");
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", floor, ch("sms", null, "+61400000001"), ch("mail", null, "a@example.org"),
                        ch("im", "slack-ops", "U1")),
                person("u", floor, ch("sms", null, "+61400000009"), ch("mail", null, "u@example.org")),
                person("none", floor, ch("mail", null, "n@example.org"))), TEXT, "corr-9");

        var a = lines(report, "a");
        assertEquals(List.of("sms", "mail", "im"), a.stream().map(DeliveryLine::transport).toList());
        assertEquals(List.of(false, true, true), a.stream().map(DeliveryLine::fallback).toList());
        assertTrue(report.get(new RecipientKey("a", null)).floorMet());
        // u reached mail, but the only floor attempt failed.
        assertEquals(List.of("failed", "accepted"), statuses(report, "u"));
        assertFalse(report.get(new RecipientKey("u", null)).floorMet());
        // no floor channel planned at all
        assertEquals(List.of("accepted"), statuses(report, "none"));
        assertFalse(report.get(new RecipientKey("none", null)).floorMet());
    }

    @Test
    void unknownFloorDeliveryIsNotUnmet() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "mail".equals(sent.transport()) ? "failed" : "unknown"));
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                person("a", Set.of("sms"), ch("mail", null, "a@example.org"), ch("sms", null, "+61400000001"))),
                TEXT, "corr-10");

        assertEquals(List.of("failed", "unknown"), statuses(report, "a"));
        assertTrue(report.get(new RecipientKey("a", null)).floorMet());
    }

    @Test
    void duplicateTargetsGoToSeparateBatches() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "accepted"));
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(
                new RecipientPlan(null, "ops", List.of(ch("im", "slack-ops", "C1")), List.of(), false, Set.of()),
                new RecipientPlan(null, "sre", List.of(ch("im", "slack-ops", "C1")), List.of(), false, Set.of()),
                person("x", Set.of(), ch("im", "slack-ops", "U9"))), TEXT, "corr-11");

        assertEquals(2, messages.requests.size());
        messages.sent().forEach(s -> assertEquals(s.to().size(), new java.util.HashSet<>(s.to()).size()));
        assertEquals("accepted", report.get(new RecipientKey(null, "ops")).lines().get(0).status());
        assertEquals("accepted", report.get(new RecipientKey(null, "sre")).lines().get(0).status());
    }

    @Test
    void recipientWithoutChannelsHasNoLines() throws Exception {
        var messages = new FakeMessages(sent -> reply(sent, t -> "accepted"));
        var empty = new RecipientPlan("e", null, List.of(), List.of(), true, Set.of("sms"));
        var report = dispatcher(messages, DEFAULT_PROVIDERS).send("default", List.of(empty), TEXT, "corr-12");

        assertTrue(lines(report, "e").isEmpty());
        assertFalse(report.get(new RecipientKey("e", null)).floorMet());
        assertEquals(0, messages.requests.size());
    }
}
