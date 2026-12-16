package org.chthonios.iac.service.repository;

import org.chthonios.iac.model.core.*;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.iac.bus.ResourceFieldSelectorRoutes;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.scope.EffectContract;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.chthonios.iac.service.ResourceRegistry;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Abstract base class for IAC resource repository implementations.
 *
 * <p>Provides shared utilities for label selector parsing and evaluation, field selector
 * matching via {@link ResourceFieldSelectorRoutes}, SHA-256 hashing for ETags, and
 * helper methods for assembling {@link ResourceList} results with pagination metadata.</p>
 *
 * @since 1.0.0
 */
public abstract class AbstractResourceRepository implements ResourceRepository {

    protected final Logger logger = LoggerFactory.getLogger(this.getClass());

    /** Jackson object mapper used for resource serialisation and deserialisation. */
    protected final ObjectMapper objectMapper;

    /** Registry used to resolve resource types and API versions. */
    protected final ResourceRegistry resourceRegistry;

    /** Camel route used to evaluate field selector expressions against resources. */
    protected final ResourceFieldSelectorRoutes resourceFieldSelectorRoutes;

    /** Default query limit applied when no explicit limit is provided. */
    protected final int queryLimit;

    /**
     * Creates a new repository with the required shared dependencies.
     *
     * @param objectMapper                Jackson mapper for resource (de)serialisation
     * @param resourceRegistry            registry for type resolution
     * @param resourceFieldSelectorRoutes Camel route for field selector evaluation
     * @param queryLimit                  default maximum number of results to return
     */
    protected AbstractResourceRepository(ObjectMapper objectMapper,
                                         ResourceRegistry resourceRegistry,
                                         ResourceFieldSelectorRoutes resourceFieldSelectorRoutes,
                                         int queryLimit) {
        this.objectMapper = objectMapper;
        this.resourceRegistry = resourceRegistry;
        this.resourceFieldSelectorRoutes = resourceFieldSelectorRoutes;
        this.queryLimit = queryLimit;
    }

    /**
     * Computes a URL-safe Base64-encoded SHA-256 hash of the given input string.
     *
     * @param input the string to hash
     * @return Base64-encoded SHA-256 digest
     */
    public static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] messageDigest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(messageDigest);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Returns {@code true} if all label selectors in {@code resourceSelectors} match the given labels map.
     *
     * @param resourceSelectors the selectors containing label selector expressions
     * @param labels            the resource labels to test; {@code null} is treated as an empty map
     * @return {@code true} if all selectors match, {@code false} otherwise
     */
    public static boolean selectorsMatchLabels(ResourceSelectors resourceSelectors, Map<String, String> labels) {
        var nullSafeLabels = labels == null ? new HashMap<String, String>() : labels;
        var selectorStrings = resourceSelectors.getLabelSelectors();
        if (ObjectUtils.isEmpty(selectorStrings)) return true;
        List<String> selectors = splitLabelSelectorStrings(selectorStrings);
        return selectors.stream().allMatch(selector -> {
            if (!selector.startsWith("!")) {
                return nullSafeLabels.keySet().stream().anyMatch(key -> selectorMatchesLabel(selector, key, nullSafeLabels.get(key)));
            } else {
                return nullSafeLabels.keySet().stream().allMatch(key -> selectorMatchesLabel(selector, key, nullSafeLabels.get(key)));
            }
        });
    }

    /**
     * Tests whether a single label selector expression matches a given key/value pair.
     *
     * <p>Supports the operators {@code =}, {@code ==}, {@code !=}, {@code <>},
     * {@code in (...)}, {@code notin (...)}, and bare key existence / negation ({@code !key}).</p>
     *
     * @param selector the selector expression
     * @param key      the label key to test
     * @param value    the label value to test
     * @return {@code true} if the selector matches the key/value pair
     */
    public static boolean selectorMatchesLabel(String selector, String key, String value) {
        if (StringUtils.isEmpty(selector)) return true;
        if (selector.contains("==")) {
            var parts = selector.split("==");
            return parts.length == 2 && parts[0].equals(key) && parts[1].equals(value);
        }
        if (selector.contains("!=")) {
            var parts = selector.split("!=");
            return parts.length == 2 && parts[0].equals(key) && !parts[1].equals(value);
        }
        if (selector.contains("<>")) {
            var parts = selector.split("<>");
            return parts.length == 2 && parts[0].equals(key) && !parts[1].equals(value);
        }
        if (selector.contains("=")) {
            var parts = selector.split("=");
            return parts.length == 2 && parts[0].equals(key) && parts[1].equals(value);
        }
        if (selector.contains(" in ")) {
            var parts = selector.split(" in ");
            return parts.length == 2 && parts[0].equals(key) && Arrays.asList(set(parts[1])).contains(value);
        }
        if (selector.contains(" notin ")) {
            var parts = selector.split(" notin ");
            return parts.length == 2 && parts[0].equals(key) && !Arrays.asList(set(parts[1])).contains(value);
        }
        if (selector.startsWith("!")) {
            return !selector.substring(1).equals(key);
        }
        return selector.equals(key);
    }

    /**
     * Splits a list of composite selector strings into individual selector tokens.
     *
     * @param selectorStrings the list of raw selector strings (each may contain comma-separated selectors)
     * @return a flat list of individual selector tokens
     */
    protected static List<String> splitLabelSelectorStrings(List<String> selectorStrings) {
        List<String> selectors = new ArrayList<>();
        for (String selectorString : selectorStrings) {
            selectors.addAll(splitLabelSelectorString(selectorString));
        }
        return selectors;
    }

    /**
     * Splits a single composite selector string into individual selector tokens, respecting
     * parenthesised {@code in/notin} value sets.
     *
     * @param selectorString the raw selector string, potentially containing comma-separated selectors
     * @return the list of individual selector tokens
     */
    public static List<String> splitLabelSelectorString(String selectorString) {
        final String PATTERN = "\\s*,\\s*(?![^(]*\\))";
        final Pattern pattern = Pattern.compile(PATTERN);
        var matcher = pattern.matcher(selectorString);
        int index = 0;
        List<String> selectors = new ArrayList<>();
        while (matcher.find()) {
            var selector = selectorString.substring(index, matcher.start());
            selectors.add(trim(selector));
            index = matcher.end();
        }
        selectors.add(trim(selectorString.substring(index)));
        return selectors;
    }

    /**
     * Normalises whitespace and operator spacing within a selector token.
     *
     * @param selector the raw selector token
     * @return the normalised selector token, or {@code null} if the input is {@code null}
     */
    private static String trim(String selector) {
        if (selector == null) return null;
        var result = selector.trim().replaceAll("\\s* ", " ");
        result = result.replaceAll("\\s*\\(\\s*", " (");
        result = result.replaceAll("\\s*\\)", ")");
        result = result.replaceAll("\\s*,\\s*", ",");
        result = result.replaceAll("\\s*=\\s*", "=");
        result = result.replaceAll("\\s*==\\s*", "==");
        result = result.replaceAll("\\s*!=\\s*", "!=");
        result = result.replaceAll("\\s*<>\\s*", "<>");
        result = result.replaceAll("\\s*<\\s*", "<");
        result = result.replaceAll("\\s*<=\\s*", "<=");
        result = result.replaceAll("\\s*>\\s*", ">");
        result = result.replaceAll("\\s*>=\\s*", ">=");
        result = result.replaceAll("\\s*!\\s*", "!");
        return result;
    }

    /**
     * Parses a parenthesised {@code in}/{@code notin} value set string into an array of values.
     *
     * @param set the set string, e.g. {@code (a,b,c)}
     * @return an array of the individual values, or {@code null} if the input is {@code null}
     */
    protected static String[] set(String set) {
        if (set == null) return null;
        var result = set.trim().replace("(", "");
        result = result.replace(")", "");
        return result.split(",");
    }

    /**
     * Converts a {@link LabelSelector} object into a list of label selector expression strings
     * compatible with {@link #selectorsMatchLabels}.
     *
     * @param labelSelector the label selector to convert; may be {@code null}
     * @return the list of selector expression strings
     */
    public static List<String> getLabelSelectors(LabelSelector labelSelector) {
        List<String> selectors = new ArrayList<>();
        if (labelSelector != null) {
            if (labelSelector.getMatchLabels() != null) {
                for (String key : labelSelector.getMatchLabels().keySet()) {
                    selectors.add(String.format("%s=%s", key, labelSelector.getMatchLabels().get(key)));
                }
            }
            if (labelSelector.getMatchExpressions() != null) {
                for (LabelExpression labelExpression : labelSelector.getMatchExpressions()) {
                    switch (labelExpression.getOperator()) {
                        case LabelSelectorOperator.Exists -> selectors.add(labelExpression.getKey());
                        case LabelSelectorOperator.DoesNotExist -> selectors.add("!" + labelExpression.getKey());
                        case LabelSelectorOperator.In ->
                                selectors.add(String.format("%s in (%s)", labelExpression.getKey(), String.join(",", labelExpression.getValues())));
                        case LabelSelectorOperator.NotIn ->
                                selectors.add(String.format("%s notin (%s)", labelExpression.getKey(), String.join(",", labelExpression.getValues())));
                    }
                }
            }
        }
        return selectors;
    }

    /**
     * Applies label and field selectors to a resource list, returning a paginated {@link ResourceList}.
     *
     * <p>If {@code selectors} is {@code null} or empty, the resources are returned as-is (wrapped
     * in a resource list). Otherwise each resource is tested against both label and field selectors
     * and only matching resources are included.</p>
     *
     * @param resources the full list of candidate resources
     * @param selectors the selectors to apply; may be {@code null}
     * @param limit     the page size
     * @param offset    the page offset
     * @param count     the total result count before paging
     * @return a paginated {@link ResourceList} of matching resources
     * @throws Exception if field selector evaluation fails
     */
    public ResourceList matchSelectors(List<Resource> resources, ResourceSelectors selectors, int limit, int offset, int count) throws Exception {
        if (selectors != null && ObjectUtils.isNotEmpty(selectors.getFieldSelectors())
                && this instanceof DatabaseResourceRepository database)
            EffectContract.rejectUnsafe(database.writer());
        if (selectors == null || (ObjectUtils.isEmpty(selectors.getLabelSelectors()) && ObjectUtils.isEmpty(selectors.getFieldSelectors())))
            return toResourceList(resources, limit, offset, count);

        List<Resource> result = new ArrayList<>();
        if (resources != null && !resources.isEmpty()) {
            for (Resource resource : resources) {
                var labelsMatch = selectorsMatchLabels(selectors, resource.getMetadata().getLabels());
                var fieldsMatch = resourceFieldSelectorRoutes.matches(selectors, resource);
                if (labelsMatch && fieldsMatch) {
                    result.add(resource);
                }
            }
        }

        return toResourceList(result, resources.size(), offset, count);
    }



}
