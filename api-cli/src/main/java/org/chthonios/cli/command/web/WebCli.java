package org.chthonios.cli.command.web;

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
 footer = "\n<strong style=\"color:cyan\">Chthonios </strong>",
 description = "Execute <strong style=\"color:cyan\">Chthonios</strong> commands from the&nbsp;console.",
 usageHelpWidth = 256,
 usageHelpAutoWidth = false,
 mixinStandardHelpOptions = true
)
/**
 * Root picocli command class for the Chthonios web channel CLI.
 *
 * <p>Aggregates all web-channel sub-commands (encrypt, decrypt, digest, ctl)
 *  and configures HTML colour rendering for browser output.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class WebCli {
}
