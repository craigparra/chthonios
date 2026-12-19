package org.chthonios.cli.command.console;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** The terminal's {@code jwt} command. */
@Command(name = "jwt")
public class Jwt extends org.chthonios.cli.command.Jwt {

    @Option(names = {"-f", "--file"}, description = "read the token or content from the file, use - for stdin", paramLabel = "file")
    public String filepath;

    @Option(names = {"-o", "--output"}, description = "specifies the format of the output, json or yaml", paramLabel = "output format")
    public String outputFormat;

    @Override
    public String file() {
        return filepath;
    }
}
