package org.chthonios.cli.command.web;

import org.chthonios.cli.command.web.ctl.Get;
import org.chthonios.cli.command.ctl.Children;
import org.chthonios.cli.command.ctl.History;
import org.chthonios.cli.command.ctl.Parent;
import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command (
        subcommands = {
        CommandLine.HelpCommand.class,
        Get.class,
        History.class,
        Children.class,
        Parent.class,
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
 * Web-channel variant of the {@code control} (ctl) command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Ctl} exposing
 * only read commands. The web form accepts plain cross-site posts with cached Basic credentials,
 * so a command that changes anything must not be added here.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Ctl extends org.chthonios.cli.command.Ctl {
}
