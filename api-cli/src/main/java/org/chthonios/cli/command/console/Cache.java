package org.chthonios.cli.command.console;

import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command (name = "cache",
        version = {"Chthonios Cache 1.9.0"},
        description = "Distributed memory cache with map and list semantics.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
/**
 * Console-channel variant of the {@code cache} command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Cache} with an exclusive
 * argument group accepting either an inline value or a file path ({@code -f}).
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Cache extends org.chthonios.cli.command.Cache {

    @ArgGroup(exclusive = true, multiplicity = "1")
    public Exclusive exclusiveValue;
    public static class Exclusive {

        @Parameters(index="1", arity = "0..1", paramLabel = "value", description = "value to cache")
        public String value;

        @Option(names = {"-f", "--file"}, description = "cache the content of the file, use - for stdin", paramLabel = "file", required = false)
        public String filepath;
    }
}

