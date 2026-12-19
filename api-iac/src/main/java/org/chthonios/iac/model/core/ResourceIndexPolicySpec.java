package org.chthonios.iac.model.core;

import java.util.List;
import java.util.HashSet;

import org.chthonios.core.lang.BadRequestException;

/**
 * Spec for a {@link ResourceIndexPolicy}, listing the individual index items that define
 * how resource fields are mapped to database index columns.
 *
 * @since 1.0.0
 */
public class ResourceIndexPolicySpec {

    /**
     * The API version of the kind this policy indexes (the kind is the policy's name, or the name without the
     * {@code <apiVersion-with-dashes>-} prefix). Optional: {@code null} means {@code iac.chthonios.org/v1}, and a
     * policy named after a bare kind with no apiVersion also applies to that kind in other API versions that
     * have no policy of their own.
     */
    private String apiVersion;

    /** Named same-kind expansions. An omitted list declares no relationships. */
    private List<ResourceIndexExpansion> expansions;

    public List<ResourceIndexExpansion> getExpansions() {
        return expansions;
    }

    public void setExpansions(List<ResourceIndexExpansion> expansions) {
        this.expansions = expansions;
    }

    /** Checks that every declared hop can be evaluated against this policy's index columns. */
    public void validateExpansions() throws BadRequestException {
        if (expansions == null) return;
        var names = new HashSet<String>();
        for (var expansion : expansions) {
            if (expansion == null || expansion.name() == null || expansion.name().isBlank()) {
                throw new BadRequestException("Each expansion needs a name.");
            }
            if (!names.add(expansion.name())) {
                throw new BadRequestException("Duplicate expansion name: " + expansion.name());
            }
            var from = expansionColumn(expansion.from());
            var to = expansionColumn(expansion.to());
            if (from.charAt(0) != to.charAt(0)) {
                throw new BadRequestException("Expansion keys must have matching column types: " + expansion.name());
            }
            if (expansion.when() != null && expansionColumn(expansion.when()).charAt(0) != 'b') {
                throw new BadRequestException("Expansion condition must use a boolean index: " + expansion.when());
            }
        }
    }

    /** Returns the index column for a named item. Refuses a name that is missing, duplicated or not indexed. */
    public String expansionColumn(String key) throws BadRequestException {
        if (items == null || key == null || key.isBlank()) {
            throw new BadRequestException("An expansion must reference a named index item.");
        }
        var matches = items.stream().filter(item -> item != null && key.equals(item.getName())).toList();
        if (matches.size() != 1) {
            throw new BadRequestException("Expected one index item named " + key);
        }
        var column = matches.getFirst().getColumn();
        if (column == null || !column.matches("[sifb][0-9]")) {
            throw new BadRequestException("Unsupported expansion index column for " + key);
        }
        return column;
    }

    /** The ordered list of index policy items. */
    private List<ResourceIndexPolicySpecItem> items;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceIndexPolicySpec() {
    }

    /**
     * Constructs a {@code ResourceIndexPolicySpec} with the given list of items.
     *
     * @param items the list of {@link ResourceIndexPolicySpecItem} entries
     */
    public ResourceIndexPolicySpec(List<ResourceIndexPolicySpecItem> items) {
        this.items = items;
    }

    /**
     * Returns the API version of the kind this policy indexes.
     *
     * @return the API version, or {@code null} for the default ({@code iac.chthonios.org/v1})
     */
    public String getApiVersion() {
        return apiVersion;
    }

    /**
     * Sets the API version of the kind this policy indexes.
     *
     * @param apiVersion the API version, or {@code null} for the default ({@code iac.chthonios.org/v1})
     */
    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    /**
     * Returns the list of index policy items.
     *
     * @return the list of {@link ResourceIndexPolicySpecItem} instances
     */
    public List<ResourceIndexPolicySpecItem> getItems() {
        return items;
    }

    /**
     * Sets the list of index policy items.
     *
     * @param items the list of {@link ResourceIndexPolicySpecItem} instances to set
     */
    public void setItems(List<ResourceIndexPolicySpecItem> items) {
        this.items = items;
    }

    @Override
    public String toString() {
        return "ResourceIndexPolicySpec{" +
                "apiVersion='" + apiVersion + '\'' +
                ", items=" + items +
                '}';
    }
}
