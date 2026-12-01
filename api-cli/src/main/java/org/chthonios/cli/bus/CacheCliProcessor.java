package org.chthonios.cli.bus;

import org.springframework.stereotype.Component;

/**
 * CLI processor for the {@code cache} command.
 *
 * <p>Handles distributed cache operations (put, get, add, remove, push, pop, etc.)
 * via the Hazelcast-backed cache service. Extends {@link AbstractCliProcessor} which
 * provides channel-aware response formatting.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class CacheCliProcessor extends AbstractCliProcessor {
}
