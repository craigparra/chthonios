package org.chthonios.cli.command.console;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** The terminal's {@code datastore} command. */
@Command(name = "datastore")
public class Datastore extends org.chthonios.cli.command.Datastore {

    @Option(names = {"-f", "--file"}, description = "read the value from the file, use - for stdin", paramLabel = "file")
    public String filepath;

    @Option(names = {"-o", "--output"}, description = "specifies the format of the output, json or yaml", paramLabel = "output format")
    public String outputFormat;

    @Override
    public String file() {
        return filepath;
    }
}
