package org.chthonios.cli.bus;

import org.chthonios.cli.command.console.Decrypt;
import org.chthonios.cli.command.console.Digest;
import org.chthonios.cli.command.console.Encrypt;
import org.chthonios.encryption.service.EncryptionService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

/**
 * CLI processor for the {@code encrypt}, {@code decrypt}, and {@code digest} commands.
 *
 * <p>Delegates symmetric encryption, decryption, and HMAC digest operations
 * to the {@link org.chthonios.encryption.service.EncryptionService}.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class EncryptionCliProcessor extends AbstractCliProcessor {

    @Autowired
    EncryptionService encryptionService;

    /**
     * Executes the {@code encrypt} command.
     *
     * @param sub     the parsed sub-command result
     * @param encrypt the {@code encrypt} command object carrying the passphrase and value
     * @param content optional file content to encrypt when using the {@code -f} option
     * @param channel the target channel
     * @return the encrypted value formatted for the channel
     * @throws Exception if encryption fails
     */
    protected Object execute(CommandLine.ParseResult sub, org.chthonios.cli.command.Encrypt encrypt, Object content, String channel) throws Exception {
        String result = "";
        if (encrypt instanceof Encrypt) {
            var cenc = (Encrypt) encrypt;
            if (cenc.exclusive != null && StringUtils.isNotEmpty(cenc.exclusive.value)) {
                result = encryptionService.encrypt(encrypt.passphrase, cenc.exclusive.value);
            } else if (cenc.exclusive != null && StringUtils.isNotEmpty(cenc.exclusive.filepath)) {
                result = encryptionService.encrypt(encrypt.passphrase, content != null ? content.toString() : "");
            }
        } else if (encrypt instanceof org.chthonios.cli.command.web.Encrypt) {
            var wenc = (org.chthonios.cli.command.web.Encrypt) encrypt;
            result = encryptionService.encrypt(encrypt.passphrase, wenc.value);

        } else if (encrypt instanceof org.chthonios.cli.command.slack.Encrypt) {
            var senc = (org.chthonios.cli.command.slack.Encrypt) encrypt;
            result = encryptionService.encrypt(encrypt.passphrase, senc.value);
        } else {
            result = sub.commandSpec().commandLine().getUsageMessage();
            return formatChannelResponse(channel, result, true);
        }
        return formatChannelResponse(channel, result);
    }

    /**
     * Executes the {@code decrypt} command.
     *
     * @param sub     the parsed sub-command result
     * @param decrypt the {@code decrypt} command object carrying the passphrase and value
     * @param content optional file content to decrypt when using the {@code -f} option
     * @param channel the target channel
     * @return the decrypted value formatted for the channel
     * @throws Exception if decryption fails
     */
    protected Object execute(CommandLine.ParseResult sub, org.chthonios.cli.command.Decrypt decrypt, Object content, String channel) throws Exception {
        String result = "";
        if (decrypt instanceof Decrypt) {
            var cdec = (Decrypt) decrypt;
            if (cdec.exclusive != null && StringUtils.isNotEmpty(cdec.exclusive.value)) {
                result = encryptionService.decrypt(decrypt.passphrase, cdec.exclusive.value);
            } else if (cdec.exclusive != null && StringUtils.isNotEmpty(cdec.exclusive.filepath)) {
                result = encryptionService.decrypt(decrypt.passphrase, content != null ? content.toString() : "");
            }
        } else if (decrypt instanceof org.chthonios.cli.command.web.Decrypt) {
            var wdec = (org.chthonios.cli.command.web.Decrypt) decrypt;
            result = encryptionService.decrypt(decrypt.passphrase, wdec.value);

        } else if (decrypt instanceof org.chthonios.cli.command.slack.Decrypt) {
            var sdec = (org.chthonios.cli.command.slack.Decrypt) decrypt;
            result = encryptionService.decrypt(decrypt.passphrase, sdec.value);
        } else {
            result = sub.commandSpec().commandLine().getUsageMessage();
            return formatChannelResponse(channel, result, true);
        }
        return formatChannelResponse(channel, result);
    }

    protected Object execute(CommandLine.ParseResult sub, org.chthonios.cli.command.Digest digest, Object content, String channel) throws Exception {
        String result = "";
        if (digest instanceof Digest) {
            var cdig = (Digest) digest;
            if (cdig.exclusive != null && StringUtils.isNotEmpty(cdig.exclusive.value)) {
                result = encryptionService.digest(digest.salt, digest.iterations, cdig.exclusive.value);
            } else if (cdig.exclusive != null && StringUtils.isNotEmpty(cdig.exclusive.filepath)) {
                result = encryptionService.digest(digest.salt, digest.iterations, content != null ? content.toString() : "");
            }
        } else if (digest instanceof org.chthonios.cli.command.web.Digest) {
            var wdig = (org.chthonios.cli.command.web.Digest) digest;
            result = encryptionService.digest(digest.salt, digest.iterations, wdig.value);

        } else if (digest instanceof org.chthonios.cli.command.slack.Digest) {
            var sdig = (org.chthonios.cli.command.slack.Digest) digest;
            result = encryptionService.digest(digest.salt, digest.iterations, sdig.value);
        } else {
            result = sub.commandSpec().commandLine().getUsageMessage();
            return formatChannelResponse(channel, result, true);
        }
        return formatChannelResponse(channel, result);
    }

}
