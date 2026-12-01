package org.chthonios.cli.command.console;

import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command(name = "encrypt",
        aliases = {"enc"},
        version = {"Chthonios Encryption (encrypt) 1.2.6"},
        description = "Encrypt a value with a passphrase.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
/**
 * Console-channel variant of the {@code encrypt} command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Encrypt} with an exclusive
 * argument group accepting either an inline value or a file path ({@code -f}).
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Encrypt extends org.chthonios.cli.command.Encrypt {

    @ArgGroup(exclusive = true, multiplicity = "1")
    public Exclusive exclusive;
    public static class Exclusive {

        @Parameters(arity = "0..1", paramLabel = "value", description = "value to encrypt")
        public String value;

        @Option(names = {"-f", "--file"}, description = "encrypt the content of the file, use - for stdin", paramLabel = "file", required = false)
        public String filepath;
    }
}

