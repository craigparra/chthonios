package org.chthonios.cli.command.console.ctl;

import picocli.CommandLine;

@CommandLine.Command(
        name = "get",
        description = "Get resources.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = CommandLine.ScopeType.INHERIT)

/**
 * Console-channel variant of the {@code ctl get} sub-command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.ctl.Get} with an additional
 * {@code --output} option for specifying the output format.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Get extends org.chthonios.cli.command.ctl.Get {


    @CommandLine.Option(names = {"-o", "--output"}, description = "specifies the format of the output", paramLabel = "output format", required = false)
    public String outputFormat;

    @Override
    public String format() {
        return outputFormat;
    }
}
