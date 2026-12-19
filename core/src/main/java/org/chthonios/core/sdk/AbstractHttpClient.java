package org.chthonios.core.sdk;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.HttpAddresses.Endpoints;
import tools.jackson.core.type.TypeReference;

import java.util.List;

import static org.chthonios.core.bus.Headers.*;

/** Structured HTTP requests over the standard Chthonios exchange transport. */
public abstract class AbstractHttpClient extends AbstractClient {

    /** Sends one request through an adapter. */
    protected RemoteExchange<HttpResponseContext> request(Endpoints endpoints, HttpRequestContext context)
            throws Exception {
        return single(endpoints, envelope(endpoints, HTTP_OPERATION_BASIC_REQUEST, context));
    }

    /** Sends one request through an adapter with a given correlation ID. */
    protected RemoteExchange<HttpResponseContext> request(Endpoints endpoints, HttpRequestContext context,
                                                          String correlationId) throws Exception {
        if (correlationId == null || correlationId.isBlank() || correlationId.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid HTTP adapter correlation");
        }
        var exchange = envelope(endpoints, HTTP_OPERATION_BASIC_REQUEST, context);
        exchange.setHeader(CORRELATION_ID, correlationId);
        return single(endpoints, exchange);
    }

    private RemoteExchange<HttpResponseContext> single(Endpoints endpoints, RemoteExchange<HttpRequestContext> exchange)
            throws Exception {
        RemoteExchange<HttpResponseContext> reply = request(endpoints.single(), exchange,
                new RemoteExchange<>(), new TypeReference<>() {});
        checkResult(reply.getBody());
        return reply;
    }

    /** Sends several requests through an adapter and returns the replies in order. */
    protected RemoteExchange<List<HttpResponseContext>> parallelRequest(Endpoints endpoints,
                                                                        List<HttpRequestContext> contexts)
            throws Exception {
        int count = contexts.size();
        RemoteExchange<List<HttpResponseContext>> reply = request(endpoints.batch(),
                envelope(endpoints, HTTP_OPERATION_PARALLEL_REQUEST, contexts), new RemoteExchange<>(), new TypeReference<>() {});
        if (reply.getBody() == null || reply.getBody().size() != count) {
            throw new IllegalStateException("Invalid HTTP adapter batch reply");
        }
        reply.getBody().forEach(AbstractHttpClient::checkResult);
        return reply;
    }

    private static <T> RemoteExchange<T> envelope(Endpoints endpoints, String operation, T body) {
        RemoteExchange<T> exchange = new RemoteExchange<>();
        exchange.setHeader(HTTP_ADAPTER, endpoints.name());
        exchange.setHeader(endpoints.operationHeader(), operation);
        exchange.setBody(body);
        return exchange;
    }

    private static void checkResult(HttpResponseContext result) {
        if (result == null || result.status() == null && result.failure() == null
                || result.status() != null && (result.status() < 100 || result.status() > 599)
                || result.failure() != null && (result.failure().code() == null || result.failure().code().isBlank()
                || result.failure().message() == null || result.failure().message().isBlank())) {
            throw new IllegalStateException("Invalid HTTP adapter reply");
        }
    }
}
