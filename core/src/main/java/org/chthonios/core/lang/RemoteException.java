package org.chthonios.core.lang;

import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.AbstractClient;
import org.apache.commons.lang3.StringUtils;

/**
 * <p>Exception thrown on the client side of a remote bus call from subclasses of
 * {@link AbstractClient}.</p>
 *
 * <p>The exception wraps the details of the remote (server side) exception caught and
 * returned as exception headers during the remote.</p>
 *
 * <p>The exception path equivalent of {@link RemoteExchange}.</p>
 *
 * @since 1.0.0
 */
public class RemoteException extends Exception {

    private final String remoteExceptionName;
    private final String remoteStackTrace;
    private final String remoteCorrelationId;

    /**
     * Constructs a {@link RemoteException} wrapping remote exception details propagated over the bus.
     *
     * @param remoteExceptionName  the fully-qualified class name of the remote exception
     * @param remoteMessage        the detail message from the remote exception, or {@code null}
     * @param remoteStackTrace     the stack trace of the remote exception as a string
     * @param remoteCorrelationId  the correlation ID of the originating remote request
     */
    public RemoteException(String remoteExceptionName, String remoteMessage, String remoteStackTrace, String remoteCorrelationId) {
        super(StringUtils.isNotEmpty(remoteMessage) ? remoteMessage :"No exception message provided, see trace.");
        this.remoteExceptionName = remoteExceptionName;
        this.remoteStackTrace = remoteStackTrace;
        this.remoteCorrelationId = remoteCorrelationId;
    }

    /**
     * Returns the fully-qualified class name of the remote exception.
     *
     * @return the remote exception class name
     */
    public String getRemoteExceptionName() {
        return this.remoteExceptionName;
    }

    /**
     * Returns the stack trace of the remote exception as a string.
     *
     * @return the remote stack trace
     */
    public String getRemoteStackTrace() {
        return this.remoteStackTrace;
    }

    /**
     * Returns the correlation ID of the originating remote request.
     *
     * @return the remote correlation ID
     */
    public String getRemoteCorrelationId() {
        return this.remoteCorrelationId;
    }
}
