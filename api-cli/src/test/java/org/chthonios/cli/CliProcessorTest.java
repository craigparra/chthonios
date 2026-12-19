package org.chthonios.cli;

import org.chthonios.cli.bus.CliProcessor;
import org.chthonios.cli.conf.TestConf;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.sdk.BuildVersion;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.bus.Headers.CLI_CHANNEL;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
@ActiveProfiles(PROFILE_IN_MEMORY)
@SpringBootTest(classes = TestConf.class)
class CliProcessorTest {

    @Autowired
    CliProcessor cliProcessor;

    @Autowired
    CamelContext camelContext;

    @Autowired
    BuildVersion buildVersion;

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
        assertThat(version.strip()).isEqualTo("ctl " + buildVersion);
    }

    // -----------------------------------------------------------------------
    // Unknown command → error/usage message
    // -----------------------------------------------------------------------

    @Test
    void unknownCommand_failsOnTheConsoleAndIsReadableElsewhere() throws Exception {
        // A console caller needs a failure it can detect; chat and web callers need text they can read.
        assertThatThrownBy(() -> cliProcessor.execute(exchangeWithChannel("console"), new String[]{"unknownxyz"}, null))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("unknownxyz");
        for (String channel : new String[]{"slack", "web"}) {
            assertThat((String) cliProcessor.execute(exchangeWithChannel(channel), new String[]{"unknownxyz"}, null))
                    .contains("unknownxyz");
        }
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

    @Test
    void encryptionTakesAnAlgorithmAndListsThem() throws Exception {
        var algorithms = (java.util.Map<?, ?>) cliProcessor.execute(exchangeWithChannel("console"),
                new String[]{"algorithms", "-o", "json"}, null);
        assertThat(algorithms.toString()).contains("PBEWITHHMACSHA512ANDAES_256", "SHA-512");
        String text = (String) cliProcessor.execute(exchangeWithChannel("console"), new String[]{"algorithms"}, null);
        assertThat(text).contains("PBEWITHHMACSHA512ANDAES_256", "SHA-512");

        String encrypted = (String) cliProcessor.execute(exchangeWithChannel("console"),
                new String[]{"encrypt", "hello", "-p", "pass", "-a", "PBEWITHMD5ANDDES"}, null);
        assertThat(cliProcessor.execute(exchangeWithChannel("console"),
                new String[]{"decrypt", encrypted, "-p", "pass", "--algorithm", "PBEWITHMD5ANDDES"}, null)).isEqualTo("hello");
        assertThat(cliProcessor.execute(exchangeWithChannel("console"), new String[]{"digest", "hello", "-a", "MD5"}, null))
                .isNotEqualTo(cliProcessor.execute(exchangeWithChannel("console"), new String[]{"digest", "hello", "-a", "SHA-512"}, null));
    }

    @Test
    void aJsonFileIsEncryptedAsJson() throws Exception {
        // The HTTP layer has already parsed a .json file.
        String encrypted = (String) cliProcessor.execute(exchangeWithChannel("console"),
                new String[]{"encrypt", "-f", "a.json"}, java.util.Map.of("a", 1));
        assertThat(cliProcessor.execute(exchangeWithChannel("console"), new String[]{"decrypt", encrypted}, null))
                .isEqualTo("{\"a\":1}");
    }

    @Test
    void cacheWorksAgainstTheRealService() throws Exception {
        assertThat(cache("put", "-k", "colour", "blue")).isEqualTo("Stored colour.");
        assertThat(cache("get", "-k", "colour")).isEqualTo("blue");
        assertThat(cache("put", "-k", "zip", "0800")).isEqualTo("Stored zip.");
        assertThat(cache("get", "-k", "zip")).isEqualTo("0800");
        assertThat(cache("remove", "-k", "colour")).isEqualTo("blue");
        assertThat(cache("get", "-k", "colour")).isEqualTo("");
        assertThat(cache("remove", "-k", "colour")).isEqualTo("");
        cache("push", "one");
        cache("push", "two");
        cache("add", "-i", "1", "between");
        assertThat(cache("size")).isEqualTo(3);
        assertThat(cache("list")).isEqualTo(java.util.List.of("one", "between", "two"));
        assertThat(cache("get", "-i", "1")).isEqualTo("between");
        assertThat(cache("pop")).isEqualTo("two");
        assertThat(cache("dequeue")).isEqualTo("one");
        cache("clear");
        assertThat(cache("size")).isEqualTo(0);

        String key = (String) cliProcessor.execute(exchangeWithChannel("console"), new String[]{"cache", "stash", "hunter2"}, null);
        assertThat(cliProcessor.execute(exchangeWithChannel("console"), new String[]{"cache", "unstash", "-k", key}, null))
                .isEqualTo("hunter2");
        assertThatThrownBy(() -> cliProcessor.execute(exchangeWithChannel("console"),
                new String[]{"cache", "unstash", "-k", key}, null)).hasMessageContaining("already used");
    }

    private Object cache(String operation, String... rest) throws Exception {
        var args = new java.util.ArrayList<>(java.util.List.of("cache", operation, "-n", "cli-test", "-p", "pass"));
        args.addAll(java.util.List.of(rest));
        return cliProcessor.execute(exchangeWithChannel("console"), args.toArray(String[]::new), null);
    }

    // -----------------------------------------------------------------------
    // ParameterException — encrypt without required arg group → error message
    // -----------------------------------------------------------------------

    @Test
    void encrypt_missingRequiredArg_fails() throws Exception {
        assertThatThrownBy(() -> cliProcessor.execute(exchangeWithChannel("console"), new String[]{"encrypt"}, null))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("value");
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

    @Test
    void aMistypedCommandSuggestsTheRightOne() throws Exception {
        assertThatThrownBy(() -> cliProcessor.execute(exchangeWithChannel("console"), new String[]{"encrpt"}, null))
                .hasMessageContaining("encrypt");
    }

    @Test
    void everyCommandReportsTheBuildVersion() throws Exception {
        for (String channel : new String[]{"console", "slack", "web"}) {
            assertThat((String) cliProcessor.execute(exchangeWithChannel(channel), new String[]{"digest", "-V"}, null))
                    .contains("ctl digest " + buildVersion);
            assertThat((String) cliProcessor.execute(exchangeWithChannel(channel),
                    new String[]{"ctl", "get", "--version"}, null)).contains("ctl get " + buildVersion);
        }
    }
}
