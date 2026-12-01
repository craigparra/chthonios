package org.chthonios.core.lang;

import org.chthonios.core.bus.AuthenticationDetailsProcessor;
import org.chthonios.core.bus.CorrelationProcessor;
import org.apache.commons.lang3.StringUtils;

import java.util.HashMap;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;

/**
 * <p>Core class for keeping generalised ThreadLocal state, used to avoid the bus-wide passing of
 * metadata as operation parameters.</p>
 *
 * <p>Current uses cases are the propagation and automated injection of request correlation identifiers,
 * and authorisation details across services.</p>
 *
 * <p>These are handled by the {@link CorrelationProcessor}
 * and {@link AuthenticationDetailsProcessor}.</p>
 *
 * @since 1.0.0
 */
public class ThreadLocalState {
    public static final ThreadLocal<Map<String,String>> headers =  ThreadLocal.withInitial(() -> new HashMap<String,String>());

    /**
     * Clears all thread-local header state for the current thread.
     */
    public static void clear(){
        headers.get().clear();
    }

    /**
     * Returns the correlation ID stored in thread-local state for the current thread.
     *
     * @return the correlation ID, or {@code null} if none is set
     */
    public static String getCorrelationId(){
        return headers.get().get(CORRELATION_ID);
    }

    /**
     * Stores the given correlation ID in thread-local state for the current thread.
     *
     * @param correlationId the correlation ID to store
     */
    public static void putCorrelationId(String correlationId){
        ThreadLocalState.headers.get().put(CORRELATION_ID,correlationId);
    }

    /**
     * Returns {@code true} if a non-empty correlation ID is present in thread-local state.
     *
     * @return {@code true} if a correlation ID is set; {@code false} otherwise
     */
    public static boolean hasCorrelationId(){
        return StringUtils.isNotEmpty(getCorrelationId());
    }

}
