package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/**
 * Shows the revisions of one resource.
 *
 * @since 1.0.0
 */
@Command(name = "history",
        aliases = {"revisions"},
        description = "Show the revisions of a resource, newest first.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class History extends PagedCommand {

    @Parameters(index = "0", paramLabel = "KIND/NAME", description = "the resource")
    public String resource;
}
