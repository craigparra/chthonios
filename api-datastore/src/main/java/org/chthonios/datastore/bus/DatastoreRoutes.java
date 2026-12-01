package org.chthonios.datastore.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.datastore.service.DatastoreService;
import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.bus.Headers.DATASTORE_NAMESPACE;
import static org.chthonios.core.conf.Components.CORRELATION_PROCESSOR;
import static org.chthonios.core.conf.Components.EXCEPTION_PROCESSOR;
import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;

/**
 * <p>Route definitions for accessing the {@link org.chthonios.datastore.service.DatastoreService}.</p>
 * <p>
 *   PUBLIC.QUEUE.SERVICE.DATASTORE.V1
 * </p>
 *
 * @since 1.0.0
 */
@Component
public class DatastoreRoutes extends AbstractProcessor {

    @Value(DATASTORE_QUEUE_ID) private String id;
    @Value(DATASTORE_ITERATIONS_DEFAULT) private String defaultIterations;
    @Value(DATASTORE_NAMESPACE_DEFAULT) private String defaultNamespace;
    @Value(DATASTORE_QUEUE_URI) private String uri;
    @Value(DATASTORE_SEQUENCE_TYPE_DEFAULT) private String defaultSequenceType;

    Logger logger = LoggerFactory.getLogger(DatastoreRoutes.class);

    @Autowired
    DatastoreService datastoreService;

    @Override
    /**
     * Configures the {@code PUBLIC.QUEUE.SERVICE.DATASTORE.V1} Camel route.
     *
     * <p>The route performs the following steps:
     * <ol>
     *   <li>Applies global exception handling via {@code EXCEPTION_PROCESSOR}.</li>
     *   <li>Attaches a correlation ID via {@code CORRELATION_PROCESSOR}.</li>
     *   <li>Resolves default values for namespace, sequence type, encryption passphrase, salt,
     *       and iterations using Groovy header expressions.</li>
     *   <li>Delegates the exchange to {@link #process(Exchange)} for operation dispatch.</li>
     *   <li>Removes sensitive encryption headers from the reply.</li>
     * </ol>
     *
     * @throws Exception if the route definition fails to load
     */
    public void configure() throws Exception {
        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.uri)
                .id(this.id)
                .description("Chthonios Datastore Service")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .setHeader(DATASTORE_NAMESPACE).groovy("headers['"+DATASTORE_NAMESPACE+"']?:'"+this.defaultNamespace+"'")
                .setHeader(DATASTORE_SEQUENCE_TYPE).groovy("headers['"+DATASTORE_SEQUENCE_TYPE+"']?:'"+this.defaultSequenceType+"'")
                .setHeader(ENCRYPTION_PASSPHRASE).groovy("headers['"+ENCRYPTION_PASSPHRASE+"']?:headers['"+DATASTORE_NAMESPACE+"']")
                .setHeader(ENCRYPTION_SALT).groovy("headers['"+ENCRYPTION_SALT+"']?:headers['"+DATASTORE_NAMESPACE+"']")
                .setHeader(ENCRYPTION_ITERATIONS).groovy("headers['"+ENCRYPTION_ITERATIONS+"']?:'"+this.defaultIterations+"'")
                .process(this)
                .removeHeader(ENCRYPTION_PASSPHRASE)
                .removeHeader(ENCRYPTION_SALT)
                .removeHeader(ENCRYPTION_ITERATIONS);

    }

    /**
     * Dispatches the inbound Camel exchange to the appropriate {@link DatastoreService} operation based on
     * the value of the {@code x-chth-datastore-operation} header.
     *
     * <p>Supported operation values: {@code put}, {@code get}, {@code remove}, {@code clear},
     * {@code map}, {@code sequence}, {@code mnemonic}. If the operation header is absent or
     * unrecognised, an error is written to the exchange body and exception headers are set.</p>
     *
     * @param exchange the Camel message exchange carrying the operation header and body
     * @throws Exception if the delegated service call fails
     */
    public void process(Exchange exchange) throws Exception {

        if (StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(DATASTORE_OPERATION)))
        {
            logger.info("Processing "+CORRELATION_ID+exchange.getMessage().getHeader(CORRELATION_ID)+" operation \""+exchange.getMessage().getHeader(DATASTORE_OPERATION)+"\".");

            String result = "";
            switch ((String)exchange.getMessage().getHeader(DATASTORE_OPERATION)) {
                case DATASTORE_OPERATION_PUT:
                    datastoreService.put(
                            (String)exchange.getMessage().getHeader(DATASTORE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            (String)exchange.getMessage().getHeader(DATASTORE_KEY),
                            unmarshallBodyToPlainString(exchange)
                    );
                    break ;
                case DATASTORE_OPERATION_GET:
                    result = datastoreService.get(
                            (String)exchange.getMessage().getHeader(DATASTORE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            (String)exchange.getMessage().getHeader(DATASTORE_KEY)
                    );
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case DATASTORE_OPERATION_REMOVE:
                    result = datastoreService.remove(
                            (String)exchange.getMessage().getHeader(DATASTORE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            (String)exchange.getMessage().getHeader(DATASTORE_KEY)
                    );
                    setBody(exchange,result);
                    break ;
                case DATASTORE_OPERATION_CLEAR:
                    datastoreService.clear(
                            (String)exchange.getMessage().getHeader(DATASTORE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                    );
                    break ;
                case DATASTORE_OPERATION_MAP:

                    Map<String,Object> map  = datastoreService.map(
                            (String)exchange.getMessage().getHeader(DATASTORE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                    );
                    setBody(exchange,map);
                    break ;
                case DATASTORE_OPERATION_SEQUENCE:
                    result = datastoreService.increment(
                            (String)exchange.getMessage().getHeader(DATASTORE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            (String)exchange.getMessage().getHeader(DATASTORE_SEQUENCE_TYPE),
                            (String)exchange.getMessage().getHeader(DATASTORE_SEQUENCE_MNEMONIC),
                            Boolean.parseBoolean((String)exchange.getMessage().getHeader(DATASTORE_SEQUENCE_MNEMONIC_RANDOM))
                    );
                    setBody(exchange,result);
                    break ;
                case DATASTORE_OPERATION_MNEMONIC:
                    result = datastoreService.mnemonic((String)exchange.getMessage().getHeader(DATASTORE_SEQUENCE_MNEMONIC_SALT));
                    setBody(exchange,result);
                    break ;
                default:
                    exchange.getMessage().setHeader(EXCEPTION,"DatastoreOperationSetIncorrectly");
                    exchange.getMessage().setHeader(EXCEPTION_MESSAGE,"Header "+DATASTORE_OPERATION+" value ("+exchange.getMessage().getHeader(DATASTORE_OPERATION)+") not one of [put|get|remove|clear|map|sequence|mnemonic]");
                    exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
                    break;
            }
            logger.info("Completed "+CORRELATION_ID+exchange.getMessage().getHeader(CORRELATION_ID)+" operation \""+exchange.getMessage().getHeader(DATASTORE_OPERATION)+"\".");

        } else {
            exchange.getMessage().setHeader(EXCEPTION,"DatastoreOperationNotSet");
            exchange.getMessage().setHeader(EXCEPTION_MESSAGE,"Header "+DATASTORE_OPERATION+" not set");
            exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
        }
    }

}
