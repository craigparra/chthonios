package org.chthonios.encryption.bus;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.encryption.service.EncryptionService;
import org.apache.camel.Exchange;
import org.jasypt.exceptions.EncryptionOperationNotPossibleException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;


import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;
import static java.lang.String.join;

/**
 * <p>Route definitions for accessing the {@link org.chthonios.encryption.service.EncryptionService}.</p>
 * <p>PUBLIC.QUEUE.SERVICE.ENCRYPTION.V1</p>
 *
 * @since 1.0.0
 */
@Component(ENCRYPTION_ROUTES)
public class EncryptionRoutes extends AbstractProcessor {

    Logger logger = LoggerFactory.getLogger(EncryptionRoutes.class);

    @Value(ENCRYPTION_QUEUE_ID)
    private String id;
    @Value(ENCRYPTION_QUEUE_URI)
    private String uri;

    @Value(ENCRYPTION_DEFAULT_PASSPHRASE)
    private String defaultPassphrase;
    @Value(ENCRYPTION_DEFAULT_SALT)
    private String defaultSalt;
    @Value(ENCRYPTION_DEFAULT_ITERATIONS)
    private String defaultIterations;

    private final EncryptionService encryptionService;

    public EncryptionRoutes(EncryptionService encryptionService) {
        this.encryptionService = encryptionService;
    }

    @Override
    /**
     * Configures the {@code PUBLIC.QUEUE.SERVICE.ENCRYPTION.V1} Camel route.
     *
     * <p>The route performs the following steps:
     * <ol>
     *   <li>Applies global exception handling via {@code EXCEPTION_PROCESSOR}.</li>
     *   <li>Attaches a correlation ID via {@code CORRELATION_PROCESSOR}.</li>
     *   <li>Resolves defaults for passphrase, salt, iterations, and operation using Groovy header expressions.</li>
     *   <li>Delegates the exchange to {@link #process(Exchange)} for operation dispatch.</li>
     *   <li>Removes sensitive encryption headers from the reply.</li>
     * </ol>
     *
     * @throws Exception if the route definition fails to load
     */
    public void configure() throws Exception {
        onException(Exception.class)
                .process(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.uri)
                .id(this.id)
                .description("Chthonios Encryption Service")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .setHeader(ENCRYPTION_PASSPHRASE).groovy(format("headers['%s']?:'%s'",ENCRYPTION_PASSPHRASE,this.defaultPassphrase))
                .setHeader(ENCRYPTION_SALT).groovy(format("headers['%s']?:'%s'",ENCRYPTION_SALT, this.defaultSalt))
                .setHeader(ENCRYPTION_ITERATIONS).groovy(format("headers['%s']?:'%s'",ENCRYPTION_ITERATIONS,this.defaultIterations))
                .setHeader(ENCRYPTION_OPERATION).groovy(format("headers['%s']?:'%s'",ENCRYPTION_OPERATION,ENCRYPTION_OPERATION_ENCRYPT))
                .process(this)
                .removeHeader(ENCRYPTION_PASSPHRASE)
                .removeHeader(ENCRYPTION_SALT)
                .removeHeader(ENCRYPTION_ITERATIONS);
    }

    /**
     * Dispatches the inbound Camel exchange to the appropriate {@link EncryptionService} operation based on
     * the value of the {@code x-chth-encryption-operation} header.
     *
     * <p>Supported operation values: {@code encrypt}, {@code decrypt}, {@code digest}, {@code algorithms}.
     * If the operation header is absent or unrecognised, an error is written to the exchange body and
     * exception headers are set.  {@link org.jasypt.exceptions.EncryptionOperationNotPossibleException}
     * is caught explicitly to surface a descriptive error when decryption fails due to an incorrect passphrase.</p>
     *
     * @param exchange the Camel message exchange carrying the operation header and body
     * @throws Exception if the delegated service call fails with an unexpected error
     */
    public void process(Exchange exchange) throws Exception {

        try {
            if (exchange.getMessage().getHeader(ENCRYPTION_OPERATION) != null) {
                logger.info("Processing {} {} operation \"{}\".",
                        CORRELATION_ID,
                        exchange.getMessage().getHeader(CORRELATION_ID),
                        exchange.getMessage().getHeader(ENCRYPTION_OPERATION));

                switch ((String) exchange.getMessage().getHeader(ENCRYPTION_OPERATION)) {

                    case ENCRYPTION_OPERATION_ENCRYPT:
                        setBody(exchange,
                                this.encryptionService.encrypt(
                                        (String) exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                                        (String) exchange.getMessage().getHeader(ENCRYPTION_ALGORITHM),
                                        getBody(exchange, new TypeReference<>(){})));
                        break;
                    case ENCRYPTION_OPERATION_DECRYPT:
                        setBody(exchange,
                                this.encryptionService.decrypt(
                                        (String) exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                                        (String) exchange.getMessage().getHeader(ENCRYPTION_ALGORITHM),
                                        getBody(exchange, new TypeReference<>(){})));
                        break;
                    case ENCRYPTION_OPERATION_DIGEST:
                        setBody(exchange,
                                this.encryptionService.digest(
                                        (String) exchange.getMessage().getHeader(ENCRYPTION_SALT),
                                        Integer.parseInt((String) exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)),
                                        (String) exchange.getMessage().getHeader(ENCRYPTION_ALGORITHM),
                                        getBody(exchange, new TypeReference<>(){})));
                        break;
                    case ENCRYPTION_OPERATION_ALGORITHMS:
                        setBody(exchange, this.encryptionService.listAlgorithms());
                        break;
                    default:
                        exchange.getMessage().setHeader(EXCEPTION, "EncryptionOperationSetIncorrectly");
                        exchange.getMessage().setHeader(EXCEPTION_MESSAGE, format("Header %s value (%s) not one of [%s].",
                                ENCRYPTION_OPERATION, exchange.getMessage().getHeader(ENCRYPTION_OPERATION),
                                join("|",
                                        ENCRYPTION_OPERATION_ALGORITHMS,
                                        ENCRYPTION_OPERATION_DECRYPT,
                                        ENCRYPTION_OPERATION_DIGEST,
                                        ENCRYPTION_OPERATION_ENCRYPT))
                        );
                        exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
                        break;
                }
                logger.info("Completed {} {} operation \"{}\".",
                        CORRELATION_ID,
                        exchange.getMessage().getHeader(CORRELATION_ID),
                        exchange.getMessage().getHeader(ENCRYPTION_OPERATION));
            } else {
                exchange.getMessage().setHeader(EXCEPTION, "EncryptionOperationNotSet");
                exchange.getMessage().setHeader(EXCEPTION_MESSAGE, format("Header %s not set.",ENCRYPTION_OPERATION));
                exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
            }
        } catch (EncryptionOperationNotPossibleException encryptionOperationNotPossibleException) {
            logger.error("Processing {} {} failed. The encryption operation was not possible, most likely an incorrect decrypt passphrase.",
                    CORRELATION_ID,
                    exchange.getMessage().getHeader(CORRELATION_ID));

            exchange.getMessage().setHeader(EXCEPTION, "EncryptionOperationNotPossible");
            exchange.getMessage().setHeader(EXCEPTION_MESSAGE, "The encryption operation was not possible, most likely an incorrect decrypt passphrase.");
            exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
        }
    }

}
