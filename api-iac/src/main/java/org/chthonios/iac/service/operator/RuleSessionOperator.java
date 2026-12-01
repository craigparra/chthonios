package org.chthonios.iac.service.operator;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;

import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_RULE_SESSION_ID;


@Component
/**
 * Event watcher operator that executes rule sessions when RuleSession resources are invoked.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class RuleSessionOperator extends AbstractResourceEventWatcher {

    private final Logger logger = LoggerFactory.getLogger(RuleSessionOperator.class);

    private final RuleSessionExecutionOperator ruleSessionExecutionOperator;
    public RuleSessionOperator(RuleSessionExecutionOperator ruleSessionExecutionOperator) {
        this.ruleSessionExecutionOperator = ruleSessionExecutionOperator;
    }

    @Value(IAC_OPERATOR_RULE_SESSION_ID)
    protected String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "RuleSession";
    }

    @Override
    protected boolean filterVerb(String verb){
        return switch (verb) {
            case "create", "update", "delete" -> true; // allow event;
            default -> false;
        };
    }

    @Override
    public Resource createResource(Resource resource) throws Exception {
        ruleSessionExecutionOperator.loadRuleSession(resource);
        return resource;
    }

    @Override
    public Resource updateResource(Resource resource) throws Exception {
        ruleSessionExecutionOperator.loadRuleSession(resource);
        return resource;
    }

    @Override
    public Resource deleteResource(Resource resource) throws Exception {
        ruleSessionExecutionOperator.unloadRuleSession(resource);
        return resource;
    }

}
