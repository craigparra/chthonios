package org.chthonios.iac.service.repository;

import org.chthonios.iac.model.core.*;
import io.fabric8.kubernetes.api.model.*;
import org.chthonios.iac.model.core.*;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Maps Kubernetes Fabric8 API objects to Chthonios IAC {@link Resource} and {@link ResourceList} types.
 *
 * <p>Converts {@link GenericKubernetesResource} and {@link GenericKubernetesResourceList} instances
 * returned by the Kubernetes client into the canonical IAC resource model, preserving API version,
 * kind, metadata (name, namespace, labels, annotations), and spec.</p>
 *
 * @since 1.0.0
 */
@Component
public class KubernetesResourceMapper {

    /**
     * Maps a Kubernetes generic resource list to an IAC {@link ResourceList}.
     *
     * @param kubernetesResourceList the Fabric8 generic resource list to convert
     * @return an IAC {@link ResourceList} containing the mapped resources
     * @throws Exception if mapping any individual resource fails
     */
    public ResourceList mapToResourceList(GenericKubernetesResourceList kubernetesResourceList) throws Exception {
        List<Resource> resources = new ArrayList<>();

        for (GenericKubernetesResource kubernetesResource : kubernetesResourceList.getItems()) {
            Resource resource = mapToResource(kubernetesResource);
            resources.add(resource);
        }

        ResourceListSpec spec = new ResourceListSpec(resources);

        ResultListMetadata metadata = new ResultListMetadata();
        metadata.setCount(resources.size());
        metadata.setSize(resources.size());

        return new ResourceList(metadata, spec);
    }

    /**
     * Maps a single Kubernetes generic resource to an IAC {@link Resource}.
     *
     * @param kubernetesResource the Fabric8 generic resource to convert
     * @return the mapped IAC {@link Resource}
     * @throws Exception if conversion fails
     */
    private Resource mapToResource(GenericKubernetesResource kubernetesResource) throws Exception {
        Resource resource = new Resource();

        resource.setApiVersion(kubernetesResource.getApiVersion());
        resource.setKind(kubernetesResource.getKind());

        ResourceMetadata resourceMetadata = mapMetadata(kubernetesResource.getMetadata());
        resource.setMetadata(resourceMetadata);

        Object spec = kubernetesResource.getAdditionalProperties().get("spec");
        resource.setSpec(spec);

        return resource;
    }

    /**
     * Maps Kubernetes {@link ObjectMeta} to IAC {@link ResourceMetadata}.
     *
     * @param k8sMetadata the Kubernetes metadata; may be {@code null}
     * @return the mapped {@link ResourceMetadata}
     */
    private ResourceMetadata mapMetadata(ObjectMeta k8sMetadata) {
        ResourceMetadata metadata = new ResourceMetadata();

        if (k8sMetadata != null) {
            metadata.setName(k8sMetadata.getName());
            metadata.setNamespace(k8sMetadata.getNamespace());
            metadata.setLabels(k8sMetadata.getLabels());
            if (k8sMetadata.getAnnotations() != null) {
                Map<String, Object> annotations = new HashMap<>(k8sMetadata.getAnnotations());
                metadata.setAnnotations(annotations);
            }

        }
        return metadata;
    }
}
