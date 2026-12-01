package org.chthonios.cli.command.console.ctl;

import picocli.CommandLine;

@CommandLine.Command(
        name = "apply",
        aliases = {"create","update"},
        version = {"Chthonios Control (apply) 1.0.0"},
        description = "Apply a resource (upsert)",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = CommandLine.ScopeType.INHERIT)

/**
 * Console-channel variant of the {@code ctl apply} sub-command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.ctl.Apply} with no
 * additional options; inherits scope so passphrase propagates to nested commands.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Apply extends org.chthonios.cli.command.ctl.Apply {

}
