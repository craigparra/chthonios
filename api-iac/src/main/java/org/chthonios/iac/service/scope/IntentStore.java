package org.chthonios.iac.service.scope;

import java.util.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.model.core.CloudEventDestinationSpec;
import org.chthonios.iac.model.core.DestinationRef;
import org.chthonios.iac.service.publication.PublishRequest;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.model.Publication;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static org.chthonios.core.bus.Headers.IAM_AUTH_DETAILS;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** Stores publications in the same transaction as the change that caused them, for delivery after it commits. */
@Component
public final class IntentStore {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private final JdbcTemplate jdbc;
    private final KnativeProperties properties;
    private final ScopeLimits limits;
    private final TransactionTemplate transaction;

    IntentStore(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, KnativeProperties properties, ScopeLimits limits) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.limits = limits;
        transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    /** Returns whether this thread is in a protected operation. */
    public static boolean protectedOperation() {
        var op = ScopeOperation.active();
        return op != null && op.protectedWrite();
    }

    /** Returns the limit on work in one operation. */
    public int workLimit() { return limits.getWork(); }

    /** A checked publication that is ready to store. */
    @FunctionalInterface
    public interface Prepared {
        /** Stores the event for delivery after the transaction commits, and returns it. */
        Publication stage(Publication event);
    }

    /** Reconcile the cached publication directory with this transaction's destination.
     * A deployment change can rotate credentials, never silently retarget an approval. */
    public Prepared prepare(DestinationRef target, String connection) throws Exception {
        var op = Objects.requireNonNull(ScopeOperation.active());
        var address = new Address(new TypeKey(PublishRequest.API,PublishRequest.KIND), target.namespace(),target.name());
        op.authorizePublication(address);
        var rows = jdbc.queryForList("""
                select spec from resources where api_version=? and kind='cloudeventdestination'
                and namespace=? and name=?
                """,byte[].class,PublishRequest.API,address.namespace().toLowerCase(Locale.ROOT),
                address.name().toLowerCase(Locale.ROOT));
        if (rows.size()!=1 || !properties.isConfigured(connection)
                || !connection.equals(JSON.readValue(rows.getFirst(),CloudEventDestinationSpec.class).getConnectionRef()))
            throw new IllegalStateException("Publication destination unavailable");
        String digest = DigestUtils.sha256Hex(properties.connections().get(connection).url().toString());
        return event -> {
            if (ScopeOperation.active() != op) throw new IllegalStateException("Expired publication approval");
            var approved = new Publication(event.source(), op.deliveryKey(), event.type(), event.correlationId(),
                    event.extensions(), event.data());
            stage(new ScopeIntent(address, connection, digest, approved));
            return approved;
        };
    }

    /** Adds an intent to the active protected operation. */
    void stage(ScopeIntent intent) {
        var op = Objects.requireNonNull(ScopeOperation.active());
        if (!op.protectedWrite() || op.condition().replay() || op.intentCount() >= limits.getWork())
            throw new IllegalStateException("Cannot stage publication");
        op.stageIntent(this,intent);
    }

    private record Audit(String realm, String subject, String verb, Address target, String digest, List<Stamp> observations) {}

    /**
     * Writes the intents of an operation with a record of who made the change and on what basis. A dry run writes
     * nothing.
     */
    void persist(ScopeOperation operation, List<ScopeIntent> intents) {
        var request = operation.request();
        if (request.preview()) return;
        String details = ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS);
        var actor = details == null || details.isBlank() ? null : JSON.readValue(details,AuthenticationDetails.class);
        var approval = operation.condition();
        var audit = new Audit(actor == null ? null : actor.realm(),actor == null ? null : actor.subject(),
                request.verb(), request.target(), approval.digest(), approval.vector());
        long now = System.currentTimeMillis();
        jdbc.update("insert into scope_audit(operation_id,issued_at,record_data) values(?,?,?)",
                request.operationId(),now,JSON.writeValueAsString(audit));
        for (var intent : intents) {
            jdbc.update("""
                    insert into scope_intent(delivery_id,operation_id,payload,delivery_state,due_at)
                    values(?,?,?,'pending',?)
                    """, intent.event().id(),request.operationId(),JSON.writeValueAsString(intent),now);
        }
    }

    /** An intent leased to one dispatcher for one attempt. */
    record Claim(String key, UUID lease, int attempt, String payload) {
        /** Returns the intent to send. */
        ScopeIntent intent() { return JSON.readValue(payload, ScopeIntent.class); }
        @Override public String toString() { return "Claim[redacted]"; }
    }

    // Claim in a separate short transaction. The conditional update arbitrates
    // concurrent workers, including workers recovering an abandoned lease.
    /** Leases the next due intent, or returns null. Must run outside a transaction. */
    Claim claim(int maximum, long leaseMillis) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive())
            throw new IllegalStateException("Dispatch requires committed state");
        return transaction.execute(status -> {
            long now = System.currentTimeMillis();
            var rows = jdbc.queryForList("""
                    select delivery_id,attempts,payload from scope_intent
                    where delivery_state in ('pending','leased') and due_at<=? order by due_at limit 1
                    """, now);
            if (rows.isEmpty()) return null;
            var row = rows.getFirst();
            String key = (String) row.get("delivery_id");
            int attempts = ((Number)row.get("attempts")).intValue();
            UUID lease = UUID.randomUUID();
            boolean exhausted = attempts >= maximum;
            int changed = jdbc.update("""
                    update scope_intent set lease_id=?,delivery_state=?,due_at=?,attempts=?
                    where delivery_id=? and delivery_state in ('pending','leased') and due_at<=? and attempts=?
                    """, exhausted ? null : lease, exhausted ? "failed" : "leased",now+leaseMillis,
                    exhausted ? attempts : attempts+1,key,now,attempts);
            if (changed==0 || exhausted) return null;
            return new Claim(key,lease,attempts+1,(String)row.get("payload"));
        });
    }

    /** Records the result of an attempt, unless the lease has passed to another dispatcher. */
    void finish(Claim claim, String state, long delay) {
        jdbc.update("""
                update scope_intent set delivery_state=?,due_at=?,lease_id=null
                where delivery_id=? and delivery_state='leased' and lease_id=?
                """,state,System.currentTimeMillis()+delay,claim.key(),claim.lease());
    }
}
