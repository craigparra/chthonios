package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.scope.EffectContract;
import org.chthonios.iac.service.controller.operator.DeleteResourceOperator;
import org.chthonios.iac.service.controller.operator.GetResourceOperator;
import org.chthonios.iac.service.controller.operator.ListResourceOperator;
import org.chthonios.iac.service.controller.operator.PatchResourceOperator;

import java.util.function.UnaryOperator;

/**
 * Flexible {@link ResourceController} implementation that accepts operator lambdas for each verb.
 *
 * <p>Enables ad-hoc controller construction by injecting {@link java.util.function.UnaryOperator}
 * or dedicated operator interfaces for each lifecycle method. If no operator is set for a verb,
 * falls back to the {@link ResourceController} default implementation.</p>
 *
 * @since 1.0.0
 */
public class DefaultController implements ResourceController {

    private String apiVersion;
    private String kind;

    private UnaryOperator<Resource> createOperator = null;
    private UnaryOperator<Resource> updateOperator = null;
    private PatchResourceOperator patchOperator = null;
    private GetResourceOperator getOperator = null;
    private ListResourceOperator listOperator = null;
    private DeleteResourceOperator deleteOperator = null;

    /**
     * Creates a {@code DefaultController} with no API version, kind, or operators set.
     */
    public DefaultController() {
    }

    /**
     * Creates a {@code DefaultController} for the given API version and kind.
     *
     * @param apiVersion the API version
     * @param kind       the resource kind
     */
    public DefaultController(String apiVersion, String kind) {
        this.apiVersion = apiVersion;
        this.kind = kind;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getApiVersion() {
        return apiVersion;
    }

    /**
     * Sets the API version.
     *
     * @param apiVersion the API version to set
     */
    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getKind() {
        return kind;
    }

    /**
     * Sets the resource kind.
     *
     * @param kind the resource kind to set
     */
    public void setKind(String kind) {
        this.kind = kind;
    }

    /**
     * Registers a create operator lambda.
     *
     * @param operator the lambda to apply for create operations
     * @return this controller (fluent API)
     * @throws Exception unused; declared for interface compatibility
     */
    public ResourceController createResource(UnaryOperator<Resource> operator) throws Exception {
        this.createOperator = operator;
        return this;
    }

    /**
     * {@inheritDoc}
     */
    public Resource createResource(Resource resource) throws Exception {
        if (createOperator != null) {
            EffectContract.rejectUnsafe(null);
            return createOperator.apply(resource);
        }
        return ResourceController.super.createResource(resource);
    }

    /**
     * Registers an update operator lambda.
     *
     * @param operator the lambda to apply for update operations
     * @return this controller (fluent API)
     * @throws Exception unused; declared for interface compatibility
     */
    public ResourceController updateResource(UnaryOperator<Resource> operator) throws Exception {
        this.updateOperator = operator;
        return this;
    }

    /**
     * {@inheritDoc}
     */
    public Resource updateResource(Resource resource) throws Exception {
        if (updateOperator != null) {
            EffectContract.rejectUnsafe(null);
            return updateOperator.apply(resource);
        }
        return ResourceController.super.updateResource(resource);
    }

    /**
     * Registers a patch operator.
     *
     * @param operator the operator to invoke for patch operations
     * @return this controller (fluent API)
     * @throws Exception unused; declared for interface compatibility
     */
    public ResourceController patchResource(PatchResourceOperator operator) throws Exception {
        this.patchOperator = operator;
        return this;
    }

    /**
     * {@inheritDoc}
     */
    public Resource patchResource(String namespace, String name, Object spec) throws Exception {
        if (patchOperator != null) {
            EffectContract.rejectUnsafe(null);
            return patchOperator.applyPatch(namespace, name, spec);
        }
        return ResourceController.super.patchResource(namespace, name, spec);
    }

    /**
     * Registers a get operator.
     *
     * @param operator the operator to invoke for get operations
     * @return this controller (fluent API)
     * @throws Exception unused; declared for interface compatibility
     */
    public ResourceController getResource(GetResourceOperator operator) throws Exception {
        this.getOperator = operator;
        return this;
    }

    /**
     * {@inheritDoc}
     */
    public Resource getResource(String namespace, String name) throws Exception {
        if (getOperator != null) {
            EffectContract.rejectUnsafe(null);
            return getOperator.get(namespace, name);
        }
        return ResourceController.super.getResource(namespace, name);
    }

    /**
     * Registers a list operator.
     *
     * @param operator the operator to invoke for list operations
     * @return this controller (fluent API)
     * @throws Exception unused; declared for interface compatibility
     */
    public ResourceController listResource(ListResourceOperator operator) throws Exception {
        this.listOperator = operator;
        return this;
    }

    /**
     * Registers a delete operator.
     *
     * @param operator the operator to invoke for delete operations
     * @return this controller (fluent API)
     * @throws Exception unused; declared for interface compatibility
     */
    public ResourceController deleteResource(DeleteResourceOperator operator) throws Exception {
        this.deleteOperator = operator;
        return this;
    }

    /**
     * {@inheritDoc}
     */
    public Resource listResource(Resource resource) throws Exception {
        if (listOperator != null) {
            EffectContract.rejectUnsafe(null);
            return listOperator.list(resource);
        }
        return ResourceController.super.listResource(resource);
    }

    /**
     * {@inheritDoc}
     */
    public Resource deleteResource(String namespace, String name) throws Exception {
        if (deleteOperator != null) {
            EffectContract.rejectUnsafe(null);
            return deleteOperator.delete(namespace, name);
        }
        return ResourceController.super.deleteResource(namespace, name);
    }

    /**
     * {@inheritDoc}
     */
    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        return ResourceController.super.execute(namespace, name, verb, context);
    }
}
