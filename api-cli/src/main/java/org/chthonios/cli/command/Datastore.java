package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * The {@code datastore} command, with one operation for each in the datastore client.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Command(name = "datastore",
        description = "Permanent key and value storage, sequences and mnemonics.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Datastore extends NamespaceCommand {

    /** The data store operations that a caller can name. */
    public enum Operation { put, get, remove, clear, map, sequence, mnemonic }

    @Parameters(index = "0", paramLabel = "OPERATION", description = "one of: ${COMPLETION-CANDIDATES}")
    public Operation operation;

    @Parameters(index = "1", arity = "0..1", paramLabel = "VALUE", description = "the value for put")
    public String value;

    @Option(names = {"-t", "--type"}, description = "the sequence type: numeric, base64 or base48", paramLabel = "type")
    public String type;

    @Option(names = "--mnemonic", description = "start the sequence value with a mnemonic")
    public boolean mnemonic;

    @Option(names = "--random", description = "choose that mnemonic at random, not from the value")
    public boolean random;

    @Option(names = "--yes", description = "clear without showing how much would go")
    public boolean confirmed;
}
