package org.chthonios.iac.service;

import org.chthonios.iac.model.core.*;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.bus.Headers;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.model.core.*;
import org.chthonios.datastore.sdk.Datastore;
import org.chthonios.iac.sdk.ResourceEvent;
import org.chthonios.iac.service.controller.CloudEventDestinationController;
import org.chthonios.iac.service.controller.CustomResourceAdviceController;
import org.chthonios.iac.service.controller.ResourceController;
import org.chthonios.iac.service.scope.EffectContract;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.chthonios.iac.service.publication.PublishRequest;
import org.chthonios.iac.bus.ResourceOutputTransformerRoutes;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.chthonios.iac.service.scope.RepositoryParticipation;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;
import java.util.concurrent.Callable;

import static org.chthonios.core.conf.Properties.*;
import static org.chthonios.core.bus.Headers.*;

/**
 * Core service orchestrating all IAC resource lifecycle operations.
 *
 * <p>Coordinates resource CRUD, annotation, labelling, transformation, movement, deletion,
 * and event publishing across the Chthonios IAC service. Delegates transactional mutations to
 * {@link ResourceServiceTransactions} and publishes resource events asynchronously.
 * Retry logic with exponential backoff is applied to operations susceptible to database
 * row-lock contention ({@link org.springframework.dao.CannotAcquireLockException}).</p>
 *
 * @since 1.0.0
 */
@Component ("resourceService")
public class ResourceService {

    @Value(DATASTORE_IAC) private String iacDatastoreNamespace;
    @Value(DATASTORE_IAC_SECRET) private String iacDatastoreNamespaceSecret;
    @Value(IAC_DATASTORE_SALT) private String iacDatastoreNamespaceSalt;
    @Value(IAC_DATASTORE_ITERATIONS) private String iacDatastoreNamespaceIterations;
    @Value(IAC_NAME_SEQUENCE_ENABLED) private boolean nameGenEnabled;
    @Value(IAC_NAME_SEQUENCE_TYPE) private String iacDatastoreSequenceType;
    @Value(IAC_NAME_MNEMONIC) private String iacDatastoreMnemonic;
    @Value(IAC_NAME_MNEMONIC_RANDOM) private String iacDatastoreMnemonicRandom;
    @Value(IAC_MAX_TRANSACTION_RETRIES) private int  maxRetries;

    private static final Logger logger = LoggerFactory.getLogger(ResourceService.class);
    @Autowired
    protected RepositoryParticipation participation;

    /** Runs a write inside a scope operation, so that scope policies and conditional changes apply to it. */
    protected <T> T write(String verb, String version, String kind, String namespace, String name,
                          boolean preview, Callable<T> work) throws Exception {
        // Standalone services over non-database repositories have no IAC transaction manager.
        if (participation == null) {
            if (resourceRepository instanceof org.chthonios.iac.service.repository.DatabaseResourceRepository)
                throw new IllegalStateException("Missing IAC scope coordinator");
            return work.call();
        }
        var canonical = kind == null ? null : resourceRegistry.getCanonicalKind(kind);
        var api = canonical != null && StringUtils.isEmpty(version) ? resourceRegistry.getApiVersion(canonical) : version;
        // Keep the caller's spelling as well as the controller resolution.
        // A persisted kind may collide with another kind's alias.
        return participation.run(verb, api, kind, namespace, name, preview, () ->
                Objects.equals(kind, canonical) ? work.call()
                        : participation.internal(verb, api, canonical, namespace, name, work));
    }

    private ResourceController controller(
            String api, String kind, String verb, boolean execute) throws Exception {
        return ResourceControllerFactory.checked(resourceRegistry.getController(api,kind),
                participation,api,kind,verb,execute);
    }

    private boolean skipPreviewWrite(boolean preview) {
        return preview && (participation == null || !participation.stagePreview());
    }

    /** Checks a target against the active scope operation without changing it. */
    protected void target(String verb, String version, String kind, String namespace, String name) throws Exception {
        if (participation != null) write(verb, version, kind, namespace, name, false, () -> null);
    }

    protected final ResourceRegistry resourceRegistry;
    protected final ResourceRepository resourceRepository;
    protected final ObjectMapper objectMapper;
    protected final ResourceEvent resourceEvent;
    protected final ResourceOutputTransformerRoutes resourceOutputTransformerRoutes;
    protected final ResourceAuthenticator resourceAuthenticator;
    protected final Datastore datastore;
    protected final ResourceServiceTransactions resourceServiceTransactions;

    /**
     * Creates a new {@code ResourceService}.
     *
     * @param resourceRegistry                the registry for type and controller resolution
     * @param resourceRepository              the repository for persistence operations
     * @param objectMapper                    Jackson mapper for serialisation
     * @param resourceEvent                   SDK client for publishing resource events
     * @param resourceOutputTransformerRoutes Camel route for output transformation
     * @param resourceAuthenticator           authenticates resource operations against RBAC
     * @param datastore                       datastore SDK for name sequence generation
     * @param resourceServiceTransactions     transactional service delegate
     */
    public ResourceService(ResourceRegistry resourceRegistry, ResourceRepository resourceRepository, ObjectMapper objectMapper, ResourceEvent resourceEvent, ResourceOutputTransformerRoutes resourceOutputTransformerRoutes, ResourceAuthenticator resourceAuthenticator, Datastore datastore, ResourceServiceTransactions resourceServiceTransactions) {
        this.resourceRegistry = resourceRegistry;
        this.resourceRepository = resourceRepository;
        this.objectMapper = objectMapper;
        this.resourceEvent = resourceEvent;
        this.resourceOutputTransformerRoutes = resourceOutputTransformerRoutes;
        this.resourceAuthenticator = resourceAuthenticator;
        this.datastore = datastore;
        this.resourceServiceTransactions = resourceServiceTransactions;
    }

    /**
     * Runs {@code operation}, retrying while it throws {@link CannotAcquireLockException}
     * (Postgres transaction/lock contention), up to {@code maxRetries} times, with capped
     * exponential backoff and jitter between attempts. Records the number of retries needed for
     * the current request in {@link ThreadLocalState} under {@link Headers#IAC_RETRY_COUNT}.
     *
     * <p>Retries only happen at the transaction boundary. A Postgres serialization failure aborts
     * the <em>entire</em> enclosing transaction, so retrying a statement while that transaction is still
     * open can never succeed — the next statement fails with SQLSTATE {@code 25P02}
     * ("current transaction is aborted"), which Spring maps to an uncaught
     * {@link org.springframework.jdbc.UncategorizedSQLException}. When a transaction is already active
     * (this call is nested inside an outer {@code @Transactional} boundary such as
     * {@link ResourceServiceTransactions#annotateResource}) the exception is rethrown immediately so it
     * propagates to the outermost {@code retryOnContention}, which rolls back and restarts the whole
     * transaction cleanly.</p>
     *
     * @param operationDescription short present-participle description for the warn log (e.g. {@code "annotating resource"})
     * @param operation            the contention-susceptible operation to run
     * @return the operation's result once it succeeds
     * @throws Exception if {@code operation} throws anything other than {@link CannotAcquireLockException},
     *                    if a transaction is already active, or if retries are exhausted
     */
    private <T> T retryOnContention(String operationDescription, Callable<T> operation) throws Exception {
        // The scope coordinator alone may replay a coordinated operation.
        if (participation != null) return operation.call();
        int retries = 0;
        Exception lastException = null;
        while (retries < maxRetries) {
            try {
                return operation.call();
            } catch (CannotAcquireLockException e) {
                // Retry only at the transaction boundary; a statement retried inside an already-aborted
                // transaction just surfaces SQLSTATE 25P02 as an uncaught UncategorizedSQLException. Let
                // the outermost retryOnContention roll back and restart the whole transaction instead.
                if (TransactionSynchronizationManager.isActualTransactionActive()) {
                    throw e;
                }
                retries++;
                lastException = e;
                logger.warn(String.format("An exception occurred while %s, attempting retry %d/%d: %s", operationDescription, retries, maxRetries, e.getMessage()));
                ThreadLocalState.headers.get().merge(IAC_RETRY_COUNT, "1", (current, one) -> String.valueOf(Integer.parseInt(current) + 1));
                long base = baseBackoffMillis(retries);
                Thread.sleep(base + (long) (Math.random() * base));
            }
        }
        throw new RuntimeException(String.format("Max retries exceeded (%d), caused by:\n%s", maxRetries, lastException.getMessage()), lastException);
    }

    /**
     * Deterministic base backoff for retry attempt {@code attempt}: doubles from 100ms, capped at
     * 2000ms so retries spread out rather than re-colliding at a constant rate under sustained
     * contention.
     */
    static long baseBackoffMillis(int attempt) {
        return Math.min(2000L, 50L * (1L << Math.min(attempt, 10)));
    }

    /** Adds or replaces annotations on a resource. */
    public Object annotate(Resource resource, Map<String, Object> source) throws Exception {
        return this.annotate(resource.getApiVersion(), resource.getMetadata().getNamespace(),resource.getKind(),resource.getMetadata().getName(),source,false, new ResourceSelectors());
    }

    /** Adds or replaces one annotation on a resource. */
    public Object annotate(Resource resource, String annotation, Object value) throws Exception {
        return this.annotate(resource.getApiVersion(), resource.getMetadata().getNamespace(),resource.getKind(),resource.getMetadata().getName(),Map.of(annotation,value),false, new ResourceSelectors());
    }

    /** Adds or replaces one annotation on the named resource, using the kind's default API version. */
    public Object annotate(String namespace, String kind, String name, String annotation, Object value) throws Exception {
        return this.annotate("", namespace,kind,name,Map.of(annotation,value),false, new ResourceSelectors());
    }

    /** Adds or replaces one annotation on the named resource. */
    public Object annotate(String apiVersion, String namespace, String kind, String name, String annotation, Object value) throws Exception {
        return this.annotate(apiVersion, namespace,kind,name,Map.of(annotation,value),false, new ResourceSelectors());
    }

    /**
     * Adds or replaces one annotation on the named resource. Without an annotation name, the value is a map of
     * annotations.
     */
    public Object annotate(String apiVersion, String namespace, String kind, String name, String annotation, Object value, boolean dryRun, ResourceSelectors selectors) throws Exception {
        if (StringUtils.isEmpty(annotation)) {
            if (!(value instanceof Map<?, ?>)) throw new BadRequestException("Invalid annotation map.");
            return this.annotate(apiVersion, namespace,kind,name, (Map<String,Object>)value, dryRun, new ResourceSelectors());
        }
        return this.annotate(apiVersion, namespace,kind,name,Map.of(annotation,value), dryRun, new ResourceSelectors());
    }

    /** Adds or replaces annotations on the named resource, retrying on database contention. */
    public Object annotate(String apiVersion, String namespace, String kind, String name, Map<String, Object> source, boolean dryRun, ResourceSelectors selectors) throws Exception {
        resourceAuthenticator.requireScope("annotate");
        return retryOnContention("annotating resource", () -> this.resourceServiceTransactions.annotate(apiVersion, namespace, kind, name, source, dryRun, selectors));
    }

    protected Resource annnotateResourceRelationship(String apiVersion, String namespace, String kind, String name, String relationship, Resource resource) throws Exception {
        var relation = formatRelationAnnotation(apiVersion, namespace, kind, name);

        if (relation != null && relationship != null) {
            if (relationship.equalsIgnoreCase("parent")) {
                //annotate the parent
                Resource.Annotations.setParent(resource, relation);
                //annotate the parent as a direct ancestor
                Resource.Annotations.setRelation(resource, String.format("%s/ancestor", relation));

                //if the parent, has a parent, add the grandparent as an ancestor as well
                String ckind = resourceRegistry.getCanonicalKind(kind);
                // Checked first, so that a missing parent and a hidden one get the same answer.
                authorize(StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(ckind),
                        namespace, ckind, name, "get");
                var relationResource = resourceRepository.queryResource(StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(ckind),
                        ckind, Namespace.normalise(namespace), name);
                if (StringUtils.isNotEmpty(Resource.Annotations.getParent(relationResource))) {
                    Resource.Annotations.setRelation(resource, String.format("%s/ancestor",
                            Resource.Annotations.getParent(relationResource)));
                }
            } else {
                Resource.Annotations.setRelation(resource, String.format("%s/%s", relation, relationship.toLowerCase()));
            }
        }
        return resource;
    }

    /**
     * Inserts or updates a resource without a parent context.
     *
     * @param resource the resource to insert or update
     * @return the resulting resource
     * @throws Exception if the operation fails
     */
    public Resource insertOrUpdate(Resource resource) throws Exception {
        return this.insertOrUpdate(null, null, null, null, null, resource, false);
    }

    /**
     * Inserts or updates a resource with optional dry-run mode.
     *
     * @param resource the resource to insert or update
     * @param dryRun   if {@code true}, validate and return the resource without persisting
     * @return the resulting resource
     * @throws Exception if the operation fails
     */
    public Resource insertOrUpdate(Resource resource, boolean dryRun) throws Exception {
        return this.insertOrUpdate(null, null, null, null, null, resource, dryRun);
    }

    /**
     * Inserts or updates a resource with full context including parent relationship and dry-run.
     *
     * @param apiVersion   the API version of the owning resource (for relationship annotation)
     * @param namespace    the namespace of the owning resource
     * @param kind         the kind of the owning resource
     * @param name         the name of the owning resource
     * @param relationship the relationship type to annotate (e.g. {@code parent})
     * @param resource     the resource to insert or update
     * @param dryRun       if {@code true}, validate and return the resource without persisting
     * @return the resulting resource
     * @throws Exception if the operation fails
     */
    public Resource insertOrUpdate(String apiVersion, String namespace, String kind, String name, String relationship, Resource resource, boolean dryRun) throws Exception {
        boolean preview = dryRun || ExplicitPublisher.isPreview();
        if (preview) resourceAuthenticator.requireScope("create");
        var metadata = resource.getMetadata();
        var saved = write("create", resource.getApiVersion(), resource.getKind(),
                metadata == null ? null : metadata.getNamespace(), metadata == null ? null : metadata.getName(), preview,
                () -> retryOnContention("inserting or updating resource", () ->
                        doInsertOrUpdate(apiVersion, namespace, kind, name, relationship, attemptInput(resource), preview)));
        // Preserve the service's caller-visible ID without leaking a rolled-back
        // identity or replaying the mutated request body.
        if (!preview && participation != null && saved.getId() != null) {
            String id = saved.getId();
            if (participation.active()) participation.defer(() -> resource.setId(id));
            else resource.setId(id);
        }
        return saved;
    }

    // Controllers stamp and merge their argument in place. A retry must start
    // from the caller's original revision and annotation deletions.
    private Resource attemptInput(Resource input) {
        return participation == null ? input : RepositoryParticipation.detach(objectMapper, input);
    }

    private Resource doInsertOrUpdate(String apiVersion, String namespace, String kind, String name, String relationship, Resource resource, boolean dryRun) throws Exception {
        var controller = controller(resource.getApiVersion(), resource.getKind(), "create", false);
        try {
            if (resource.getMetadata() == null) resource.setMetadata(new ResourceMetadata());
            if (nameGenEnabled && StringUtils.isEmpty(resource.getMetadata().getName())) {
                if (participation != null && participation.requireApproval())
                    throw new BadRequestException("Protected operations require an explicit name");
                resource.getMetadata().setName(datastore.sequence(iacDatastoreNamespace,iacDatastoreNamespaceSecret,iacDatastoreNamespaceSalt,iacDatastoreNamespaceIterations, iacDatastoreSequenceType,iacDatastoreMnemonic, iacDatastoreMnemonicRandom).getBody());
                target("create", resource.getApiVersion(), resource.getKind(), resource.getMetadata().getNamespace(), resource.getMetadata().getName());
            }
            var current = resourceRepository.queryResource(resource.getApiVersion(), resource.getKind(), resource.getMetadata().getNamespace(), resource.getMetadata().getName());

            if (skipPreviewWrite(dryRun)) {
                authorizePreview(controller, resource, "update");
                return resource;
            }
            ResourceControllerFactory.checked(controller, participation, resource.getApiVersion(), resource.getKind(),
                    "update", false);
            var preRevision = Resource.Annotations.get(current, Resource.Annotations.REVISION);
            var result = controller.updateResource(annnotateResourceRelationship(apiVersion, namespace, kind, name, relationship,resource));
            var postRevision = Resource.Annotations.get(result, Resource.Annotations.REVISION);
            if (!Objects.equals(preRevision, postRevision)) publishEvent(result, "update");
            return result;
        } catch (ResourceNotFoundException e) {
            if (skipPreviewWrite(dryRun)) {
                authorizePreview(controller, resource, "create");
                return resource;
            }
            var result = controller.createResource(annnotateResourceRelationship(apiVersion, namespace, kind, name, relationship,resource));
            if (!dryRun) publishEvent(result, "create");
            return result;
        }
    }

    // Previews skip the controller and its persistence, but still need its RoleBinding check.
    private void authorizePreview(ResourceController controller, Resource resource, String verb) throws Exception {
        var metadata = resource.getMetadata();
        String target = metadata instanceof GlobalMetadata ? "default" : metadata.getNamespace();
        resourceAuthenticator.authenticateResource(controller.getApiVersion(), controller.getKind(),
                target, metadata.getName(), verb);
    }

    /** Creates or updates resources that have no parent. */
    public Object insertOrUpdate(Object object, boolean dryRun, ResourceSelectors selectors) throws Exception {
        return insertOrUpdate(null, null, null, null, null, object,dryRun,selectors);
    }

    /** Creates or updates resources, optionally as children of the named resource. */
    public Object insertOrUpdate(String apiVersion, String namespace, String kind, String name, String relationship, Object object, boolean dryRun, ResourceSelectors selectors) throws Exception {
        return write("create", null, null, null, null, dryRun,
                () -> doInsertOrUpdate(apiVersion, namespace, kind, name, relationship, object, dryRun, selectors));
    }

    private Object doInsertOrUpdate(String apiVersion, String namespace, String kind, String name, String relationship, Object object, boolean dryRun, ResourceSelectors selectors) throws Exception {
        List<Resource> resources = new ArrayList<>();
        // A batch may be empty or need a namespace before its first resource reaches a controller.
        resourceAuthenticator.requireScope("create");
        var input = this.resourceRegistry.convertResourceTypes(object);
        var nonNamespaceInputs = input.stream().filter(resource -> !resource.getKind().equalsIgnoreCase("namespace")).toList();
        if (!nonNamespaceInputs.isEmpty()) {
            createResourceNamespace(input.getFirst(), dryRun || ExplicitPublisher.isPreview());
        }
        for (Resource resource : input) {
            resources.add(this.insertOrUpdate(apiVersion, namespace, kind, name, relationship, resource, dryRun));
        }
        return transform(selectors, resourceRepository.toResourceList(resources, resources.size(), 0, resources.size()),"create");
    }

    private void authorize(ResourceList resources, String verb) throws Exception {
        resourceAuthenticator.requireScope(verb);
        for (Resource resource : resources.getSpec().getItems()) {
            var metadata = resource.getMetadata();
            target(verb, resource.getApiVersion(), resource.getKind(), metadata.getNamespace(), metadata.getName());
            authorize(resource.getApiVersion(), metadata.getNamespace(), resource.getKind(), metadata.getName(), verb);
        }
    }

    private void authorize(String apiVersion, String namespace, String kind, String name, String verb) throws Exception {
        resourceAuthenticator.authenticateResource(apiVersion, kind, Namespace.sqlise(namespace), name, verb);
    }

    public Resource createEvent(Resource resource, Event event) throws Exception {
        event.metadata.namespace = StringUtils.isNotEmpty(event.metadata.namespace) ? event.metadata.namespace : resource.getMetadata().getNamespace();
        event.metadata.name =  StringUtils.isNotEmpty(event.metadata.name) ? event.metadata.name : String.format("%s-%s-%s",resource.getMetadata().getName(),event.getSpec().getTime(),UUID.randomUUID().toString().substring(0,4));
        return this.insertOrUpdate(resource.getApiVersion(), resource.getMetadata().getNamespace(), resource.getKind(), resource.getMetadata().getName(), "parent", event, false);
    }

    /** Creates a resource, or updates it if it exists. */
    public Resource create(Resource resource) throws Exception {
        return this.insertOrUpdate(null, null, null, null, null, resource, false);
    }

    /** Creates a resource, or updates it if it exists, optionally as a dry run. */
    public Resource create(Resource resource, boolean dryRun) throws Exception {
        return this.insertOrUpdate(null, null, null, null, null, resource, dryRun);
    }

    protected void createResourceNamespace(Resource resource, boolean dryRun) throws Exception {
        if (ObjectUtils.isNotEmpty(resource.getMetadata()) && StringUtils.isNotEmpty(resource.getMetadata().getNamespace())) {
            var controller = controller("iac.chthonios.org/v1", "Namespace", "create", false);
            try {
                resourceRegistry.convertResourceType(controller.getResource("", resource.getMetadata().getNamespace()));
            } catch (ResourceNotFoundException e) {
                target("create", "iac.chthonios.org/v1", "Namespace", "", resource.getMetadata().getNamespace());
                var ns = skipPreviewWrite(dryRun) ? resource : controller.createResource(new Namespace(new GlobalMetadata(resource.getMetadata().getNamespace())));
                if (!dryRun) {
                    publishEvent(ns, "create");
                }
            }
        }
    }

    /**
     * Deletes all resources in the given collection matching the selectors, with optional dry-run.
     *
     * @param apiVersion the API version of the resources to delete
     * @param namespace  the namespace to delete from
     * @param kind       the resource kind
     * @param selectors  selector filters
     * @param dryRun     if {@code true}, return matching resources without deleting
     * @param offset     pagination offset
     * @param limit      maximum number of resources to process
     * @return the list of deleted (or would-be-deleted) resources
     * @throws Exception if the operation or authorisation fails
     */
    public ResourceList deleteCollection(String apiVersion, String namespace, String kind, ResourceSelectors selectors, boolean dryRun, int offset, int limit) throws Exception {
        return write("delete-collection", apiVersion, kind, namespace, null, dryRun,
                () -> doDeleteCollection(apiVersion, namespace, kind, selectors, dryRun, offset, limit));
    }

    private ResourceList doDeleteCollection(String apiVersion, String namespace, String kind, ResourceSelectors selectors, boolean dryRun, int offset, int limit) throws Exception {
        if (selectors != null && selectors.getExpansion() != null) {
            throw new BadRequestException("expand is supported only on list requests.");
        }
        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, "delete");
        var controller = controller(apiVersion, ckind, "delete", false);
        var resources = resourceRepository.queryNamespaceResources(StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(kind), ckind, Namespace.sqlise(namespace), selectors, offset, limit);
        authorize(resources, "delete-collection");
        dryRun = skipPreviewWrite(dryRun || ExplicitPublisher.isPreview());
        if (!dryRun) {
            for (Resource resource : resources.getSpec().getItems()) {
                resourceAuthenticator.authenticateResource(resource.getApiVersion(), resource.getKind(), Namespace.sqlise(resource.getMetadata().getNamespace()), resource.getMetadata().getName(), "delete-collection");
                retryOnContention("deleting resource", () -> controller.deleteResource(resource.getMetadata().getNamespace(), resource.getMetadata().getName()));
                publishEvent(resource, "delete");
            }
        }
        return resources;
    }

    /**
     * Deletes all resources in the given namespace and the namespace itself.
     *
     * @param namespace the namespace to delete
     * @param dryRun    if {@code true}, return the resources without deleting
     * @param offset    pagination offset
     * @param limit     maximum number of resources to process
     * @return the list of deleted (or would-be-deleted) resources including the namespace resource
     * @throws Exception if the default namespace is targeted or the operation fails
     */
    public Object deleteNamespace(String namespace, boolean dryRun, int offset, int limit) throws Exception {
        return write("delete-collection", "iac.chthonios.org/v1", "Namespace", "", namespace, dryRun,
                () -> doDeleteNamespace(namespace, dryRun, offset, limit));
    }

    private Object doDeleteNamespace(String namespace, boolean dryRun, int offset, int limit) throws Exception {
        if (Namespace.sqlise(namespace).isEmpty()) {
            throw new UnauthorisedAccessException("The default (empty) namespace cannot be deleted.");
        }
        var resources = resourceRepository.queryNamespaceResources(namespace, offset, limit);
        authorize(resources, "delete-collection");
        dryRun = skipPreviewWrite(dryRun || ExplicitPublisher.isPreview());
        var namespaceController = controller("iac.chthonios.org/v1", "namespace", "delete", false);
        if (!dryRun) {
            for (Resource resource : resources.getSpec().getItems()) {
                var controller = controller(resource.getApiVersion(), resource.getKind(), "delete", false);
                controller.deleteResource(resource.getMetadata().getNamespace(), resource.getMetadata().getName());
                publishEvent(resource, "delete");
            }
        }
        // Namespace is a global resource, stored in the default ("") namespace
        resources.add(namespaceController.getResource("", namespace));
        if (!dryRun) {
            var resource = namespaceController.deleteResource("", namespace);
            publishEvent(resource, "delete");
        }
        return resources;
    }

    /** Deletes a resource. */
    public Object delete(Resource resource) throws Exception {
        return this.delete(resource.getApiVersion(), resource.getMetadata().getNamespace(), resource.getKind(), resource.getMetadata().getName(), false, ResourceSelectors.emptySet());
    }

    /** Deletes the named resource. */
    public Object delete(String apiVersion, String namespace, String kind, String name) throws Exception {
        return this.delete(apiVersion, namespace, kind, name, false, ResourceSelectors.emptySet());
    }

    /** Deletes the named resource, retrying on database contention. Refuses a kind that does not support deletion. */
    public Object delete(String apiVersion, String namespace, String kind, String name, boolean dryRun, ResourceSelectors selectors) throws Exception {
        boolean preview = dryRun || ExplicitPublisher.isPreview();
        if (preview) resourceAuthenticator.requireScope("delete");
        return write("delete", apiVersion, kind, namespace, name, preview, () -> retryOnContention("deleting resource", () -> {
            String ckind = resourceRegistry.getCanonicalKind(kind);
            resourceRegistry.confirmVerbSupported(apiVersion, ckind, "delete");
            var controller = controller(apiVersion, ckind, "delete", false);
            var result = skipPreviewWrite(preview) ? new Resource(apiVersion, kind, new ResourceMetadata(name, namespace)) : controller.deleteResource(Namespace.sqlise(namespace), name);
            if (!preview) publishEvent(result, "delete");
            return transform(selectors, result,"delete");
        }));
    }

    public Object execute(String apiVersion, String namespace, String kind, String name, String verb, Object context, boolean dryRun) throws Exception {
        if (callsOut(apiVersion, kind, verb)) return doExecute(apiVersion, namespace, kind, name, verb, context, dryRun);
        return write(verb, apiVersion, kind, namespace, name, dryRun,
                () -> doExecute(apiVersion, namespace, kind, name, verb, context, dryRun));
    }

    /**
     * Returns whether a verb must run without a transaction around it, because it calls another service. Every write
     * takes the same lock, so a service that wrote here before it replied would wait for the call that is waiting for
     * it. A verb inside another operation stays in that operation.
     */
    private boolean callsOut(String apiVersion, String kind, String verb) throws Exception {
        if (participation == null || participation.active() || TransactionSynchronizationManager.isActualTransactionActive()) return false;
        return CustomResourceAdviceController.callsOut(
                resourceRegistry.getController(apiVersion, resourceRegistry.getCanonicalKind(kind)), verb);
    }

    private Object doExecute(String apiVersion, String namespace, String kind, String name, String verb, Object context, boolean dryRun) throws Exception {
        // A role that lets a caller read must not let it run something, which publishes an event.
        if ("get".equalsIgnoreCase(verb) || "list".equalsIgnoreCase(verb)) {
            throw new BadRequestException("Read a resource with a GET request.");
        }
        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, verb);
        var controller = controller(apiVersion, ckind, verb, true);
        if (PublishRequest.VERB.equalsIgnoreCase(verb) && PublishRequest.KIND.equals(controller.getKind())
                && PublishRequest.API.equals(controller.getApiVersion())) {
            if (!PublishRequest.API.equals(apiVersion) || !PublishRequest.VERB.equals(verb)
                    || !(context instanceof PublishRequest request)) {
                throw new BadRequestException("Invalid destination publication");
            }
            boolean preview = dryRun | request.dryRun() | ExplicitPublisher.isPreview() | PublishRequest.preview(ThreadLocalState.headers.get().get(IAC_DRY_RUN));
            var input = new PublishRequest(request.type(), request.verb(), request.data(), preview);
            var result = controller.execute(Namespace.sqlise(namespace), name, verb, input);
            if (result instanceof CloudEventDestinationController.Accepted accepted) {
                publishEvent(accepted.destination(), verb);
                return accepted.receipt();
            }
            return result;
        }
        // Direct service callers may request a preview without going through HTTP or Camel.
        var outer = ThreadLocalState.headers.get();
        boolean preview = dryRun || ExplicitPublisher.isPreview();
        if (preview) {
            ThreadLocalState.headers.set(new HashMap<>(outer));
            ThreadLocalState.headers.get().put(IAC_DRY_RUN, "true");
        }
        try {
            var result = controller.execute(Namespace.sqlise(namespace), name, verb, context);
            var resource = (Resource) get(apiVersion, namespace, kind, name);
            if (!preview) publishEvent(resource, verb, context, result);
            return result;
        } finally {
            if (preview) ThreadLocalState.headers.set(outer);
        }
    }

    protected String formatRelationAnnotation(String apiVersion, String namespace, String kind, String name) throws Exception {
        var ckind = resourceRegistry.getCanonicalKind(kind);
        if (StringUtils.isNotEmpty(kind) && StringUtils.isNotEmpty(name)){
            return String.format("%s/%s/%s/%s", StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(ckind), Namespace.normalise(namespace), ckind, name);
        }
        return null;
    }

    /** Gets the named resource, using the kind's default API version. */
    public Object get(String namespace, String kind, String name) throws Exception {
        return get("", namespace, kind, name, ResourceSelectors.emptySet());
    }

    /** Gets the named resource. */
    public Object get(String apiVersion, String namespace, String kind, String name) throws Exception {
        return get(apiVersion, namespace, kind, name, ResourceSelectors.emptySet());
    }

    /**
     * Retrieves a resource by API version, namespace, kind, and name with selector-based output transformation.
     *
     * @param apiVersion the API version
     * @param namespace  the namespace
     * @param kind       the resource kind
     * @param name       the resource name
     * @param selectors  output transformers and field selectors
     * @return the resource, optionally transformed
     * @throws Exception if the resource cannot be found or the operation fails
     */
    public Object get(String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, "get");
        var controller = controller(apiVersion, ckind, "get", false);
        var result = controller.getResource(Namespace.sqlise(namespace), name);
        return transform(selectors, result,"get");
    }

    public Object getResourceParent(String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {

        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, "get");
        var resource = (Resource) get(apiVersion, namespace, ckind, name);

        String parentRelation = (String) resource.getMetadata().getAnnotations().get("iac.chthonios.org/parent-resource");

        if (StringUtils.isEmpty(parentRelation)) {
            throw new ResourceNotFoundException(
                    String.format("No parent resource found for %s/%s with name %s", namespace, kind, name)
            );
        }

        Map<String, String> parentComponents = parseRelationAnnotation(parentRelation);

        // Query the parent resource
        Resource parentResource = (Resource) get(
                parentComponents.get("apiVersion"),
                parentComponents.get("namespace"),
                parentComponents.get("kind"),
                parentComponents.get("name")
        );

        return transform(selectors, parentResource,"get");
    }

    /** Adds or replaces one label on a resource. */
    public Object label(Resource resource, String label, String value) throws Exception {
        return this.label(resource.getApiVersion(), resource.getMetadata().getNamespace(),resource.getKind(),resource.getMetadata().getName(),label,value,false, new ResourceSelectors());
    }

    /** Adds or replaces labels on the named resource, using the kind's default API version. */
    public Object label(String namespace, String kind, String name,Map<String, String> source) throws Exception {
        return this.label("", namespace,kind,name, source,false, new ResourceSelectors());
    }

    /** Adds or replaces one label on the named resource, using the kind's default API version. */
    public Object label(String namespace, String kind, String name, String label, String value) throws Exception {
        return this.label("", namespace,kind,name,Map.of(label, value),false, new ResourceSelectors());
    }

    /** Adds or replaces one label on the named resource. Without a label name, the value is a map of labels. */
    public Object label(String apiVersion, String namespace, String kind, String name, String label, Object value, boolean dryRun, ResourceSelectors selectors) throws Exception {
        if (StringUtils.isEmpty(label)) {
            if (!(value instanceof Map<?, ?> labels)) throw new BadRequestException("Invalid label map.");
            Map<String, String> strings = new HashMap<>();
            for (var entry : labels.entrySet()) {
                if (entry.getValue() instanceof String text) {
                    if (!(entry.getKey() instanceof String key)) throw new BadRequestException("Invalid label map.");
                    strings.put(key, text);
                }
            }
            return this.label(apiVersion, namespace,kind,name, strings, dryRun, new ResourceSelectors());
        }
        return this.label(apiVersion, namespace, kind, name, Map.of(label, value.toString()), dryRun, selectors);
    }

    /** Adds or replaces labels on the named resource, retrying on database contention. */
    public Object label(String apiVersion, String namespace, String kind, String name, Map<String, String> source, boolean dryRun, ResourceSelectors selectors) throws Exception {
        resourceAuthenticator.requireScope("label");
        return retryOnContention("labelling resource", () -> this.resourceServiceTransactions.label(apiVersion, namespace, kind, name, source, dryRun, selectors));
    }

    /** Links two resources with a named relation in each direction, retrying on database contention. */
    public Object link (String apiVersionA, String namespaceA, String kindA, String nameA, String apiVersionB, String namespaceB, String kindB, String nameB, String relationAB, String relationBA, boolean dryRun, ResourceSelectors selectors) throws Exception {
        resourceAuthenticator.requireScope("link");
        return retryOnContention("linking resources", () -> this.resourceServiceTransactions.link(apiVersionA, namespaceA, kindA, nameA, apiVersionB, namespaceB, kindB, nameB, relationAB, relationBA, dryRun, selectors));
    }

    public Object listEvents(Resource resource) throws Exception {
        return listEvents( resource.getApiVersion(),resource.getMetadata().getNamespace(), resource.getKind(), resource.getMetadata().getName());
    }

    public Object listEvents(String apiVersion, String namespace, String kind, String name) throws Exception {
        return list(apiVersion,namespace,"events", ResourceSelectors.emptySet().withFilter(String.format("parent = %s", formatRelationAnnotation(apiVersion,namespace,kind,name))),0,1000);
    }


    public Object listNamespaceChildren(String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return transform(selectors,
                        list(
                                resourceRepository.queryNamespaceResources(Namespace.sqlise(namespace), hiddenKinds(namespace), selectors, offset, limit), null,false),"list");
    }

    /** Lists one page of a kind across namespaces. */
    public Object listKindred(String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return listKindred(null, kind, selectors, offset, limit);
    }

    /**
     * Lists resources of a kind across all namespaces, limited to one API version when given.
     *
     * @param apiVersion the API version to match, or empty for any (fails for a kind defined in several API groups)
     * @param kind       the kind or one of its aliases
     */
    public Object listKindred(String apiVersion, String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, "list");
        if (!mayListAnywhere(apiVersion, ckind)) {
            return transform(selectors, resourceRepository.toResourceList(List.of(), 0, offset, 0), "list", ckind);
        }
        return transform(selectors,
                        list(
                                resourceRepository.queryKindredResources(apiVersion, ckind, selectors, offset, limit), ckind, false),"list", ckind);
    }

    public Object listNamespaceChildren(String apiVersion, String namespace, String kind, String name) throws Exception {
        return listNamespaceChildren(namespace, ResourceSelectors.emptySet().withFilter(String.format("parent = %s", formatRelationAnnotation(apiVersion,namespace,kind,name))),0,1000);
    }

    /** Lists one page of every resource in a namespace. */
    public Object listNamespace(String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return transform(selectors,
                        list(
                                resourceRepository.queryNamespaceResources(Namespace.sqlise(namespace), hiddenKinds(namespace), ResourceSelectors.emptySet(), offset, limit), null,false),"list");
    }

    public Object listKindredResourcesWithName(String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return listKindredResourcesWithName(null, kind, name, selectors, offset, limit);
    }

    /**
     * Lists resources of a kind with a name across all namespaces, limited to one API version when given.
     *
     * @param apiVersion the API version to match, or empty for any (fails for a kind defined in several API groups)
     * @param kind       the kind or one of its aliases
     * @param name       the resource name
     */
    public Object listKindredResourcesWithName(String apiVersion, String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, "list");
        if (!mayListAnywhere(apiVersion, ckind)) {
            return transform(selectors, resourceRepository.toResourceList(List.of(), 0, offset, 0), "list", ckind);
        }
        return transform(selectors,
                        list(
                                resourceRepository.queryKindredResourcesWithName(apiVersion, ckind, name, selectors, offset, limit), ckind, false),"list", ckind);
    }

    public Object listResourceChildren(String apiVersion, String namespace, String kind, String subkind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return list(apiVersion,namespace,subkind,selectors.withFilter(String.format("parent = %s", formatRelationAnnotation(apiVersion,namespace,kind,name))),offset,limit);
    }

    protected Map<String, String> parseRelationAnnotation(String relation) {
        if (StringUtils.isEmpty(relation)) {
            return null;
        }

        String[] parts = relation.split("/");
        if (parts.length < 4) {
            throw new IllegalArgumentException("Invalid relation format. Expected: apiVersion/namespace/kind/name");
        }

        Map<String, String> components = new HashMap<>();

        int nameIndex = parts.length - 1;
        int kindIndex = parts.length - 2;
        int namespaceIndex = parts.length - 3;

        String apiVersion = String.join("/", Arrays.copyOfRange(parts, 0, namespaceIndex));

        components.put("apiVersion", apiVersion);
        components.put("namespace", parts[namespaceIndex]);
        components.put("kind", parts[kindIndex]);
        components.put("name", parts[nameIndex]);

        return components;
    }

    public Object listResourceRevisions(String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors, String start, String end, String from, String to, int offset, int limit) throws Exception {
        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, "get");
        String apiv = StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(ckind);

        authorize(apiv, namespace, kind, name, "get");
        return transform(selectors,
                        list(
                                resourceRepository.queryResourceLog(apiv, ckind, Namespace.sqlise(namespace), name,
                                        StringUtils.isNotEmpty(start) ? Long.parseLong(start) : null,
                                        StringUtils.isNotEmpty(end) ? Long.parseLong(end) : null,
                                        StringUtils.isNotEmpty(from)  ? Long.parseLong(from) : null,
                                        StringUtils.isNotEmpty(to) ? Long.parseLong(to) : null,
                                        selectors, offset, limit), ckind, true),"get", ckind);
    }


    /**
     * Lists resources in a namespace matching the given selectors with pagination.
     *
     * @param apiVersion the API version
     * @param namespace  the namespace
     * @param kind       the resource kind
     * @param selectors  label, field, and output transformer selectors
     * @param offset     pagination offset
     * @param limit      maximum number of results
     * @return the paginated resource list, optionally transformed
     * @throws Exception if the query or transformation fails
     */
    public Object list(String apiVersion, String namespace, String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, "list");
        resourceRegistry.getController(apiVersion, ckind); // will err if unsupported
        String version = StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(ckind);
        // Refuse a hidden kind even when it is empty, so that the answer does not say whether it is.
        if (!resourceAuthenticator.mayList(version, ckind, Namespace.sqlise(namespace))) {
            authorize(version, namespace, ckind, "*", "list");
        }
        return transform(selectors.getOutputTransformers(),
                        list(
                                resourceRepository.queryNamespaceResources(StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(kind), ckind,
                                        Namespace.sqlise(namespace), selectors, offset, limit), ckind,true),"list", ckind);
    }
    // A missing scope refuses the entire request, before the kinds are looked at.
    private boolean mayListAnywhere(String apiVersion, String kind) throws Exception {
        resourceAuthenticator.requireScope("list");
        return resourceAuthenticator.mayList(
                StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(kind), kind, null);
    }

    private List<ResourceRepository.KindReference> hiddenKinds(String namespace) throws Exception {
        resourceAuthenticator.requireScope("list");
        var hidden = new ArrayList<ResourceRepository.KindReference>();
        for (var kind : resourceRepository.queryNamespaceKinds(namespace)) {
            if (!resourceAuthenticator.mayList(kind.apiVersion(), kind.kind(), Namespace.sqlise(namespace))) hidden.add(kind);
        }
        return hidden;
    }

    private ResourceList list(ResourceList resources, String canonicalKind, boolean strict) throws Exception {
        // A missing scope refuses the entire request, including empty and cross-namespace lists.
        resourceAuthenticator.requireScope("list");
        List<Resource> listedResources = new ArrayList<>();
        for (Resource resource : resources.getSpec().getItems()) {
            try {
                var controller = controller(resource.getApiVersion(), resource.getKind(), "list", false);
                listedResources.add(controller.listResource(resource));
            } catch (Exception e) {
                if (strict || e instanceof ServiceUnavailableException) {
                    throw e;
                }
            }
        }
        // Do not count what was withheld. The continue flag stays as the query set it, so paging still works.
        int withheld = resources.getSpec().getItems().size() - listedResources.size();
        var metadata = resources.getMetadata();
        if (metadata != null) {
            metadata.setCount(metadata.getCount() - withheld);
            metadata.setSize(metadata.getSize() - withheld);
        }
        resources.getSpec().setItems(listedResources);
        return resources;
    }

    /** Renames a resource within its namespace. */
    public Object move(Resource resource, String toName) throws Exception {
        return move(resource.getApiVersion(),resource.getMetadata().getNamespace(),resource.getKind(),resource.getMetadata().getName(),resource.getMetadata().getNamespace(),toName);
    }

    /** Moves a resource to another namespace and name. */
    public Object move(Resource resource, String toNamespace, String toName) throws Exception {
        return move(resource.getApiVersion(),resource.getMetadata().getNamespace(),resource.getKind(),resource.getMetadata().getName(),toNamespace,toName);
    }

    /** Renames the named resource within its namespace. */
    public Object move(String apiVersion, String namespace, String kind, String name, String toName) throws Exception {
        return move(apiVersion,namespace,kind,name,namespace,toName);
    }

    /** Moves the named resource to another namespace and name, retrying on database contention. */
    public Object move(String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        // Moving changes the repository before the destination's update controller runs.
        resourceAuthenticator.requireScope("move");
        return retryOnContention("moving resource", () -> this.resourceServiceTransactions.move(
                StringUtils.isNotEmpty(apiVersion) ? apiVersion : this.resourceRegistry.getApiVersion(kind),
                namespace != null ? namespace : "",
                this.resourceRegistry.getCanonicalKind(kind),
                name,
                toNamespace != null ? toNamespace : "",
                toName));
    }


    /** Applies a partial specification to the named resource. */
    public Resource patch(String apiVersion, String namespace, String kind, String name, Object spec, boolean dryRun) throws Exception {
        return write("patch", apiVersion, kind, namespace, name, dryRun,
                () -> doPatch(apiVersion, namespace, kind, name, spec, dryRun));
    }

    private Resource doPatch(String apiVersion, String namespace, String kind, String name, Object spec, boolean dryRun) throws Exception {
        resourceAuthenticator.requireScope("patch");
        String ckind = resourceRegistry.getCanonicalKind(kind);
        resourceRegistry.confirmVerbSupported(apiVersion, ckind, "patch");
        var controller = controller(apiVersion, ckind, "patch", false);
        if (skipPreviewWrite(dryRun || ExplicitPublisher.isPreview())) return new Resource(apiVersion, kind, new ResourceMetadata(name, namespace), spec);
        var current = resourceRepository.queryResource(controller.getApiVersion(), ckind, Namespace.sqlise(namespace), name);
        var revision = Resource.Annotations.get(current, Resource.Annotations.REVISION);
        var result = controller.patchResource(namespace, name, spec);
        if (!Objects.equals(revision, Resource.Annotations.get(result, Resource.Annotations.REVISION))) {
            publishEvent(result, "patch");
        }
        return result;
    }

    /**
     * Publishes a resource event for the given verb, including execution context and result. The local cache
     * follows the change first, so the caller's next request sees it. In a transaction, both wait for the commit.
     *
     * @param resource       the resource the event pertains to
     * @param verb           the verb describing the operation
     * @param executeContext the execution context object (may be {@code null})
     * @param executeResult  the execution result object (may be {@code null})
     * @throws Exception if event publishing fails
     */
    public void publishEvent(Resource resource, String verb, Object executeContext, Object executeResult) throws Exception {
        if (ExplicitPublisher.isPreview()) return;
        // Callers can edit the returned resource before either commit or asynchronous serialisation.
        // Detach nested data now, retaining the non-JSON database ID and the scope of plain resources.
        var snapshot = RepositoryParticipation.detach(objectMapper, resource);
        if (participation != null && participation.active()) {
            participation.defer(() -> {
                try {
                    announce(snapshot, verb, executeContext, executeResult);
                } catch (Exception e) {
                    throw new IllegalStateException("Failed to announce committed resource change", e);
                }
            });
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            announce(snapshot, verb, executeContext, executeResult);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    announce(snapshot, verb, executeContext, executeResult);
                } catch (Exception e) {
                    throw new IllegalStateException(String.format("Committed %s of %s/%s, but its event wasn't sent.", verb, snapshot.getApiVersion(), snapshot.getKind()), e);
                }
            }

            @Override
            public void afterCompletion(int status) {
                // Reads made inside the transaction may have cached what it has now undone.
                if (status != STATUS_COMMITTED) resourceRegistry.getResourceLocalCache().onChange(snapshot, verb);
            }
        });
    }

    /** Updates this instance's cache, then tells every instance. */
    private void announce(Resource resource, String verb, Object executeContext, Object executeResult) throws Exception {
        resourceRegistry.getResourceLocalCache().onChange(resource, verb);
        resourceEvent.publishEvent(resource, verb, executeContext, executeResult);
    }

    public void publishEvent (Resource resource, String verb) throws Exception {
        publishEvent(resource, verb, null, null);
    }

    public void publishEvents(List<Resource> resources, String verb) throws Exception {
        var cid = ThreadLocalState.headers.get().get(CORRELATION_ID);
        var start = System.currentTimeMillis();
        for (Resource resource : resources) {
            publishEvent(resource, verb);
        }
        logger.trace("publishEvents took {} ms for x-chth-correlation-id {}", System.currentTimeMillis() - start, cid);
    }

    private ResourceList publish(ResourceList resources, String verb) {
        var cid = ThreadLocalState.headers.get().get(CORRELATION_ID);
        new Thread(() -> {
            try {
                ThreadLocalState.headers.get().put(CORRELATION_ID, cid);
                publishEvents(resources.getSpec().getItems(), verb);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }).start();

        return resources;
    }

    public Object sendNotification(String namespace, String name, Object context) throws Exception {
        return execute("iac.chthonios.org/v1",namespace,"Notification",  name,"send", context,false);
    }

    /** Rewrites a resource with output transformers and saves the result. */
    public Object transform(Resource resource,  List<String> outputTransformers) throws Exception {
        var rs = new ResourceSelectors();
        rs.setOutputTransformers(outputTransformers);
        return this.transform(resource, rs);
    }

    /** Rewrites a resource with the transformers in the selectors and saves the result. */
    public Object transform(Resource resource,  ResourceSelectors selectors) throws Exception {
        return this.transform(resource.getApiVersion(), resource.getMetadata().getNamespace(),resource.getKind(),resource.getMetadata().getName(), false,selectors);
    }

    /** Rewrites the named resource with output transformers, using the kind's default API version. */
    public Object transform(String namespace, String kind, String name, List<String> outputTransformers) throws Exception {
        var rs = new ResourceSelectors();
        rs.setOutputTransformers(outputTransformers);
        return this.transform("", namespace,kind,name, false,rs);
    }

    /** Rewrites the named resource with the transformers in the selectors, using the kind's default API version. */
    public Object transform(String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        return this.transform("", namespace,kind,name, false,selectors);
    }

    /** Rewrites the named resource and saves the result, retrying on database contention. */
    public Object transform(String apiVersion, String namespace, String kind, String name, boolean dryRun, ResourceSelectors selectors) throws Exception {
        resourceAuthenticator.requireScope("transform");
        return retryOnContention("transforming resource", () -> this.resourceServiceTransactions.transform(apiVersion, namespace, kind, name, dryRun, selectors));
    }

    /** Updates a resource, or creates it if it does not exist. */
    public Resource update(Resource resource) throws Exception {
        return this.insertOrUpdate(resource, false);
    }

    /** Updates a resource, or creates it if it does not exist, optionally as a dry run. */
    public Resource update(Resource resource, boolean dryRun) throws Exception {
        return this.insertOrUpdate(resource, dryRun);
    }

    public Object transform(ResourceSelectors resourceSelectors, Resource resource, String verb) throws Exception {
        return transform(resourceSelectors.getOutputTransformers(),resource,verb, null);
    }
    public Object transform(ResourceSelectors resourceSelectors, Resource resource, String verb, String kind) throws Exception {
        return transform(resourceSelectors != null ? resourceSelectors.getOutputTransformers() : new ArrayList<String>(), resource, verb, kind);
    }

    public Object transform(List<String> outputTransformers, Resource resource, String verb, String kind) throws Exception {
        var cid = ThreadLocalState.headers.get().get(CORRELATION_ID);
        var start = System.currentTimeMillis();
        Object output;
        if (ObjectUtils.isNotEmpty(outputTransformers)) {
            EffectContract.rejectUnsafe(participation);
            if (resource instanceof ResourceList resourceList) {
                List<Object> objects = new ArrayList<>();
                List<Resource> resources = new ArrayList<>();
                for (Resource item : resourceList.getSpec().getItems()) {
                    var object = resourceOutputTransformerRoutes.transform(outputTransformers, item, verb);
                    if (object instanceof Resource r) resources.add(r);
                    objects.add(resourceOutputTransformerRoutes.transform(outputTransformers, item, verb));
                }

                if (objects.size() == resources.size()) {
                    output = resourceOutputTransformerRoutes.transform(outputTransformers, new ResourceList(resourceList.getMetadata(), new ResourceListSpec(resources)), verb, kind);
                } else {
                    output = resourceOutputTransformerRoutes.transform(outputTransformers, new ResultList(resourceList.getMetadata(), new ResultListSpec(objects)), verb);
                }
                return output;
            }
            output = resourceOutputTransformerRoutes.transform(outputTransformers, resource, verb);
            return output;
        }
        return resource;
    }

    /**
     * Populates the {@link org.chthonios.core.lang.ThreadLocalState} with authentication context
     * from a {@link ResourceEventContext}, enabling subsequent service calls to use the event's
     * auth details, subject, and passphrase.
     *
     * @param resourceEventContext the event context carrying authentication details
     * @return this service instance (fluent API)
     * @throws Exception if serialising the authentication details fails
     */
    public ResourceService withContext(ResourceEventContext resourceEventContext) throws Exception {
        var state = ThreadLocalState.headers.get();
        state.remove(IAM_AUTH_DETAILS);
        state.remove(IAM_AUTH_SUBJECT);
        state.remove(IAM_PASSPHRASE);
        state.remove(IAM_CRYPTOGRAPH);
        var details = resourceEventContext.getAuthenticationDetails();
        if (details != null) {
            state.put(IAM_AUTH_DETAILS, objectMapper.writeValueAsString(details));
            state.put(IAM_AUTH_SUBJECT, details.name());
        }
        if (resourceEventContext.getPassphrase() != null) {
            state.put(IAM_PASSPHRASE, resourceEventContext.getPassphrase());
        }
        return this;
    }
}
