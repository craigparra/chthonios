package org.chthonios.iac.service.publication;

import org.apache.camel.Exchange;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.iac.service.scope.RepositoryParticipation;
import org.chthonios.iac.service.scope.IntentStore;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.model.core.DestinationRef;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.service.ResourceAuthenticator;
import org.chthonios.knative.bus.BinaryCloudEvents;
import org.chthonios.knative.model.Publication;
import org.chthonios.knative.sdk.Knative;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** One authorisation and validation path for explicit sends and previews, independent of native policy. */
@Component
public class ExplicitPublisher {
    private final PublicationDirectory directory;
    private final ResourceAuthenticator authenticator;
    private final ResourcePublications publications;
    private final JdbcTemplate jdbc;
    private final ListableBeanFactory beans;
    private final Knative transport;

    /** Creates the publisher for events that callers, routes and rules send themselves. */
    public ExplicitPublisher(PublicationDirectory directory, ResourceAuthenticator authenticator,
                             ResourcePublications publications, @Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc,
                             ListableBeanFactory beans, Knative transport) {
        this.directory = directory;
        this.authenticator = authenticator;
        this.publications = publications;
        this.jdbc = jdbc;
        this.beans = beans;
        this.transport = transport;
    }

    private static final ThreadLocal<Execution> current = new ThreadLocal<>();

    /** An execution context that ends when it is closed. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override void close();
    }

    /** Hold only the immutable inputs to the local scope and RBAC checks. Never retain the exchange or fact. */
    public static final class Execution {
        private final Map<String, String> authority;
        private final String verb;
        private final String cause;
        private final boolean bound;
        private final boolean preview;

        private Execution(Execution parent) {
            authority = parent.authority;
            verb = parent.verb;
            cause = parent.cause;
            bound = parent.bound;
            preview = true;
        }

        private Execution(String verb, String cause, boolean bound) {
            this.verb = verb;
            this.cause = cause;
            this.bound = bound;
            this.preview = Boolean.parseBoolean(ThreadLocalState.headers.get().get(IAC_DRY_RUN));
            var state = new HashMap<String, String>();
            if (bound) {
                for (String key : List.of(IAM_AUTH_DETAILS, IAM_AUTH_SUBJECT, IAM_PASSPHRASE, CORRELATION_ID)) {
                    String value = ThreadLocalState.headers.get().get(key);
                    if (value != null) state.put(key, value);
                }
            }
            authority = Map.copyOf(state);
        }

        /** Apply on the firing thread, closing on that same thread even when a consequence throws. */
        public Scope activate() {
            var previous = current.get();
            var outer = ThreadLocalState.headers.get();
            current.set(this);
            // Synchronous hooks keep local operation state. A firing thread only receives captured grants.
            var headers = new HashMap<>(bound && cause == null ? outer : authority);
            if (preview) headers.put(IAC_DRY_RUN, "true");
            ThreadLocalState.headers.set(headers);
            return () -> {
                ThreadLocalState.headers.set(outer);
                if (previous == null) current.remove();
                else current.set(previous);
            };
        }
    }

    /** Only the isolated native resource topic handler may capture a same-source cause. */
    public static Execution captureNative(Exchange event) {
        var id = event.getIn().getHeader(IAC_EVENT_ID, String.class);
        var verb = event.getIn().getHeader(IAC_EVENT_VERB, String.class);
        if (id == null || id.isBlank() || verb == null || verb.isBlank()) return unbound();
        return new Execution(verb, id, true);
    }

    /** Synchronous IAC operation with no native publication to claim as its cause. */
    public static Execution local(String verb) {
        var active = current.get();
        if (active == null) return new Execution(verb, null, true);
        return !active.preview && isPreview() ? new Execution(active) : active;
    }

    /** A nested call may request a preview but cannot turn one off by replacing mutable headers. */
    public static boolean isPreview() {
        var active = current.get();
        return active != null && active.preview || Boolean.parseBoolean(ThreadLocalState.headers.get().get(IAC_DRY_RUN));
    }

    /** Default for fireUntilHalt and ambiguous matches. An absent principal must not become an anonymous grant. */
    public static Execution unbound() {
        return new Execution(null, null, false);
    }

    /** Publishes on behalf of the running route or rule. During a dry run it only checks the event. */
    public void publishWorkflow(DestinationRef target, String source, String type, Object data) throws Exception {
        var execution = current.get();
        var verb = execution == null ? null : execution.verb;
        var cause = execution == null ? null : execution.cause;
        if (isPreview()) validate(target, source, type, verb, cause, data);
        else publish(target, source, type, verb, cause, data);
    }

    /** Checks and sends an event, and returns its receipt. Refuses to send during a dry run. */
    public PublicationReceipt publish(DestinationRef target, String source, String type, String verb,
                                      String cause, Object data) throws Exception {
        var ready = prepare(target, source, type, verb, cause, data);
        if (isPreview()) throw new BadRequestException("Cannot issue a publication receipt during a dry run");
        var id = UUID.randomUUID().toString();
        var correlation = ready.correlation() == null ? UUID.randomUUID().toString() : ready.correlation();
        var event = new Publication(source, id, type, correlation, ready.extensions(), ready.data());
        if (ready.intent() != null) {
            var staged = ready.intent().stage(event);
            return new PublicationReceipt(staged.id(), correlation);
        }
        // Keep validation and the immutable payload bound to this attempt.
        // Delivery precedes its notification and the return of the receipt.
        if (!RepositoryParticipation.deferIfCoordinated(() -> {
            try {
                transport.send(ready.connection(), event);
            } catch (IllegalStateException unavailable) {
                throw new ServiceUnavailableException("Publication unavailable");
            }
        })) transport.send(ready.connection(), event);
        return new PublicationReceipt(id, correlation);
    }

    /** Checks that an event could be sent, without sending it. */
    public void validate(DestinationRef target, String source, String type, String verb,
                         String cause, Object data) throws Exception {
        prepare(target, source, type, verb, cause, data);
    }

    private record Prepared(String connection, IntentStore.Prepared intent, String correlation, Map<String, String> extensions, JsonNode data) {}

    private Prepared prepare(DestinationRef target, String source, String type, String verb,
                             String cause, Object data) throws Exception {
        var execution = current.get();
        if (execution != null && !execution.bound) throw new UnauthorisedAccessException("Unbound rule execution");
        if (target == null || target.namespace() == null || target.namespace().isBlank()
                || target.name() == null || target.name().isBlank()) throw new BadRequestException("Missing destination");
        var outer = ThreadLocalState.headers.get();
        // A consequence can change the current headers with ResourceService.withContext. Always
        // check the grants captured at entry, and isolate the authenticator's cryptograph marker.
        var authority = execution == null ? outer : execution.authority;
        ThreadLocalState.headers.set(new HashMap<>(authority));
        try {
            authenticator.authenticateResource("iac.chthonios.org/v1", "CloudEventDestination",
                    Namespace.sqlise(target.namespace()), target.name(), "publish");
        } finally {
            ThreadLocalState.headers.set(outer);
        }
        if (!publications.configured() || !publications.source().equals(source)) {
            throw new BadRequestException("Invalid publication source");
        }
        if (cause != null && (execution == null || !cause.equals(execution.cause) || !execution.verb.equals(verb))) {
            throw new BadRequestException("Unverified publication cause");
        }
        var store = IntentStore.protectedOperation() ? beans.getBean(IntentStore.class) : null;
        if (type == null || type.isBlank() || publications.reserved(type, beans, jdbc, store == null ? 0 : store.workLimit())) {
            throw new BadRequestException("Missing or reserved publication type");
        }
        if (data == null) throw new BadRequestException("Missing publication data");
        var correlation = authority.get(CORRELATION_ID);
        if (correlation != null && correlation.isBlank()) correlation = null;
        var extensions = new HashMap<String, String>();
        if (verb != null) extensions.put("ce-verb", verb);
        if (cause != null) extensions.put("x-chth-causation-id", cause);
        JsonNode payload;
        try {
            payload = publications.safeData(data);
            // Exercise the actual wire validator without minting either ID during preview.
            BinaryCloudEvents.headers(new Publication(source, "preview", type,
                    correlation == null ? "preview" : correlation, extensions, payload));
        } catch (IllegalArgumentException invalid) {
            throw new BadRequestException("Invalid publication metadata or content");
        }
        String connection = directory.resolve(target);
        var intent = store == null ? null : store.prepare(target, connection);
        return new Prepared(connection, intent, correlation, extensions, payload);
    }
}
