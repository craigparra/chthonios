package org.chthonios.cli.command;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command (name = "digest",
        aliases = {"dig"},
        description = "Hash a digest from a value with a passphrase.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = CommandLine.ScopeType.INHERIT)

/**
 * Base picocli command for the {@code digest} command.
 *
 * <p>Carries the common {@code --salt} and {@code --iterations} options shared by all
 * channel variants. Channel-specific subclasses add the value or file input mechanism.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Digest {

    @Option(names = {"-s","--salt"}, description = "salt", paramLabel = "salt", required = false, defaultValue = "default")
    public String salt;

    @Option(names = {"-i","--iterations"}, description = "iterations", paramLabel = "iterations", required = false, defaultValue = "1")
    public int iterations;

    @Option(names = {"-a","--algorithm"}, description = "digest algorithm, see the algorithms command", paramLabel = "algorithm")
    public String algorithm;

}
