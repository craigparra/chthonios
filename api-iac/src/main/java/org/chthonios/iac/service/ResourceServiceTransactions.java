package org.chthonios.iac.service;

import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.datastore.sdk.Datastore;
import org.chthonios.iac.sdk.ResourceEvent;
import org.chthonios.iac.bus.ResourceOutputTransformerRoutes;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Transactional delegate for {@link ResourceService} mutating operations.
 *
 * <p>Extends {@link ResourceService} and wraps the write operations — annotate, label, link,
 * move, and transform — in Spring {@link org.springframework.transaction.annotation.Transactional}
 * boundaries. This separation ensures that the parent service can implement retry-with-backoff
 * logic around these methods without nesting the transaction inside the retry loop.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceServiceTransactions extends ResourceService {

    private static final Logger logger = LoggerFactory.getLogger(ResourceServiceTransactions.class);

    /**
     * Creates a new {@code ResourceServiceTransactions}.
     *
     * @param resourceRegistry                registry for type and controller resolution
     * @param resourceRepository              repository for persistence
     * @param objectMapper                    Jackson mapper
     * @param resourceEvent                   SDK client for event publishing
     * @param resourceOutputTransformerRoutes Camel route for output transformation
     * @param resourceAuthenticator           RBAC authenticator
     * @param datastore                       datastore SDK (not used by transactions; passed to super)
     */
    public ResourceServiceTransactions(ResourceRegistry resourceRegistry, ResourceRepository resourceRepository, ObjectMapper objectMapper, ResourceEvent resourceEvent, ResourceOutputTransformerRoutes resourceOutputTransformerRoutes, ResourceAuthenticator resourceAuthenticator, Datastore datastore) {
        super(resourceRegistry,
                resourceRepository,
                objectMapper,
                resourceEvent,
                resourceOutputTransformerRoutes,
                resourceAuthenticator,
                datastore,
                null
                );
    }

    /**
     * Moves a resource to a new name or namespace within a transaction, also updating
     * parent references on child resources.
     *
     * @param apiVersion  the API version of the resource
     * @param namespace   the current namespace
     * @param kind        the resource kind
     * @param name        the current resource name
     * @param toNamespace the target namespace
     * @param toName      the target resource name
     * @return the moved resource after update
     * @throws Exception if the target name already exists or the move fails
     */
    @Transactional ()
    public Object moveResource(String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        try {
            resourceRepository.queryResource(apiVersion, kind, toNamespace, toName);
            throw new BadRequestException(String.format("Cannot move resource: target name (%s) exists in namespace %s.",toName, StringUtils.isEmpty(toNamespace) ? "default" : toNamespace));
        } catch (ResourceNotFoundException e) {
            var result = resourceRepository.moveResource(apiVersion, namespace, kind, name, toNamespace, toName);
            result.getMetadata().getAnnotations().put(Resource.Annotations.MOVED_FROM, String.format("%s.%s", name,StringUtils.isNotEmpty(namespace) ? namespace : "default"));

            updateResource(result, false);

            var resourceListObj = listNamespaceChildren( apiVersion,  namespace,  kind,  name);
            ResourceList resourcesList = (ResourceList) resourceListObj;
            updateChildResourceParentReferences(resourcesList, apiVersion, toNamespace, kind, toName, namespace, name);

            return resourceRepository.queryResource(apiVersion, kind, toNamespace, toName);
        }
    }

    /**
     * Updates child event resources with new parent information after a parent resource has been moved.
     */
    private void updateChildResourceParentReferences(ResourceList resourceList, String apiVersion, String toNamespace, String kind, String toName, String oldNamespace, String oldName) throws Exception {
        if (resourceList != null && resourceList.getSpec() != null && resourceList.getSpec().getItems() != null) {
            var items = resourceList.getSpec().getItems();
            if (items.size() > 0) {
                // Generate new and old parent relation strings
                String newParentRelation = formatRelationAnnotation(apiVersion, toNamespace, kind, toName);
                String oldParentRelation = formatRelationAnnotation(apiVersion, oldNamespace, kind, oldName);
                String oldAncestorRelation = String.format("%s/ancestor", oldParentRelation);
                String newAncestorRelation = String.format("%s/ancestor", newParentRelation);

                for (int i = 0; i < items.size(); i++) {

                    var resource = items.get(i);

                    if (resource.getMetadata().getAnnotations() != null) {

                        // Update parent-resource annotation
                        Resource.Annotations.setParent(resource, newParentRelation);

                        // Update resource-relations annotation by replacing old ancestor with new one
                        String currentRelations = Resource.Annotations.getRelations(resource);
                        if (currentRelations != null && currentRelations.contains(oldAncestorRelation)) {
                            String updatedRelations = currentRelations.replace(oldAncestorRelation, newAncestorRelation);
                            Resource.Annotations.add(resource, Resource.Annotations.RELATIONS, updatedRelations);
                        } else {
                            // If old relation not found, just set the new one
                            Resource.Annotations.setRelation(resource, newAncestorRelation);
                        }

                        // Save the updated event resource
                        updateResource(resource, false);
                    }
                }
            }
        }
    }

    @Transactional ()
    public Object annotateResource(String apiVersion, String namespace, String kind, String name, Map<String, Object> source, boolean dryRun, ResourceSelectors selectors) throws Exception {
        var resource = (Resource) getResource(apiVersion, namespace, kind, name);
        var annotations = resource.getMetadata().getAnnotations();
        annotations = annotations == null ? new HashMap<>() : annotations;
        annotations.putAll(source);
        resource.getMetadata().setAnnotations(annotations);
        var result =  transform(selectors, updateResource(resource), "update");
        return result;
    }

    @Transactional
    public Object labelResource(String apiVersion, String namespace, String kind, String name, Map<String, String> source, boolean dryRun,  ResourceSelectors selectors) throws Exception {
        var resource = (Resource)getResource(apiVersion, namespace, kind, name);
        var labels = resource.getMetadata().getLabels();
        labels = labels == null ? new HashMap<>() : labels;
        labels.putAll(source);
        resource.getMetadata().setLabels(labels);
        return transform(selectors, updateResource(resource, dryRun),"update");
   }

    @Transactional ()
    public Object linkResources(String apiVersionA, String namespaceA, String kindA, String nameA, String apiVersionB, String namespaceB, String kindB, String nameB, String relationAB, String relationBA, boolean dryRun, ResourceSelectors selectors) throws Exception {
        var resourceA = (Resource) getResource(apiVersionA, namespaceA, kindA, nameA);
        var annotations = resourceA.getMetadata().getAnnotations();
        annnotateResourceRelationship(apiVersionB, namespaceB, kindB, nameB, relationAB ,resourceA);
        resourceA.getMetadata().setAnnotations(annotations);
        resourceA = updateResource(resourceA);

        var resourceB = (Resource) getResource(apiVersionA, namespaceA, kindA, nameA);
        annotations = resourceA.getMetadata().getAnnotations();
        annnotateResourceRelationship(apiVersionA, namespaceA, kindA, nameA, relationBA ,resourceB);
        resourceB.getMetadata().setAnnotations(annotations);
        resourceB = updateResource(resourceA);
        return  transform(selectors, resourceRepository.toResourceList(List.of(resourceA,resourceB),2,0,2), "update");
    }

    @Transactional ()
    public Object transformResource(String apiVersion, String namespace, String kind, String name, boolean dryRun,  ResourceSelectors selectors) throws Exception {
        var resource = (Resource) getResource(apiVersion, namespace, kind, name);
        resource = updateResource((Resource)transform(selectors,resource, "update"),dryRun);
        return resource;
    }
}
