package org.chthonios.cli.command;

import picocli.CommandLine.Command;

/** Checks that a service answers on the bus. */
@Command(name = "health",
        description = "Check that Chthonios answers on the bus.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Health {
}
