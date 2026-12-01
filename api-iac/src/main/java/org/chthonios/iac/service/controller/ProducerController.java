package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Producer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceRepository;
import org.apache.camel.ProducerTemplate;

/**
 * Controller for the {@code Producer} resource kind that invokes a remote IAC producer endpoint.
 *
 * <p>On create, executes the configured producer route via the Camel {@link ProducerTemplate},
 * passing the resource as the message body. Stores the resource in the repository after
 * a successful create.</p>
 *
 * @since 1.0.0
 */
public class ProducerController extends DefaultController {

    private ResourceRepository resourceRepository;
    private ProducerTemplate producerTemplate;
    private ObjectMapper objectMapper;

    public ProducerController(String apiVersion, String kind, ResourceRepository resourceRepository, ObjectMapper objectMapper, ProducerTemplate producerTemplate) {
        super(apiVersion, kind);
        this.resourceRepository = resourceRepository;
        this.objectMapper = objectMapper;
        this.producerTemplate = producerTemplate;
    }

    public Resource createResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource getResource( String namespace, String name) throws Exception {
        return null;
    }

    public Resource listResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource deleteResource( String namespace, String name) throws Exception {
        return null;
    }

    public  Object execute(String namespace, String name, String verb, Object context) throws Exception {
        var resource = (Producer)resourceRepository.queryResource(this.getApiVersion(),this.getKind(),namespace, name);

        return switch (verb) {
            case "request" -> request(resource, context);
            case "send" -> send(resource, context);
            case "asyncSend" -> asyncSend(resource, context);
            default -> super.execute(namespace, name, verb, context);
        };
    }


    public Object request(Producer producer, Object context) throws Exception {
        var producerAdapter = new org.chthonios.iac.sdk.Producer(producerTemplate, objectMapper, producer.getSpec().getUri());
        return producerAdapter.request(getRemoteExchange(context));
    }

    public Object send(Producer producer, Object context) throws Exception {
        var producerAdapter = new org.chthonios.iac.sdk.Producer(producerTemplate, objectMapper, producer.getSpec().getUri());
        producerAdapter.send(getRemoteExchange(context));
        return context;
    }

    public Object asyncSend(Producer producer, Object context) throws Exception {
        var producerAdapter = new org.chthonios.iac.sdk.Producer(producerTemplate, objectMapper, producer.getSpec().getUri());
        producerAdapter.asyncSend(getRemoteExchange(context));
        return context;
    }

    private RemoteExchange<Object> getRemoteExchange(Object context) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>();
        try{
            remoteExchange = objectMapper.readValue(objectMapper.writeValueAsString(context), new TypeReference<>(){});
        } catch (Exception e){
            remoteExchange.setBody(context);
        }
        return remoteExchange;
    }
}
