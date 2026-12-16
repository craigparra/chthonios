package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.CloudEventDestination;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.publication.PublicationRules;

public class CloudEventDestinationController extends DelegatingController {
    private final PublicationRules rules;

    public CloudEventDestinationController(ResourceController delegate, PublicationRules rules) {
        super(delegate);
        this.rules = rules;
    }

    @Override
    protected Resource beforeCreate(Resource resource) throws Exception {
        rules.validate((CloudEventDestination) resource);
        return resource;
    }

    @Override
    protected Resource beforeUpdate(Resource resource) throws Exception {
        return beforeCreate(resource);
    }
}
