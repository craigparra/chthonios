package org.chthonios.cli.bus;

import org.apache.camel.Exchange;
import org.chthonios.cli.command.Algorithms;
import org.chthonios.cli.command.Decrypt;
import org.chthonios.cli.command.Digest;
import org.chthonios.cli.command.Encrypt;
import org.chthonios.encryption.service.EncryptionService;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

/**
 * Runs the {@code encrypt}, {@code decrypt}, {@code digest} and {@code algorithms} commands through the
 * {@link EncryptionService}.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class EncryptionCliProcessor extends AbstractCliProcessor {

    private final EncryptionService encryption;

    EncryptionCliProcessor(EncryptionService encryption) {
        this.encryption = encryption;
    }

    /** Encrypts a value, or the content of a file on the terminal. */
    protected Object encrypt(CommandLine.ParseResult parsed, Encrypt encrypt, Object content, Exchange exchange, String channel)
            throws Exception {
        String value = switch (encrypt) {
            case org.chthonios.cli.command.console.Encrypt console ->
                    input(console.exclusive.value, console.exclusive.filepath, content);
            case org.chthonios.cli.command.slack.Encrypt slack -> slack.value;
            case org.chthonios.cli.command.web.Encrypt web -> web.value;
            default -> throw new IllegalStateException("Unknown channel");
        };
        return formatData(channel, encryption.encrypt(encrypt.passphrase, encrypt.algorithm, value));
    }

    /** Decrypts a value, or the content of a file on the terminal. */
    protected Object decrypt(CommandLine.ParseResult parsed, Decrypt decrypt, Object content, Exchange exchange, String channel)
            throws Exception {
        String value = switch (decrypt) {
            case org.chthonios.cli.command.console.Decrypt console ->
                    input(console.exclusive.value, console.exclusive.filepath, content);
            case org.chthonios.cli.command.slack.Decrypt slack -> slack.value;
            case org.chthonios.cli.command.web.Decrypt web -> web.value;
            default -> throw new IllegalStateException("Unknown channel");
        };
        return formatData(channel, encryption.decrypt(decrypt.passphrase, decrypt.algorithm, value));
    }

    /** Digests a value, or the content of a file on the terminal. */
    protected Object digest(CommandLine.ParseResult parsed, Digest digest, Object content, Exchange exchange, String channel)
            throws Exception {
        String value = switch (digest) {
            case org.chthonios.cli.command.console.Digest console ->
                    input(console.exclusive.value, console.exclusive.filepath, content);
            case org.chthonios.cli.command.slack.Digest slack -> slack.value;
            case org.chthonios.cli.command.web.Digest web -> web.value;
            default -> throw new IllegalStateException("Unknown channel");
        };
        return formatData(channel, encryption.digest(digest.salt, digest.iterations, digest.algorithm, value));
    }

    /** Lists the algorithms that the other commands accept. */
    protected Object algorithms(CommandLine.ParseResult parsed, Algorithms algorithms, Object content, Exchange exchange,
                                String channel) throws Exception {
        var all = encryption.listAlgorithms();
        if (!isText(algorithms.format())) return all;
        var text = new StringBuilder();
        all.forEach((use, names) -> text.append(use).append(":\n  ").append(String.join("\n  ", names)).append('\n'));
        return formatData(channel, text.toString().stripTrailing());
    }
}
