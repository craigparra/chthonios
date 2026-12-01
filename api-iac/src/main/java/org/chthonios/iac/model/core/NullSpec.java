package org.chthonios.iac.model.core;

/**
 * A placeholder spec used for resources that carry no spec payload (e.g. {@link Namespace}).
 * Extends {@link Resource} as a sentinel type; instances are never serialised.
 *
 * @since 1.0.0
 */
public class NullSpec extends Resource {
}
