package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;

@Command (name = "decrypt",
        aliases = {"dec"},
        version = {"Chthonios Encryption (decrypt) 1.2.6"},
        description = "Decrypt a value with a passphrase.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = ScopeType.INHERIT)

/**
 * Base picocli command for the {@code decrypt} command.
 *
 * <p>Carries the common {@code --passphrase} option shared by all channel variants.
 * Channel-specific subclasses add the value or file input mechanism.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Decrypt {

    @Option(names = {"-p","--passphrase"}, description = "passphrase", paramLabel = "passphrase", required = false, defaultValue = "default")
    public String passphrase;

}
