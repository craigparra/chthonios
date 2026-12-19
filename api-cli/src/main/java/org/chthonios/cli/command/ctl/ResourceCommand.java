package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Option;

/**
 * Options shared by the {@code ctl} commands that address resources.
 *
 * @since 1.0.0
 */
public abstract class ResourceCommand {

    @Option(names = {"-p", "--passphrase"}, paramLabel = "passphrase", description = "passphrase", defaultValue = "default")
    public String passphrase;

    @Option(names = {"-n", "--namespace"}, description = "specifies the namespace", paramLabel = "namespace")
    public String namespace;

    @Option(names = "--api-version", description = "specifies the API version, for a kind defined in several API groups", paramLabel = "group/version")
    public String apiVersion;

    /** The format the caller asked for, or null for text. Only the terminal offers a choice. */
    public String format() {
        return null;
    }
}
