package org.chthonios.iac.service.controller;

import org.apache.commons.lang3.StringUtils;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.core.RuleSession;
import org.chthonios.iac.model.core.RuleSet;
import org.chthonios.iac.sdk.ResourceKnativeEvent;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.repository.AbstractResourceRepository;
import org.drools.drl.parser.DrlParser;
import org.drools.model.codegen.ExecutableModelProject;
import org.kie.api.KieServices;
import org.kie.api.builder.KieBuilder;
import org.kie.api.builder.KieFileSystem;
import org.kie.api.builder.KieModule;
import org.kie.api.runtime.KieContainer;
import org.kie.api.runtime.KieSession;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.util.ObjectUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.chthonios.core.conf.Properties.IAC_KNATIVE_PRODUCER_SOURCE;

/**
 * Decorator controller that compiles a {@link RuleSet}
 * into a Drools KIE container before delegating create and update operations.
 *
 * <p>Validates that the rule set's DRL source is syntactically correct, throwing
 * {@link org.chthonios.core.lang.BadRequestException} for compilation errors.</p>
 *
 * @since 1.0.0
 */
public class RuleSetCompiler extends DelegatingController {

    private final ResourceRepository resourceRepository;

    public RuleSetCompiler(ResourceController delegate, ResourceRepository resourceRepository) {
        super(delegate);
        this.resourceRepository = resourceRepository;
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        compile((RuleSet) resource);
        return resource;
    }

    protected Resource beforeUpdate(Resource resource) throws Exception {
        compile((RuleSet) resource);
        return resource;
    }

    private void compile(RuleSet resource) throws Exception {
        try {
            if  (ObjectUtils.isEmpty(resource.getMetadata().getLabels())) {
                RuleSetController.kieContainer(resource);
            } else {
                compileRuleSessions(resource);
            }
        } catch (Exception e) {
            throw new BadRequestException(e.getMessage());
        }
    }

    private void compileRuleSessions(RuleSet ruleSet) throws Exception {
        var ruleSessions = resourceRepository.queryKindredResources(RuleSession.class);
        for (var ruleSession : ruleSessions) {
            ResourceSelectors selectors = new ResourceSelectors();
            selectors.setLabelSelectors(AbstractResourceRepository.getLabelSelectors(ruleSession.getSpec().getRuleSetSelector()));
            if (AbstractResourceRepository.selectorsMatchLabels(selectors, ruleSet.getMetadata().getLabels()))
                kieSession(ruleSession, ruleSet);
        }
    }

    private List<RuleSet> loadRuleSets(RuleSession ruleSession, RuleSet ruleSet) throws Exception {
        List<Resource> ruleSets;
        ResourceSelectors selectors = new ResourceSelectors();
        selectors.setLabelSelectors(AbstractResourceRepository.getLabelSelectors(ruleSession.getSpec().getRuleSetSelector()));
        if (StringUtils.isNotEmpty(ruleSession.getMetadata().getNamespace())) {
            ruleSets = resourceRepository.queryNamespaceResources("iac.chthonios.org/v1", "RuleSet", ruleSession.getMetadata().getNamespace(), selectors);
        } else {
            ruleSets = resourceRepository.queryKindredResources("RuleSet", selectors);
        }

        List<RuleSet> ruleSetList = new ArrayList<>();
        for (Resource rs : ruleSets) {
            ruleSetList.add((RuleSet) rs);
        }
        ruleSetList.add(ruleSet);
        return ruleSetList;
    }

    private KieContainer kieSession(RuleSession ruleSession, RuleSet ruleSetIn) throws Exception {
        try {
            return kieContainer(loadRuleSets(ruleSession, ruleSetIn));
        } catch (Exception e) {
            ruleSession.getMetadata().getAnnotations().put(Resource.Annotations.STATE, Resource.Annotations.STATE_FAILED);
            ruleSession.getMetadata().getAnnotations().put(Resource.Annotations.STATE_FAILED_REASON, e.getMessage());
            throw new org.chthonios.core.lang.BadRequestException("Error loading rule session: " + e.getMessage());
        }
    }

    private static final String GLOBALS = """
                global org.chthonios.iac.service.ResourceService resourceService;
                global org.chthonios.iac.service.ResourceRegistry resourceRegistry;
                global org.chthonios.iac.service.ResourceRepository resourceRepository;
                global org.chthonios.iac.sdk.ResourceKnativeEvent knative;
                global org.springframework.context.ApplicationContext applicationContext;
                global org.springframework.core.env.Environment environment;
                global java.lang.String cloudEventSource;
                """;

    /** Globals are package-scoped in DRL. Compile each package with the same declarations. */
    public static KieContainer kieContainer(List<RuleSet> rules) throws Exception {
        KieServices kieServices = KieServices.Factory.get();
        KieFileSystem kieFileSystem = kieServices.newKieFileSystem();
        var packages = new HashSet<String>();
        for (RuleSet ruleSet : rules) {
            if (ruleSet.getSpec() == null) continue;
            String drl = RuleSet.marshallToDrl(ruleSet);
            var parsed = new DrlParser().parse(false, drl);
            String pkg = parsed == null || parsed.getName() == null ? "" : parsed.getName();
            if (packages.add(pkg)) {
                String header = pkg.isEmpty() ? "" : "package " + pkg + ";\n";
                kieFileSystem.write("src/main/resources/globals-" + packages.size() + ".drl", header + GLOBALS);
            }
            var metadata = ruleSet.getMetadata();
            kieFileSystem.write("src/main/resources/%s/%s.drl".formatted(metadata.getNamespace(), metadata.getName()), drl);
        }
        KieBuilder kieBuilder = kieServices.newKieBuilder(kieFileSystem);
        kieBuilder.buildAll(ExecutableModelProject.class);
        KieModule kieModule = kieBuilder.getKieModule();

        return kieServices.newKieContainer(kieModule.getReleaseId());
    }

    /** The factory constructs nested controllers directly, outside Spring's field injection. */
    public static void bindGlobals(KieSession session, ApplicationContext app, Environment environment,
                                   ResourceService service, ResourceRepository repository) {
        for (var pkg : session.getKieBase().getKiePackages()) {
            for (var global : pkg.getGlobalVariables()) {
                String name = global.getName();
                switch (name) {
                    case "applicationContext" -> session.setGlobal(name, app);
                    case "environment" -> session.setGlobal(name, environment);
                    case "resourceService" -> session.setGlobal(name, service);
                    case "resourceRepository" -> session.setGlobal(name, repository);
                    case "resourceRegistry" -> session.setGlobal(name, app.getBean(name));
                    case ResourceKnativeEvent.BEAN_NAME ->
                            session.setGlobal(name, app.getBean(name, ResourceKnativeEvent.class));
                    case "cloudEventSource" ->
                            session.setGlobal(name, environment.resolvePlaceholders(IAC_KNATIVE_PRODUCER_SOURCE));
                }
            }
        }
    }
}
