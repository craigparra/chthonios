package org.chthonios.core.model;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
/**
 * <p>This class acts as a reductive facade over Apache Camel's Exchange class, with
 * a focus on simplicity and remote (across the wire) exchange.</p>
 *
 * <p>The principal difference is the generic typing of the body used for marshalling and un-marshalling to the canonical JSON wire format,
 * and the limitation to String-only headers (Apache Camel allows Object headers, but presents complexities around serialising them across
 * remote protocols -- they are great for local but, less so for remote)</p>
 *
 * @param <T> the type of the exchange body
 * @since 1.0.0
 */
public class RemoteExchange <T> {
    Map<String, String> headers;
    T body;


    /**
     * Constructs an empty {@link RemoteExchange} with no body or headers.
     */
    public RemoteExchange() {
    }

    /**
     * Constructs a {@link RemoteExchange} with the given body.
     *
     * @param body the initial body of the exchange
     */
    public RemoteExchange(T body) {
        this.body = body;
    }

    /**
     * Returns the headers map, initialising an empty map if none has been set.
     *
     * @return a mutable map of String header name-value pairs
     */
    public Map<String, String> getHeaders() {
        if (headers == null) headers = new HashMap<String, String>();
        return headers;
    }

    /**
     * Returns the body of the exchange.
     *
     * @return the body, or {@code null} if none has been set
     */
    public T getBody() {
        return body;
    }

    /**
     * Replaces the entire headers map.
     *
     * @param headers the new header map to set
     */
    public void setHeaders(Map<String, String> headers) {
        this.headers = headers;
    }

    /**
     * Sets the body of the exchange.
     *
     * @param body the body to set
     */
    public void setBody(T body) {
        this.body = body;
    }

    /**
     * Returns the value of the named header.
     *
     * @param name the header name
     * @return the header value, or {@code null} if the header is not present
     */
    public String getHeader(String name) {
        return this.getHeaders().get(name);
    }

    /**
     * Sets a single header on the exchange.
     *
     * @param name  the header name
     * @param value the header value
     */
    public void setHeader(String name, String value) {
        this.getHeaders().put(name, value);
    }

    /**
     * Removes the named header from the exchange and returns its previous value.
     *
     * @param name the header name to remove
     * @return the previous value associated with the header, or {@code null} if not present
     */
    public String removeHeader(String name) {
        return this.getHeaders().remove(name);
    }

    /**
     * Returns {@code true} if the body is {@code null}, an empty {@link String}, or an empty
     * {@link Collection}.
     *
     * @return {@code true} if the exchange carries no meaningful body content
     */
    public boolean isEmpty() {
        if (this.body == null) return true;
        if (this.body instanceof String && ((String) this.body).isEmpty()) return true;
        if (this.body instanceof Collection<?> && ((Collection<?>) this.body).isEmpty()) return true;
        return false;
    }

    /**
     * Returns {@code true} if the body is non-null and non-empty.
     *
     * @return {@code true} if the exchange carries meaningful body content
     */
    public boolean isNotEmpty() {
        return !this.isEmpty();
    }
}
