package org.chthonios.cli.bus;

import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.cli.command.Datastore.Operation;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.datastore.sdk.Datastore;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

import java.util.Set;

/**
 * Runs the {@code datastore} command through the {@link Datastore} client.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class DatastoreCliProcessor extends AbstractCliProcessor {

    private final Datastore datastore;

    DatastoreCliProcessor(Datastore datastore) {
        this.datastore = datastore;
    }

    /** Runs one datastore operation. */
    protected Object execute(CommandLine.ParseResult parsed, org.chthonios.cli.command.Datastore command, Object content,
                             Exchange exchange, String channel) throws Exception {
        var operation = command.operation;
        checkOptions(parsed, operation, options(operation));
        String value = input(command.value, command.file(), content);
        if (operation == Operation.put && StringUtils.isEmpty(value)) throw new BadRequestException("Give put a value.");
        if (operation != Operation.put && value != null) {
            throw new BadRequestException(operation + " takes no value. Give a key with -k.");
        }
        String key = command.key;
        if (options(operation).contains("--key") && StringUtils.isBlank(key)) {
            throw new BadRequestException("Give " + operation + " a key with -k.");
        }

        String namespace = command.namespace;
        String passphrase = command.passphrase;
        String salt = command.salt;
        String iterations = command.iterations();
        Object result = switch (operation) {
            case put -> {
                datastore.put(namespace, passphrase, salt, iterations, key, value);
                yield "Stored " + key + ".";
            }
            case get -> datastore.get(namespace, passphrase, salt, iterations, key).getBody();
            case remove -> datastore.remove(namespace, passphrase, salt, iterations, key).getBody();
            case map -> datastore.map(namespace, passphrase, salt, iterations).getBody();
            case clear -> clear(command);
            case sequence -> {
                if (command.random && !command.mnemonic) throw new BadRequestException("Use --random with --mnemonic.");
                yield datastore.sequence(namespace, passphrase, salt, iterations, command.type,
                        command.mnemonic ? "true" : null, command.random ? "true" : null).getBody();
            }
            case mnemonic -> datastore.mnemonic(salt).getBody();
        };
        return formatResult(channel, result);
    }

    private String clear(org.chthonios.cli.command.Datastore command) throws Exception {
        String namespace = command.namespace;
        if (StringUtils.isBlank(namespace)) throw new BadRequestException("Give clear a namespace with -n.");
        if (command.confirmed) {
            datastore.clear(namespace, command.passphrase, command.salt, command.iterations());
            return "Cleared " + namespace + ".";
        }
        int count = datastore.map(namespace, command.passphrase, command.salt, command.iterations()).getBody().size();
        return "Nothing cleared yet. This would delete " + count + (count == 1 ? " value" : " values")
                + " and every sequence in " + namespace + ". Add --yes to clear it.";
    }

    private static Set<String> options(Operation operation) {
        return switch (operation) {
            case put -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--file", "--key");
            case get, remove -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--key");
            case clear -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--yes");
            case map -> Set.of("--namespace", "--passphrase", "--salt", "--iterations");
            case sequence -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--type", "--mnemonic", "--random");
            case mnemonic -> Set.of("--salt");
        };
    }
}
