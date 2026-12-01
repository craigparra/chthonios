package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.RuleSet;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.apache.coyote.BadRequestException;
import org.drools.model.codegen.ExecutableModelProject;
import org.kie.api.KieServices;
import org.kie.api.builder.KieBuilder;
import org.kie.api.builder.KieFileSystem;
import org.kie.api.builder.KieModule;
import org.kie.api.conf.EventProcessingOption;
import org.kie.api.runtime.KieContainer;
import org.kie.api.runtime.KieSession;
import org.kie.internal.io.ResourceFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.List;

import static org.chthonios.core.conf.Properties.IAC_KNATIVE_PRODUCER_SOURCE;

/**
 * Controller for the {@code RuleSet} resource kind that manages Drools KIE containers.
 *
 * <p>Caches compiled KIE containers in memory after first load. Provides a static
 * factory method {@link #kieContainer(RuleSet)} used by {@link RuleSetCompiler} to
 * pre-validate DRL sources. Supports {@code execute} to fire a rule session against
 * a context object.</p>
 *
 * @since 1.0.0
 */
public class RuleSetController extends DefaultController {

    @Value(IAC_KNATIVE_PRODUCER_SOURCE)
    protected String cloudEventSource;

    private ResourceRepository resourceRepository;
    private ResourceRegistry resourceRegistry;
    private ApplicationContext applicationContext;
    private Environment environment;

    public RuleSetController(String apiVersion, String kind, ResourceRepository resourceRepository, ResourceRegistry resourceRegistry, ApplicationContext applicationContext, Environment environment) {
        super(apiVersion, kind);
        this.resourceRepository = resourceRepository;
        this.resourceRegistry = resourceRegistry;
        this.applicationContext = applicationContext;
        this.environment = environment;
    }

    public static KieContainer kieContainer(RuleSet ruleSet) throws Exception {
        KieServices kieServices = KieServices.Factory.get();
        // STREAM MODE
        var config = KieServices.Factory.get().newKieBaseConfiguration();
        config.setOption(EventProcessingOption.STREAM);

        KieFileSystem kieFileSystem = kieServices.newKieFileSystem();
        var rs = ResourceFactory.newByteArrayResource("""
                global org.chthonios.iac.service.ResourceService resourceService;
                global org.chthonios.iac.service.ResourceRegistry resourceRegistry;
                global org.chthonios.iac.service.ResourceRepository resourceRepository;
                global org.springframework.context.ApplicationContext applicationContext;
                global org.springframework.core.env.Environment environment;
                global java.lang.String cloudEventSource;
                """.getBytes());
        rs.setSourcePath("globals.drl");
        rs.setTargetPath(rs.getSourcePath());
        kieFileSystem.write(rs);
        if (ruleSet.getSpec() != null) {
            rs = ResourceFactory.newByteArrayResource(RuleSet.marshallToDrl(ruleSet).getBytes());
            rs.setSourcePath(String.format("%s/%s.drl", ruleSet.getMetadata().getNamespace(), ruleSet.getMetadata().getName()));
            rs.setTargetPath(rs.getSourcePath());
            kieFileSystem.write(rs);
        }

        KieBuilder kieBuilder = kieServices.newKieBuilder(kieFileSystem);
        kieBuilder.buildAll(ExecutableModelProject.class);  // kieBuilder.buildAll();  // deprecated non-executable model? require drools-mvel dependency
        KieModule kieModule = kieBuilder.getKieModule();

        return kieServices.newKieContainer(kieModule.getReleaseId());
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
        KieSession kieSession = kieContainer(ruleSet).newKieSession();
        kieSession.setGlobal("applicationContext", applicationContext);
        kieSession.setGlobal("environment", environment);
        kieSession.setGlobal("resourceService", applicationContext.getBean("resourceService"));
        kieSession.setGlobal("resourceRegistry", applicationContext.getBean("resourceRegistry"));
        kieSession.setGlobal("resourceRepository", applicationContext.getBean("resourceRepository"));
        kieSession.setGlobal("cloudEventSource", cloudEventSource);
        var result = context;

        try {
            if (context instanceof List<?> list) {
                var listResult = new ArrayList<>();

                for (Object element : list) {
                    listResult.add(sessionInsert(kieSession, element));
                }

                result = listResult;
            } else {
                result = sessionInsert(kieSession, context);
            }

            kieSession.fireAllRules();
        } finally {
            kieSession.dispose();
        }

        return result;
    }

    private Object sessionInsert(KieSession session, Object object) throws Exception {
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
