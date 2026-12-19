package org.chthonios.cli.command;

import picocli.CommandLine.Command;

/** Lists what {@code --algorithm} accepts for encryption and digests. */
@Command(name = "algorithms",
        description = "List the encryption and digest algorithms.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Algorithms implements Formatted {
}
