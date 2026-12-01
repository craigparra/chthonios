package org.chthonios.cli.command.slack;

import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command (name = "encrypt",
        aliases = {"enc"},
        version = {"Chthonios Encryption (encrypt) 1.2.6"},
        description = "Encrypt a value with a passphrase.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        hidden = true)
/**
 * Slack-channel variant of the {@code encrypt} command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Encrypt} accepting
 * a positional value token for Slack-based encryption requests.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Encrypt extends org.chthonios.cli.command.Encrypt {

    @CommandLine.Parameters(arity = "1", paramLabel = "value", description = "value to encrypt")
    public String value;
}
