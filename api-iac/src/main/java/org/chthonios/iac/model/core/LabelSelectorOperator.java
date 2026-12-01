package org.chthonios.iac.model.core;

/**
 * Enumeration of set-based operators used in {@link LabelExpression} to match resource labels.
 * Follows the Kubernetes label-selector operator model.
 *
 * @since 1.0.0
 */
public enum LabelSelectorOperator {
    /** The label key must exist and its value must be in the specified set. */
    In,
    /** The label key must not exist, or its value must not be in the specified set. */
    NotIn,
    /** The label key must exist (any value). */
    Exists,
    /** The label key must not exist. */
    DoesNotExist
}
