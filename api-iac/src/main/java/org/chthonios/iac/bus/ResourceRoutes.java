package org.chthonios.iac.bus;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.service.ResourceService;
import org.apache.camel.Exchange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static org.chthonios.core.conf.Properties.DATABASE_QUERY_LIMIT_DEFAULT;
import static org.chthonios.iac.sdk.Resources.VERB_INSERT_OR_UPDATE;
import static java.lang.String.format;
import static org.apache.camel.language.groovy.GroovyLanguage.groovy;

/**
 * Main Apache Camel route and processor for the Chthonios IAC resource service.
 *
 * <p>Defines two routes:
 * <ol>
 *   <li><b>Internal route</b> — receives all IAC requests, applies policy authorization when an
 *       IAM token is present, then forwards to the privileged consumer queue.</li>
 *   <li><b>Privileged route</b> — applies authentication details and dispatches to
 *       {@link #process(Exchange)} which routes each request to the appropriate
 *       {@link ResourceService} method based on the {@code x-chth-iac-verb} header.</li>
 * </ol>
 * Supported verbs include: {@code insert-or-update}, {@code annotate}, {@code label}, {@code transform},
 * {@code move}, {@code get}, {@code list}, {@code list-sub-resources}, {@code get-parent-resource},
 * {@code list-namespace}, {@code list-kind}, {@code list-kind-with-name}, {@code list-resource-logs},
 * {@code delete}, {@code delete-collection}, {@code delete-namespace}, and any custom execute verb.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceRoutes extends AbstractProcessor {



    Logger logger = LoggerFactory.getLogger(ResourceRoutes.class);

    @Value(POLICY_QUEUE_URI_FWD_IAC)
    private String policyGatewayUriFwdIac;
    @Value(AUDIENCE_IAC)
    private String iacAudience;

    @Value(IAC_QUEUE_ID) private String internalId;
    @Value(IAC_QUEUE_URI) private String internalUri;
    @Value(IAC_QUEUE_ID_PRIVILEGED) private String privilegedId;
    @Value(IAC_QUEUE_URI_PRIVILEGED_FWD_IAC) private String privilegedProducerUriFwd;
    @Value(IAC_QUEUE_URI_PRIVILEGED) private String privilegedConsumerUri;


    @Value(DATABASE_QUERY_LIMIT_DEFAULT)
    private int queryLimit;

    @Autowired
    private ResourceService resourceService;

    /**
     * Configures the internal and privileged Camel routes for the IAC resource service.
     *
     * <p>The internal route conditionally applies policy authorization when an IAM token header
     * is present, then forwards to the privileged producer. The privileged route processes
     * the authenticated exchange via {@link #process(Exchange)}.</p>
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from(internalUri)
                .id(internalId)
                .description("Chthonios Resource Service (Internal)")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .setHeader(POLICY_AUDIENCE).constant(iacAudience)
                .choice().when(groovy("headers['x-chth-iam-token'] != null"))
                    // own URI property: with exclusive reply queues (amq-exclusive-reply-to profile) it needs a
                    // distinct reply queue to avoid crossover when co-bundled with other policy forwarders
                    .to(policyGatewayUriFwdIac)
                    .removeHeader(POLICY_AUDIENCE)
                .otherwise()
                    .removeHeader(IAM_AUTH_SUBJECT)
                    .removeHeader(IAM_AUTH_DETAILS)
                    .to(privilegedProducerUriFwd);

        from(this.privilegedConsumerUri)
                .id(this.privilegedId)
                .description("Chthonios Resource Service")
                .process(CORRELATION_PROCESSOR)
                .process(AUTHENTICATION_DETAILS_PROCESSOR)
                .process(this)
                .removeHeader(IAM_PASSPHRASE);
    }

    /**
     * Dispatches the incoming exchange to the appropriate {@link ResourceService} method based on
     * the {@code x-chth-iac-verb} header. Propagates dry-run and passphrase state via
     * {@link ThreadLocalState} and logs timing information.
     *
     * @param exchange the Camel exchange carrying IAC verb, namespace, kind, name, and body headers
     * @throws Exception if the dispatched service operation fails
     */
    public void process(Exchange exchange) throws Exception {
        ThreadLocalState.headers.get().put(IAM_PASSPHRASE, exchange.getMessage().getHeader(IAM_PASSPHRASE, String.class));
        ThreadLocalState.headers.get().put(IAC_DRY_RUN,exchange.getMessage().getHeader(IAC_DRY_RUN, String.class));
        var dryRun = exchange.getMessage().getHeader(IAC_DRY_RUN, String.class) != null && exchange.getMessage().getHeader(IAC_DRY_RUN, String.class).equalsIgnoreCase("true");
        if (exchange.getMessage().getHeader(IAC_VERB) != null) {
            long start = System.currentTimeMillis();
            logger.info("Processing x-chth-correlation-id {} verb \"{}\" {}.", exchange.getMessage().getHeader(CORRELATION_ID), exchange.getMessage().getHeader(IAC_VERB), dryRun ? "(dry run)" : "");

            switch (exchange.getMessage().getHeader(IAC_VERB, String.class)) {
                case VERB_INSERT_OR_UPDATE:
                    var body = getBody(exchange, new TypeReference<CreateResourcesRequest>(){});
                    setBody(exchange,
                            this.resourceService.insertOrUpdate(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    exchange.getMessage().getHeader(IAC_RELATIONSHIP, String.class),
                                    body.getResources(),
                                    exchange.getMessage().getHeader(IAC_DRY_RUN, Boolean.class),
                                    body.getSelectors()
                            )
                    );
                    break;
                case "annotate":
                    body = getBody(exchange, new TypeReference<CreateResourcesRequest>(){});
                    setBody(exchange,
                            this.resourceService.annotate(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    exchange.getMessage().getHeader(IAC_ANNOTATION_KEY, String.class),
                                    body.getResources(),
                                    exchange.getMessage().getHeader(IAC_DRY_RUN, Boolean.class),
                                    body.getSelectors()
                            )
                    );
                    break;
                case "label":
                    body = getBody(exchange, new TypeReference<CreateResourcesRequest>(){});
                    setBody(exchange,
                            this.resourceService.label(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    exchange.getMessage().getHeader(IAC_LABEL_KEY, String.class),
                                    body.getResources(),
                                    exchange.getMessage().getHeader(IAC_DRY_RUN, Boolean.class),
                                    body.getSelectors()
                            )
                    );
                    break;
                case "transform":
                    setBody(exchange,
                            this.resourceService.transform(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    exchange.getMessage().getHeader(IAC_DRY_RUN, Boolean.class),
                                    getBody(exchange, new TypeReference<>(){})
                            )
                    );
                    break;
                case "move":
                    setBody(exchange,
                            this.resourceService.move(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    exchange.getMessage().getHeader(IAC_TO_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_TO_NAME, String.class)
                            )
                    );
                    break;
                case "get":
                    setBody(exchange,
                            this.resourceService.get(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    getBody(exchange, new TypeReference<>(){})
                            )
                    );
                    break;
                case "list":
                    setBody(exchange,
                            this.resourceService.list(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    getQueryOffset(exchange),
                                    getQueryLimit(exchange)
                            ));
                    break;
                case "list-sub-resources":
                    setBody(exchange,
                            this.resourceService.listResourceChildren(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_SUB_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    getQueryOffset(exchange),
                                    getQueryLimit(exchange)
                            ));
                    break;
                case "get-parent-resource":
                    setBody(exchange,
                            this.resourceService.getResourceParent(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    getBody(exchange, new TypeReference<>(){})
                            ));
                    break;
                case "list-namespace":
                    setBody(exchange,
                            this.resourceService.listNamespace(
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    getQueryOffset(exchange),
                                    getQueryLimit(exchange)));
                    break;
                case "list-kind":
                    setBody(exchange,
                            this.resourceService.listKindred(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    getQueryOffset(exchange),
                                    getQueryLimit(exchange)));
                    break;
                case "list-kind-with-name":
                    setBody(exchange,
                            this.resourceService.listKindredResourcesWithName(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    getQueryOffset(exchange),
                                    getQueryLimit(exchange)));
                    break;
                case "list-resource-logs":
                    setBody(exchange,
                            this.resourceService.listResourceRevisions(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    exchange.getMessage().getHeader(IAC_REVISION_START, String.class),
                                    exchange.getMessage().getHeader(IAC_REVISION_END, String.class),
                                    exchange.getMessage().getHeader(IAC_TIMESTAMP_FROM, String.class),
                                    exchange.getMessage().getHeader(IAC_TIMESTAMP_TO, String.class),
                                    getQueryOffset(exchange),
                                    getQueryLimit(exchange)));
                    break;
                case "delete":
                    setBody(exchange,
                            this.resourceService.delete(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    false,
                                    getBody(exchange, new TypeReference<>(){})
                            ));
                    break;
                case "delete-collection":
                    setBody(exchange,
                            this.resourceService.deleteCollection(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    false,
                                    getQueryOffset(exchange),
                                    getQueryLimit(exchange)));
                    break;
                case "delete-namespace":
                    setBody(exchange,
                            this.resourceService.deleteNamespace(
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    false,
                                    getQueryOffset(exchange),
                                    getQueryLimit(exchange)));
                    break;
                default:
                    setBody(exchange,
                            this.resourceService.execute(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    exchange.getMessage().getHeader(IAC_VERB, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    exchange.getMessage().getHeader(IAC_DRY_RUN, Boolean.class)
                            )
                    );
                    exchange.getMessage().setHeader(CONTENT_TYPE, ThreadLocalState.headers.get().get(CONTENT_TYPE));
                    break;
            }

            var duration = System.currentTimeMillis() - start;
            var retries = ThreadLocalState.headers.get().getOrDefault(IAC_RETRY_COUNT, "0");
            logger.info("Completed x-chth-correlation-id {} verb \"{}\" {}in {} ms (retries={}).", exchange.getMessage().getHeader(CORRELATION_ID), exchange.getMessage().getHeader(IAC_VERB), dryRun ? "(dry run) " : "", duration, retries);
        } else {
            exchange.getMessage().setHeader(EXCEPTION, "iacVerbNotSet");
            exchange.getMessage().setHeader(EXCEPTION_MESSAGE, "Header x-chth-iac-verb not set.");
            exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
        }

        ThreadLocalState.headers.get().clear();
    }

    /**
     * Resolves the query limit from the exchange header, falling back to the configured default.
     *
     * @param exchange the Camel exchange
     * @return the query limit to apply
     */
    private int getQueryLimit(Exchange exchange) {
        return exchange.getMessage().getHeader(CHTHONIOS_QUERY_LIMIT, Integer.class) != null ? exchange.getMessage().getHeader(CHTHONIOS_QUERY_LIMIT, Integer.class) : queryLimit;
    }

    /**
     * Resolves the query offset from the exchange header, defaulting to {@code 0}.
     *
     * @param exchange the Camel exchange
     * @return the query offset to apply
     */
    private int getQueryOffset(Exchange exchange) {
        return exchange.getMessage().getHeader(CHTHONIOS_QUERY_OFFSET, Integer.class) != null ? exchange.getMessage().getHeader(CHTHONIOS_QUERY_OFFSET, Integer.class) : 0;
    }

}
