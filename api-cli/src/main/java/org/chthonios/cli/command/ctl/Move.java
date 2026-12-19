package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/**
 * Renames one resource or moves it to another namespace.
 *
 * @since 1.0.0
 */
@Command(name = "move",
        description = "Rename a resource or move it to another namespace.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Move extends ResourceCommand {

    @Parameters(index = "0", paramLabel = "KIND/NAME", description = "the resource")
    public String resource;

    @Parameters(index = "1", paramLabel = "[NAMESPACE/]NAME", description = "the new name. The namespace stays the same unless given.")
    public String destination;
}
