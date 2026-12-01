package org.chthonios.iac.service.operator;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.bus.watcher.AbstractLeaderElectedResourceEventWatcher;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.repository.AbstractResourceRepository;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.core.RuleSession;
import org.chthonios.iac.model.core.RuleSet;
import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.drools.model.codegen.ExecutableModelProject;
import org.kie.api.KieServices;
import org.kie.api.builder.KieBuilder;
import org.kie.api.builder.KieFileSystem;
import org.kie.api.builder.KieModule;
import org.kie.api.conf.EventProcessingOption;
import org.kie.api.runtime.KieSession;
import org.kie.internal.io.ResourceFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.IAC_RESOURCE_SERVICE;
import static org.chthonios.core.conf.Properties.*;

@Component
/**
 * Leader-elected event watcher that executes Drools rule sessions triggered by resource events.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class RuleSessionExecutionOperator extends AbstractLeaderElectedResourceEventWatcher implements ApplicationContextAware {

    private final Logger logger = LoggerFactory.getLogger(RuleSessionExecutionOperator.class);

    private final ResourceRepository resourceRepository;
    private final ResourceService resourceService;

    private final Map<String, KieSession> kieSessionMap = new HashMap<>();
    private final Map<String, RuleSession> ruleSessionMap = new HashMap<>();

    private Environment environment;
    private ApplicationContext applicationContext;

    public RuleSessionExecutionOperator(ResourceRepository resourceRepository, @Qualifier(IAC_RESOURCE_SERVICE) ResourceService resourceService, Environment environment) {
        this.resourceRepository = resourceRepository;
        this.resourceService = resourceService;
        this.environment = environment;
    }

    @Value(IAC_OPERATOR_RULE_SESSION_EXECUTION_ID)
    protected String watcherId;
    @Value(IAC_KNATIVE_PRODUCER_SOURCE)
    protected String cloudEventSource;

    public String getWatcherId() {
        return watcherId;
    }

    @Override
    public String getWatcherMasterGroup() {
        return "iac/v1/ruleSessionExecutionOperator";
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "RuleSession";
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }

    @Override
    protected boolean filter(Exchange exchange) throws Exception {
        String resourceEventKind = String.format(
                "%s/%s",
                exchange.getIn().getHeader(IAC_EVENT_API_VERSION, String.class),
                exchange.getIn().getHeader(IAC_EVENT_KIND, String.class)
        );
        String resourceEventVerb = exchange.getIn().getHeader(IAC_EVENT_VERB, String.class);
        for (String rsKey : ruleSessionMap.keySet()) {
            RuleSession ruleSession = ruleSessionMap.get(rsKey);
            if (ruleSession.getSpec().getKinds() == null) {
                return true;
            }
            for (String kind : ruleSession.getSpec().getKinds().keySet().stream().filter(key -> key.equalsIgnoreCase(resourceEventKind)).toList()) {
                var verbs = ruleSession.getSpec().getKinds().get(kind);
                if (verbs == null) {
                    return true;
                } else if (verbs.stream().anyMatch(verb -> verb.equalsIgnoreCase(resourceEventVerb))) {
                    return true;
                }
            }
        }
        return false; // drop event;
    }

    @Override
    public void process(Exchange exchange) throws Exception {
        Resource resource = exchange.getIn().getBody(Resource.class);
        String verb =  exchange.getIn().getHeader(IAC_EVENT_VERB, String.class);

        for (String rsKey : ruleSessionMap.keySet()) {
            RuleSession ruleSession = ruleSessionMap.get(rsKey);
            var kieSession = kieSessionMap.get(String.format("%s/%s", ruleSession.getMetadata().getNamespace(), ruleSession.getMetadata().getName()));
            if (ruleSession.getSpec().getKinds() == null) {
                kieSession.insert(resource);
                kieSession.insert(getResourceEventContext(exchange));
                logger.trace(String.format("Inserted Resource as Rule Fact:\n %s", getResourceEventContext(exchange).toString()));
            }
            for (String kind : ruleSession.getSpec().getKinds().keySet().stream().filter(key -> key.equalsIgnoreCase(String.format("%s/%s", resource.getApiVersion(), resource.getKind()))).toList()) {
                var verbs = ruleSession.getSpec().getKinds().get(kind);
                if (verbs == null) {
                    kieSession.insert(resource);
                    kieSession.insert(getResourceEventContext(exchange));
                } else if (verbs.stream().anyMatch(v -> v.equalsIgnoreCase(verb))) {
                    kieSession.insert(resource);
                    kieSession.insert(getResourceEventContext(exchange));
                }
                logger.trace(String.format("Inserted Resource as Rule Fact for kind %s:\n %s", kind, getResourceEventContext(exchange).toString()));
            }
        }
    }

    public void loadRuleSession(Resource resource) throws Exception {
        var ruleSession = (RuleSession) resource;
        kieSessionMap.put(String.format("%s/%s", ruleSession.getMetadata().getNamespace(), ruleSession.getMetadata().getName()), kieSession(ruleSession));
        ruleSessionMap.put(String.format("%s/%s", ruleSession.getMetadata().getNamespace(), ruleSession.getMetadata().getName()), ruleSession);
    }

    public void unloadRuleSession(Resource resource) {
        var ruleSession = (RuleSession) resource;
        ruleSessionMap.remove(String.format("%s/%s", ruleSession.getMetadata().getNamespace(), ruleSession.getMetadata().getName()));
        kieSessionMap.get(String.format("%s/%s", ruleSession.getMetadata().getNamespace(), ruleSession.getMetadata().getName())).halt();
        kieSessionMap.get(String.format("%s/%s", ruleSession.getMetadata().getNamespace(), ruleSession.getMetadata().getName())).dispose();
        kieSessionMap.remove(String.format("%s/%s", ruleSession.getMetadata().getNamespace(), ruleSession.getMetadata().getName()));
    }

    @EventListener
    public void onApplicationEvent(ContextRefreshedEvent event) throws Exception {
        loadRuleSessions();
    }

    public void loadRuleSessions() throws Exception {
        var ruleSessions = resourceRepository.queryKindredResources(RuleSession.class);
        for (var ruleSession : ruleSessions) {
            try {
                loadRuleSession(ruleSession);
            } catch (Exception e) {
                logger.error("Error loading ruleSession: {}.{}: {}", ruleSession.getMetadata().getName(), ruleSession.getMetadata().getNamespace(), e.getMessage());
            }
        }
    }

    private List<RuleSet> loadRuleSets(RuleSession ruleSession) throws Exception {
        List<Resource> ruleSets;
        ResourceSelectors selectors = new ResourceSelectors();
        selectors.setLabelSelectors(AbstractResourceRepository.getLabelSelectors(ruleSession.getSpec().getRuleSetSelector()));
        if (StringUtils.isNotEmpty(ruleSession.getMetadata().getNamespace())) {
            ruleSets = resourceRepository.queryNamespaceResources("iac.chthonios.org/v1", "RuleSet", ruleSession.getMetadata().getNamespace(), selectors);
        } else {
            ruleSets = resourceRepository.queryKindredResources("RuleSet", selectors);
        }

        List<RuleSet> ruleSetList = new ArrayList<>();
        for (Resource ruleSet : ruleSets) {
            ruleSetList.add((RuleSet) ruleSet);
        }
        return ruleSetList;
    }

    public KieSession kieSession(RuleSession ruleSession) throws Exception {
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
                    global org.springframework.core.env.Environment environment;
                    global java.lang.String cloudEventSource;
                    """.getBytes());
            rs.setSourcePath("globals.drl");
            rs.setTargetPath(rs.getSourcePath());
            kieFileSystem.write(rs);

            for (RuleSet ruleSet : loadRuleSets(ruleSession)) {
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

            var kieContainer = kieServices.newKieContainer(kieModule.getReleaseId());
            var kieSession = kieContainer.newKieSession();

            kieSession.setGlobal("applicationContext", applicationContext);
            kieSession.setGlobal("environment", environment);
            kieSession.setGlobal("resourceService", resourceService);
            kieSession.setGlobal("resourceRepository", resourceRepository);
            kieSession.setGlobal("cloudEventSource", cloudEventSource);
            kieSession.setGlobal("resourceRegistry", applicationContext.getBean("resourceRegistry"));

            new Thread(() -> {
                var halted = false;
               while (!halted) {
                   try {
                        kieSession.fireUntilHalt();
                        halted = true;
                   } catch (Exception e) {
                       logger.error("Exception caught while asserting fact for rule session, stacktrace is:\n{}", ExceptionUtils.getStackTrace(e));
                   }
               }
            }).start();

            return kieSession;
        } catch (Exception e) {
            ruleSession.getMetadata().getAnnotations().put(Resource.Annotations.STATE, Resource.Annotations.STATE_FAILED);
            ruleSession.getMetadata().getAnnotations().put(Resource.Annotations.STATE_FAILED_REASON, e.getMessage());
            throw new BadRequestException("Error loading rule session: " + e.getMessage());
        }
    }
}
