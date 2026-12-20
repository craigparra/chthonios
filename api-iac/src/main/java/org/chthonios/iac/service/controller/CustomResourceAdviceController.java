package org.chthonios.iac.service.controller;

import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.http.base.HttpOperationFailedException;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.bus.ExpressionRoutes;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.chthonios.iac.service.scope.EffectContract;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;

/**
 * Decorator controller that applies pre/post advice expressions from a CRD definition.
 *
 * <p>Before create, evaluates all {@code beforeCreate} advice expressions from the CRD spec.
 * After create/update/delete, evaluates all {@code afterCreate}/{@code afterUpdate}/{@code afterDelete}
 * advice expressions. Advice expressions can invoke any language supported by
 * {@link ExpressionRoutes}.</p>
 *
 * @since 1.0.0
 */
public class CustomResourceAdviceController extends DelegatingController {

    private final Logger logger = LoggerFactory.getLogger(CustomResourceAdviceController.class);
    private final ResourceLocalCache resourceLocalCache;
    private final ProducerTemplate producerTemplate;
    private final ObjectMapper objectMapper;
    private final ExpressionRoutes expressionRoutes;
    private final ResourceRegistry resourceRegistry;
    private final ApplicationContext applicationContext;

    public CustomResourceAdviceController(ResourceController delegate,
                                          ResourceLocalCache resourceLocalCache,
                                          ProducerTemplate producerTemplate,
                                          ObjectMapper objectMapper,
                                          ExpressionRoutes expressionRoutes,
                                          ResourceRegistry resourceRegistry,
                                          ApplicationContext applicationContext) {
        super(delegate);
        this.resourceLocalCache = resourceLocalCache;
        this.producerTemplate = producerTemplate;
        this.objectMapper = objectMapper;
        this.expressionRoutes = expressionRoutes;
        this.resourceRegistry = resourceRegistry;
        this.applicationContext = applicationContext;
    }

    /**
     * Returns whether a verb's advice sends a request to a URI or a Route. The receiver may use this server before it
     * replies, so no transaction can be open while the request is made.
     */
    public static boolean callsOut(ResourceController controller, String verb) throws Exception {
        for (var current = controller; current instanceof DelegatingController decorator; current = decorator.getDelegate()) {
            if (current instanceof CustomResourceAdviceController advised) return advised.callsOut(verb);
        }
        return false;
    }

    private boolean callsOut(String verb) throws Exception {
        var crd = resourceLocalCache.getCustomResourceDefinition(getApiVersion(), getKind());
        if (crd == null || ObjectUtils.isEmpty(crd.getSpec().getAdvice())) return false;
        return crd.getSpec().getAdvice().stream()
                .filter(advice -> advice.getVerbs().stream().anyMatch(verb::equalsIgnoreCase))
                .flatMap(advice -> advice.getActions().stream())
                .anyMatch(action -> StringUtils.isNotEmpty(action.getUri()) || StringUtils.isNotEmpty(action.getRouteRef()));
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        return (Resource) advice(resource, "before", "create");
    }

    protected Resource afterCreate(Resource resource) throws Exception {
        return (Resource) advice(resource, "after", "create");
    }

    protected Resource beforeUpdate(Resource resource) throws Exception {
        return (Resource) advice(resource, "before", "update");
    }

    protected Resource afterUpdate(Resource resource) throws Exception {
        return (Resource) advice(resource, "after", "update");
    }

    protected Object beforePatch(String namespace, String name, Object spec) throws Exception {
        return  advice(namespace, name, "before", "patch");
    }

    protected Resource afterPatch(Resource resource) throws Exception {
        return (Resource) advice(resource, "after", "patch");
    }

    protected void beforeGet(String namespace, String name) throws Exception {
        advice(namespace, name, "before", "get");
    }


    protected Resource afterGet(String namespace, String name, Resource resource) throws Exception {
        return (Resource) advice(resource, "after", "get");
    }

    protected Resource beforeList(Resource resource) throws Exception {
        return (Resource) advice(resource, "before", "list");
    }

    protected Resource afterList(Resource resource) throws Exception {
        return (Resource) advice(resource, "after", "list");
    }


    protected void beforeDelete(String namespace, String name) throws Exception {
        advice(namespace, name, "before", "delete");
    }


    protected Resource afterDelete(Resource resource, String namespace, String name) throws Exception {
        return (Resource) advice(resource, "after", "delete");
    }

    protected Object beforeExecute(String namespace, String name, String verb, Object context) throws Exception {
        return  advice(namespace, name, "before", verb, context );
    }

    protected Object afterExecute(String namespace, String name, String verb, Object context, Object result) throws Exception {
        return  advice(namespace, name, "after", verb, result);
    }

    private Object advice ( String namespace, String name , String advice, String verb) throws Exception {
        return advice(namespace, name, advice, verb, null);
    }

    private Object advice ( String namespace, String name , String advice, String verb, Object context) throws Exception {
        var resource = delegate.getResource(namespace, name);
        return advice(resource, advice, verb, context, true);
    }

    private Object advice (Resource resource, String advice, String verb) throws Exception {
        return advice(resource, advice, verb, null, false);
    }

    private Object advice (Resource resource, String advice, String verb, Object context, boolean execute) throws Exception {

        var authString = ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS);
        var auth = StringUtils.isNotEmpty(authString) ? objectMapper.readValue(authString, AuthenticationDetails.class) : null;
        var subject = ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT);

        var crd = resourceLocalCache.getCustomResourceDefinition(resource);
        var adviceList = crd.getSpec().getAdvice();
        Object payload = context != null ? context : resource;
        var id =  resource.id;
        if (ObjectUtils.isNotEmpty(adviceList)) {
            for ( CustomResourceAdvice cra : adviceList) {
                if (cra.getAdvice().toString().equalsIgnoreCase(advice) && cra.getVerbs().stream().anyMatch(verb::equalsIgnoreCase)) {
                    // Check the actual matching advice, including reads nested inside a write.
                    // No URI, ruleset, route or expression is trusted by default.
                    EffectContract.rejectUnsafe(resourceRegistry.getResourceRepository() instanceof DatabaseResourceRepository db
                            ? db.writer() : null);
                    try (var scope = ExplicitPublisher.local(verb).activate()) {
                        for (CustomResourceAction action : cra.getActions()) {
                            if (StringUtils.isNotEmpty(action.getUri())){
                                payload = request(action.getUri(), resource, payload, verb, subject, auth, execute);
                            }
                            if (ObjectUtils.isNotEmpty(action.getExpression())){
                                payload =  this.expressionRoutes.evaluate(action.getExpression().getLang(), action.getExpression().getExpression(), payload);
                            }
                            if (ObjectUtils.isNotEmpty(action.getRuleSet())){
                                payload =  fire(resource,action.getRuleSet(), payload);
                            }
                            if (ObjectUtils.isNotEmpty(action.getRouteRef())){
                                var routeRef = action.getRouteRef().split("\\.");
                                var name = routeRef[0];
                                var namespace = routeRef.length > 1 ? routeRef[1] : (resource.getMetadata().getNamespace() != null ? resource.getMetadata().getNamespace() : "");
                                var route = (Route)resourceRegistry.getResourceRepository().queryResource("iac.chthonios.org/v1","Route",namespace,name);
                                Object obj = (route.getSpec().getDefinition());
                                obj = ((List<Map<String,Object>>)obj).getFirst();
                                obj = ((Map<String,Object>)obj).get("from");
                                obj = ((Map<String,Object>)obj).get("uri");
                                payload = request( obj.toString(), resource, payload, verb, subject, auth, execute);
                            }
                            if (ObjectUtils.isNotEmpty(action.getExpressionRef())){
                                var expRef = action.getExpressionRef().split("\\.");
                                var name = expRef[0];
                                var namespace = expRef.length > 1 ? expRef[1] : (resource.getMetadata().getNamespace() != null ? resource.getMetadata().getNamespace() : "");
                                var expression = (Expression)resourceRegistry.getResourceRepository().queryResource("iac.chthonios.org/v1","Expression",namespace,name);
                                payload = expressionRoutes.evaluate(expression.getSpec().getLang(), expression.getSpec().getExpression(), payload);
                            }
                            if (ObjectUtils.isNotEmpty(action.getRuleSetRef())){
                                var rsRef = action.getRuleSetRef().split("\\.");
                                var name = rsRef[0];
                                var namespace = rsRef.length > 1 ? rsRef[1] : (resource.getMetadata().getNamespace() != null ? resource.getMetadata().getNamespace() : "");
                                var ruleset = (RuleSet)resourceRegistry.getResourceRepository().queryResource("iac.chthonios.org/v1","RuleSet",namespace,name);
                                payload = fire(resource,ruleset.getSpec(), payload);
                            }
                        }
                    }
                    // Advice actions re-serialise the resource (id is @JsonIgnore) and deserialise the
                    // response into a fresh Resource, dropping the transient DB id. Re-stamp it from the
                    // pre-advice resource so downstream consumers (e.g. resource event logging) have the id.
                    if (!execute && payload instanceof Resource advisedResource) {
                        advisedResource.setId(id);
                    }
                    return payload;
                }
            }
        }

        return execute ? context : resource;
    }

    /** Sends advice the subject and grants without any group names. */
    public Object request(String uri, Resource resource, Object body, String verb, String subject, AuthenticationDetails authenticationDetails, boolean execute) throws Exception {
        try {
            Exchange exchange = producerTemplate.request(uri, new Processor() {
                public void process(Exchange exchange) throws Exception {
                    exchange.getIn().setBody(objectMapper.writeValueAsString(body));
                    exchange.getIn().setHeader(Exchange.CONTENT_TYPE, "application/json");
                    exchange.getIn().setHeader(Exchange.HTTP_METHOD, "POST");
                    exchange.getIn().setHeader("Accept", "application/json");
                    exchange.getIn().setHeader(CORRELATION_ID, ThreadLocalState.headers.get().get(CORRELATION_ID));
                    exchange.getIn().setHeader(IAC_EVENT_VERB, verb);
                    exchange.getIn().setHeader(IAC_EVENT_KIND, resource.getKind());
                    exchange.getIn().setHeader(IAC_EVENT_API_VERSION, resource.getApiVersion());
                    exchange.getIn().setHeader(IAC_EVENT_NAME, resource.getMetadata().getName());
                    exchange.getIn().setHeader(IAC_EVENT_NAMESPACE, resource.getMetadata().getNamespace());
                    exchange.getIn().setHeader(IAM_AUTH_SUBJECT, subject);
                    if (authenticationDetails != null) {
                        // Null would turn a restricted PAT into an unrestricted one on a downstream route.
                        List<String> limit = authenticationDetails.groupLimit() == null ? null : List.of();
                        var caller = new AuthenticationDetails(authenticationDetails.realm(), authenticationDetails.subject(),
                                authenticationDetails.audience(), authenticationDetails.scopes(), limit, List.of(),
                                authenticationDetails.expires(), authenticationDetails.evidenceId(),
                                authenticationDetails.evidenceExp());
                        exchange.getIn().setHeader(IAM_AUTH_DETAILS, objectMapper.writeValueAsString(caller));
                    }
                }
            });
            if (exchange.getException() != null) {
                throw exchange.getException();
            }
            var result = objectMapper.readValue(exchange.getMessage().getBody(String.class),Object.class);
            return execute ? result : resourceRegistry.convertResourceType(result);
        } catch (HttpOperationFailedException hofe){
            if (hofe.getStatusCode() == HttpStatus.UNAUTHORIZED.value()){
                throw new UnauthorisedAccessException(hofe.getMessage());
            }
            if (hofe.getStatusCode() == HttpStatus.BAD_REQUEST.value()){
                if (StringUtils.isNotEmpty(hofe.getResponseBody())){
                    throw new BadRequestException(hofe.getResponseBody());
                }
                throw new BadRequestException(hofe.getMessage());
            }
            if (hofe.getStatusCode() == HttpStatus.NOT_FOUND.value()){
                throw new ResourceNotFoundException(hofe.getMessage());
            }

            throw hofe;
        }
    }

    protected Object fire(Resource resource, Object drl, Object context) throws Exception {
        var ruleSet = new RuleSet(resource.getMetadata(), drl);
        return RuleSetController.fire(ruleSet, context, applicationContext, resourceRegistry, applicationContext.getEnvironment());
    }
}
