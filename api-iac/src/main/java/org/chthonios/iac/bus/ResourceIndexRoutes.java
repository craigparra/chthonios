package org.chthonios.iac.bus;

import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.chthonios.iac.service.scope.GenerationActivation;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.dao.CannotAcquireLockException;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;

import static org.chthonios.core.bus.Headers.IAM_AUTH_DETAILS;
import static org.chthonios.core.bus.Headers.IAM_AUTH_SUBJECT;
import static org.chthonios.core.conf.Properties.IAC_QUEUE_ID_DIRECT_RESOURCE_INDEXER;
import static org.chthonios.core.conf.Properties.IAC_QUEUE_URI_DIRECT_RESOURCE_INDEXER;

/**
 * Camel route and processor responsible for re-indexing IAC resources in the database.
 *
 * <p>Defines the {@code Chthonios IAC Service Resource Indexer} direct route that queries
 * all resources matching a given {@code apiVersion} and {@code kind}, streams each row,
 * and delegates to {@link DatabaseResourceRepository#reIndex} for full-text index updates.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceIndexRoutes extends RouteBuilder implements Processor {

    @Autowired
    private GenerationActivation recovery;

    @Autowired private TokenChecker tokens;
    @Autowired private ObjectMapper mapper;
    @Value("${chthonios.service.iac.resource.indexer.token:}")
    private String credential = "";

    @FunctionalInterface
    private interface Maintenance { void run() throws Exception; }

    // Timer and async row jobs never inherit the triggering request's identity,
    // passphrase or preview flag. An unmanaged installation may remain anonymous.
    private void maintain(Maintenance task) throws Exception {
        var caller = ThreadLocalState.headers.get();
        ThreadLocalState.headers.set(new HashMap<>());
        try {
            if (!credential.isBlank()) {
                var details = tokens.check(credential);
                ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS, mapper.writeValueAsString(details));
                ThreadLocalState.headers.get().put(IAM_AUTH_SUBJECT, details.name());
            }
            task.run();
        } finally {
            ThreadLocalState.headers.set(caller);
        }
    }

    @Value("${chthonios.service.iac.scope.recovery-period:1000}")
    private long recoveryPeriod;

    @Value(IAC_QUEUE_ID_DIRECT_RESOURCE_INDEXER)
    private String id;
    @Value(IAC_QUEUE_URI_DIRECT_RESOURCE_INDEXER)
    private String uri;

    /** Camel producer template used to send messages to the indexer route. */
    protected ProducerTemplate producer;
    /** Repository used to perform the actual re-indexing of each resource row. */
    protected DatabaseResourceRepository repository;

    /**
     * Returns the Camel producer template.
     *
     * @return the producer template
     */
    public ProducerTemplate getProducer() {
        return this.producer;
    }

    /**
     * Injects the Camel producer template.
     *
     * @param producer the producer template to set
     */
    @Autowired
    public void setProducer(ProducerTemplate producer) {
        this.producer = producer;
    }

    /**
     * Returns the database resource repository.
     *
     * @return the repository
     */
    public DatabaseResourceRepository getRepository() {
        return repository;
    }

    /**
     * Injects the database resource repository.
     *
     * @param repository the repository to set
     */
    @Autowired
    public void setRepository(DatabaseResourceRepository repository) {
        this.repository = repository;
    }

    /**
     * Configures the Camel route that streams all resources of the given kind from the database
     * and invokes {@link #process} on each row for re-indexing.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        from("timer:scopeRecovery?period=" + recoveryPeriod + "&delay=" + recoveryPeriod)
                .routeId("scopeRecovery")
                .process(exchange -> maintain(recovery::recover));
        from(this.uri)
                .id(this.id)
                .description("Chthonios IAC Service Resource Indexer")
                // A busy writer can exhaust the coordinator's immediate retries.
                // Only redeliver transient lock failures. The row CAS rechecks
                // the actual resource and the transaction-current policy.
                .onException(CannotAcquireLockException.class)
                    .maximumRedeliveries(2).redeliveryDelay(100)
                .end()
                .to("sql:select * from resources where api_version = :#apiVersion and kind = :#kind?outputType=StreamList&dataSource=#iacDatasource")
                .split(body()).streaming()
                    .process(this)
                .end();
    }

    /**
     * Processes a single database row by delegating to {@link DatabaseResourceRepository#reIndex}.
     *
     * @param exchange the Camel exchange whose body is the raw resource row {@link Map}
     * @throws Exception if re-indexing fails
     */
    @Override
    public void process(Exchange exchange) throws Exception {
        var row = exchange.getIn().getBody(Map.class);
        maintain(() -> repository.reIndex(row));
    }

    /**
     * Triggers an asynchronous re-index operation for all resources of the specified kind.
     *
     * @param apiVersion the API version of the resources to re-index
     * @param kind       the resource kind to re-index
     * @throws Exception if the asynchronous send fails
     */
    public void reindex(String apiVersion, String kind) throws Exception {
         this.getProducer().asyncSend(uri, new Processor() {
            public void process(Exchange exchange) throws Exception {
                exchange.getIn().setHeader("apiVersion", apiVersion);
                exchange.getIn().setHeader("kind", kind);
            }
        });
    }
}
