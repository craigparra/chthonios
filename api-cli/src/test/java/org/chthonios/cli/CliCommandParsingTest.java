package org.chthonios.cli;

import org.chthonios.cli.command.console.ConsoleCli;
import org.chthonios.cli.command.slack.SlackCli;
import org.chthonios.cli.command.web.WebCli;
import org.chthonios.cli.command.console.Decrypt;
import org.chthonios.cli.command.console.Digest;
import org.chthonios.cli.command.console.Encrypt;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure picocli command-tree parsing tests — no Spring context.
 *
 * <p>Constructs {@link CommandLine} instances for each channel root command
 * (ConsoleCli, SlackCli, WebCli) and validates that positional/option arguments
 * are bound to the correct sub-command objects.
 *
 * @since 1.0.0
 */
class CliCommandParsingTest {

    // -----------------------------------------------------------------------
    // ConsoleCli — encrypt
    // -----------------------------------------------------------------------

    @Test
    void consoleCli_encryptWithInlineValue_bindsValueAndDefaultPassphrase() {
        var cli = new CommandLine(new ConsoleCli());
        var result = cli.parseArgs("encrypt", "secretvalue");

        var sub = result.subcommand();
        assertNotNull(sub, "Expected encrypt sub-command to be parsed");
        assertInstanceOf(Encrypt.class, sub.commandSpec().userObject());

        var encrypt = (Encrypt) sub.commandSpec().userObject();
        assertNotNull(encrypt.exclusive, "ArgGroup should be populated");
        assertEquals("secretvalue", encrypt.exclusive.value);
        assertEquals("default", encrypt.passphrase); // default value from base class
    }

    @Test
    void consoleCli_encryptWithPassphraseOption_bindsPassphrase() {
        var cli = new CommandLine(new ConsoleCli());
        var result = cli.parseArgs("encrypt", "--passphrase", "mypass", "secretvalue");

        var encrypt = (Encrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("mypass", encrypt.passphrase);
        assertEquals("secretvalue", encrypt.exclusive.value);
    }

    @Test
    void consoleCli_encryptWithFileFlag_bindsFilepath() {
        var cli = new CommandLine(new ConsoleCli());
        var result = cli.parseArgs("encrypt", "-f", "/tmp/secret.txt");

        var encrypt = (Encrypt)
                result.subcommand().commandSpec().userObject();
        assertNotNull(encrypt.exclusive, "ArgGroup should be populated");
        assertEquals("/tmp/secret.txt", encrypt.exclusive.filepath);
    }

    @Test
    void consoleCli_encryptAlias_parsedSuccessfully() {
        var cli = new CommandLine(new ConsoleCli());
        // "enc" is an alias for "encrypt"
        var result = cli.parseArgs("enc", "val");
        assertNotNull(result.subcommand(), "enc alias should parse as encrypt sub-command");
    }

    // -----------------------------------------------------------------------
    // ConsoleCli — decrypt
    // -----------------------------------------------------------------------

    @Test
    void consoleCli_decryptWithInlineValue_bindsValue() {
        var cli = new CommandLine(new ConsoleCli());
        var result = cli.parseArgs("decrypt", "encryptedvalue");

        assertNotNull(result.subcommand());
        var decrypt = (Decrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("encryptedvalue", decrypt.exclusive.value);
    }

    @Test
    void consoleCli_decryptWithPassphraseOption_bindsPassphrase() {
        var cli = new CommandLine(new ConsoleCli());
        var result = cli.parseArgs("decrypt", "-p", "mypass", "encval");

        var decrypt = (Decrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("mypass", decrypt.passphrase);
        assertEquals("encval", decrypt.exclusive.value);
    }

    // -----------------------------------------------------------------------
    // ConsoleCli — digest
    // -----------------------------------------------------------------------

    @Test
    void consoleCli_digestWithInlineValue_bindsValue() {
        var cli = new CommandLine(new ConsoleCli());
        var result = cli.parseArgs("digest", "plaintext");

        assertNotNull(result.subcommand());
        var digest = (Digest)
                result.subcommand().commandSpec().userObject();
        assertEquals("plaintext", digest.exclusive.value);
    }

    // -----------------------------------------------------------------------
    // SlackCli — encrypt
    // -----------------------------------------------------------------------

    @Test
    void slackCli_encryptWithValue_bindsValue() {
        var cli = new CommandLine(new SlackCli());
        var result = cli.parseArgs("encrypt", "slacksecret");

        assertNotNull(result.subcommand());
        assertInstanceOf(org.chthonios.cli.command.slack.Encrypt.class,
                result.subcommand().commandSpec().userObject());
        var encrypt = (org.chthonios.cli.command.slack.Encrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("slacksecret", encrypt.value);
    }

    @Test
    void slackCli_encryptWithPassphraseOption_bindsPassphrase() {
        var cli = new CommandLine(new SlackCli());
        var result = cli.parseArgs("encrypt", "--passphrase", "slackpass", "val");

        var encrypt = (org.chthonios.cli.command.slack.Encrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("slackpass", encrypt.passphrase);
        assertEquals("val", encrypt.value);
    }

    // -----------------------------------------------------------------------
    // SlackCli — decrypt
    // -----------------------------------------------------------------------

    @Test
    void slackCli_decryptWithValue_bindsValue() {
        var cli = new CommandLine(new SlackCli());
        var result = cli.parseArgs("decrypt", "encval");

        var decrypt = (org.chthonios.cli.command.slack.Decrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("encval", decrypt.value);
    }

    // -----------------------------------------------------------------------
    // SlackCli — digest
    // -----------------------------------------------------------------------

    @Test
    void slackCli_digestWithValue_bindsValue() {
        var cli = new CommandLine(new SlackCli());
        var result = cli.parseArgs("digest", "plainval");

        var digest = (org.chthonios.cli.command.slack.Digest)
                result.subcommand().commandSpec().userObject();
        assertEquals("plainval", digest.value);
    }

    // -----------------------------------------------------------------------
    // WebCli — encrypt
    // -----------------------------------------------------------------------

    @Test
    void webCli_encryptWithValue_bindsValue() {
        var cli = new CommandLine(new WebCli());
        var result = cli.parseArgs("encrypt", "webval");

        assertNotNull(result.subcommand());
        assertInstanceOf(org.chthonios.cli.command.web.Encrypt.class,
                result.subcommand().commandSpec().userObject());
        var encrypt = (org.chthonios.cli.command.web.Encrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("webval", encrypt.value);
    }

    @Test
    void webCli_encryptWithPassphraseShortOption_bindsPassphrase() {
        var cli = new CommandLine(new WebCli());
        var result = cli.parseArgs("encrypt", "-p", "webpass", "val");

        var encrypt = (org.chthonios.cli.command.web.Encrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("webpass", encrypt.passphrase);
        assertEquals("val", encrypt.value);
    }

    // -----------------------------------------------------------------------
    // WebCli — decrypt
    // -----------------------------------------------------------------------

    @Test
    void webCli_decryptWithValue_bindsValue() {
        var cli = new CommandLine(new WebCli());
        var result = cli.parseArgs("decrypt", "webencval");

        var decrypt = (org.chthonios.cli.command.web.Decrypt)
                result.subcommand().commandSpec().userObject();
        assertEquals("webencval", decrypt.value);
    }

    // -----------------------------------------------------------------------
    // WebCli — digest
    // -----------------------------------------------------------------------

    @Test
    void webCli_digestWithValue_bindsValue() {
        var cli = new CommandLine(new WebCli());
        var result = cli.parseArgs("digest", "webplain");

        var digest = (org.chthonios.cli.command.web.Digest)
                result.subcommand().commandSpec().userObject();
        assertEquals("webplain", digest.value);
    }

    // -----------------------------------------------------------------------
    // Command-tree construction — sub-commands are registered
    // -----------------------------------------------------------------------

    @Test
    void consoleCli_hasEncryptSubcommands() {
        var cli = new CommandLine(new ConsoleCli());
        assertNotNull(cli.getSubcommands().get("encrypt"), "encrypt must be registered");
        assertNotNull(cli.getSubcommands().get("decrypt"), "decrypt must be registered");
        assertNotNull(cli.getSubcommands().get("digest"), "digest must be registered");
    }

    @Test
    void slackCli_hasEncryptSubcommands() {
        var cli = new CommandLine(new SlackCli());
        assertNotNull(cli.getSubcommands().get("encrypt"), "encrypt must be registered");
    }

    @Test
    void webCli_hasEncryptSubcommands() {
        var cli = new CommandLine(new WebCli());
        assertNotNull(cli.getSubcommands().get("encrypt"), "encrypt must be registered");
     }

    // -----------------------------------------------------------------------
    // Negative: missing required arg group should throw ParameterException
    // -----------------------------------------------------------------------

    @Test
    void consoleCli_encryptWithNoArgs_throwsParameterException() {
        var cli = new CommandLine(new ConsoleCli());
        org.junit.jupiter.api.Assertions.assertThrows(
                CommandLine.ParameterException.class,
                () -> cli.parseArgs("encrypt"),
                "encrypt with no value or file flag should throw ParameterException"
        );
    }

    @Test
    void slackCli_encryptWithNoArgs_throwsParameterException() {
        var cli = new CommandLine(new SlackCli());
        org.junit.jupiter.api.Assertions.assertThrows(
                CommandLine.ParameterException.class,
                () -> cli.parseArgs("encrypt"),
                "Slack encrypt with no positional arg should throw ParameterException"
        );
    }

    @Test
    void webCli_encryptWithNoArgs_throwsParameterException() {
        var cli = new CommandLine(new WebCli());
        org.junit.jupiter.api.Assertions.assertThrows(
                CommandLine.ParameterException.class,
                () -> cli.parseArgs("encrypt"),
                "Web encrypt with no positional arg should throw ParameterException"
        );
    }

    @Test
    void consoleCli_unknownSubcommand_throwsParameterException() {
        var cli = new CommandLine(new ConsoleCli());
        org.junit.jupiter.api.Assertions.assertThrows(
                CommandLine.UnmatchedArgumentException.class,
                () -> cli.parseArgs("unknowncmd"),
                "Unknown sub-command should throw UnmatchedArgumentException"
        );
    }

    @Test
    void slackHelpListsCtlAndOnlyWhatSlackSupports() {
        var slack = new CommandLine(new SlackCli());
        assertTrue(slack.getUsageMessage(CommandLine.Help.Ansi.OFF).contains("control, ctl, iac"));
        String help = slack.getSubcommands().get("ctl").getUsageMessage(CommandLine.Help.Ansi.OFF);
        for (String command : new String[]{"get", "history", "children", "parent", "delete", "label", "annotate", "move", "run"}) {
            assertTrue(help.matches("(?s).*\\n  " + command + "\\b.*"), command);
        }
        assertFalse(help.toLowerCase().contains("apply"));
    }

    @Test
    void everyCommandAChannelSupportsIsInItsHelp() {
        for (Object cli : new Object[]{new ConsoleCli(), new SlackCli(), new WebCli()}) {
            var root = new CommandLine(cli);
            for (var command : root.getSubcommands().values()) {
                assertFalse(command.getCommandSpec().usageMessage().hidden(), command.getCommandName());
                for (var nested : command.getSubcommands().values()) {
                    assertFalse(nested.getCommandSpec().usageMessage().hidden(), nested.getCommandName());
                }
            }
        }
    }
}
