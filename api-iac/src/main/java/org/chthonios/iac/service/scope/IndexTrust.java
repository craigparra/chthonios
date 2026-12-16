package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.iac.model.core.*;
import org.apache.commons.codec.digest.DigestUtils;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@ConfigurationProperties("chthonios.service.iac.scope")
public final class IndexTrust {
    // Bump on changes to the transformer implementation or evaluator semantics.
    static final String VERSION = "ResourceOutputTransformerRoutes/1";
    public record Approval(String lang, String expression, String version) {}
    private Set<Approval> approvedProducers = Set.of();
    private String fingerprint = computeFingerprint();

    String fingerprint() { return fingerprint; }

    private String computeFingerprint() {
        var mapper = new ObjectMapper();
        var approvals = approvedProducers.stream().map(mapper::writeValueAsString).sorted().toList();
        return DigestUtils.sha256Hex(mapper.writeValueAsString(List.of(VERSION, approvals)));
    }

    public void setApprovedProducers(Set<Approval> approvals) {
        approvedProducers = Set.copyOf(approvals);
        fingerprint = computeFingerprint();
    }

    public void requireApproved(ResourceIndexPolicy policy) {
        approvedItems(policy);
    }

    /** Freeze mutable cache DTOs before checking the complete evaluation plan. */
    public List<ResourceIndexPolicySpecItem> approvedItems(ResourceIndexPolicy policy) {
        var snapshot = new ArrayList<ResourceIndexPolicySpecItem>();
        for (var item : policy.getSpec().getItems()) {
            var expression = item.getExpression();
            if (expression == null) continue;
            var frozen = new ExpressionSpec(expression.getLang(), expression.getExpression());
            ScopeTypes.require(approvedProducers.contains(
                    new Approval(frozen.getLang(), frozen.getExpression(), VERSION)),
                    "Unapproved ResourceIndexPolicy producer");
            snapshot.add(new ResourceIndexPolicySpecItem(item.getName(), item.getColumn(), frozen));
        }
        return List.copyOf(snapshot);
    }

    public static boolean protectedOperation() {
        return TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.getSynchronizations().stream().anyMatch(ScopeOperation.class::isInstance);
    }
}
