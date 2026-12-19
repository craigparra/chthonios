package org.chthonios.notify.plan;

import org.chthonios.core.model.notify.Skip;
import org.chthonios.core.model.user.*;
import org.chthonios.notify.types.TypeCatalog;
import org.chthonios.notify.types.TypePolicy;

import java.util.*;

/** Turns resolved recipients into ordered channels under a type's defaults and floor. Pure: no I/O, no logging. */
public final class ChannelPlanner {
    private ChannelPlanner() {}

    /** One plan per person, then one per group; refusals are not planned. */
    public static List<RecipientPlan> plan(TypePolicy policy, String severity, ResolveReply resolved) {
        Set<String> floor = policy.floor(severity);
        List<ChannelChoice> defaults = policy.defaults(severity);
        var plans = new ArrayList<RecipientPlan>();
        for (Recipient recipient : resolved.recipients()) plans.add(person(recipient, defaults, floor));
        var groups = new LinkedHashMap<String, List<GroupChannel>>();
        for (GroupChannel channel : resolved.channels()) {
            groups.computeIfAbsent(channel.group(), g -> new ArrayList<>()).add(channel);
        }
        groups.forEach((group, channels) -> plans.add(group(group, channels, defaults, floor)));
        return plans;
    }

    private static RecipientPlan person(Recipient recipient, List<ChannelChoice> defaults, Set<String> floor) {
        var channels = new LinkedHashSet<PlannedChannel>();
        var skipped = new LinkedHashSet<Skip>();
        Addresses addresses = recipient.addresses() == null ? new Addresses(null, null, null, null) : recipient.addresses();
        TypePreference preference = recipient.preference();
        boolean optOut = preference != null && preference.optOut();
        if (optOut && floor.isEmpty()) {
            skipped.add(new Skip(Skip.ALL, "opted-out"));
            return new RecipientPlan(recipient.subject(), null, List.of(), List.copyOf(skipped), false, floor);
        }
        if (!optOut) {
            List<ChannelChoice> choices = preference == null || preference.channels().isEmpty() ? defaults : preference.channels();
            for (ChannelChoice choice : choices) resolve(choice, addresses, recipient, channels, skipped);
        }
        for (String transport : floor) {
            if (channels.stream().noneMatch(c -> c.transport().equals(transport))) {
                resolve(new ChannelChoice(transport, null), addresses, recipient, channels, skipped);
            }
        }
        return new RecipientPlan(recipient.subject(), null, List.copyOf(channels), List.copyOf(skipped), unmet(floor, channels), floor);
    }

    private static void resolve(ChannelChoice choice, Addresses addresses, Recipient recipient,
                                Set<PlannedChannel> channels, Set<Skip> skipped) {
        String transport = choice.transport();
        if (transport == null || transport.isBlank()) return;
        // A named provider instance is kept for every transport; null leaves the choice to default-providers.
        String provider = choice.provider();
        switch (transport) {
            case "mail" -> first(addresses.mail(), "mail", provider, channels, skipped);
            case "sms" -> first(addresses.sms(), "sms", provider, channels, skipped);
            case "inbox" -> channels.add(new PlannedChannel("inbox", provider,
                    addresses.inbox().isEmpty() ? "user:" + recipient.subject() : addresses.inbox().get(0)));
            case "im" -> {
                var match = addresses.im().stream().filter(t -> provider == null || provider.equals(t.provider())).findFirst();
                if (match.isPresent()) channels.add(new PlannedChannel("im", match.get().provider(), match.get().target()));
                else skipped.add(new Skip("im", recipient.imComplete() ? "no-verified-link" : "lookup-failed"));
            }
            default -> skipped.add(new Skip(transport, "no-address"));
        }
    }

    private static void first(List<String> addresses, String transport, String provider,
                              Set<PlannedChannel> channels, Set<Skip> skipped) {
        if (addresses.isEmpty()) skipped.add(new Skip(transport, "no-address"));
        else channels.add(new PlannedChannel(transport, provider, addresses.get(0)));
    }

    private static RecipientPlan group(String group, List<GroupChannel> offered, List<ChannelChoice> defaults, Set<String> floor) {
        var channels = new ArrayList<PlannedChannel>();
        var skipped = new LinkedHashSet<Skip>();
        var usable = new ArrayList<GroupChannel>();
        for (GroupChannel c : offered) {
            if (c.transport() == null || c.transport().isBlank()) continue;
            if (!TypeCatalog.TRANSPORTS.contains(c.transport()) || c.target() == null || c.target().isBlank()) {
                skipped.add(new Skip(c.transport(), "no-address"));
            } else usable.add(c);
        }
        Set<String> preferred = new HashSet<>();
        for (ChannelChoice d : defaults) preferred.add(d.transport());
        GroupChannel lead = usable.stream().filter(c -> preferred.contains(c.transport())).findFirst()
                .orElse(usable.isEmpty() ? null : usable.get(0));
        var ordered = new LinkedHashSet<PlannedChannel>();
        if (lead != null) ordered.add(new PlannedChannel(lead.transport(), lead.provider(), lead.target()));
        for (GroupChannel c : usable) ordered.add(new PlannedChannel(c.transport(), c.provider(), c.target()));
        channels.addAll(ordered);
        return new RecipientPlan(null, group, channels, List.copyOf(skipped), unmet(floor, ordered), floor);
    }

    private static boolean unmet(Set<String> floor, Collection<PlannedChannel> channels) {
        return !floor.isEmpty() && channels.stream().noneMatch(c -> floor.contains(c.transport()));
    }
}
