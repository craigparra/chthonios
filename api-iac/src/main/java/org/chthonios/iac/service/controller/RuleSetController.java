package org.chthonios.iac.service.controller;

import org.apache.coyote.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.RuleSet;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.kie.api.runtime.KieContainer;
import org.kie.api.runtime.KieSession;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.List;

/**
 * Controller for the {@code RuleSet} resource kind that manages Drools KIE containers.
 *
 * <p>Provides a static
 * factory method {@link #kieContainer(RuleSet)} used by {@link RuleSetCompiler} to
 * pre-validate DRL sources. Supports {@code execute} to fire a rule session against
 * a context object.</p>
 *
 * @since 1.0.0
 */
public class RuleSetController extends DefaultController {

    private final ResourceRepository resourceRepository;
    private final ResourceRegistry resourceRegistry;
    private final ApplicationContext applicationContext;
    private final Environment environment;

    public RuleSetController(String apiVersion, String kind, ResourceRepository resourceRepository, ResourceRegistry resourceRegistry, ApplicationContext applicationContext, Environment environment) {
        super(apiVersion, kind);
        this.resourceRepository = resourceRepository;
        this.resourceRegistry = resourceRegistry;
        this.applicationContext = applicationContext;
        this.environment = environment;
    }

    public static KieContainer kieContainer(RuleSet ruleSet) throws Exception {
        return RuleSetCompiler.kieContainer(List.of(ruleSet));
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

    public Resource deleteResource(String namespace, String name) throws Exception {
        return null;
    }

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        if (context == null) throw new BadRequestException(String.format("Rule cannot execute %s on null.", verb));

        var resource = (RuleSet) resourceRepository.queryResource(this.getApiVersion(), this.getKind(), namespace, name);

        if (verb.equals("fire")) {
            return fire(resource, context);
        }
        return super.execute(namespace, name, verb, context);
    }

    protected Object fire(RuleSet ruleSet, Object context) throws Exception {
        try (var scope = ExplicitPublisher.local("fire").activate()) {
            return fire(ruleSet, context, applicationContext, resourceRegistry, environment);
        }
    }

    /** Runs a rule set once in a new session, with the given context as its facts, and returns the result. */
    static Object fire(RuleSet ruleSet, Object context, ApplicationContext applicationContext,
                       ResourceRegistry resourceRegistry, Environment environment) throws Exception {
        var result = context;
        try (var kieSession = kieContainer(ruleSet).newKieSession()) {
            RuleSetCompiler.bindGlobals(kieSession, applicationContext, environment,
                    applicationContext.getBean("resourceService", ResourceService.class),
                    applicationContext.getBean("resourceRepository", ResourceRepository.class));
            if (context instanceof List<?> list) {
                var listResult = new ArrayList<>();

                for (Object element : list) {
                    listResult.add(sessionInsert(kieSession, element, resourceRegistry));
                }

                result = listResult;
            } else {
                result = sessionInsert(kieSession, context, resourceRegistry);
            }

            kieSession.fireAllRules();
        }

        return result;
    }

    private static Object sessionInsert(KieSession session, Object object, ResourceRegistry resourceRegistry) throws Exception {
        try {
            var resource = resourceRegistry.convertResourceType(object);
            session.insert(resource);
            return resource;
        } catch (org.chthonios.core.lang.BadRequestException e) {
            session.insert(object);
            return object;
        }
    }
}
