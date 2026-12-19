package org.chthonios.cli.command.console;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** The terminal's {@code versions} command. */
@Command(name = "versions")
public class Versions extends org.chthonios.cli.command.Versions {

    @Option(names = {"-o", "--output"}, description = "specifies the format of the output, json or yaml", paramLabel = "output format")
    public String outputFormat;

    @Override
    public String format() {
        return outputFormat;
    }
}
