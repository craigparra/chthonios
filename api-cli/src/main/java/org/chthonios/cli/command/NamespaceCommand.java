package org.chthonios.cli.command;

import picocli.CommandLine.Option;

/** Options shared by the commands that work in a passphrase-protected namespace. Unset ones use the service's defaults. */
public abstract class NamespaceCommand {

    @Option(names = {"-n", "--namespace"}, description = "the namespace, which its first use reserves", paramLabel = "namespace")
    public String namespace;

    @Option(names = {"-p", "--passphrase"}, description = "the namespace's passphrase", paramLabel = "passphrase")
    public String passphrase;

    @Option(names = {"-s", "--salt"}, description = "salt", paramLabel = "salt")
    public String salt;

    @Option(names = "--iterations", description = "digest iterations", paramLabel = "count")
    public Integer iterations;

    @Option(names = {"-k", "--key"}, description = "the value's key", paramLabel = "key")
    public String key;

    /** The iterations as the clients take them. */
    public String iterations() {
        return iterations == null ? null : iterations.toString();
    }

    /** The file to read the value from, or null. Only the terminal can send one. */
    public String file() {
        return null;
    }
}
