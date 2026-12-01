package org.chthonios.core.bus;

import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.http.base.HttpOperationFailedException;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.HTTP_EXCEPTION_PROCESSOR;

/**
 * <p>Processor that captures exceptions Apache Camel HTTP component errors in a generalised onException block pattern
 * and attaches them to headers for propagating back across the remote exchange.</p>
 *
 * <p>onException blocks need to continue, so that error messages are always returned to the caller,
 * otherwise dropped messages hide the remote error.</p>
 *
 * @since 1.0.0
 */
@Component (value = HTTP_EXCEPTION_PROCESSOR)
public class HttpOperationFailedExceptionProcessor implements Processor {

    Logger logger = LoggerFactory.getLogger(HttpOperationFailedExceptionProcessor.class);

    /**
     * Processes an exchange by extracting the {@link HttpOperationFailedException} from the caught
     * exception property and mapping the HTTP response body, status code, and status text onto
     * Camel message headers for propagation back to the caller.
     *
     * @param exchange The Camel {@link Exchange} containing the caught HTTP exception
     * @throws Exception If processing fails
     */
    public void process(Exchange exchange) throws Exception {
        HttpOperationFailedException caused = (HttpOperationFailedException)exchange.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class);
        exchange.getMessage().setHeader(EXCEPTION_HTTP_RESPONSE,caused.getResponseBody());
        exchange.getMessage().setHeader(EXCEPTION_HTTP_RESPONSE_CODE,caused.getHttpResponseCode());
        exchange.getMessage().setHeader(EXCEPTION_HTTP_RESPONSE_STATUS,caused.getHttpResponseStatus());
        if (StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(EXCEPTION_HTTP_RESPONSE))) {
            logger.error("HTTP request returned error response: {}", exchange.getMessage().getHeader(EXCEPTION_HTTP_RESPONSE_STATUS));
        }
    }
}
