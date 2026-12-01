package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.Template;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.TemplateService;

import static org.chthonios.core.bus.Headers.CONTENT_TYPE;

/**
 * Controller for the {@code Template} resource kind that renders Thymeleaf templates.
 *
 * <p>Supports {@code execute} verb to render a named template using the configured
 * Thymeleaf engine (text, HTML, or JS). Template variables are populated from the
 * resource spec and any bound resources resolved via the resource registry.</p>
 *
 * @since 1.0.0
 */
public class TemplateController extends DefaultController {

    private final ResourceRepository resourceRepository;
    private final TemplateService templateService;

    public TemplateController(String apiVersion, String kind, ResourceRepository resourceRepository,
                              TemplateService templateService) {
        super(apiVersion, kind);
        this.resourceRepository = resourceRepository;
        this.templateService = templateService;
    }

    public Resource createResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource getResource(String namespace, String name) throws Exception {
        return null;
    }

    public Resource listResource(Resource resource) throws Exception {
        return resource;
    }

    @Override
    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        var template = (Template) resourceRepository.queryResource(this.getApiVersion(), this.getKind(), namespace, name);

        ThreadLocalState.headers.get().put(CONTENT_TYPE, template.spec.contentType);

        if ("process".equalsIgnoreCase(verb)) {
            if (context instanceof String) {
                throw new BadRequestException("Context should be provided as an object, not a string");
            }

            return templateService.process(template, context);
        }

        return null;
    }
}
