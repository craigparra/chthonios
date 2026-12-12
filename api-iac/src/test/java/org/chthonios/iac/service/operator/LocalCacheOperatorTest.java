package org.chthonios.iac.service.operator;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.ResourceLocalCache;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.chthonios.core.bus.Headers.IAC_EVENT_API_VERSION;
import static org.chthonios.core.bus.Headers.IAC_EVENT_KIND;
import static org.chthonios.core.bus.Headers.IAC_EVENT_VERB;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Which events reach the cache of an instance that didn't make the change.
 */
class LocalCacheOperatorTest {

    private final List<String> changes = new ArrayList<>();
    private final ResourceLocalCache cache = new ResourceLocalCache(null) {
        @Override
        public void onChange(Resource resource, String verb) {
            changes.add(resource.getApiVersion() + "/" + resource.getKind() + " " + verb);
        }
    };
    private final List<LocalCacheOperator> operators = List.of(
            new AliasesOperator(cache), new ApiGroupOperator(cache), new CryptographOperator(cache),
            new CustomResourceDefinitionOperator(cache), new NamespaceOperator(cache), new ResourceIndexPolicyOperator(cache),
            new ResourceLogPolicyOperator(cache), new ResourceLogPolicyBindingOperator(cache), new ResourceSchemaOperator(cache),
            new RoleOperator(cache), new RoleBindingOperator(cache));

    @ParameterizedTest
    @CsvSource({
            "iac.chthonios.org/v1, Aliases", "iac.chthonios.org/v1, ApiGroup", "iac.chthonios.org/v1, Cryptograph",
            "iac.chthonios.org/v1, CustomResourceDefinition", "iac.chthonios.org/v1, Namespace",
            "iac.chthonios.org/v1, ResourceIndexPolicy", "iac.chthonios.org/v1, ResourceLogPolicy",
            "iac.chthonios.org/v1, ResourceLogPolicyBinding", "iac.chthonios.org/v1, ResourceSchema",
            "rbac.chthonios.org/v1, Role", "rbac.chthonios.org/v1, RoleBinding"})
    void everyChangeToACachedKindReachesTheCacheOnce(String apiVersion, String kind) throws Exception {
        try (var camel = new DefaultCamelContext()) {
            for (var verb : List.of("create", "update", "patch", "delete", "execute")) {
                for (var operator : operators) {
                    var exchange = new DefaultExchange(camel);
                    exchange.getIn().setHeader(IAC_EVENT_API_VERSION, apiVersion);
                    exchange.getIn().setHeader(IAC_EVENT_KIND, kind);
                    exchange.getIn().setHeader(IAC_EVENT_VERB, verb);
                    exchange.getIn().setBody(new Resource(apiVersion, kind, new ResourceMetadata("name", "")));
                    if (Boolean.TRUE.equals(ReflectionTestUtils.invokeMethod(operator, "filter", exchange))) operator.process(exchange);
                }
            }
        }
        var key = apiVersion + "/" + kind;
        assertEquals(List.of(key + " create", key + " update", key + " patch", key + " delete"), changes);
    }
}
