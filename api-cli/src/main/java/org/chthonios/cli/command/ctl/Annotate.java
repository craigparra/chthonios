package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.util.List;

/**
 * Adds or replaces annotations on one resource.
 *
 * @since 1.0.0
 */
@Command(name = "annotate",
        description = "Add or replace annotations on a resource.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Annotate extends ResourceCommand {

    @Parameters(index = "0", paramLabel = "KIND/NAME", description = "the resource")
    public String resource;

    @Parameters(index = "1..*", arity = "1..*", paramLabel = "KEY=VALUE", description = "annotations to add or replace")
    public List<String> pairs;

    @Option(names = "--dry-run", description = "check the request without changing anything")
    public boolean dryRun;
}
