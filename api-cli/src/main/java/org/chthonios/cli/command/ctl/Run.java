package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * Runs an action that a resource kind defines.
 *
 * @since 1.0.0
 */
@Command(name = "run",
        aliases = {"execute"},
        description = "Run an action that a kind defines, such as fire on a RuleSet.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Run extends ResourceCommand {

    @Parameters(index = "0", paramLabel = "KIND/NAME", description = "the resource")
    public String resource;

    @Parameters(index = "1", paramLabel = "VERB", description = "the action")
    public String verb;

    @Option(names = {"-d", "--data"}, description = "the action's input, as JSON", paramLabel = "json")
    public String data;

    @Option(names = "--type", description = "the event type, when publishing to a CloudEventDestination", paramLabel = "type")
    public String eventType;

    @Option(names = "--dry-run", description = "check the request without changing anything")
    public boolean dryRun;
}
