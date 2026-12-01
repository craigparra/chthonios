package org.chthonios.cli.command.ctl;

import picocli.CommandLine;

import java.util.List;

@CommandLine.Command(name = "get",
        version = {"Chthonios Control (get) 1.0.0"},
        description = "Display on or many resources.",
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
public class Get {

    @CommandLine.Option(names = {"-p","--passphrase"}, paramLabel = "passphrase", description = "passphrase", required = false, defaultValue = "default")
    public String passphrase;

    @CommandLine.Option(names = {"-n", "--namespace"}, description = "specifies the namespace", paramLabel = "namespace", required = false)
    public String namespace;

    @CommandLine.Option(names = {"-A", "--all-namespaces"}, description = "If present, list the requested object(s) across all namespaces.", paramLabel = "output format", required = false)
    public boolean allNamespaces;

    @CommandLine.Option(names = {"-l", "--selector"}, description = "Selector (label query) to filter on, supports '=', '==', and '!='.(e.g. -l key1=value1,key2=value2). Matching\n" +
            "\tobjects must satisfy all of the specified label constraints.", paramLabel = "selector", required = false)
    public List<String> selectors;

    @CommandLine.Option(names = {"--field-selector"}, description = "Field expression to filter on, supports Apache Camel language expressions, such as groovy(body.flag == true). Matching\n" +
            "\tobjects must satisfy all of the specified field expressions.", paramLabel = "selector", required = false)
    public List<String> fieldSelectors;

    // paramLabel = "TYPE[.VERSION][.GROUP] [NAME] | TYPE[.VERSION][.GROUP]/NAME ...",
    @CommandLine.Parameters(arity = "1..*",description = "resources to get")
    public String[] resources;
}
