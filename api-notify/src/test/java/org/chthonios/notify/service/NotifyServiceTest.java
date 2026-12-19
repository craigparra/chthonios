package org.chthonios.notify.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.core.model.notify.DeliveryLine;
import org.chthonios.core.model.notify.GroupTarget;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.core.model.notify.NotifyReport;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.notify.RecipientReport;
import org.chthonios.core.model.notify.Skip;
import org.chthonios.core.model.notify.TypeDefinition;
import org.chthonios.core.model.user.Addresses;
import org.chthonios.core.model.user.GroupSelector;
import org.chthonios.core.model.user.Recipient;
import org.chthonios.core.model.user.Refusal;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.notify.conf.NotifyDatabase;
import org.chthonios.notify.conf.NotifySettings;
import org.chthonios.notify.send.ClientGrant;
import org.chthonios.notify.send.Dispatcher;
import org.chthonios.notify.types.TypeCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class NotifyServiceTest {
    private static final String TYPE = "deploy/failed";
    private static final String PAGED = "deploy/paged";
    private static final Instant SNAPSHOT = Instant.parse("2026-12-18T02:00:00Z");
    private static final NotifyContent CONTENT = new NotifyContent("Deploy of secret-project failed", Map.of());

    /** A fake api-message that answers each target with the status {@code statusOf} chooses. */
    static final class FakeMessages implements Dispatcher.Sender {
        final List<MessageRequest> requests = Collections.synchronizedList(new ArrayList<>());
        final List<Map<String, String>> headers = Collections.synchronizedList(new ArrayList<>());
        volatile Function<String, String> statusOf = target -> "accepted";

        int calls() { return requests.size(); }

        @Override public RemoteExchange<DeliveryReport> send(MessageRequest request, Map<String, String> headers) {
            requests.add(request);
            this.headers.add(headers);
            var transports = request.fields().get("transports");
            String transport = transports.propertyNames().iterator().next();
            var branch = transports.get(transport);
            String provider = branch.get("providers").propertyNames().iterator().next();
            var results = new ArrayList<DeliveryResult>();
            int unit = 0;
            for (var to : branch.get("to")) {
                String status = statusOf.apply(to.stringValue());
                results.add(new DeliveryResult(++unit, transport, provider, null, status,
                        "accepted".equals(status) ? "ref-" + unit : null, "accepted".equals(status) ? null : "rejected"));
            }
            var exchange = new RemoteExchange<>(new DeliveryReport(
                    results.stream().allMatch(r -> "accepted".equals(r.status())), results));
            exchange.setHeader("x-chth-message-status", "200");
            return exchange;
        }
    }

    /** A fake resolve: records what it was asked and answers with {@code reply}, or throws {@code outage}. */
    static final class FakeResolver implements NotifyService.Resolver {
        final List<List<Object>> calls = new ArrayList<>();
        ResolveReply reply = new ResolveReply(List.of(), List.of(), List.of(), SNAPSHOT, false);
        Exception outage;

        @Override public ResolveReply resolve(String realm, ResolveRequest request, String correlationId) throws Exception {
            calls.add(List.of(realm, request, correlationId));
            if (outage != null) throw outage;
            return reply;
        }
    }

    private FakeMessages messages;
    private FakeResolver resolver;
    private NotifyService service;
    private final Logger logger = (Logger) LoggerFactory.getLogger(NotifyService.class);
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private boolean additive;

    @BeforeEach
    void setUp() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new NotifyDatabase().notifyFlyway(ds);
        var type = new TypeDefinition(Map.of("critical", List.of("mail"), "info", List.of("inbox")),
                Map.of("critical", Set.of("sms")));
        var paged = new TypeDefinition(Map.of("critical", List.of("mail")),
                Map.of("critical", new java.util.LinkedHashSet<>(List.of("sms", "im"))));
        var settings = new NotifySettings(Map.of("partner", new NotifySettings.Realm(Map.of(TYPE, type, PAGED, paged))), null,
                Map.of("mail", "smtp", "sms", "telstra", "inbox", "native"), null);
        var catalog = new TypeCatalog(settings, new JdbcTemplate(ds), Clock.systemUTC());
        messages = new FakeMessages();
        resolver = new FakeResolver();
        var dispatcher = new Dispatcher(messages, (realm, correlation) -> new ClientGrant.Bearer("tok", 300), settings);
        service = new NotifyService(catalog, resolver, dispatcher);
        // Keep what the service logs, and keep it out of the test output.
        additive = logger.isAdditive();
        logger.setAdditive(false);
        events.start();
        logger.addAppender(events);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(events);
        logger.setAdditive(additive);
    }

    private static NotifyRequest request(String type, String severity, List<String> users, List<GroupTarget> groups) {
        return new NotifyRequest(type, severity, CONTENT, users, groups);
    }

    private static Recipient person(String subject, String mail, String sms) {
        return new Recipient(subject, "user", new Addresses(mail == null ? List.of() : List.of(mail),
                sms == null ? List.of() : List.of(sms), List.of(), List.of()), null, true);
    }

    private static ResolveReply resolved(List<Recipient> recipients, List<Refusal> refused, boolean stale) {
        return new ResolveReply(recipients, List.of(), refused, SNAPSHOT, stale);
    }

    private static <E> E only(List<E> list) {
        assertEquals(1, list.size(), "exactly one");
        return list.getFirst();
    }

    private static RecipientReport recipient(NotifyReport report, String subject) {
        return report.recipients().stream().filter(r -> subject.equals(r.subject())).findFirst().orElseThrow();
    }

    @Test
    void refuseBeforeAnySend() throws Exception {
        // An unknown type is refused before resolve and before any send.
        var unknown = assertThrows(IllegalArgumentException.class, () -> service.notify("partner",
                request("deploy/unknown", "critical", List.of("alice"), List.of()), "corr-1"));
        assertEquals(NotifyService.UNKNOWN_TYPE, unknown.getMessage());
        // A type configured in another realm is unknown here.
        assertThrows(IllegalArgumentException.class, () -> service.notify("default",
                request(TYPE, "critical", List.of("alice"), List.of()), "corr-1"));
        // So is a severity outside info, warning and critical.
        var severity = assertThrows(IllegalArgumentException.class, () -> service.notify("partner",
                request(TYPE, "sev1", List.of("alice"), List.of()), "corr-1"));
        assertFalse(severity.getMessage().contains("sev1"));
        // A request naming nobody is refused too.
        var nobody = assertThrows(IllegalArgumentException.class, () -> service.notify("partner",
                request(TYPE, "critical", List.of(), List.of()), "corr-1"));
        assertEquals("No notification recipients", nobody.getMessage());
        assertEquals(0, resolver.calls.size());
        assertEquals(0, messages.calls());

        // An oversize expanded group stops every send, even to valid users named beside it.
        resolver.reply = resolved(List.of(person("alice", "alice@example.org", "+61400000001")),
                List.of(new Refusal("everyone", Refusal.TOO_MANY_MEMBERS)), false);
        var report = service.notify("partner", request(TYPE, "critical", List.of("alice"),
                List.of(new GroupTarget("everyone", true))), "corr-2");
        assertEquals(0, messages.calls());
        assertEquals("too-many-members", only(report.refused()).reason());
        assertEquals(List.of(), report.recipients());
        assertFalse(report.successful());

        // So does a group with no channel.
        resolver.reply = resolved(List.of(person("alice", "alice@example.org", "+61400000001")),
                List.of(new Refusal("quiet", Refusal.NO_CHANNEL)), false);
        report = service.notify("partner", request(TYPE, "critical", List.of("alice"),
                List.of(new GroupTarget("quiet", false))), "corr-3");
        assertEquals(0, messages.calls());
        assertEquals("no-channel", only(report.refused()).reason());
        assertEquals(List.of(), report.recipients());
        assertFalse(report.successful());

        // A stale snapshot still notifies.
        resolver.reply = resolved(List.of(person("alice", "alice@example.org", "+61400000001")), List.of(), true);
        report = service.notify("partner", request(TYPE, "critical", List.of("alice"), List.of()), "corr-4");
        assertEquals(2, messages.calls());
        assertTrue(report.successful());

        // A resolve outage is a 503-style failure with no send, whether it throws or answers nothing.
        int sent = messages.calls();
        resolver.outage = new IOException("down");
        assertThrows(ServiceUnavailableException.class, () -> service.notify("partner",
                request(TYPE, "critical", List.of("alice"), List.of()), "corr-5"));
        resolver.outage = null;
        resolver.reply = null;
        assertThrows(ServiceUnavailableException.class, () -> service.notify("partner",
                request(TYPE, "critical", List.of("alice"), List.of()), "corr-6"));
        assertEquals(sent, messages.calls());

        // A refusal from api-user is the same 503 to the caller, but the warning names its status (and nothing else).
        resolver.outage = NotifyService.ResolveFailure.status("403");
        assertThrows(ServiceUnavailableException.class, () -> service.notify("partner",
                request(TYPE, "critical", List.of("alice"), List.of()), "corr-7"));
        resolver.outage = NotifyService.ResolveFailure.noGrant();
        assertThrows(ServiceUnavailableException.class, () -> service.notify("partner",
                request(TYPE, "critical", List.of("alice"), List.of()), "corr-8"));
        assertEquals(sent, messages.calls());
        var warnings = events.list.stream().filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage).toList();
        assertEquals(4, warnings.size());
        assertTrue(warnings.get(0).contains("reason=unavailable"), warnings.get(0));
        assertTrue(warnings.get(1).contains("reason=no-reply"), warnings.get(1));
        assertTrue(warnings.get(2).contains("reason=status-403"), warnings.get(2));
        assertTrue(warnings.get(3).contains("reason=no-grant"), warnings.get(3));
        assertTrue(events.list.stream().noneMatch(e -> e.getFormattedMessage().contains("down")
                || e.getFormattedMessage().contains("alice") || e.getThrowableProxy() != null));
    }

    @Test
    void badNamesRefusedBeforeResolve() {
        // P4-R28: a blank or padded user name, or a group named twice ignoring case, is refused before resolve.
        for (var users : List.of(List.of("alice", " "), List.of(""), List.of(" alice"), List.of("alice\t"))) {
            var thrown = assertThrows(IllegalArgumentException.class, () -> service.notify("partner",
                    request(TYPE, "critical", users, List.of()), "corr-1"), users.toString());
            assertEquals("Invalid notification user", thrown.getMessage());
        }
        for (var groups : List.of(List.of(new GroupTarget("ops", false), new GroupTarget("ops", true)),
                List.of(new GroupTarget("Ops", true), new GroupTarget("dev", true), new GroupTarget("oPS", true)))) {
            var thrown = assertThrows(IllegalArgumentException.class, () -> service.notify("partner",
                    request(TYPE, "critical", List.of("alice"), groups), "corr-1"));
            assertEquals("Repeated notification group", thrown.getMessage());
        }
        assertEquals(0, resolver.calls.size());
        assertEquals(0, messages.calls());
    }

    @Test
    void acceptedPreferenceWithUnmetFloorIsNotSuccessful() throws Exception {
        // P4-R27: mail (the preference) is accepted, but both floor transports fail.
        var alice = new Recipient("alice", "user", new Addresses(List.of("alice@example.org"), List.of("+61400000001"),
                List.of(new org.chthonios.core.model.user.ImTarget("slack-ops", "U1")), List.of()),
                new org.chthonios.core.model.user.TypePreference(
                        List.of(new org.chthonios.core.model.user.ChannelChoice("mail", null)), false), true);
        resolver.reply = resolved(List.of(alice), List.of(), false);
        messages.statusOf = target -> target.contains("@") ? "accepted" : "failed";

        var report = service.notify("partner", request(PAGED, "critical", List.of("alice"), List.of()), "corr-p");

        var only = only(report.recipients());
        assertEquals(List.of("mail:accepted", "sms:failed", "im:failed"),
                only.deliveries().stream().map(d -> d.transport() + ":" + d.status()).toList());
        assertTrue(only.floorUnmet());
        assertFalse(report.successful());
        assertTrue(report.refused().isEmpty());
    }

    @Test
    void tooManyRecipientsRefusedBeforeResolve() {
        var users = IntStream.range(0, NotifyService.MAX_RECIPIENTS).mapToObj(i -> "u" + i).toList();
        var thrown = assertThrows(IllegalArgumentException.class, () -> service.notify("partner",
                request(TYPE, "critical", users, List.of(new GroupTarget("ops", false))), "corr-1"));
        assertEquals("Too many notification recipients", thrown.getMessage());
        assertEquals(0, resolver.calls.size());
        assertEquals(0, messages.calls());
    }

    @Test
    void resolvesOnceAndReportsEachRecipient() throws Exception {
        resolver.reply = resolved(List.of(
                person("alice", "alice@example.org", "+61400000001"),
                person("bob", "bob@example.org", "+61400000002"),
                person("carol", "carol@example.org", null)),
                List.of(new Refusal("dave", Refusal.UNKNOWN)), false);
        messages.statusOf = target -> target.equals("+61400000002") ? "failed" : "accepted";

        var report = service.notify("partner", request(TYPE, "critical", List.of("alice", "bob", "carol", "dave"),
                List.of(new GroupTarget("ops", true))), "corr-9");

        // One bulk resolve in the caller's realm, for the type's preferences, under the notification's correlation.
        var call = only(resolver.calls);
        assertEquals("partner", call.get(0));
        assertEquals(new ResolveRequest(List.of("alice", "bob", "carol", "dave"), List.of(new GroupSelector("ops", true)),
                TYPE), call.get(1));
        assertEquals("corr-9", call.get(2));
        assertTrue(messages.headers.stream().allMatch(h -> "corr-9".equals(h.get("x-chth-correlation-id"))));

        // An unknown user does not stop the rest, but the notification is not successful.
        assertEquals(List.of(new Refusal("dave", Refusal.UNKNOWN)), report.refused());
        assertEquals(3, report.recipients().size());
        assertFalse(report.successful());

        var alice = recipient(report, "alice");
        assertEquals(List.of("mail", "sms"), alice.deliveries().stream().map(DeliveryLine::transport).toList());
        assertFalse(alice.floorUnmet());

        // Mail was accepted but the floor delivery failed with nothing left to try: the floor is unmet.
        var bob = recipient(report, "bob");
        assertEquals(List.of("accepted", "failed"), bob.deliveries().stream().map(DeliveryLine::status).toList());
        assertTrue(bob.floorUnmet());

        // No mobile: the planner could not meet the floor, and says why.
        var carol = recipient(report, "carol");
        assertEquals(List.of(new Skip("sms", "no-address")), carol.skipped());
        assertTrue(carol.floorUnmet());
    }

    @Test
    void logsOneLineOfCountsOnly() throws Exception {
        resolver.reply = resolved(List.of(person("alice", "alice@example.org", "+61400000001"),
                person("bob", "bob@example.org", null)), List.of(), false);
        messages.statusOf = target -> target.startsWith("bob") ? "failed" : "accepted";
        service.notify("partner", request(TYPE, "critical", List.of("alice", "bob"), List.of()), "corr-log");
        var info = only(events.list.stream().filter(e -> e.getLevel() == Level.INFO).toList());
        String line = info.getFormattedMessage();
        for (String expected : List.of("realm=partner", "type=deploy/failed", "severity=critical", "recipients=2",
                "accepted=2", "failed=1", "unknown=0", "floorUnmet=1", "correlation=corr-log")) {
            assertTrue(line.contains(expected), expected + " in " + line);
        }
        for (var event : events.list) {
            String text = event.getFormattedMessage();
            for (String secret : List.of("alice", "bob", "example.org", "+614", "secret-project", "ref-")) {
                assertFalse(text.contains(secret), secret + " in " + text);
            }
            assertNull(event.getThrowableProxy());
        }
    }
}
