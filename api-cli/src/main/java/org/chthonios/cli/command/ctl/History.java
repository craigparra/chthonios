package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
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

    @Option(names = "--from-revision", description = "the oldest revision to show", paramLabel = "revision")
    public Long fromRevision;

    @Option(names = "--to-revision", description = "the newest revision to show", paramLabel = "revision")
    public Long toRevision;

    @Option(names = "--since", description = "only later revisions: an ISO 8601 time, a duration ago such as 2h, or epoch milliseconds", paramLabel = "time")
    public String since;

    @Option(names = "--until", description = "only earlier revisions, in the same forms as --since", paramLabel = "time")
    public String until;
}
