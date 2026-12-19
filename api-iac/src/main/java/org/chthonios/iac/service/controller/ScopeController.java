package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.scope.EffectContract;
import org.chthonios.iac.service.scope.ScopeDeclarations;

/** Validates authored intent. Repository participation independently admits the actual SQL images. */
@EffectContract.Contained
public final class ScopeController extends DelegatingController {
    /** Creates the controller over the standard declaration store. */
    public ScopeController(ResourceController delegate) { super(delegate); }

    /** Refuses a malformed scope declaration. */
    public void validate(Resource declaration) throws BadRequestException {
        ScopeDeclarations.validate(declaration);
    }

    // Permission verbs are not generic actions. In particular, never let the no-op
    // delegate echo a page request or include a cursor in an execution event.
    @Override public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        throw new BadRequestException("InvalidRequest");
    }

    @Override protected Resource beforeCreate(Resource resource) throws Exception {
        validate(resource);
        return resource;
    }

    @Override protected Resource beforeUpdate(Resource resource) throws Exception { return beforeCreate(resource); }
}
