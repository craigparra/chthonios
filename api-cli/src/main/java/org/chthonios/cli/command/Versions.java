package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/** Shows what each running replica was built from. */
@Command(name = "versions",
        description = "Show the version of every running replica.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Versions implements Formatted {

    @Parameters(index = "0", arity = "0..1", paramLabel = "AUDIENCE", description = "only replicas with this audience")
    public String audience;
}
