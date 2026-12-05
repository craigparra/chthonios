package org.chthonios.iac.service.operator;

import org.chthonios.core.lang.DurationUtils;
import org.chthonios.iac.bus.watcher.AbstractLeaderElectedResourceEventWatcher;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.chthonios.iac.model.core.ResourceEventContext;
import org.chthonios.iac.model.core.ResourceLogPolicy;
import org.chthonios.iac.model.core.ResourceLogPolicyBinding;
import org.chthonios.iac.model.core.ResourceRef;
import org.chthonios.iac.model.core.ResourceRuleScope;
import org.apache.camel.Exchange;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.IAC_OPERATOR_RESOURCE_LOG_ID;
import static org.chthonios.core.conf.Properties.IAC_OPERATOR_RESOURCE_LOG_PURGE_CRONTAB;
import static java.lang.String.format;

@Component
/**
 * Leader-elected event watcher that evaluates resource log policies and stores revision history.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class ResourceLogOperator extends AbstractLeaderElectedResourceEventWatcher {

    @Value(IAC_OPERATOR_RESOURCE_LOG_PURGE_CRONTAB) private String purgeCrontab;
    private final ResourceLocalCache resourceLocalCache;
    private final DatabaseResourceRepository resourceRepository;
    private final ResourceRegistry resourceRegistry;

    public ResourceLogOperator( ResourceLocalCache resourceLocalCache, DatabaseResourceRepository resourceRepository,ResourceRegistry resourceRegistry) {
        this.resourceLocalCache = resourceLocalCache;
        this.resourceRepository = resourceRepository;
        this.resourceRegistry = resourceRegistry;
    }

    @Value(IAC_OPERATOR_RESOURCE_LOG_ID)
    private String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    @Override
    public String getWatcherMasterGroup() {
        return "iac/v1/resourceLogOperator/events";
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "*";
    }

    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from(getEventsTopicUri())
                .id(getWatcherId().concat(" Topic"))
                .description("Chthonios IAC Service - Events Topic - " + getWatcherId())
                .process(exchange -> Thread.sleep(1)) // force wait between log messages, to avoid pk violation
                .to(getEventQueueUri());

        from(getEventQueueUri())
                .id(getWatcherId().concat(" Queue"))
                .description("Chthonios IAC Service - Event Queue - " + getWatcherId())
                .filter().method(getClass(), "filter")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .process(AUTHENTICATION_DETAILS_PROCESSOR)
                .process("ResourceEventUnmarshaller")
                .process(this)
                .end();

        from(masterUri("iac/v1/resourceLogOperator/purgeSchedule", "quartz:ResourceLogOperator?cron="+this.purgeCrontab))
                .id("IAC - Resource Log Operator - Purge Schedule")
                .description("Resource Log Operator - Purge Schedule")
                .process( exchange -> {
                    this.purgeLogs();
                });
    }

    @Override
    protected boolean filter(Exchange exchange) throws Exception {
        return filterLogResource(
                exchange.getIn().getHeader(IAC_EVENT_API_VERSION, String.class),
                exchange.getIn().getHeader(IAC_EVENT_KIND, String.class),
                exchange.getIn().getHeader(IAC_EVENT_NAMESPACE, String.class),
                exchange.getIn().getHeader(IAC_EVENT_NAME, String.class),
                exchange.getIn().getHeader(IAC_EVENT_VERB, String.class)
        );
    }

    public void process(Exchange exchange) throws Exception {
        resourceRepository.logResource(getResourceEventContext(exchange));
        purgeLog(getResourceEventContext(exchange));
    }


    /**
     * Determines whether a resource event should be logged based on matching log policy bindings.
     *
     * <p>Policies are bucketed by scope: resource-scoped policies (those whose rule has
     * {@code scope == Resource} and whose resourceNames list matches the event name) take
     * precedence over kind-scoped policies (scope is {@code Kind} or {@code null}).
     * If any resource-scoped policies matched, only those are considered; otherwise
     * kind-scoped policies are used.
     *
     * <p>Within the winning scope, the filter is <b>intentionally permissive</b> — it takes the
     * maximum count and maximum duration across all matching policies. We would rather capture
     * an event that might later be purged than lose an event that should have been kept. The
     * purge path is restrictive (lesser retention wins because each policy purges independently).
     *
     * @return {@code true} if the event should be logged, {@code false} if it should be dropped
     */
    private boolean filterLogResource(String apiVersion, String kind, String namespace, String name, String verb ) throws Exception {

        var apiGroup = apiVersion.substring(0, apiVersion.lastIndexOf("/"));

        var resourceLogPolicyBindings = resourceLocalCache.getResourceLogPolicyBindingsForKind(apiVersion, kind);

        List<ResourceLogPolicy> resourceScopedPolicies = new ArrayList<>();
        List<ResourceLogPolicy> kindScopedPolicies = new ArrayList<>();

        if (ObjectUtils.isNotEmpty(resourceLogPolicyBindings) && resourceLogPolicyBindings.stream().anyMatch(
                rb -> rb.getMetadata().getNamespace().equals(namespace) ||
                        StringUtils.isEmpty(rb.getMetadata().getNamespace() ) ||
                        "default".equals(rb.getMetadata().getNamespace() ))) {

            for (var resourceLogPolicyBinding : resourceLogPolicyBindings) {
                var policyRef = resourceLogPolicyBinding.getSpec().getPolicyRef();

                if ( StringUtils.isEmpty(namespace) ||
                        StringUtils.isEmpty(resourceLogPolicyBinding.getMetadata().getNamespace()) ||
                        "default".equals(namespace) ||
                        "default".equalsIgnoreCase(resourceLogPolicyBinding.getMetadata().getNamespace()) ||
                        namespace.equalsIgnoreCase(resourceLogPolicyBinding.getMetadata().getNamespace())) {

                    ResourceLogPolicy resourceLogPolicy = getResourceLogPolicy(resourceLogPolicyBinding, policyRef);

                    if (resourceLogPolicy != null) {
                        for (var rule : resourceLogPolicyBinding.getSpec().getRules()) {
                            for (var ruleResource : rule.getResources()) {
                                for (var ruleApiGroup : rule.getApiGroups()) {
                                    for (var ruleVerb : rule.getVerbs()) {

                                        if ("*".equals(ruleApiGroup) || apiGroup.equalsIgnoreCase(ruleApiGroup)) {
                                            if ("*".equals(ruleResource) || kind.equalsIgnoreCase(resourceRegistry.getCanonicalKind(ruleResource))) {
                                                if ("*".equals(ruleVerb) || Objects.equals(ruleVerb, verb)) {
                                                    if (rule.getScope() == ResourceRuleScope.Resource) {
                                                        // Resource-scoped: retention applies per individual resource.
                                                        // If resourceNames specified, only matches named resources;
                                                        // if empty/wildcard, applies to ALL resources of this kind.
                                                        if (ObjectUtils.isEmpty(rule.getResourceNames()) ||
                                                                rule.getResourceNames().stream().anyMatch("*"::equalsIgnoreCase) ||
                                                                rule.getResourceNames().stream().anyMatch(name::equalsIgnoreCase)) {
                                                            resourceScopedPolicies.add(resourceLogPolicy);
                                                        }
                                                    } else {
                                                        // scope is Kind or null (backward compat): retention applies across the kind.
                                                        if (ObjectUtils.isEmpty(rule.getResourceNames()) || rule.getResourceNames().stream().anyMatch("*"::equalsIgnoreCase) || rule.getResourceNames().stream().anyMatch(name::equalsIgnoreCase)) {
                                                            kindScopedPolicies.add(resourceLogPolicy);
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            var winningPolicies = ObjectUtils.isNotEmpty(resourceScopedPolicies)
                    ? resourceScopedPolicies
                    : kindScopedPolicies;

            if (ObjectUtils.isNotEmpty(winningPolicies)) {
                var count = -1L;
                var duration = -1L;

                for (ResourceLogPolicy policy : winningPolicies) {
                    if (policy.getSpec() != null && policy.getSpec().getCount() != null && policy.getSpec().getCount() != -1L && policy.getSpec().getCount() > count) {
                        count = policy.getSpec().getCount();
                    }
                    if (policy.getSpec() != null && StringUtils.isNotEmpty(policy.getSpec().getDuration())) {
                        try {
                            var d = DurationUtils.toMillis(policy.getSpec().getDuration());
                            if (d > duration) {
                                duration = d;
                            }
                        } catch (Exception e) {
                            // ignore
                        }
                    }
                }

                if (count == 0 || duration == 0) {
                    return false;
                }

                if (count > 0 || duration > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    public void purgeLog (String apigroup, String kind, String namespace, String name, ResourceLogPolicy policy) throws Exception {
        var count = -1L;
        var duration = -1L;

        if (policy.getSpec() != null && policy.getSpec().getCount() != null && policy.getSpec().getCount() > count) {
            count = policy.getSpec().getCount();
        }
        if (policy.getSpec() != null && StringUtils.isNotEmpty(policy.getSpec().getDuration())) {
            try {
                var d = DurationUtils.toMillis(policy.getSpec().getDuration());
                if (d > duration) {
                    duration = d;
                }
            } catch (Exception e) {
                // ignore
            }
        }
        resourceRepository.purgeResourceEvents(apigroup, kind, namespace, name, count, duration);
    }

    /**
     * Immediate purge triggered after a single resource event is logged.
     *
     * <p>Collects matching policies into resource-scoped and kind-scoped buckets, picks the
     * winning scope (resource-scoped if any matched, else kind-scoped), then purges once per
     * winning policy. Each policy purges independently, so the stricter retention wins because
     * the more aggressive delete removes a superset of rows.
     */
    public void purgeLog (ResourceEventContext ctx) throws Exception {

        var apiVersion = ctx.resource.apiVersion;
        var kind = ctx.resource.kind;
        var name = ctx.resource.getMetadata().getName();
        var verb = ctx.verb;

        var apiGroup = apiVersion.substring(0, apiVersion.lastIndexOf("/"));

        var apiGroupParam = "*".equals(apiGroup) ? "%" : apiGroup + "%";
        var kindParam = "*".equals(kind) ? "%" : kind;
        var nameParam = "*".equals(name) ? "%" : name;

        List<PurgeCandidate> resourceScopedPolicies = new ArrayList<>();
        List<PurgeCandidate> kindScopedPolicies = new ArrayList<>();

        var resourceLogPolicyBindings = resourceLocalCache.getResourceLogPolicyBindings();
        for (var resourceLogPolicyBinding : resourceLogPolicyBindings) {
            var policyRef = resourceLogPolicyBinding.getSpec().getPolicyRef();
            var nsParam = (ObjectUtils.isEmpty(resourceLogPolicyBinding.getMetadata().getNamespace()) || "default".equals(resourceLogPolicyBinding.getMetadata().getNamespace())) ? "%" : resourceLogPolicyBinding.getMetadata().getNamespace();

            for (var rule : resourceLogPolicyBinding.getSpec().getRules()) {
                for (var ruleResource : rule.getResources()) {
                    for (var ruleApiGroup : rule.getApiGroups()) {
                        for (var ruleVerb : rule.getVerbs()) {
                            if ("*".equals(ruleApiGroup) || apiGroup.equalsIgnoreCase(ruleApiGroup)) {
                                if ("*".equals(ruleResource) || kind.equalsIgnoreCase(resourceRegistry.getCanonicalKind(ruleResource))) {
                                    if ("*".equals(ruleVerb) || Objects.equals(ruleVerb, verb)) {
                                        ResourceLogPolicy policy = getResourceLogPolicy(resourceLogPolicyBinding, policyRef);
                                        if (policy == null) continue;

                                        if (rule.getScope() == ResourceRuleScope.Resource) {
                                            // Resource-scoped: per-resource retention.
                                            // Empty/wildcard resourceNames means all resources.
                                            if (ObjectUtils.isEmpty(rule.getResourceNames()) ||
                                                    rule.getResourceNames().stream().anyMatch("*"::equalsIgnoreCase) ||
                                                    rule.getResourceNames().stream().anyMatch(name::equalsIgnoreCase)) {
                                                resourceScopedPolicies.add(new PurgeCandidate(apiGroupParam, kindParam, nsParam, nameParam, policy));
                                            }
                                        } else {
                                            // Kind-scoped or null: aggregate retention across the kind.
                                            if (ObjectUtils.isEmpty(rule.getResourceNames()) || rule.getResourceNames().stream().anyMatch("*"::equalsIgnoreCase) || rule.getResourceNames().stream().anyMatch(name::equalsIgnoreCase)) {
                                                kindScopedPolicies.add(new PurgeCandidate(apiGroupParam, kindParam, nsParam, nameParam, policy));
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        var winningPolicies = ObjectUtils.isNotEmpty(resourceScopedPolicies)
                ? resourceScopedPolicies
                : kindScopedPolicies;

        for (var candidate : winningPolicies) {
            purgeLog(candidate.apiGroup, candidate.kind, candidate.namespace, candidate.name, candidate.policy);
        }
    }

    /**
     * Scheduled purge that applies all log policy bindings using a two-pass algorithm
     * to respect scope precedence.
     *
     * <p><b>Pass 1 (resource-scoped):</b> Iterates all bindings, processing only rules where
     * {@code rule.getScope() == ResourceRuleScope.Resource}. For each named resource in those
     * rules, calls {@link #purgeLog(String, String, String, String, ResourceLogPolicy)}. Tracks
     * purged {@code (apiGroup, kind, namespace, name)} combinations in an exclusion set so that
     * Pass 2 does not re-purge them with a potentially different retention policy.
     *
     * <p><b>Pass 2 (kind-scoped):</b> Iterates all bindings, processing rules where scope is
     * {@code Kind} or {@code null}. For each rule, consults the exclusion set. If the rule has
     * specific resourceNames, iterates them but skips any name already purged in Pass 1. If the
     * rule has no resourceNames (wildcard), calls
     * {@link DatabaseResourceRepository#getDistinctLoggedResourceNames} with the exclusion list
     * to discover uncovered resource names in the database, then purges each individually.
     *
     * <p>This two-pass design ensures that resource-scoped policies always take precedence:
     * a resource with its own specific policy will never be purged under a broader kind-scoped
     * policy that may have a different retention setting.
     */
    public void purgeLogs () throws Exception {

        // exclusionSet: key = "apiGroup|kind|namespace", value = set of resource names already purged by resource-scoped rules
        var exclusionSet = new HashMap<String, Set<String>>();

        var resourceLogPolicyBindings = resourceLocalCache.getResourceLogPolicyBindings();

        // --- Pass 1: resource-scoped rules ---
        for (var resourceLogPolicyBinding : resourceLogPolicyBindings) {
            var policyRef = resourceLogPolicyBinding.getSpec().getPolicyRef();
            var policy = getResourceLogPolicy(resourceLogPolicyBinding, policyRef);
            if (policy == null) continue;

            for (var rule : resourceLogPolicyBinding.getSpec().getRules()) {
                if (rule.getScope() != ResourceRuleScope.Resource) continue;

                for (var kind : rule.getResources()) {
                    for (var apiGroup : rule.getApiGroups()) {
                        var apiGroupParam = "*".equals(apiGroup) ? "%" : apiGroup + "%";
                        var kindParam = "*".equals(kind) ? "%" : kind;
                        var nsParam = (ObjectUtils.isEmpty(resourceLogPolicyBinding.getMetadata().getNamespace()) || "default".equals(resourceLogPolicyBinding.getMetadata().getNamespace())) ? "%" : resourceLogPolicyBinding.getMetadata().getNamespace();
                        var exclusionKey = apiGroupParam + "|" + kindParam + "|" + nsParam;

                        if (ObjectUtils.isNotEmpty(rule.getResourceNames())) {
                            // Resource-scoped with specific names — purge each named resource individually
                            for (var name : rule.getResourceNames()) {
                                var nameParam = "*".equals(name) ? "%" : name;
                                purgeLog(apiGroupParam, kindParam, nsParam, nameParam, policy);
                                exclusionSet.computeIfAbsent(exclusionKey, k -> new HashSet<>()).add(name.toLowerCase());
                            }
                        } else {
                            // Resource-scoped without specific names — apply retention per-resource
                            // to ALL resources of this kind. Query DB for all distinct names, then
                            // purge each individually so count/duration applies per-resource, not per-kind.
                            var allNames = resourceRepository.getDistinctLoggedResourceNames(
                                    apiGroupParam, kindParam, nsParam, new ArrayList<>());
                            for (var loggedName : allNames) {
                                purgeLog(apiGroupParam, kindParam, nsParam, loggedName, policy);
                                exclusionSet.computeIfAbsent(exclusionKey, k -> new HashSet<>()).add(loggedName.toLowerCase());
                            }
                        }
                    }
                }
            }
        }

        // --- Pass 2: kind-scoped rules (scope is Kind or null) ---
        for (var resourceLogPolicyBinding : resourceLogPolicyBindings) {
            var policyRef = resourceLogPolicyBinding.getSpec().getPolicyRef();
            var policy = getResourceLogPolicy(resourceLogPolicyBinding, policyRef);
            if (policy == null) continue;

            for (var rule : resourceLogPolicyBinding.getSpec().getRules()) {
                if (rule.getScope() == ResourceRuleScope.Resource) continue;

                for (var kind : rule.getResources()) {
                    for (var apiGroup : rule.getApiGroups()) {
                        var apiGroupParam = "*".equals(apiGroup) ? "%" : apiGroup + "%";
                        var kindParam = "*".equals(kind) ? "%" : kind;
                        var nsParam = (ObjectUtils.isEmpty(resourceLogPolicyBinding.getMetadata().getNamespace()) || "default".equals(resourceLogPolicyBinding.getMetadata().getNamespace())) ? "%" : resourceLogPolicyBinding.getMetadata().getNamespace();
                        var exclusionKey = apiGroupParam + "|" + kindParam + "|" + nsParam;
                        var excludedNames = exclusionSet.getOrDefault(exclusionKey, Set.of());

                        if (ObjectUtils.isNotEmpty(rule.getResourceNames())) {
                            for (var name : rule.getResourceNames()) {
                                if (excludedNames.contains(name.toLowerCase())) continue;
                                var nameParam = "*".equals(name) ? "%" : name;
                                purgeLog(apiGroupParam, kindParam, nsParam, nameParam, policy);
                            }
                        } else {
                            // Wildcard rule — discover logged resource names, excluding those already handled
                            var loggedNames = resourceRepository.getDistinctLoggedResourceNames(
                                    apiGroupParam, kindParam, nsParam, new ArrayList<>(excludedNames));
                            for (var loggedName : loggedNames) {
                                purgeLog(apiGroupParam, kindParam, nsParam, loggedName, policy);
                            }
                        }
                    }
                }
            }
        }
    }

    private record PurgeCandidate(String apiGroup, String kind, String namespace, String name, ResourceLogPolicy policy) {}

    private ResourceLogPolicy getResourceLogPolicy(ResourceLogPolicyBinding resourceLogPolicyBinding, ResourceRef policyRef) throws Exception {
        if (ObjectUtils.isNotEmpty(resourceLogPolicyBinding.getMetadata().getNamespace())) {
            return resourceLocalCache.getResourceLogPolicy(resourceLogPolicyBinding.getMetadata().getNamespace(), policyRef.getName());
        } else {
            return resourceLocalCache.getResourceLogPolicy(policyRef.getName());
        }
    }
}
