package org.chthonios.iac.service;

import org.chthonios.iac.service.controller.*;
import org.chthonios.iac.service.scope.EffectContract;
import org.chthonios.iac.service.scope.RepositoryParticipation;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.chthonios.iac.service.publication.PublicationRules;
import org.chthonios.iac.service.publication.ResourcePublications;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.bus.ExpressionRoutes;
import org.chthonios.iac.bus.PredicateRoutes;
import org.chthonios.iac.bus.ResourceIndexRoutes;
import org.chthonios.iac.service.document.DocumentStore;
import org.chthonios.iac.service.document.DocumentWriter;
import org.chthonios.iac.service.operator.RouteOperator;

import org.apache.camel.ProducerTemplate;
import org.apache.commons.lang3.ObjectUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;


/**
 * Spring {@link org.springframework.context.annotation.Configuration} that assembles the
 * complete set of {@link ResourceController} beans for every built-in IAC resource kind.
 *
 * <p>Each controller is built as a decorator chain, typically:
 * {@code RoleBasedAuthenticationController → ResourceSchemaValidationController →
 * (optional mutator/compiler) → StoreAndForwardController → NoopController / specific controller}.
 * Custom resource definitions resolved at runtime use {@link #customResourceControllerFactory}
 * to build an equivalent chain dynamically.</p>
 *
 * @since 1.0.0
 */
@Configuration
public class ResourceControllerFactory implements ApplicationContextAware {

    /** Admit the actual chain returned by Spring or by the dynamic CRD factory. */
    static ResourceController checked(ResourceController controller, RepositoryParticipation writer,
                                      String api, String kind, String verb, boolean execute) throws BadRequestException {
        new EffectContract(controller, execute).require(writer, api, kind, verb);
        return controller;
    }

    private final ResourceAuthenticator resourceAuthenticator;
    private final ResourceIndexRoutes resourceIndexRoutes;
    private final ResourceLocalCache resourceLocalCache;
    private final ResourceRegistry resourceRegistry;
    private final ResourceRepository resourceRepository;
    private final ResourceService resourceService;
    private final DocumentStore documentStore;
    private final DocumentWriter documentWriter;
    private final ProducerTemplate producerTemplate;
    private final ObjectMapper objectMapper;
    private final EncryptionService encryptionService;
    private final ExpressionRoutes expressionRoutes;
    private final PredicateRoutes predicateRoutes;
    private final RouteOperator routeOperator;
    private ApplicationContext applicationContext;
    private final TemplateService templateService;
    private final ResourceSchemaValidator schemaValidator;

    private final Environment environment;

    public ResourceControllerFactory(
            EncryptionService encryptionService,
            ObjectMapper objectMapper,
            ProducerTemplate producerTemplate,
            ResourceIndexRoutes resourceIndexRoutes,
            ResourceRepository resourceRepository,
            @Qualifier(IAC_RESOURCE_SERVICE) ResourceService resourceService,
            DocumentStore documentStore,
            DocumentWriter documentWriter,
            ResourceRegistry resourceRegistry,
            ResourceLocalCache resourceLocalCache,
            ResourceAuthenticator resourceAuthenticator,
            ExpressionRoutes expressionRoutes,
            PredicateRoutes predicateRoutes,
            RouteOperator routeOperator,
            TemplateService templateService,
            ResourceSchemaValidator schemaValidator,
            Environment environment
    ) {
        this.encryptionService = encryptionService;
        this.objectMapper = objectMapper;
        this.producerTemplate = producerTemplate;
        this.resourceIndexRoutes = resourceIndexRoutes;
        this.resourceRepository = resourceRepository;
        this.resourceService = resourceService;
        this.documentStore = documentStore;
        this.documentWriter = documentWriter;
        this.resourceRegistry = resourceRegistry;
        this.resourceLocalCache = resourceLocalCache;
        this.resourceAuthenticator = resourceAuthenticator;
        this.expressionRoutes = expressionRoutes;
        this.predicateRoutes = predicateRoutes;
        this.routeOperator = routeOperator;
        this.templateService = templateService;
        this.schemaValidator = schemaValidator;
        this.environment = environment;
    }

    @Bean("iac.chthonios.org/v1/apigroup/controller")
    public ResourceController apiGroupController() {
        return controllerFactory("iac.chthonios.org/v1", "ApiGroup");
    }

    @Bean("iac.chthonios.org/v1/cryptograph/controller")
    public ResourceController cryptographController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new CryptographMutator(
                                new StoreAndForwardController(
                                        new CryptographController(
                                                "iac.chthonios.org/v1",
                                                "Cryptograph",
                                                resourceRepository,
                                                encryptionService,
                                                objectMapper),
                                        resourceRepository),
                                encryptionService),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/document/controller")
    public ResourceController documentController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new DocumentContentController(
                                new DocumentController(
                                        new StoreAndForwardController(
                                                new NoopController("iac.chthonios.org/v1", "Document"),
                                                resourceRepository),
                                        documentWriter),
                                documentStore, documentWriter, resourceRepository, resourceRegistry),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/namespace/controller")
    public ResourceController namespaceController() {
        return controllerFactory("iac.chthonios.org/v1", "Namespace");
    }

    @Bean("iac.chthonios.org/v1/producer/controller")
    public ResourceController producerController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new StoreAndForwardController(
                                new ProducerController(
                                        "iac.chthonios.org/v1",
                                        "Producer",
                                        resourceRepository,
                                        objectMapper,
                                        producerTemplate),
                                resourceRepository),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/resource/controller")
    public ResourceController resourceController() {
        return controllerFactory("iac.chthonios.org/v1", "Resource");
    }

    @Bean("iac.chthonios.org/v1/resourceindexpolicy/controller")
    public ResourceController resourceIndexPolicyController() {
        return new RoleBasedAuthenticationController(
                new StoreAndForwardController(
                        new ResourceIndexPolicyController("iac.chthonios.org/v1", "ResourceIndexPolicy",
                                resourceIndexRoutes,
                                resourceLocalCache,
                                resourceRegistry),
                        resourceRepository),
                resourceAuthenticator);
    }

    /** Provides the controller for {@code CloudEventDestination}. */
    @Bean("iac.chthonios.org/v1/cloudeventdestination/controller")
    public ResourceController cloudEventDestinationController(PublicationRules rules, ExplicitPublisher publisher,
                                                                ResourcePublications publications) {
        return declarationController(new CloudEventDestinationController(
                declarationStore("CloudEventDestination"), rules, publisher, publications));
    }

    /** Provides the controller for {@code ResourcePublicationPolicy}. */
    @Bean("iac.chthonios.org/v1/resourcepublicationpolicy/controller")
    public ResourceController resourcePublicationPolicyController(PublicationRules rules) {
        return declarationController(new ResourcePublicationPolicyController(
                declarationStore("ResourcePublicationPolicy"), rules, resourceRepository));
    }

    /** Provides the controller for {@code ResourcePublicationPolicyBinding}. */
    @Bean("iac.chthonios.org/v1/resourcepublicationpolicybinding/controller")
    public ResourceController resourcePublicationPolicyBindingController(PublicationRules rules) {
        return declarationController(new ResourcePublicationPolicyBindingController(
                declarationStore("ResourcePublicationPolicyBinding"), rules, resourceRepository));
    }

    /** Provides the controller for {@code ResourceScope}. */
    @Bean("iac.chthonios.org/v1/resourcescope/controller")
    public ResourceController resourceScopeController() {
        return declarationController(new ScopeController(declarationStore("ResourceScope")));
    }

    /** Provides the controller for {@code ResourceScopeBinding}. */
    @Bean("iac.chthonios.org/v1/resourcescopebinding/controller")
    public ResourceController resourceScopeBindingController() {
        return declarationController(new ScopeController(declarationStore("ResourceScopeBinding")));
    }

    /** Provides the controller for {@code ResourceScopePolicy}. */
    @Bean("iac.chthonios.org/v1/resourcescopepolicy/controller")
    public ResourceController resourceScopePolicyController() {
        return declarationController(new ScopeController(declarationStore("ResourceScopePolicy")));
    }

    /** Provides the controller for {@code ResourceScopePolicyBinding}. */
    @Bean("iac.chthonios.org/v1/resourcescopepolicybinding/controller")
    public ResourceController resourceScopePolicyBindingController() {
        return declarationController(new ScopeController(declarationStore("ResourceScopePolicyBinding")));
    }

    private ResourceController declarationStore(String kind) {
        return new StoreAndForwardController(new NoopController("iac.chthonios.org/v1", kind), resourceRepository);
    }

    private ResourceController declarationController(ResourceController controller) {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(controller, resourceLocalCache, objectMapper, schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/resourcelogpolicy/controller")
    public ResourceController resourceLogPolicyController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                    new ResourceLogPolicyController(
                        new StoreAndForwardController(
                                new NoopController("iac.chthonios.org/v1", "ResourceLogPolicy"),
                                resourceRepository),
                            resourceLocalCache),
                          resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/resourcelogpolicybinding/controller")
    public ResourceController resourceLogPolicyBindingController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new ResourceLogPolicyBindingController(
                                new StoreAndForwardController(
                                        new NoopController("iac.chthonios.org/v1", "ResourceLogPolicyBinding"),
                                        resourceRepository),
                                resourceLocalCache),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/resourceschema/controller")
    public ResourceController resourceSchemaController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                    new StoreAndForwardController(
                            new NoopController("iac.chthonios.org/v1", "ResourceSchema"),
                            resourceRepository),
                    resourceLocalCache,
                    objectMapper,
                    schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/customresourcedefinition/controller")
    public ResourceController crdController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new CustomResourceDefinitionController(
                                new StoreAndForwardController(
                                        new NoopController("iac.chthonios.org/v1", "CustomResourceDefinition"),
                                        resourceRepository),
                                resourceRepository,
                                resourceRegistry,
                                resourceService),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/route/controller")
    public ResourceController routeController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new RouteCompiler(
                                new StoreAndForwardController(
                                        new RouteController("iac.chthonios.org/v1", "Route"),
                                        resourceRepository),
                                routeOperator),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/expression/controller")
    public ResourceController expressionController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new StoreAndForwardController(
                                new ExpressionController("iac.chthonios.org/v1", "Expression",resourceRepository, expressionRoutes),
                                resourceRepository),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/event/controller")
    public ResourceController eventController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new StoreAndForwardController(
                                new NoopController("iac.chthonios.org/v1", "Event"),
                                resourceRepository),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/predicate/controller")
    public ResourceController predicateController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new StoreAndForwardController(
                                new PredicateController("iac.chthonios.org/v1", "Predicate", resourceRepository, predicateRoutes),
                                resourceRepository),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/ruleset/controller")
    public ResourceController ruleSetController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new RuleSetCompiler(
                                new StoreAndForwardController(
                                        new RuleSetController(
                                                "iac.chthonios.org/v1",
                                                "RuleSet",
                                                resourceRepository,
                                                resourceRegistry,
                                                applicationContext, environment),
                                        resourceRepository),
                                resourceRepository),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/rulesession/controller")
    public ResourceController ruleSessionController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new StoreAndForwardController(
                                new RouteController("iac.chthonios.org/v1", "RuleSession"),
                                resourceRepository),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/template/controller")
    public ResourceController templateController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new StoreAndForwardController(
                                new TemplateController(
                                        "iac.chthonios.org/v1",
                                        "Template",
                                        resourceRepository,
                                        templateService),
                                resourceRepository),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("rbac.chthonios.org/v1/role/controller")
    public ResourceController roleController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new RoleController(
                                new StoreAndForwardController(
                                        new NoopController("rbac.chthonios.org/v1", "Role"),
                                        resourceRepository),
                                resourceRegistry),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("rbac.chthonios.org/v1/rolebinding/controller")
    public ResourceController roleBindingController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new RoleBindingController(
                                new StoreAndForwardController(
                                        new NoopController("rbac.chthonios.org/v1", "RoleBinding"),
                                        resourceRepository),
                                resourceLocalCache),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean("iac.chthonios.org/v1/aliases/controller")
    public ResourceController aliasesController() {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new AliasesController(
                                new StoreAndForwardController(
                                        new NoopController("iac.chthonios.org/v1", "Aliases"),
                                        resourceRepository),
                                resourceLocalCache),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    @Bean()
    public JsonSchemaFactory getJsonSchemaFactory() {
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    }

    /**
     * Creates a standard RBAC + schema validation + store-and-forward controller for the given kind.
     *
     * @param apiVersion the API version of the resource
     * @param kind       the resource kind
     * @return a fully wired {@link ResourceController}
     */
    public ResourceController controllerFactory(String apiVersion, String kind) {
        return new RoleBasedAuthenticationController(
                new ResourceSchemaValidationController(
                        new StoreAndForwardController(
                                new NoopController(apiVersion, kind),
                                resourceRepository),
                        resourceLocalCache,
                        objectMapper,
                        schemaValidator),
                resourceAuthenticator);
    }

    /**
     * Builds a controller for a custom resource definition at runtime.
     *
     * <p>Looks up the CRD from the local cache and wraps the appropriate store-and-forward
     * or async-store-and-forward strategy in a schema validation and RBAC chain. Asynchronous
     * CRDs use {@link AsyncStoreAndForwardController}.</p>
     *
     * @param apiVersion the API version of the custom resource (may be {@code null} or empty)
     * @param kind       the custom resource kind
     * @return a dynamically built {@link ResourceController}
     * @throws Exception if the CRD cannot be found or the kind is not supported
     */
    public ResourceController customResourceControllerFactory(String apiVersion, String kind) throws Exception {
        var ckind = resourceRegistry.getCanonicalKind(kind);
        if (ObjectUtils.isEmpty(apiVersion))
            apiVersion = resourceRegistry.customResourceApiVersion(ckind);

        var crd = resourceLocalCache.getCustomResourceDefinition(apiVersion, ckind);
        if (crd != null) {
            if (crd.getSpec().isAsynchronous()) {
                return new RoleBasedAuthenticationController(
                        new ResourceSchemaValidationController(
                                new CustomResourceAdviceController(
                                        new AsyncStoreAndForwardController(
                                                new NoopController(crd.getSpec().getApiVersion(), kind),
                                                resourceRepository),
                                        resourceLocalCache,
                                        producerTemplate,
                                        objectMapper,
                                        expressionRoutes,
                                        resourceRegistry,
                                        applicationContext),
                                resourceLocalCache,
                                objectMapper,
                                schemaValidator),
                        resourceAuthenticator);
            } else {
                return new RoleBasedAuthenticationController(
                        new ResourceSchemaValidationController(
                                new CustomResourceAdviceController(
                                        new StoreAndForwardController(
                                                new NoopController(crd.getSpec().getApiVersion(), kind),
                                                resourceRepository),
                                        resourceLocalCache,
                                        producerTemplate,
                                        objectMapper,
                                        expressionRoutes,
                                        resourceRegistry,
                                        applicationContext),
                                resourceLocalCache,
                                objectMapper,
                                schemaValidator),
                        resourceAuthenticator);
            }
        }

        throw new BadRequestException(apiVersion + "/" + kind + " not supported.");
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }
}
