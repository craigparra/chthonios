package org.chthonios.cli.command.ctl;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * Rewrites a resource with a transformer expression.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Command(name = "transform",
        description = "Rewrite a resource with an expression and save the result.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Transform extends ResourceCommand {

    @Parameters(index = "0", paramLabel = "KIND/NAME", description = "the resource")
    public String resource;

    // IAC applies one expression to a resource, so a list would silently lose the rest.
    @Parameters(index = "1", paramLabel = "EXPRESSION", description = "returns the new resource, such as 'groovy(body.spec.size = 2; body)'")
    public String expression;

    @Option(names = "--dry-run", description = "check the request without changing anything")
    public boolean dryRun;
}
