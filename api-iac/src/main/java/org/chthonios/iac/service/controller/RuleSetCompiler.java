package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.core.RuleSession;
import org.chthonios.iac.model.core.RuleSet;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.repository.AbstractResourceRepository;
import org.apache.commons.lang3.StringUtils;
import org.drools.model.codegen.ExecutableModelProject;
import org.kie.api.KieServices;
import org.kie.api.builder.KieBuilder;
import org.kie.api.builder.KieFileSystem;
import org.kie.api.builder.KieModule;
import org.kie.api.conf.EventProcessingOption;
import org.kie.api.runtime.KieContainer;
import org.kie.internal.io.ResourceFactory;
import org.springframework.util.ObjectUtils;

import java.util.ArrayList;
import java.util.List;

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

    private ResourceRepository resourceRepository;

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
            KieServices kieServices = KieServices.Factory.get();
            // STREAM MODE
            var config = KieServices.Factory.get().newKieBaseConfiguration();
            config.setOption(EventProcessingOption.STREAM);

            KieFileSystem kieFileSystem = kieServices.newKieFileSystem();
            var rs = ResourceFactory.newByteArrayResource("""
                    global org.chthonios.iac.service.ResourceService resourceService;
                    global org.chthonios.iac.service.ResourceRegistry resourceRegistry;
                    global org.chthonios.iac.service.ResourceRepository resourceRepository;
                    global org.chthonios.iac.sdk.ResourceKnativeEvent knative;
                    global org.springframework.context.ApplicationContext applicationContext;
                    global java.lang.String cloudEventSource;
                    """.getBytes());
            rs.setSourcePath("globals.drl");
            rs.setTargetPath(rs.getSourcePath());
            kieFileSystem.write(rs);

            for (RuleSet ruleSet : loadRuleSets(ruleSession, ruleSetIn)) {
                if (ruleSet.getSpec() != null) {
                    rs = ResourceFactory.newByteArrayResource(RuleSet.marshallToDrl(ruleSet).getBytes());
                    rs.setSourcePath(String.format("%s/%s.drl", ruleSet.getMetadata().getNamespace(), ruleSet.getMetadata().getName()));
                    rs.setTargetPath(rs.getSourcePath());
                    kieFileSystem.write(rs);
                }
            }
            KieBuilder kieBuilder = kieServices.newKieBuilder(kieFileSystem);
            kieBuilder.buildAll(ExecutableModelProject.class);  // kieBuilder.buildAll();  // deprecated non-executable model? require drools-mvel dependency
            KieModule kieModule = kieBuilder.getKieModule();

            return kieServices.newKieContainer(kieModule.getReleaseId());
        } catch (Exception e) {
            ruleSession.getMetadata().getAnnotations().put(Resource.Annotations.STATE, Resource.Annotations.STATE_FAILED);
            ruleSession.getMetadata().getAnnotations().put(Resource.Annotations.STATE_FAILED_REASON, e.getMessage());
            throw new org.chthonios.core.lang.BadRequestException("Error loading rule session: " + e.getMessage());
        }
    }
}
