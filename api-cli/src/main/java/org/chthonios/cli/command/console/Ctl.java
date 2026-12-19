package org.chthonios.cli.command.console;

import org.chthonios.cli.command.console.ctl.Apply;
import org.chthonios.cli.command.console.ctl.Get;
import org.chthonios.cli.command.console.ctl.Annotate;
import org.chthonios.cli.command.console.ctl.Children;
import org.chthonios.cli.command.console.ctl.Delete;
import org.chthonios.cli.command.console.ctl.History;
import org.chthonios.cli.command.console.ctl.Label;
import org.chthonios.cli.command.console.ctl.Move;
import org.chthonios.cli.command.console.ctl.Parent;
import org.chthonios.cli.command.console.ctl.Run;
import org.chthonios.cli.command.console.ctl.Transform;
import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command (
        subcommands = {
        CommandLine.HelpCommand.class,
        Apply.class,
        Get.class,
        History.class,
        Children.class,
        Parent.class,
        Delete.class,
        Label.class,
        Annotate.class,
        Move.class,
        Run.class,
        Transform.class,
        },
        name = "control",
        aliases = {"ctl", "iac"},
        description = "Apply and manage resources.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = CommandLine.ScopeType.INHERIT)

/**
 * Console-channel variant of the {@code control} (ctl) command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Ctl} with console-specific
 * sub-commands for managing IAC resources from the terminal, including file input.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Ctl extends org.chthonios.cli.command.Ctl {
}
