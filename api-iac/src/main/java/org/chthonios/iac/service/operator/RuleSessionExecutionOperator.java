package org.chthonios.iac.service.operator;

import jakarta.annotation.PreDestroy;
import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.bus.watcher.AbstractLeaderElectedResourceEventWatcher;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceEventContext;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.core.RuleSession;
import org.chthonios.iac.model.core.RuleSet;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.controller.RuleSetCompiler;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.chthonios.iac.service.repository.AbstractResourceRepository;
import org.kie.api.event.rule.*;
import org.kie.api.runtime.KieSession;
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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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
    private final Environment environment;
    private final Map<String, ActiveSession> sessions = new ConcurrentHashMap<>();

    private ApplicationContext applicationContext;

    public RuleSessionExecutionOperator(ResourceRepository resourceRepository, @Qualifier(IAC_RESOURCE_SERVICE) ResourceService resourceService, Environment environment) {
        this.resourceRepository = resourceRepository;
        this.resourceService = resourceService;
        this.environment = environment;
    }

    @Value(IAC_OPERATOR_RULE_SESSION_EXECUTION_ID)
    protected String watcherId;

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
        var message = exchange.getIn();
        String kind = message.getHeader(IAC_EVENT_API_VERSION) + "/" + message.getHeader(IAC_EVENT_KIND);
        String verb = message.getHeader(IAC_EVENT_VERB, String.class);
        return sessions.values().stream().anyMatch(session -> session.matches(kind, verb));
    }

    @Override
    public void process(Exchange exchange) throws Exception {
        // The watcher has already isolated the trusted local identity and correlation.
        var execution = ExplicitPublisher.captureNative(exchange);
        var resource = exchange.getIn().getBody(Resource.class);
        String kind = resource.getApiVersion() + "/" + resource.getKind();
        String verb = exchange.getIn().getHeader(IAC_EVENT_VERB, String.class);
        for (var session : sessions.values()) {
            if (session.matches(kind, verb)) session.insert(getResourceEventContext(exchange), execution);
        }
    }

    private static String key(Resource resource) {
        return resource.getMetadata().getNamespace() + "/" + resource.getMetadata().getName();
    }

    public void loadRuleSession(Resource resource) throws Exception {
        var old = sessions.put(key(resource), startSession((RuleSession) resource));
        if (old != null) old.close();
    }

    public void unloadRuleSession(Resource resource) {
        var old = sessions.remove(key(resource));
        if (old != null) old.close();
    }

    /** Closes every rule session. */
    @PreDestroy
    public void shutdown() {
        sessions.values().forEach(ActiveSession::close);
        sessions.clear();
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
        return startSession(ruleSession).kie;
    }

    private ActiveSession startSession(RuleSession ruleSession) throws Exception {
        KieSession kie = null;
        try {
            kie = RuleSetCompiler.kieContainer(loadRuleSets(ruleSession)).newKieSession();
            RuleSetCompiler.bindGlobals(kie, applicationContext, environment, resourceService, resourceRepository);
            var session = new ActiveSession(ruleSession, kie);
            Thread.ofPlatform().daemon().name("iac-rules-" + key(ruleSession)).start(session::fire);
            return session;
        } catch (Exception e) {
            if (kie != null) kie.dispose();
            ruleSession.getMetadata().getAnnotations().put(Resource.Annotations.STATE, Resource.Annotations.STATE_FAILED);
            ruleSession.getMetadata().getAnnotations().put(Resource.Annotations.STATE_FAILED_REASON, e.getMessage());
            throw new BadRequestException("Error loading rule session: " + e.getMessage());
        }
    }

    /** One firing thread per session. Authority follows the actual matched facts, never a mutable event ID. */
    private final class ActiveSession extends DefaultAgendaEventListener {
        private final RuleSession ruleSession;
        private final KieSession kie;
        private final Map<Object, ExplicitPublisher.Execution> origins = new IdentityHashMap<>();
        private ExplicitPublisher.Scope active;
        private volatile boolean closed;

        ActiveSession(RuleSession ruleSession, KieSession kie) {
            this.ruleSession = ruleSession;
            this.kie = kie;
            kie.addEventListener(this);
            kie.addEventListener(new DefaultRuleRuntimeEventListener() {
                @Override public void objectDeleted(ObjectDeletedEvent event) {
                    origins.remove(event.getOldObject());
                }
                @Override public void objectUpdated(ObjectUpdatedEvent event) {
                    if (event.getOldObject() != event.getObject()) origins.remove(event.getOldObject());
                }
            });
        }

        /** Returns whether this session listens for a verb on a kind, ignoring case. */
        boolean matches(String kind, String verb) {
            var kinds = ruleSession.getSpec().getKinds();
            return kinds == null || kinds.entrySet().stream().anyMatch(entry ->
                    entry.getKey().equalsIgnoreCase(kind) && (entry.getValue() == null ||
                            entry.getValue().stream().anyMatch(v -> v.equalsIgnoreCase(verb))));
        }

        /**
         * Inserts an event and its resource as facts, recording the execution that caused them. A resource with
         * several causes is left without one.
         */
        void insert(ResourceEventContext ctx, ExplicitPublisher.Execution execution) {
            // Atomic in active mode: a rule must not see a partially registered event.
            kie.submit(session -> {
                origins.merge(ctx.resource, execution, (old, next) -> ExplicitPublisher.unbound());
                origins.put(ctx, execution);
                session.insert(ctx.resource);
                session.insert(ctx);
            });
        }

        @Override public void beforeMatchFired(BeforeMatchFiredEvent event) {
            clearScope();
            ExplicitPublisher.Execution selected = null;
            for (Object fact : event.getMatch().getObjects()) {
                if (!(fact instanceof Resource || fact instanceof ResourceEventContext)) continue;
                // A deleted and reinserted fact must never inherit another fact's grant.
                var origin = origins.get(fact);
                if (origin == null || (selected != null && selected != origin)) {
                    selected = null;
                    break;
                }
                selected = origin;
            }
            active = (selected == null ? ExplicitPublisher.unbound() : selected).activate();
        }

        @Override public void afterMatchFired(AfterMatchFiredEvent event) {
            clearScope();
        }

        private void clearScope() {
            if (active != null) {
                active.close();
                active = null;
            }
        }

        /** Fires rules until the session closes, continuing after a rule fails. */
        void fire() {
            try (var outer = ExplicitPublisher.unbound().activate()) {
                while (!closed) {
                    try {
                        kie.fireUntilHalt();
                        return;
                    } catch (Exception e) {
                        logger.error("Rule session failed to fire ({})", e.getClass().getSimpleName());
                    } finally {
                        // Drools can omit afterMatchFired when a consequence throws.
                        clearScope();
                    }
                }
            }
        }

        /** Halts the session and releases it. */
        void close() {
            closed = true;
            kie.halt();
            kie.dispose();
        }
    }
}
