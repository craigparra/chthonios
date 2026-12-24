package org.chthonios.iac.bus;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.core.bus.AuthenticationDetailsProcessor;
import org.chthonios.core.bus.CorrelationProcessor;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.api.RequestExpressions;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.publication.PublishRequest;
import org.apache.camel.Exchange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import org.chthonios.iac.service.scope.ScopeTransport;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static org.chthonios.iac.sdk.Resources.VERB_INSERT_OR_UPDATE;
import static java.lang.String.format;
import static org.chthonios.core.bus.AuthenticationDetailsProcessor.isolated;

/**
 * Main Apache Camel route and processor for the Chthonios IAC resource service.
 *
 * <p>Defines two routes:
 * <ol>
 *   <li><b>Internal route</b> — discards supplied identities and checks any token before
 *       forwarding to the privileged consumer queue.</li>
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

    private static final Logger logger = LoggerFactory.getLogger(ResourceRoutes.class);

    @Autowired private TokenChecker tokens;
    @Autowired private CorrelationProcessor correlation;
    @Autowired private AuthenticationDetailsProcessor identities;

    @Value(IAC_QUEUE_ID) private String internalId;
    @Value(IAC_QUEUE_URI) private String internalUri;
    @Value(IAC_QUEUE_ID_PRIVILEGED) private String privilegedId;
    @Value(IAC_QUEUE_URI_PRIVILEGED_FWD_IAC) private String privilegedProducerUriFwd;
    @Value(IAC_QUEUE_URI_PRIVILEGED) private String privilegedConsumerUri;

    @Value(DATABASE_QUERY_LIMIT_DEFAULT)
    private int queryLimit;

    @Autowired
    private ResourceService resourceService;

    @Autowired private ResourceRegistry registry;
    @Autowired private ScopeTransport scopes;
    @Autowired private RequestExpressions expressions;

    /**
     * Checks tokens on the internal route. Only the privileged route trusts identity headers.
     * Handled exceptions return the bus error without continuing to the next processor.
     */
    @Override
    public void configure() {
        onException(Exception.class)
                .handled(true)
                .process(this::cleanReply)
                .bean(EXCEPTION_PROCESSOR);

        from(internalUri)
                .id(internalId)
                .description("Chthonios Resource Service (Internal)")
                .removeHeaders("x-chth-iam-auth-*")
                .removeHeaders(EXCEPTION + "*")
                .process(isolated(correlation, this::checkToken))
                .choice()
                    .when(this::privateOperation)
                        .process(isolated(correlation, identities, this))
                        .process(this::cleanReply)
                    .otherwise()
                        .to(privilegedProducerUriFwd)
                        .process(this::cleanReply)
                        .to(format("log:%s%s", getClass(), groupLoggingParameters))
                .end();

        from(privilegedConsumerUri)
                .id(privilegedId)
                .removeHeaders(EXCEPTION + "*")
                .description("Chthonios Resource Service")
                .process(isolated(correlation, identities, this))
                .process(this::cleanReply);
    }

    /** Reads a request's body, and refuses expressions in it when this server doesn't accept them. */
    @Override
    protected <T> T getBody(Exchange exchange, TypeReference<T> type) throws Exception {
        T body = super.getBody(exchange, type);
        if (body instanceof ResourceSelectors selectors) expressions.check(selectors);
        if (body instanceof CreateResourcesRequest request) expressions.check(request.getSelectors());
        return body;
    }

    private void checkToken(Exchange exchange) throws Exception {
        var message = exchange.getMessage();
        Object credential = message.removeHeader(IAM_TOKEN);
        removeCredentials(exchange, true);
        if (credential != null) {
            if (!(credential instanceof String token)) throw new InvalidCredentialException();
            var details = tokens.check(token);
            message.setHeader(IAM_AUTH_DETAILS, objectMapper.writeValueAsString(details));
            message.setHeader(IAM_AUTH_SUBJECT, details.name());
        }
    }

    private void cleanReply(Exchange exchange) {
        exchange.getMessage().getHeaders().keySet().removeIf(ScopeTransport::option);
        exchange.getMessage().removeHeaders("x-chth-iam-auth-*");
        removeCredentials(exchange, false);
    }

    private void removeCredentials(Exchange exchange, boolean keepPassphrase) {
        exchange.getMessage().getHeaders().keySet().removeIf(name -> {
            String key = name.toLowerCase(Locale.ROOT);
            if (keepPassphrase && IAM_PASSPHRASE.equals(key)) return false;
            return key.contains("secret") || key.contains("password") || key.contains("passphrase")
                    || key.contains("authorization") || key.endsWith("-token");
        });
    }

    /**
     * Dispatches the incoming exchange to the appropriate {@link ResourceService} method based on
     * the {@code x-chth-iac-verb} header. Propagates dry-run state via
     * {@link ThreadLocalState} and logs timing information.
     *
     * @param exchange the Camel exchange carrying IAC verb, namespace, kind, name, and body headers
     * @throws Exception if the dispatched service operation fails
     */
    @Override
    public void process(Exchange exchange) throws Exception {
        if (!privateOperation(exchange)) {
            try {
                dispatch(exchange);
            } catch (Exception problem) {
                if (ScopeTransport.failure(problem).status() != 409) throw problem;
                reject(exchange, problem);
            }
            return;
        }
        var message = exchange.getMessage();
        try {
            var options = ScopeTransport.options(message.getHeaders());
            message.getHeaders().keySet().removeIf(ScopeTransport::option);
            byte[] bytes = message.getBody() == null ? new byte[0] : message.getBody(byte[].class);
            String input = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            if (ScopeTransport.read(options.get(IAC_VERB))) {
                setBody(exchange, scopes.read(options,input));
                return;
            }
            boolean preview = PublishRequest.preview(options);
            var original = new java.util.HashMap<>(message.getHeaders());
            setBody(exchange, scopes.use(options, "camel", bytes, () -> {
                message.setHeaders(new java.util.HashMap<>(original));
                message.setHeader(IAC_DRY_RUN, String.valueOf(preview));
                message.setBody(input);
                dispatch(exchange);
                return null;
            }));
        } catch (Exception problem) {
            reject(exchange,problem);
        }
    }

    private boolean privateOperation(Exchange exchange) {
        var message = exchange.getMessage();
        return message.getHeaders().keySet().stream().anyMatch(ScopeTransport::option)
                || "ResourceScope".equalsIgnoreCase(message.getHeader(IAC_KIND,String.class))
                   && ScopeTransport.read(message.getHeader(IAC_VERB,String.class));
    }

    private void reject(Exchange exchange, Exception problem) throws Exception {
        var failure = ScopeTransport.failure(problem);
        var message = exchange.getMessage();
        message.setHeader(EXCEPTION, failure.code());
        message.setHeader(EXCEPTION_MESSAGE, failure.code());
        message.removeHeader(EXCEPTION_TRACE);
        setBody(exchange, Map.of("error", failure.code()));
    }

    private void dispatch(Exchange exchange) throws Exception {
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
                    var message = exchange.getMessage();
                    String kind = message.getHeader(IAC_KIND, String.class);
                    if (PublishRequest.VERB.equalsIgnoreCase(message.getHeader(IAC_VERB, String.class))
                            && PublishRequest.KIND.equalsIgnoreCase(registry.getCanonicalKind(kind))) {
                        var headers = PublishRequest.metadata(message.getHeaders());
                        boolean preview = PublishRequest.preview(headers);
                        var input = PublishRequest.read(headers, message.getBody(String.class), preview);
                        setBody(exchange, resourceService.execute(headers.get(IAC_API_VERSION), headers.get(IAC_NAMESPACE),
                                headers.get(IAC_KIND), headers.get(IAC_NAME), headers.get(IAC_VERB), input, preview));
                        break;
                    }
                    String api = message.getHeader(IAC_API_VERSION, String.class);
                    boolean fire = "fire".equals(message.getHeader(IAC_VERB, String.class))
                            && (api == null || api.isEmpty() || PublishRequest.API.equals(api))
                            && "RuleSet".equalsIgnoreCase(registry.getCanonicalKind(kind));
                    setBody(exchange,
                            this.resourceService.execute(
                                    exchange.getMessage().getHeader(IAC_API_VERSION, String.class),
                                    exchange.getMessage().getHeader(IAC_NAMESPACE, String.class),
                                    exchange.getMessage().getHeader(IAC_KIND, String.class),
                                    exchange.getMessage().getHeader(IAC_NAME, String.class),
                                    exchange.getMessage().getHeader(IAC_VERB, String.class),
                                    getBody(exchange, new TypeReference<>(){}),
                                    fire ? PublishRequest.preview(message.getHeaders())
                                            : message.getHeader(IAC_DRY_RUN, Boolean.class)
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
