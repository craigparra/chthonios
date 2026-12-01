package org.chthonios.cli.command.web.ctl;

import picocli.CommandLine;

@CommandLine.Command(
        name = "get",
        version = {"Chthonios Control (get) 1.0.0"},
        description = "Get resources.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = CommandLine.ScopeType.INHERIT)

/**
 * Web-channel variant of the {@code ctl get} sub-command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.ctl.Get} with no
 * additional options; inherits scope so selectors propagate to nested commands.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Get extends org.chthonios.cli.command.ctl.Get {

}
