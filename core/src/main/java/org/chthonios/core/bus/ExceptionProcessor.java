package org.chthonios.core.bus;

import org.chthonios.core.lang.InteractiveLoginRequiredException;
import org.chthonios.core.lang.RemoteException;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.EXCEPTION_PROCESSOR;

/**
 * <p>Processor that captures exceptions Apache Camel in a generalised onException block pattern
 * and attaches it to headers for propagating back across the remote exchange.</p>
 *
 * <p>onException blocks need to continue, so that error messages are always returned to the caller,
 * otherwise dropped messages hide the remote error.</p>
 *
 * @since 1.0.0
 */
@Component(value = EXCEPTION_PROCESSOR)
public class ExceptionProcessor implements Processor {

    Logger logger = LoggerFactory.getLogger(ExceptionProcessor.class);

    /**
     * Processes an exchange by capturing the caught exception and serialising its details
     * into Camel message headers ({@code x-chth-exception}, {@code x-chth-exception-message},
     * {@code x-chth-exception-trace}) for propagation back to the caller. Suppresses
     * logging for expected exception types via {@link org.chthonios.core.lang.ExceptionUtils}.
     *
     * @param exchange The Camel {@link Exchange} containing the caught exception
     */
    public void process(Exchange exchange) {
        Throwable caused = exchange.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class);

        String exClassName;
        if (caused.getClass().getName().equals(RemoteException.class.getName())){
            exClassName = ((RemoteException) caused).getRemoteExceptionName();
        } else {
            exClassName = caused.getClass().getName();
        }

        exchange.getMessage().setHeader(EXCEPTION, exClassName);
        if (InteractiveLoginRequiredException.class.getName().equals(exClassName)) {
            // Only the exception type carries the internal reason. Never relay a nested trace or message.
            exchange.getMessage().setBody(InteractiveLoginRequiredException.MESSAGE);
            exchange.getMessage().setHeader(EXCEPTION_MESSAGE, InteractiveLoginRequiredException.MESSAGE);
            exchange.getMessage().removeHeader(EXCEPTION_TRACE);
            return;
        }
        exchange.getMessage().setBody(ExceptionUtils.getStackTrace(caused));
        exchange.getMessage().setHeader(EXCEPTION_MESSAGE, caused != null ? caused.getMessage() :"No exception message provided, see trace.");
        exchange.getMessage().setHeader(EXCEPTION_TRACE,exchange.getMessage().getBody());
        if (org.chthonios.core.lang.ExceptionUtils.loggingIsNotSuppressedFor(caused)){
            logger.error("Unexpected exception occurred for {} {}.  Header {} set, trace is: {}", CORRELATION_ID, exchange.getMessage().getHeader(CORRELATION_ID), EXCEPTION,exchange.getMessage().getBody());
        }
    }
}
