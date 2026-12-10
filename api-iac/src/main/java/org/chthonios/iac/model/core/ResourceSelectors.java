package org.chthonios.iac.model.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Query selectors that constrain a resource list or get operation. Bundles label selectors,
 * field selectors, output transformers, filters, and sort expressions into a single object
 * that can be passed with any IAC resource operation.
 *
 * @since 1.0.0
 */
public class ResourceSelectors {

    private ResourceListExpansion expansion;

    public ResourceListExpansion getExpansion() {
        return expansion;
    }

    public void setExpansion(ResourceListExpansion expansion) {
        this.expansion = expansion;
    }

    /** Label selectors in {@code key=value} or set-based expression format. */
    private List<String> labelSelectors;
    /** Field selectors in {@code field=value} format. */
    private List<String> fieldSelectors;
    /** JMESPath or similar expressions to transform the output payload. */
    private List<String> outputTransformers;
    /** Additional filter expressions applied after retrieval. */
    private List<String> filters;
    /** Sort expressions controlling the order of results. */
    private List<String> sorts;

    /**
     * Constructs an empty {@code ResourceSelectors} with all lists initialised.
     */
    public ResourceSelectors() {
        this.labelSelectors = new ArrayList<>();
        this.fieldSelectors = new ArrayList<>();
        this.outputTransformers = new ArrayList<>();
        this.filters = new ArrayList<>();
        this.sorts = new ArrayList<>();
    }

    /**
     * Constructs a {@code ResourceSelectors} with label selectors and empty other lists.
     *
     * @param labelSelectors the list of label selector expressions
     */
    public ResourceSelectors(List<String> labelSelectors) {
        this.labelSelectors = labelSelectors;
        this.fieldSelectors = new ArrayList<>();
        this.outputTransformers = new ArrayList<>();
        this.filters = new ArrayList<>();
        this.sorts = new ArrayList<>();
    }

    /**
     * Constructs a {@code ResourceSelectors} with label and field selectors.
     *
     * @param labelSelectors the list of label selector expressions
     * @param fieldSelectors the list of field selector expressions
     */
    public ResourceSelectors(List<String> labelSelectors, List<String> fieldSelectors) {
        this.labelSelectors = labelSelectors;
        this.fieldSelectors = fieldSelectors;
        this.outputTransformers = new ArrayList<>();
        this.filters = new ArrayList<>();
        this.sorts = new ArrayList<>();
    }

    /**
     * Constructs a {@code ResourceSelectors} with label selectors, field selectors, and output transformers.
     *
     * @param labelSelectors     the list of label selector expressions
     * @param fieldSelectors     the list of field selector expressions
     * @param outputTransformers the list of output transformer expressions
     */
    public ResourceSelectors(List<String> labelSelectors, List<String> fieldSelectors, List<String> outputTransformers) {
        this.labelSelectors = labelSelectors;
        this.fieldSelectors = fieldSelectors;
        this.outputTransformers = outputTransformers;
        this.filters = new ArrayList<>();
        this.sorts = new ArrayList<>();
    }

    /**
     * Constructs a fully-specified {@code ResourceSelectors}.
     *
     * @param labelSelectors     the list of label selector expressions
     * @param fieldSelectors     the list of field selector expressions
     * @param outputTransformers the list of output transformer expressions
     * @param filters            the list of filter expressions
     * @param sorts              the list of sort expressions
     */
    public ResourceSelectors(List<String> labelSelectors, List<String> fieldSelectors, List<String> outputTransformers, List<String> filters, List<String> sorts) {
        this.labelSelectors = labelSelectors;
        this.fieldSelectors = fieldSelectors;
        this.outputTransformers = outputTransformers;
        this.filters = filters;
        this.sorts = sorts;
    }

    /**
     * Returns a new {@code ResourceSelectors} instance with all lists empty.
     *
     * @return an empty {@link ResourceSelectors}
     */
    public static ResourceSelectors emptySet() {
        return new ResourceSelectors(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    }

    /**
     * Returns the label selector expressions.
     *
     * @return the label selectors list
     */
    public List<String> getLabelSelectors() {
        return labelSelectors;
    }

    /**
     * Sets the label selector expressions.
     *
     * @param labelSelectors the label selectors list to set
     */
    public void setLabelSelectors(List<String> labelSelectors) {
        this.labelSelectors = labelSelectors;
    }

    /**
     * Returns the field selector expressions.
     *
     * @return the field selectors list
     */
    public List<String> getFieldSelectors() {
        return fieldSelectors;
    }

    /**
     * Sets the field selector expressions.
     *
     * @param fieldSelectors the field selectors list to set
     */
    public void setFieldSelectors(List<String> fieldSelectors) {
        this.fieldSelectors = fieldSelectors;
    }

    /**
     * Returns the output transformer expressions.
     *
     * @return the output transformers list
     */
    public List<String> getOutputTransformers() {
        return outputTransformers;
    }

    /**
     * Sets the output transformer expressions.
     *
     * @param outputTransformers the output transformers list to set
     */
    public void setOutputTransformers(List<String> outputTransformers) {
        this.outputTransformers = outputTransformers;
    }

    /**
     * Returns the filter expressions.
     *
     * @return the filters list
     */
    public List<String> getFilters() {
        return filters;
    }

    /**
     * Sets the filter expressions.
     *
     * @param filters the filters list to set
     */
    public void setFilters(List<String> filters) {
        this.filters = filters;
    }

    /**
     * Returns the sort expressions.
     *
     * @return the sorts list
     */
    public List<String> getSorts() {
        return sorts;
    }

    /**
     * Sets the sort expressions.
     *
     * @param sorts the sorts list to set
     */
    public void setSorts(List<String> sorts) {
        this.sorts = sorts;
    }

    /**
     * Appends a filter expression and returns this instance for chaining.
     *
     * @param filter the filter expression to add
     * @return this {@link ResourceSelectors} instance
     */
    public ResourceSelectors withFilter (String filter) { this.filters.add(filter); return this; }
}
