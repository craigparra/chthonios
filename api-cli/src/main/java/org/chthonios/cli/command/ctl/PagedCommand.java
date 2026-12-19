package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Option;

/**
 * Options shared by the {@code ctl} commands that return a list.
 *
 * @since 1.0.0
 */
public abstract class PagedCommand extends ResourceCommand {

    @Option(names = "--limit", description = "the most resources to return", paramLabel = "count")
    public Integer limit;

    @Option(names = "--offset", description = "how many resources to skip first", paramLabel = "count")
    public Integer offset;
}
