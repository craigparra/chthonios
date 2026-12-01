package org.chthonios.cli.command.web;

import picocli.CommandLine;
import picocli.CommandLine.Parameters;

@CommandLine.Command(name = "cache",
        version = {"Chthonios Cache 1.9.0"},
        description = "Distributed memory cache with map and list semantics.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        hidden = true)
/**
 * Web-channel variant of the {@code cache} command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Cache} accepting
 * a positional value token for cache operations from the web channel.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Cache extends org.chthonios.cli.command.Cache {

    @Parameters(arity = "1", paramLabel = "value", description = "value to cache")
    public String value;
}

