package org.chthonios.http.api;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.http.bus.HttpDispatch;
import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.http.conf.HttpRelayConfiguration;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.Locale;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.HTTP_ADAPTER;

/** Authenticate and resolve the local consumer before buffering any of the peer's message. */
@Hidden
@RestController
@Conditional(HttpRelayConfiguration.class)
public final class HttpExchangeApi {
    private final Relay relay;

    HttpExchangeApi(Relay relay) {
        this.relay = relay;
    }

    /** Relays an adapter request that arrives over HTTP. A request that is too large gets 413. */
    @PostMapping(value = "/http/exchange/http", produces = "application/json")
    public String post(HttpServletRequest request, HttpServletResponse response) {
        try {
            return relay.exchange(request, response);
        } catch (TooLarge oversized) {
            response.setStatus(413);
        } catch (CharacterCodingException malformed) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        } catch (Exception failed) {
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
        return null;
    }

    // Keep the static controllers' @RequestBody mapping off this bounded endpoint.
    /** Relays requests to local adapters, only where HTTP is the bus and an adapter is configured. */
    @Component
    @Conditional(HttpRelayConfiguration.class)
    static final class Relay extends AbstractMessageApi {
        private final HttpAdapters sdk;
        private final AdapterCatalog catalog;
        private final HttpDispatch dispatch;

        Relay(HttpAdapters sdk, AdapterCatalog catalog, HttpDispatch dispatch) {
            this.sdk = sdk;
            this.catalog = catalog;
            this.dispatch = dispatch;
        }

        @Override protected HttpAdapters getSdk() { return sdk; }
        @Override protected String getAudience() { return null; }
        @Override protected String getConsumerUri() { throw new UnsupportedOperationException(); }

        /** Reads a request within its adapter's size limit and relays it. */
        String exchange(HttpServletRequest request, HttpServletResponse response) throws Exception {
            return relay(request, response, () -> {
                int limit = catalog.require(request.getHeader(HTTP_ADAPTER)).limits().maxMessageBytes();
                if (request.getContentLengthLong() > limit) throw new TooLarge();
                byte[] bytes = request.getInputStream().readNBytes(limit + 1);
                if (bytes.length > limit) throw new TooLarge();
                return UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            });
        }

        @Override protected String resolveConsumerUri(HttpServletRequest request) {
            String name = single(request, HTTP_ADAPTER);
            String expected = catalog.require(name).endpoints().operationHeader();
            var headers = request.getHeaderNames();
            while (headers.hasMoreElements()) {
                String key = headers.nextElement().toLowerCase(Locale.ROOT);
                if (key.startsWith("x-chth-") && key.endsWith("-operation") && !key.equals(expected)) {
                    throw new IllegalArgumentException();
                }
            }
            return dispatch.resolve(name, single(request, expected));
        }

        private static String single(HttpServletRequest request, String key) {
            var values = request.getHeaders(key);
            if (!values.hasMoreElements()) throw new IllegalArgumentException();
            String value = values.nextElement();
            if (values.hasMoreElements()) throw new IllegalArgumentException();
            return value;
        }

        @Override protected Map<String, String> readMessageHeaders(HttpServletRequest request) {
            var headers = super.readMessageHeaders(request);
            headers.keySet().removeIf(key -> !key.equals(CORRELATION_ID) && !key.equals(HTTP_ADAPTER)
                    && !key.endsWith("-operation"));
            return headers;
        }
    }

    private static final class TooLarge extends IOException {}
}
