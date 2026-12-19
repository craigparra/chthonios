package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.CloudEventDestination;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourcePublicationPolicy;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.publication.PublicationRules;

/** Validates publication policies and the destinations they name. */
public class ResourcePublicationPolicyController extends DelegatingController {
    private final PublicationRules rules;
    private final ResourceRepository repository;

    /** Creates the controller over the standard declaration store. */
    public ResourcePublicationPolicyController(ResourceController delegate, PublicationRules rules, ResourceRepository repository) {
        super(delegate);
        this.rules = rules;
        this.repository = repository;
    }

    @Override
    protected Resource beforeCreate(Resource resource) throws Exception {
        var policy = (ResourcePublicationPolicy) resource;
        rules.validate(policy);
        requireDestinations(policy, rules, repository);
        return policy;
    }

    @Override
    protected Resource beforeUpdate(Resource resource) throws Exception {
        return beforeCreate(resource);
    }

    /** Requires every destination that a policy names to exist and be valid. */
    static void requireDestinations(ResourcePublicationPolicy policy, PublicationRules rules, ResourceRepository repository)
            throws Exception {
        for (var ref : policy.getSpec().getDestinations()) {
            try {
                var target = repository.queryResource("iac.chthonios.org/v1", "CloudEventDestination",
                        Namespace.sqlise(ref.namespace()), ref.name());
                rules.validate((CloudEventDestination) target);
            } catch (ResourceNotFoundException e) {
                throw new BadRequestException("Referenced CloudEventDestination does not exist");
            }
        }
    }
}
