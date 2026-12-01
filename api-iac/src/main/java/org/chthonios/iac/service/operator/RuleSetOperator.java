package org.chthonios.iac.service.operator;

import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.apache.camel.Exchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_RULE_SET_ID;

@Component
/**
 * Event watcher operator that triggers rule session execution when RuleSet resources change.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class RuleSetOperator extends AbstractResourceEventWatcher {

    private final RuleSessionExecutionOperator ruleSessionExecutionOperator;

    @Value(IAC_OPERATOR_RULE_SET_ID)
    private String watcherId;

    public RuleSetOperator(RuleSessionExecutionOperator ruleSessionExecutionOperator) {
        this.ruleSessionExecutionOperator = ruleSessionExecutionOperator;
    }

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "RuleSet";
    }

    @Override
    protected boolean filterVerb(String verb){
        return switch (verb) {
            case "create", "update", "delete" -> true; // allow event;
            default -> false;
        };
    }

    @Override
    public void process(Exchange exchange) throws Exception {
        ruleSessionExecutionOperator.loadRuleSessions();
    }
}
