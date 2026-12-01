package org.chthonios.cli.command.web;

import picocli.CommandLine;
import picocli.CommandLine.Parameters;

@CommandLine.Command(name = "digest",
        aliases = {"dig"},
        version = {"Chthonios Encryption (digest) 1.2.6"},
        description = "Hash a digest from a value with a passphrase.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
/**
 * Web-channel variant of the {@code digest} command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Digest} accepting
 * a positional value token for web-based HMAC digest requests.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Digest extends org.chthonios.cli.command.Digest {

    @Parameters(arity = "1", paramLabel = "value", description = "value to encrypt")
    public String value;

}

