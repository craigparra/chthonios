package org.chthonios.cli;

import org.chthonios.cli.bus.CliProcessor;
import org.chthonios.cli.conf.TestConf;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.bus.Headers.CLI_CHANNEL;
import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@link CliProcessor#execute(Exchange, String[], Object)}.
 *
 * <p>Each test constructs a real Spring context via {@link TestConf}, builds a
 * {@link DefaultExchange} with the appropriate {@code CLI_CHANNEL} header, and
 * calls {@link CliProcessor#execute(Exchange, String[], Object)} directly —
 * bypassing the JMS/Camel route. The test only exercises paths that do not
 * require live external services: encryption, help, jwt, and error handling.
 *
 * @since 1.0.0
 */
@ActiveProfiles(PROFILE_UNIT_TEST)
@SpringBootTest(classes = TestConf.class)
class CliProcessorTest {

    @Autowired
    CliProcessor cliProcessor;

    @Autowired
    CamelContext camelContext;

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private Exchange exchangeWithChannel(String channel) {
        Exchange exchange = new DefaultExchange(camelContext);
        exchange.getIn().setHeader(CLI_CHANNEL, channel);
        return exchange;
    }

    // -----------------------------------------------------------------------
    // Encrypt — console channel
    // -----------------------------------------------------------------------

    @Test
    void encrypt_console_returnsEncryptedValue() throws Exception {
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {"encrypt", "secret", "-p", "mypass"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String encrypted = (String) result;
        assertThat(encrypted).isNotBlank();
        // Encrypted value must not equal the plaintext
        assertThat(encrypted.trim()).isNotEqualTo("secret");
    }

    // -----------------------------------------------------------------------
    // Decrypt — console channel (roundtrip verify)
    // -----------------------------------------------------------------------

    @Test
    void decrypt_console_returnsOriginalPlaintext() throws Exception {
        // First encrypt
        Exchange encExchange = exchangeWithChannel("console");
        String encrypted = (String) cliProcessor.execute(encExchange, new String[]{"encrypt", "hello", "-p", "testpass"}, null);

        // Then decrypt
        Exchange decExchange = exchangeWithChannel("console");
        String[] args = {"decrypt", encrypted.trim(), "-p", "testpass"};
        Object result = cliProcessor.execute(decExchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        assertThat(((String) result).trim()).isEqualTo("hello");
    }

    // -----------------------------------------------------------------------
    // Digest — console channel
    // -----------------------------------------------------------------------

    @Test
    void digest_console_returnsDigestHash() throws Exception {
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {"digest", "myvalue", "-s", "mysalt"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String hash = (String) result;
        assertThat(hash).isNotBlank();
        // Hash must not equal the input value
        assertThat(hash.trim()).isNotEqualTo("myvalue");
    }

    // -----------------------------------------------------------------------
    // Encrypt — slack channel (JSON block-kit response)
    // -----------------------------------------------------------------------

    @Test
    void encrypt_slack_returnsJsonBlockKitResponse() throws Exception {
        Exchange exchange = exchangeWithChannel("slack");
        String[] args = {"encrypt", "secretval", "-p", "slackpass"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String response = (String) result;
        // Slack channel must return a JSON block-kit payload
        assertThat(response.trim()).startsWith("{");
        assertThat(response).contains("blocks");
    }

    // -----------------------------------------------------------------------
    // Encrypt — web channel (HTML response)
    // -----------------------------------------------------------------------

    @Test
    void encrypt_web_returnsHtmlResponse() throws Exception {
        Exchange exchange = exchangeWithChannel("web");
        String[] args = {"encrypt", "webvalue", "-p", "webpass"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String response = (String) result;
        // Web channel must return an HTML payload
        assertThat(response).containsIgnoringCase("<html");
    }

    // -----------------------------------------------------------------------
    // Help command — 'help' subcommand
    // -----------------------------------------------------------------------

    @Test
    void help_subcommand_returnsUsageContainingKnownCommands() throws Exception {
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {"help"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String usage = (String) result;
        assertThat(usage).containsIgnoringCase("encrypt");
    }

    // -----------------------------------------------------------------------
    // --help flag on root
    // -----------------------------------------------------------------------

    @Test
    void rootHelp_flag_returnsUsageText() throws Exception {
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {"--help"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String usage = (String) result;
        assertThat(usage).containsIgnoringCase("usage");
    }

    // -----------------------------------------------------------------------
    // --version flag on root
    // -----------------------------------------------------------------------

    @Test
    void rootVersion_flag_returnsVersionString() throws Exception {
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {"--version"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String version = (String) result;
        assertThat(version).isNotBlank();
        // ConsoleCli version is "1.0.3"
        assertThat(version).contains("1.0.3");
    }

    // -----------------------------------------------------------------------
    // Unknown command → error/usage message
    // -----------------------------------------------------------------------

    @Test
    void unknownCommand_returnsErrorOrUsageMessage() throws Exception {
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {"unknownxyz"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String response = (String) result;
        // Should contain an error hint or usage text — not null/blank
        assertThat(response).isNotBlank();
    }

    // -----------------------------------------------------------------------
    // No subcommand (empty args) → root usage text
    // -----------------------------------------------------------------------

    @Test
    void emptyArgs_returnsRootUsageText() throws Exception {
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String usage = (String) result;
        assertThat(usage).isNotBlank();
        // Root usage must mention the command name
        assertThat(usage).containsIgnoringCase("ctl");
    }

    // -----------------------------------------------------------------------
    // JWT command → usage message (stub implementation)
    // -----------------------------------------------------------------------

    @Test
    void jwt_command_returnsUsageMessage() throws Exception {
        // Jwt is NOT in the picocli command tree (commented out) so it will
        // be treated as an unknown command and return an error/usage response.
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {"jwt"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        assertThat((String) result).isNotBlank();
    }

    // -----------------------------------------------------------------------
    // ParameterException — encrypt without required arg group → error message
    // -----------------------------------------------------------------------

    @Test
    void encrypt_missingRequiredArg_returnsErrorMessage() throws Exception {
        // Console encrypt requires an exclusive ArgGroup (value or -f); omitting both
        // causes a picocli ParameterException which CliProcessor catches and formats.
        Exchange exchange = exchangeWithChannel("console");
        String[] args = {"encrypt"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String response = (String) result;
        // The error path returns a non-empty message (either the ParameterException message
        // or the usage text)
        assertThat(response).isNotBlank();
    }

    // -----------------------------------------------------------------------
    // Decrypt — slack channel (JSON block-kit response)
    // -----------------------------------------------------------------------

    @Test
    void decrypt_slack_returnsJsonBlockKitResponse() throws Exception {
        // First encrypt on console to get a ciphertext
        String encrypted = (String) cliProcessor.execute(
                exchangeWithChannel("console"),
                new String[]{"encrypt", "slacksecret", "-p", "slackkey"},
                null);

        Exchange exchange = exchangeWithChannel("slack");
        String[] args = {"decrypt", encrypted.trim(), "-p", "slackkey"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String response = (String) result;
        assertThat(response.trim()).startsWith("{");
    }

    // -----------------------------------------------------------------------
    // Digest — web channel (HTML response)
    // -----------------------------------------------------------------------

    @Test
    void digest_web_returnsHtmlResponse() throws Exception {
        Exchange exchange = exchangeWithChannel("web");
        String[] args = {"digest", "webdigestvalue", "-s", "websalt"};

        Object result = cliProcessor.execute(exchange, args, null);

        assertThat(result).isNotNull().isInstanceOf(String.class);
        String response = (String) result;
        assertThat(response).containsIgnoringCase("<html");
    }
}
