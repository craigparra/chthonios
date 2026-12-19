package org.chthonios.cli.command.console.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Console-channel variant of {@link org.chthonios.cli.command.ctl.Run}, with a choice of output format and file input.
 *
 * @since 1.0.0
 */
@Command(name = "run", aliases = {"execute"})
public class Run extends org.chthonios.cli.command.ctl.Run {

    @Option(names = {"-o", "--output"}, description = "specifies the format of the output, json or yaml", paramLabel = "output format")
    public String outputFormat;

    @Option(names = {"-f", "--file"}, description = "read the action's input from the file, use - for stdin", paramLabel = "file")
    public String filepath;

    @Option(names = {"-i", "--input"}, description = "specifies the content-type of the input, json or yaml", paramLabel = "content-type")
    public String contentType;

    @Override
    public String format() {
        return outputFormat;
    }
}
