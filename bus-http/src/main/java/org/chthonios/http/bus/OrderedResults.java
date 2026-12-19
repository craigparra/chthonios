package org.chthonios.http.bus;

import org.apache.camel.AggregationStrategy;
import org.apache.camel.Exchange;
import org.apache.camel.ExchangePropertyKey;
import org.chthonios.core.model.HttpResponseContext;

import java.util.List;

/** Camel serialises aggregation per parent. Only that parent's exchange holds its result slots. */
final class OrderedResults implements AggregationStrategy {
    @Override public Exchange aggregate(Exchange prior, Exchange item) {
        if (!(item.getProperty(ExchangePropertyKey.SPLIT_SIZE) instanceof Integer size)
                || !(item.getProperty(ExchangePropertyKey.SPLIT_INDEX) instanceof Integer index)
                || index < 0 || index >= size || item.isFailed()
                || !(item.getMessage().getBody() instanceof HttpResponseContext result))
            throw new IllegalStateException("Invalid HTTP batch item");

        if (prior == null) {
            prior = item;
            prior.getMessage().setBody(new HttpResponseContext[size]);
        }
        if (!(prior.getMessage().getBody() instanceof HttpResponseContext[] slots)
                || slots.length != size || slots[index] != null)
            throw new IllegalStateException("Invalid HTTP batch index");
        slots[index] = result;
        return prior;
    }

    /** Returns the results of a batch in the order of its requests. Fails when one is missing. */
    List<HttpResponseContext> finish(Exchange exchange) {
        Object body = exchange.getMessage().getBody();
        // The splitter leaves the original body in place for an empty batch.
        if (body instanceof List<?> list && list.isEmpty()) return List.of();
        if (!(body instanceof HttpResponseContext[] slots))
            throw new IllegalStateException("Invalid HTTP batch result");
        for (var slot : slots)
            if (slot == null) throw new IllegalStateException("Incomplete HTTP batch result");
        return List.of(slots);
    }
}
