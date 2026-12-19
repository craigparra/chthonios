package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.iac.model.core.CloudEventDestination;
import org.chthonios.iac.model.core.DestinationRef;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.publication.*;

import java.util.Map;

/** Validates CloudEvent destinations and publishes events to them. */
public class CloudEventDestinationController extends DelegatingController {
    private final PublicationRules rules;
    private final ExplicitPublisher publisher;
    private final ResourcePublications publications;

    /** Creates the controller over the standard declaration store. */
    public CloudEventDestinationController(ResourceController delegate, PublicationRules rules,
                                           ExplicitPublisher publisher, ResourcePublications publications) {
        super(delegate);
        this.rules = rules;
        this.publisher = publisher;
        this.publications = publications;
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

    /** The reply to a publish request: the destination and the publication's receipt. */
    public record Accepted(CloudEventDestination destination, PublicationReceipt receipt) {}

    @Override
    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        if (!PublishRequest.VERB.equals(verb)) return super.execute(namespace, name, verb, context);
        if (!(context instanceof PublishRequest request)) throw new BadRequestException("Expected publication request");

        // The outer RBAC controller has authorised publish. Read through the store before handoff
        // so the service can announce the action without requiring a separate client get grant.
        var destination = (CloudEventDestination) delegate.getResource(namespace, name);
        var target = new DestinationRef(Namespace.normalise(namespace), name);
        try {
            if (request.dryRun()) {
                publisher.validate(target, publications.source(), request.type(), request.verb(), null, request.data());
                return Map.of("dryRun", true);
            }
            var receipt = publisher.publish(target, publications.source(), request.type(), request.verb(), null, request.data());
            return new Accepted(destination, receipt);
        } catch (IllegalStateException unavailable) {
            throw new ServiceUnavailableException("Publication unavailable");
        }
    }
}
