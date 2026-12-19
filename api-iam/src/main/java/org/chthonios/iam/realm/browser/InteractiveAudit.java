package org.chthonios.iam.realm.browser;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.access.ApplicationCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.chthonios.core.conf.Components.DATASOURCE_IAM;

/**
 * Records interactive outcomes. Only trusted operation names, configured applications and
 * fixed statuses belong in metrics. Subject and correlation remain in the audit log.
 *
 * @since 1.0.0
 */
@Component
public final class InteractiveAudit {
    private static final Logger LOG = LoggerFactory.getLogger(InteractiveAudit.class);
    private final MeterRegistry registry;
    private final Map<String, String> applications = new HashMap<>();
    private boolean implicit = true;

    InteractiveAudit(MeterRegistry registry) {
        this.registry = registry;
    }

    @Autowired
    InteractiveAudit(ObjectProvider<MeterRegistry> registries, @Qualifier(DATASOURCE_IAM) DataSource source,
                     RealmProperties properties) {
        this(registries.getIfAvailable(() -> Metrics.globalRegistry));
        implicit = ApplicationCatalog.keepsImplicit(properties.applications());
        properties.applications().forEach((id, settings) -> {
            if (settings.enabled()) {
                applications.put(settings.machineClient(), id);
                applications.put("iac-browser-" + id, id);
                applications.merge(settings.audience(), id, (a, b) -> "shared");
            }
        });
        if (source instanceof HikariDataSource pool) {
            registry.gauge("iam.interactive.sql.pending", pool, p -> p.getHikariPoolMXBean() == null
                    ? 0 : p.getHikariPoolMXBean().getThreadsAwaitingConnection());
            registry.gauge("iam.interactive.sql.utilization", pool, p -> p.getHikariPoolMXBean() == null
                    ? 0 : (double) p.getHikariPoolMXBean().getActiveConnections() / p.getMaximumPoolSize());
        }
    }

    /**
     * @param client configured client or resource, possibly supplied by a caller
     * @return a configured application name or a fixed fallback
     */
    public String application(String client) {
        if (applications.isEmpty()) return "iac";
        // Beside applications that are not IAC, the single installation's own clients are not listed by name.
        return applications.getOrDefault(client, implicit ? "iac" : "unknown");
    }

    /**
     * @param event fixed operation name
     * @param realm validated realm
     * @param subject authenticated local subject, if known
     * @param app trusted application name, if applicable
     * @param outcome fixed result name
     * @param correlationId internal correlation ID, generated if absent
     */
    public void record(String event, String realm, String subject, String app, String outcome, String correlationId) {
        // Browser completion redeems a code inside the handle transaction. A later failure
        // rolls both changes back. Denials must remain visible even after rollback.
        if ("success".equals(outcome) && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(event, realm, subject, app, outcome, correlationId, null);
                }
            });
        } else {
            publish(event, realm, subject, app, outcome, correlationId, null);
        }
    }

    /** Records a successful sign-in and where the user came from. */
    void login(String realm, String subject, String source) {
        publish("login", realm, subject, null, "success", null, source);
    }

    private void publish(String event, String realm, String subject, String app, String outcome, String correlationId,
                        String source) {
        String application = field(app);
        LOG.info("event={} realm={} subject={} application={} outcome={} source={} correlation={}",
                event, field(realm), field(subject), application, outcome, field(source),
                correlationId == null ? UUID.randomUUID() : field(correlationId));
        registry.counter("iam.interactive.events", "operation", event, "application", application, "status", outcome)
                .increment();
    }

    private static String field(String value) {
        return value != null && value.matches("[\\p{L}\\p{N}._@:-]{1,512}") ? value : "-";
    }
}
