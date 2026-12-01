package org.chthonios.cli.command.web;

import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command (name = "decrypt",
        aliases = {"dec"},
        version = {"Chthonios Encryption (decrypt) 1.2.6"},
        description = "Decrypt a value with a passphrase.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)

/**
 * Web-channel variant of the {@code decrypt} command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Decrypt} accepting
 * a positional value token for web-based decryption requests.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Decrypt extends org.chthonios.cli.command.Decrypt {

    @Parameters(arity = "1", paramLabel = "value", description = "value to decrypt")
    public String value;

}

