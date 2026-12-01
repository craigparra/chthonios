package org.chthonios.cli.command.slack;

import picocli.CommandLine.Command;
import picocli.CommandLine.HelpCommand;

@Command (
        subcommands = {
        HelpCommand.class,
        Encrypt.class,
        Decrypt.class,
        Digest.class,
        Ctl.class
//        Jwt.class
        },
 name = "ctl",
 version = {"1.0.3"},
 footer = "Chthonios",
 description = "Execute Chthonios commands from Slack.",
 usageHelpWidth = 256,
 usageHelpAutoWidth = false,
 mixinStandardHelpOptions = true
)
/**
 * Root picocli command class for the Chthonios Slack channel CLI.
 *
 * <p>Aggregates all Slack-channel sub-commands (encrypt, decrypt, digest, ctl)
 *  and configures Mrkdwn formatting for Slack output.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class SlackCli {
}
