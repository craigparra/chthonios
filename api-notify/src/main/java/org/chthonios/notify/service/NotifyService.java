package org.chthonios.notify.service;

import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.notify.DeliveryLine;
import org.chthonios.core.model.notify.NotifyReport;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.notify.RecipientReport;
import org.chthonios.core.model.user.GroupSelector;
import org.chthonios.core.model.user.Refusal;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.notify.plan.ChannelPlanner;
import org.chthonios.notify.plan.RecipientPlan;
import org.chthonios.notify.send.Dispatcher;
import org.chthonios.notify.send.RecipientKey;
import org.chthonios.notify.types.TypeCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Processes one notification: validate the type and severity, resolve every recipient in one bulk api-user call, plan
 * channels and send through api-message.
 * <p>
 * An unknown type (in the realm), an unknown severity or more than {@value #MAX_RECIPIENTS} named users and groups is
 * an {@link IllegalArgumentException} with a fixed message, before anything is resolved, as is a request naming no
 * users and no groups, a blank or padded user name, or a group named twice ignoring case. People reached through
 * expanded groups count toward api-user's limit too, but only resolve knows that number, so exceeding it is the
 * {@link ServiceUnavailableException} of a failed resolve (P4-R28). A resolve that fails or answers anything but a
 * reply is a {@link ServiceUnavailableException}, before anything is sent; the warning it logs gives a fixed-form reason (such as api-user's status) and nothing else. When resolve refuses
 * an expanded group over the member limit or a group with no channel, nothing is sent at all and the report carries
 * only the refusals. Other refusals (an unknown or non-person name) are reported and the rest are notified. A stale
 * snapshot is used as it is.
 * <p>
 * One INFO line per notification gives the realm, type, severity, counts and correlation ID; subjects, group names,
 * addresses, content and references are never logged.
 */
@Component
public class NotifyService {
    public static final int MAX_RECIPIENTS = 2000;
    public static final String UNKNOWN_TYPE = "Unknown notification type";
    public static final String INVALID_USER = "Invalid notification user";
    public static final String REPEATED_GROUP = "Repeated notification group";
    static final Set<String> STOPS_ALL_SENDS = Set.of(Refusal.TOO_MANY_MEMBERS, Refusal.NO_CHANNEL);
    private static final Logger LOG = LoggerFactory.getLogger(NotifyService.class);

    /**
     * Why resolve gave no reply, in a fixed form safe to log: {@code status-<nnn>} (api-user's status),
     * {@code status-none}, {@code status-invalid}, {@code no-grant} or {@code no-reply}. It never carries a body,
     * subject or token.
     */
    public static final class ResolveFailure extends RuntimeException {
        private static final java.util.regex.Pattern STATUS = java.util.regex.Pattern.compile("[0-9]{3}");
        private final String reason;

        private ResolveFailure(String reason) {
            super("Resolve failed: " + reason, null, false, false);
            this.reason = reason;
        }

        /** api-user answered with this status (and no usable reply). */
        public static ResolveFailure status(String status) {
            if (status == null) return new ResolveFailure("status-none");
            return new ResolveFailure(STATUS.matcher(status).matches() ? "status-" + status : "status-invalid");
        }

        /** No {@code user:resolve} bearer could be had. */
        public static ResolveFailure noGrant() { return new ResolveFailure("no-grant"); }

        /** api-user answered nothing at all. */
        public static ResolveFailure noReply() { return new ResolveFailure("no-reply"); }

        /** Returns the reason code. */
        public String reason() { return reason; }
    }

    /**
     * api-user's resolve in the realm, authenticated as the notification service. Throws when it cannot answer,
     * preferably a {@link ResolveFailure} saying why.
     */
    @FunctionalInterface
    public interface Resolver {
        /** Returns where to reach each recipient. */
        ResolveReply resolve(String realm, ResolveRequest request, String correlationId) throws Exception;
    }

    private final TypeCatalog catalog;
    private final Resolver resolver;
    private final Dispatcher dispatcher;

    /** Creates the service from its three steps. */
    public NotifyService(TypeCatalog catalog, Resolver resolver, Dispatcher dispatcher) {
        if (catalog == null || resolver == null || dispatcher == null) {
            throw new IllegalArgumentException("Missing notify dependency");
        }
        this.catalog = catalog;
        this.resolver = resolver;
        this.dispatcher = dispatcher;
    }

    /** Plans and sends a notification, and reports what happened for each recipient. */
    public NotifyReport notify(String realm, NotifyRequest request, String correlationId)
            throws ServiceUnavailableException {
        if (request == null) throw new IllegalArgumentException("Missing notification");
        if (correlationId == null || correlationId.isBlank() || correlationId.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid correlation ID");
        }
        var policy = catalog.find(realm, request.type()).orElseThrow(() -> new IllegalArgumentException(UNKNOWN_TYPE));
        String severity = request.severity();
        policy.floor(severity); // an unknown severity is refused here, before resolve
        if (request.users().isEmpty() && request.groups().isEmpty()) {
            throw new IllegalArgumentException("No notification recipients");
        }
        if (request.users().size() + request.groups().size() > MAX_RECIPIENTS) {
            throw new IllegalArgumentException("Too many notification recipients");
        }
        for (String user : request.users()) {
            if (user.isBlank() || !user.equals(user.strip())) throw new IllegalArgumentException(INVALID_USER);
        }
        var named = new HashSet<String>();
        for (var group : request.groups()) {
            if (!named.add(group.name().toLowerCase(Locale.ROOT))) throw new IllegalArgumentException(REPEATED_GROUP);
        }

        var groups = request.groups().stream().map(g -> new GroupSelector(g.name(), g.expand())).toList();
        ResolveReply resolved = null;
        String failure;
        try {
            resolved = resolver.resolve(realm, new ResolveRequest(request.users(), groups, request.type()), correlationId);
            failure = "no-reply";
        } catch (ResolveFailure refused) {
            failure = refused.reason();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failure = "interrupted";
        } catch (Exception unavailable) {
            failure = "unavailable";
        }
        if (resolved == null) {
            LOG.warn("Notification recipients could not be resolved realm={} type={} reason={} correlation={}",
                    realm, request.type(), failure, correlationId);
            throw new ServiceUnavailableException("Recipients could not be resolved");
        }

        NotifyReport report;
        if (resolved.refused().stream().anyMatch(r -> STOPS_ALL_SENDS.contains(r.reason()))) {
            report = new NotifyReport(false, List.of(), resolved.refused());
        } else {
            List<RecipientPlan> plans = ChannelPlanner.plan(policy, severity, resolved);
            var outcomes = dispatcher.send(realm, plans, request.content(), correlationId);
            var recipients = new ArrayList<RecipientReport>();
            for (var plan : plans) {
                var outcome = outcomes.get(new RecipientKey(plan.subject(), plan.group()));
                boolean floorUnmet = plan.floorUnmet() || !plan.floor().isEmpty() && !outcome.floorMet();
                recipients.add(new RecipientReport(plan.subject(), plan.group(), outcome.lines(), plan.skipped(), floorUnmet));
            }
            report = new NotifyReport(false, recipients, resolved.refused());
        }
        log(realm, request, report, resolved.stale(), correlationId);
        return report;
    }

    private static void log(String realm, NotifyRequest request, NotifyReport report, boolean stale, String correlationId) {
        var lines = report.recipients().stream().flatMap(r -> r.deliveries().stream()).map(DeliveryLine::status).toList();
        LOG.info("Notification realm={} type={} severity={} recipients={} accepted={} failed={} unknown={} floorUnmet={}"
                        + " refused={} stale={} successful={} correlation={}",
                realm, request.type(), request.severity(), report.recipients().size(), count(lines, "accepted"),
                count(lines, "failed"), count(lines, "unknown"),
                report.recipients().stream().filter(RecipientReport::floorUnmet).count(), report.refused().size(), stale,
                report.successful(), correlationId);
    }

    private static long count(List<String> statuses, String status) {
        return statuses.stream().filter(status::equals).count();
    }
}
