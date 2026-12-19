package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourcePublicationPolicy;
import org.chthonios.iac.model.core.ResourcePublicationPolicyBinding;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.publication.PublicationRules;

/** Validates publication policy bindings against the policy they name. */
public class ResourcePublicationPolicyBindingController extends DelegatingController {
    private final PublicationRules rules;
    private final ResourceRepository repository;

    /** Creates the controller over the standard declaration store. */
    public ResourcePublicationPolicyBindingController(ResourceController delegate, PublicationRules rules,
                                                       ResourceRepository repository) {
        super(delegate);
        this.rules = rules;
        this.repository = repository;
    }

    @Override
    protected Resource beforeCreate(Resource resource) throws Exception {
        var binding = (ResourcePublicationPolicyBinding) resource;
        try {
            var policy = (ResourcePublicationPolicy) repository.queryResource("iac.chthonios.org/v1",
                    "ResourcePublicationPolicy", "", rules.policyName(binding));
            rules.validate(policy, binding);
            ResourcePublicationPolicyController.requireDestinations(policy, rules, repository);
            return binding;
        } catch (ResourceNotFoundException e) {
            throw new BadRequestException("Referenced ResourcePublicationPolicy does not exist");
        }
    }

    @Override
    protected Resource beforeUpdate(Resource resource) throws Exception {
        return beforeCreate(resource);
    }
}
