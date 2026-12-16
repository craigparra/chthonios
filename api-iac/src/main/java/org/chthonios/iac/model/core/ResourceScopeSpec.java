package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResourceScopeSpec(Selection select, Inputs union, Inputs intersection, Difference exclusion,
                                Join reference, Boolean selectAcrossNamespaces, List<Sensitivity> sensitivity) {
    public record Type(String apiVersion, String kind) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ref(String apiVersion, String kind, String namespace, String name) {}
    public record Selection(List<Rule> rules) {}
    public record Inputs(List<Ref> inputs) {}
    public record Difference(Ref base, List<Ref> exclusions) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Join(Rule source, String sourceIndex, Ref targetScope, Type targetType,
                       String targetNamespace, String targetIndex) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Rule(String apiVersion, String kind, List<String> namespaces, List<Predicate> predicates) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Predicate(String source, String key, String scalar, String operator, List<JsonNode> operands) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Sensitivity(String apiVersion, String kind, List<List<String>> paths, List<String> indexes) {}

    // Generic Resource conversion would otherwise discard misspelled restrictions.
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(String.class, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    static <T> T read(Object value, Class<T> type) {
        if (type.isInstance(value)) return type.cast(value);
        try {
            return STRICT.convertValue(value, type);
        } catch (tools.jackson.core.JacksonException invalid) {
            throw MismatchedInputException.from(null, type, "Invalid scope declaration");
        }
    }
}
