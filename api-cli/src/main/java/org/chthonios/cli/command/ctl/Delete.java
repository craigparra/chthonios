package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.util.List;

/**
 * Deletes named resources, a whole kind in a namespace, or a namespace.
 *
 * @since 1.0.0
 */
@Command(name = "delete",
        description = "Delete resources. Use KIND/NAME or KIND NAME for single resources, KIND for a whole kind, or all for a namespace and everything in it.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Delete extends ResourceCommand {

    @Option(names = {"-l", "--selector"}, description = "with KIND, delete only resources with these labels (e.g. -l key1=value1,key2=value2)", paramLabel = "selector")
    public List<String> selectors;

    @Option(names = "--field-selector", description = "with KIND, delete only resources that match this expression", paramLabel = "selector")
    public List<String> fieldSelectors;

    @Option(names = "--yes", description = "confirm deleting a whole kind or namespace. Without it, the command only shows what it would delete.")
    public boolean confirmed;

    @Parameters(arity = "1..*", paramLabel = "RESOURCE", description = "what to delete")
    public String[] resources;
}
