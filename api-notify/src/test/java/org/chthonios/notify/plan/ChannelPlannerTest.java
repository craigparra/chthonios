package org.chthonios.notify.plan;

import org.chthonios.core.model.notify.Skip;
import org.chthonios.core.model.user.*;
import org.chthonios.notify.types.TestPolicies;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChannelPlannerTest {
    private static final List<ChannelChoice> DEFAULTS = List.of(new ChannelChoice("im", null), new ChannelChoice("mail", null));
    private static final ImTarget SLACK = new ImTarget("slack-ops", "U1");

    private static Addresses card(List<String> sms, List<ImTarget> im) {
        return new Addresses(List.of("a@example.org"), sms, im, List.of("user:alice"));
    }

    private static RecipientPlan plan(List<String> floor, Addresses addresses, TypePreference preference, boolean imComplete) {
        var recipient = new Recipient("alice", "user", addresses, preference, imComplete);
        var reply = new ResolveReply(List.of(recipient), List.of(), List.of(), Instant.EPOCH, false);
        var plans = ChannelPlanner.plan(TestPolicies.of("critical", DEFAULTS, floor), "critical", reply);
        assertEquals(1, plans.size());
        return plans.get(0);
    }

    private static TypePreference pref(String... transports) {
        return new TypePreference(java.util.Arrays.stream(transports).map(t -> {
            var parts = t.split(":");
            return new ChannelChoice(parts[0], parts.length > 1 ? parts[1] : null);
        }).toList(), false);
    }

    private static List<String> transports(RecipientPlan p) {
        return p.channels().stream().map(PlannedChannel::transport).toList();
    }

    private static Skip only(List<Skip> skips) {
        assertEquals(1, skips.size());
        return skips.get(0);
    }

    @Test
    void preferencesAboveTheFloor() {
        var both = card(List.of("+61400000000"), List.of(SLACK));

        var defaults = plan(List.of(), both, null, true);
        assertEquals(List.of("im", "mail"), transports(defaults));
        assertEquals("U1", defaults.channels().get(0).target());
        assertEquals("slack-ops", defaults.channels().get(0).provider());
        assertTrue(defaults.skipped().isEmpty());
        assertFalse(defaults.floorUnmet());
        assertEquals("alice", defaults.subject());
        assertNull(defaults.group());

        assertEquals(List.of("im", "mail"), transports(plan(List.of(), both, pref("im", "mail"), true)));
        assertEquals(List.of("mail", "im"), transports(plan(List.of(), both, pref("mail", "im"), true)));

        // empty preference, no opt-out: type defaults
        assertEquals(List.of("im", "mail"), transports(plan(List.of(), both, new TypePreference(List.of(), false), true)));

        // floor added once, in the floor's order, after the preference (P4-R11)
        var onlySms = plan(List.of("sms", "im"), card(List.of("+61400000000"), List.of()), pref("mail"), true);
        assertEquals(List.of("mail", "sms"), transports(onlySms));
        assertFalse(onlySms.floorUnmet());
        assertEquals(List.of("sms", "im"), List.copyOf(onlySms.floor()));
        assertEquals(List.of("mail", "sms", "im"), transports(plan(List.of("sms", "im"), both, pref("mail"), true)));
        // floor transport already present is not repeated
        assertEquals(List.of("sms", "mail"), transports(plan(List.of("sms"), both, pref("sms", "mail"), true)));

        var optOut = new TypePreference(List.of(), true);
        var out = plan(List.of(), both, optOut, true);
        assertTrue(out.channels().isEmpty());
        assertEquals("opted-out", only(out.skipped()).reason());
        assertEquals(Skip.ALL, out.skipped().get(0).transport());
        assertFalse(out.floorUnmet());

        var outFloor = plan(List.of("sms"), both, optOut, true);
        assertEquals(List.of("sms"), transports(outFloor));
        assertTrue(outFloor.skipped().isEmpty());

        var noMobile = plan(List.of("sms"), card(List.of(), List.of()), pref("mail"), true);
        assertTrue(noMobile.floorUnmet());
        assertEquals(List.of("mail"), transports(noMobile));
        assertEquals("no-address", only(noMobile.skipped()).reason());
        assertEquals("sms", noMobile.skipped().get(0).transport());

        var slackNoLink = plan(List.of(), both, pref("im:slack-corp"), true);
        assertTrue(slackNoLink.channels().isEmpty());
        assertEquals("no-verified-link", only(slackNoLink.skipped()).reason());
        assertEquals("lookup-failed", only(plan(List.of(), both, pref("im:slack-corp"), false).skipped()).reason());
        assertEquals(List.of("im"), transports(plan(List.of(), both, pref("im:slack-ops"), true)));
    }

    @Test
    void optedOutUsersStillGetTheFloor() {
        var optOut = new TypePreference(List.of(), true);
        var smsOnly = plan(List.of("sms", "im"), card(List.of("+61400000000"), List.of()), optOut, true);
        assertEquals(List.of("sms"), transports(smsOnly));
        assertFalse(smsOnly.floorUnmet());

        var none = plan(List.of("sms", "im"), card(List.of(), List.of()), optOut, true);
        assertTrue(none.channels().isEmpty());
        assertTrue(none.floorUnmet());
        assertEquals(List.of(new Skip("sms", "no-address"), new Skip("im", "no-verified-link")), none.skipped());

        var incomplete = plan(List.of("sms", "im"), card(List.of(), List.of()), optOut, false);
        assertTrue(incomplete.floorUnmet());
        assertEquals(List.of(new Skip("sms", "no-address"), new Skip("im", "lookup-failed")), incomplete.skipped());
    }

    @Test
    void missingAddressesAndOddChoicesAreSkipped() {
        var bare = new Addresses(List.of(), List.of(), List.of(), List.of());
        var p = plan(List.of(), bare, pref("mail", "sms", "pigeon"), true);
        assertTrue(p.channels().isEmpty());
        assertEquals(3, p.skipped().size());
        assertTrue(p.skipped().stream().allMatch(s -> s.reason().equals("no-address")));

        var inbox = plan(List.of(), card(List.of(), List.of()), pref("inbox"), true);
        assertEquals("user:alice", inbox.channels().get(0).target());
        // an empty resolved inbox list still plans user:<subject>
        var emptyInbox = plan(List.of(), new Addresses(List.of(), List.of(), List.of(), List.of()), pref("inbox"), true);
        assertEquals(new PlannedChannel("inbox", null, "user:alice"), emptyInbox.channels().get(0));

        // duplicates collapse
        assertEquals(List.of("mail"), transports(plan(List.of(), card(List.of(), List.of()), pref("mail", "mail"), true)));
    }

    @Test
    void namedProvidersArePlannedForEveryTransport() {
        var both = card(List.of("+61400000000"), List.of(SLACK));
        var mail = plan(List.of(), both, pref("mail:smtp-alerts"), true);
        assertEquals(List.of(new PlannedChannel("mail", "smtp-alerts", "a@example.org")), mail.channels());
        var sms = plan(List.of(), both, pref("sms:telstra-b"), true);
        assertEquals(List.of(new PlannedChannel("sms", "telstra-b", "+61400000000")), sms.channels());
        var inbox = plan(List.of(), both, pref("inbox:native-2"), true);
        assertEquals(List.of(new PlannedChannel("inbox", "native-2", "user:alice")), inbox.channels());
        // No provider named: the dispatcher's default-providers choose (P4-R15).
        assertNull(plan(List.of(), both, pref("mail"), true).channels().get(0).provider());

        // Two instances of one transport are two channels, in order, so the fallback can move between them.
        var two = plan(List.of(), both, pref("mail:a", "mail:b"), true);
        assertEquals(List.of(new PlannedChannel("mail", "a", "a@example.org"),
                new PlannedChannel("mail", "b", "a@example.org")), two.channels());
        // The same instance twice still collapses.
        assertEquals(1, plan(List.of(), both, pref("mail:a", "mail:a"), true).channels().size());

        // Type defaults naming instances do the same.
        var reply = new ResolveReply(List.of(new Recipient("alice", "user", both, null, true)), List.of(), List.of(),
                Instant.EPOCH, false);
        var defaults = ChannelPlanner.plan(TestPolicies.of("critical",
                List.of(new ChannelChoice("mail", "a"), new ChannelChoice("mail", "b")), List.of()), "critical", reply);
        assertEquals(List.of("a", "b"), defaults.get(0).channels().stream().map(PlannedChannel::provider).toList());
    }

    @Test
    void groupChannels() {
        var reply = new ResolveReply(List.of(), List.of(
                new GroupChannel("ops", "mail", null, "ops@example.org"),
                new GroupChannel("ops", "im", "slack-ops", "C1"),
                new GroupChannel("dev", "mail", null, "dev@example.org")), List.of(), Instant.EPOCH, false);
        var plans = ChannelPlanner.plan(TestPolicies.of("critical", List.of(new ChannelChoice("im", null)), List.of("sms")), "critical", reply);
        assertEquals(2, plans.size());
        var ops = plans.get(0);
        assertEquals("ops", ops.group());
        assertNull(ops.subject());
        // im is in the severity defaults, so it leads
        assertEquals(List.of("im", "mail"), transports(ops));
        assertTrue(ops.floorUnmet());
        var dev = plans.get(1);
        assertEquals(List.of("mail"), transports(dev));

        var noDefaults = ChannelPlanner.plan(TestPolicies.of("critical", List.of(), List.of("mail")), "critical", reply);
        assertEquals(List.of("mail", "im"), transports(noDefaults.get(0)));
        assertFalse(noDefaults.get(0).floorUnmet());
    }
}
