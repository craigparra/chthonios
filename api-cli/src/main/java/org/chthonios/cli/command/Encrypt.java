package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;

@Command (name = "encrypt",
        aliases = {"enc"},
        description = "Encrypt a value with a passphrase.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = ScopeType.INHERIT)

/**
 * Base picocli command for the {@code encrypt} command.
 *
 * <p>Carries the common {@code --passphrase} option shared by all channel variants.
 * Channel-specific subclasses add the value or file input mechanism.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Encrypt {

    @Option(names = {"-p","--passphrase"}, paramLabel = "passphrase", description = "passphrase", required = false, defaultValue = "default")
    public String passphrase;

    @Option(names = {"-a","--algorithm"}, description = "encryption algorithm, see the algorithms command", paramLabel = "algorithm")
    public String algorithm;

}
