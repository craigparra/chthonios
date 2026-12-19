package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/** Global upper bounds. Absence of a restriction differs from an empty or malformed restriction. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ResourcePublicationPolicySpec {
    private List<DestinationRef> destinations;
    private List<String> namespaces;
    private List<ResourceRule> rules;

    /** Creates an empty specification for deserialisation. */
    public ResourcePublicationPolicySpec() {}

    /** Creates a specification from the allowed destinations, namespaces and rules. */
    public ResourcePublicationPolicySpec(List<DestinationRef> destinations, List<String> namespaces, List<ResourceRule> rules) {
        this.destinations = destinations;
        this.namespaces = namespaces;
        this.rules = rules;
    }

    public List<DestinationRef> getDestinations() { return destinations; }
    public void setDestinations(List<DestinationRef> destinations) { this.destinations = destinations; }
    public List<String> getNamespaces() { return namespaces; }
    @JsonSetter(nulls = Nulls.FAIL)
    public void setNamespaces(List<String> namespaces) { this.namespaces = namespaces; }
    public List<ResourceRule> getRules() { return rules; }
    @JsonSetter(nulls = Nulls.FAIL)
    public void setRules(List<ResourceRule> rules) { this.rules = rules; }

    // The application's mapper normally discards unknown properties before the schema controller
    // sees them. A typo in a restriction must not silently authorise an unrestricted publication.
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .withCoercionConfig(String.class, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    /** Converts a value to a specification type, refusing unknown fields. */
    static <T> T readSpec(Object value, Class<T> type) {
        if (type.isInstance(value)) return type.cast(value);
        try {
            return STRICT.convertValue(value, type);
        } catch (JacksonException invalid) {
            throw MismatchedInputException.from(null, type, "Invalid " + type.getSimpleName());
        }
    }
}
