package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.model.core.GlobalMetadata;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceAuthenticator;
import org.apache.commons.lang3.StringUtils;

import static org.chthonios.core.bus.Headers.IAM_AUTH_SUBJECT;
import static org.chthonios.core.bus.Headers.IAM_CRYPTOGRAPH;

/**
 * Decorator controller that enforces RBAC authentication before delegating resource operations.
 *
 * <p>Calls {@link ResourceAuthenticator#authenticateResource} on each verb before delegating,
 * and annotates the resource with the acting subject and cryptograph reference after authentication
 * succeeds. Throws {@link org.chthonios.core.lang.UnauthorisedAccessException} if the
 * current subject is not authorised.</p>
 *
 * @since 1.0.0
 */
public class RoleBasedAuthenticationController extends DelegatingController {

    private final ResourceAuthenticator resourceAuthenticator;

    public RoleBasedAuthenticationController(ResourceController delegate, ResourceAuthenticator resourceAuthenticator) {
        super(delegate);
        this.resourceAuthenticator = resourceAuthenticator;
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        authenticateResource(resource, "create");
        annotateResource(resource,"create");
        return resource;
    }

    protected Resource beforeUpdate(Resource resource) throws Exception {
        authenticateResource(resource, "update");
        annotateResource(resource, "update");
        return resource;
    }

    protected Object beforePatch(String namespace, String name, Object spec) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", getApiVersion(), getKind()));
    }

    protected void beforeGet(String namespace, String name) throws Exception {
        authenticateResource(namespace, name, "get");
    }

    protected Resource beforeList(Resource resource) throws Exception {
        authenticateResource(resource, "list");
        return resource;
    }

    protected void beforeDelete(String namespace, String name) throws Exception {
        authenticateResource(namespace, name,"delete");
    }

    protected Object beforeExecute(String namespace, String name, String verb, Object context) throws Exception {
        authenticateResource(namespace, name,verb);
        return context;
    }

    private void authenticateResource(Resource resource, String verb) throws Exception {
        var namespace = resource.getMetadata() != null ? resource.getMetadata().getNamespace() : null;
        var name = resource.getMetadata() != null ? resource.getMetadata().getName() : null;
        if (resource.getMetadata() == null || resource.getMetadata() instanceof GlobalMetadata) {
            authenticateResource("default", name, verb);
        } else {
            authenticateResource(namespace, name, verb);
        }
    }

    private void annotateResource(Resource resource, String verb) throws Exception {
        // grab the auth, subject and passphrase for authorization
        var subject = ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT);
        var cryptograph =  ThreadLocalState.headers.get().get(IAM_CRYPTOGRAPH);

        // prefer subject over cryptograph, if provided
        var ref = StringUtils.isNotEmpty(subject) ? subject: cryptograph;
        if (ref != null) {
            switch (verb) {
                case "create": Resource.Annotations.createdBy(resource, ref); break;
                case "update": Resource.Annotations.modifiedBy(resource, ref); break;
                default:
                    //ignore
            }
        }

    }

    private void authenticateResource(String namespace, String name, String verb) throws Exception {
        resourceAuthenticator.authenticateResource( this.getApiVersion(), this.getKind(), namespace, name, verb);
    }
}
