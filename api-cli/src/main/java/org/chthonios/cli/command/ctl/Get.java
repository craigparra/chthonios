package org.chthonios.cli.command.ctl;

import picocli.CommandLine;

import java.util.List;

@CommandLine.Command(name = "get",
        description = "Display one or many resources.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)

/**
 * Base picocli command for the {@code ctl get} sub-command.
 *
 * <p>Retrieves one or many resources filtered by namespace, label selectors,
 * and field expressions, with support for cross-namespace queries.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Get extends PagedCommand {

    @CommandLine.Option(names = {"-A", "--all-namespaces"}, description = "If present, list the requested object(s) across all namespaces.", required = false)
    public boolean allNamespaces;

    @CommandLine.Option(names = {"-l", "--selector"}, description = "Selector (label query) to filter on, supports '=', '==', and '!='.(e.g. -l key1=value1,key2=value2). Matching\n" +
            "\tobjects must satisfy all of the specified label constraints.", paramLabel = "selector", required = false)
    public List<String> selectors;

    @CommandLine.Option(names = {"--field-selector"}, description = "Field expression to filter on, supports Apache Camel language expressions, such as groovy(body.flag == true). Matching\n" +
            "\tobjects must satisfy all of the specified field expressions.", paramLabel = "selector", required = false)
    public List<String> fieldSelectors;

    @CommandLine.Option(names = {"--sort"}, description = "Sort by name, kind, state, revision, created_at, created_by, modified_at, modified_by or an indexed field. Add :desc to reverse.", paramLabel = "field[:desc]", required = false)
    public List<String> sorts;

    @CommandLine.Parameters(arity = "1..*", paramLabel = "RESOURCE", description = "KIND[,KIND], KIND NAME..., KIND/NAME... or all for everything in a namespace")
    public String[] resources;
}
