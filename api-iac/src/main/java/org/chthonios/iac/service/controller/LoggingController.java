package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Diagnostic controller that logs all resource lifecycle operations at INFO level.
 *
 * <p>Useful for debugging — returns the resource unchanged after logging. Extends
 * {@link DefaultController} with no delegate; intended to be used standalone or composed.</p>
 *
 * @since 1.0.0
 */
public class LoggingController extends DefaultController {

    Logger logger = LoggerFactory.getLogger(LoggingController.class);

    public LoggingController() {
    }

    public LoggingController(String apiVersion, String kind) {
        super(apiVersion, kind);
    }

    public Resource createResource(Resource resource) throws Exception {
        logger.info("createResource: {}", resource);
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        logger.info("updateResource: {}", resource);
        return resource;
    }

    public Resource patchResource(String namespace, String name, Object spec) throws Exception {
        logger.info("patchResource: namespace{}, name{} with spec {}", namespace, name, spec);
        return null;
    }

    public Resource getResource(String namespace, String name) throws Exception {
        logger.info("getResource: namespace={}, name={}", namespace, name);
        return null;
    }

    public Resource listResource(Resource resource) throws Exception {
        logger.info("listResource: {}", resource);
        return resource;
    }

    public Resource deleteResource(String namespace, String name) throws Exception {
        logger.info("deleteResource: namespace={}, name={}", namespace, name);
        return null;
    }

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        logger.info("execute: verb={}, context={}", verb, context);
        return null;
    }
}
