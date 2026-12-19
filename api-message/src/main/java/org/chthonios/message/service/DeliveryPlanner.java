package org.chthonios.message.service;

import org.chthonios.message.conf.MessageSettings;
import org.chthonios.message.resolve.ResolvedBranch;
import org.chthonios.message.spi.Delivery;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Prepares a message's deliveries before any of them is sent. */
@Component
public final class DeliveryPlanner {
    private static final Pattern LABEL = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,62}");
    private final int maxUnits;

    /** Creates the planner with the configured limit on deliveries. */
    public DeliveryPlanner(MessageSettings settings) {
        maxUnits = settings.maxUnits();
    }

    /** Reports a message that cannot be delivered as given. */
    public static final class Invalid extends IllegalArgumentException {
        private final List<String> errors;

        private Invalid(List<String> errors) {
            super(errors.getFirst());
            this.errors = List.copyOf(errors);
        }

        /** Returns what is wrong with the message. */
        public List<String> errors() { return errors; }
    }

    /** Reports that a provider failed while preparing a message. */
    public static final class Failure extends IllegalStateException {
        private Failure() { super("Message preparation failed"); }
    }

    /** Returns every delivery for a message. One invalid part refuses the whole message. */
    public DeliveryPlan plan(List<ResolvedBranch<?>> branches) {
        var units = new ArrayList<DeliveryPlan.Unit>();
        var errors = new ArrayList<String>();
        if (branches.isEmpty()) errors.add("transports: required");
        for (var branch : branches) {
            try {
                var deliveries = prepare(branch);
                if (deliveries.isEmpty() || deliveries.size() > maxUnits - units.size()) {
                    if (errors.size() < 16) {
                        errors.add("transports." + branch.transport() + ".providers." + branch.instance() + ": invalid value");
                    }
                    continue;
                }
                for (var delivery : deliveries) {
                    var target = delivery.target();
                    var label = target == null ? null : target.label();
                    units.add(new DeliveryPlan.Unit(units.size() + 1, branch.transport(), branch.instance(),
                            label != null && LABEL.matcher(label).matches() ? label : null, delivery));
                }
            } catch (RuntimeException internal) {
                // Plugin exceptions may contain private request data, including in the cause.
                throw new Failure();
            }
        }
        if (!errors.isEmpty()) throw new Invalid(errors);
        return new DeliveryPlan(units);
    }

    private static <T> List<Delivery> prepare(ResolvedBranch<T> branch) {
        try {
            var attributes = Objects.requireNonNull(branch.binding().transport().resolve(branch.message()));
            return Objects.requireNonNull(branch.binding().provider().prepare(attributes, branch.provider()));
        } catch (IllegalArgumentException invalid) {
            // Only resolve and prepare declare validation failures. An empty branch is also invalid.
            return List.of();
        }
    }
}
