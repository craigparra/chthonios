package org.chthonios.cli.command.ctl;

import org.chthonios.cli.command.Formatted;
import picocli.CommandLine.Option;

/**
 * Options shared by the {@code ctl} commands that address resources.
 *
 * @since 1.0.0
 */
public abstract class ResourceCommand implements Formatted {

    @Option(names = {"-p", "--passphrase"}, paramLabel = "passphrase", description = "passphrase", defaultValue = "default")
    public String passphrase;

    @Option(names = {"-n", "--namespace"}, description = "specifies the namespace", paramLabel = "namespace")
    public String namespace;

    @Option(names = "--api-version", description = "specifies the API version, for a kind defined in several API groups", paramLabel = "group/version")
    public String apiVersion;
}
