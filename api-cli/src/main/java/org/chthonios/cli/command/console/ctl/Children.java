package org.chthonios.cli.command.console.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Console-channel variant of {@link org.chthonios.cli.command.ctl.Children}, with a choice of output format.
 *
 * @since 1.0.0
 */
@Command(name = "children")
public class Children extends org.chthonios.cli.command.ctl.Children {

    @Option(names = {"-o", "--output"}, description = "specifies the format of the output, json or yaml", paramLabel = "output format")
    public String outputFormat;

    @Override
    public String format() {
        return outputFormat;
    }
}
