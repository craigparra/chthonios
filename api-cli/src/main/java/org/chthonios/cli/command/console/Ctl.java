package org.chthonios.cli.command.console;

import org.chthonios.cli.command.console.ctl.Apply;
import org.chthonios.cli.command.console.ctl.Get;
import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command (
        subcommands = {
        CommandLine.HelpCommand.class,
        Apply.class,
        Get.class,
        },
        name = "control",
        aliases = {"ctl", "iac"},
        version = {"Chthonios Control (Integration as Code) 1.3.1"},
        description = "Apply and manage resources.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = CommandLine.ScopeType.INHERIT,
        hidden = true)

/**
 * Console-channel variant of the {@code control} (ctl) command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Ctl} with console-specific
 * sub-commands ({@code apply} and {@code get}) for managing IAC resources from the terminal.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Ctl extends org.chthonios.cli.command.Ctl {
}
