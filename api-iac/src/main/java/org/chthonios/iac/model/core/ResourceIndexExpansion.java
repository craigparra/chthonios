package org.chthonios.iac.model.core;

/**
 * One equality step within a single API version and kind. Both keys are logical index item
 * names. The optional boolean condition is evaluated on the source resource.
 *
 * @param name relation name used by a list request
 * @param from source index key
 * @param to destination index key
 * @param when optional boolean source index key
 */
public record ResourceIndexExpansion(String name, String from, String to, String when) {
}
