package org.chthonios.iac.model.core;

/**
 * A single item within a {@link ResourceIndexPolicySpec}, mapping a logical index name and a
 * database column name to an {@link ExpressionSpec} that computes the index value from the resource.
 *
 * @since 1.0.0
 */
public class ResourceIndexPolicySpecItem {

    /** The logical index name. */
    private String name = null;
    /** The database column name for this index. */
    private String column = null;
    /** The expression used to extract the indexed value from the resource. */
    private ExpressionSpec expression = null;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceIndexPolicySpecItem() {
    }

    /**
     * Constructs a {@code ResourceIndexPolicySpecItem} with the given name, column, and expression.
     *
     * @param name       the logical index name
     * @param column     the database column name
     * @param expression the {@link ExpressionSpec} to evaluate for the index value
     */
    public ResourceIndexPolicySpecItem(String name, String column, ExpressionSpec expression) {
        this.name = name;
        this.column = column;
        this.expression = expression;
    }

    /**
     * Returns the logical index name.
     *
     * @return the index name
     */
    public String getName() {
        return name;
    }

    /**
     * Sets the logical index name.
     *
     * @param name the index name to set
     */
    public void setName(String name) {
        this.name = name;
    }

    /**
     * Returns the database column name.
     *
     * @return the column name
     */
    public String getColumn() {
        return column;
    }

    /**
     * Sets the database column name.
     *
     * @param column the column name to set
     */
    public void setColumn(String column) {
        this.column = column;
    }

    /**
     * Returns the expression used to compute the index value.
     *
     * @return the {@link ExpressionSpec} instance
     */
    public ExpressionSpec getExpression() {
        return expression;
    }

    /**
     * Sets the expression used to compute the index value.
     *
     * @param expression the {@link ExpressionSpec} to set
     */
    public void setExpression(ExpressionSpec expression) {
        this.expression = expression;
    }

    @Override
    public String toString() {
        return "ResourceIndexPolicySpecItem{" +
                "name='" + name + '\'' +
                ", column='" + column + '\'' +
                ", expression=" + expression +
                '}';
    }
}
