package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/**
 * Lists the children of one resource.
 *
 * @since 1.0.0
 */
@Command(name = "children",
        description = "List the children of a resource.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Children extends PagedCommand {

    @Parameters(index = "0", paramLabel = "KIND/NAME", description = "the resource")
    public String resource;

    @Parameters(index = "1", paramLabel = "KIND", description = "the kind of child")
    public String kind;
}
