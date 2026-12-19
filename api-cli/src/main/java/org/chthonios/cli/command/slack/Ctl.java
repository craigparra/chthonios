package org.chthonios.cli.command.slack;

import org.chthonios.cli.command.web.ctl.Get;
import org.chthonios.cli.command.ctl.Annotate;
import org.chthonios.cli.command.ctl.Children;
import org.chthonios.cli.command.ctl.Delete;
import org.chthonios.cli.command.ctl.History;
import org.chthonios.cli.command.ctl.Label;
import org.chthonios.cli.command.ctl.Move;
import org.chthonios.cli.command.ctl.Parent;
import org.chthonios.cli.command.ctl.Run;
import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command (
        subcommands = {
        CommandLine.HelpCommand.class,
        Get.class,
        History.class,
        Children.class,
        Parent.class,
        Delete.class,
        Label.class,
        Annotate.class,
        Move.class,
        Run.class,
        },
        name = "control",
        aliases = {"ctl", "iac"},
        description = "Apply and manage resources.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = CommandLine.ScopeType.INHERIT,
        hidden = true)

/**
 * Slack-channel variant of the {@code control} (ctl) command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Ctl} exposing
 * every sub-command that needs no file.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Ctl extends org.chthonios.cli.command.Ctl {
}
