package org.chthonios.cache.bus;

import com.hazelcast.map.IMap;
import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.cache.service.CacheService;
import org.chthonios.cache.sdk.Cache;
import org.chthonios.core.bus.Headers;
import org.apache.camel.Exchange;
import org.chthonios.core.lang.BadRequestException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;

/**
 * <p>Route definitions for accessing the {@link org.chthonios.cache.service.CacheService}.</p>
 * <p>
 *   PUBLIC.QUEUE.SERVICE.CACHE.V1
 * </p>
 *
 * @since 1.0.0
 */
@Component (value = CACHE_ROUTES)
public class CacheRoutes extends AbstractProcessor {

    Logger logger = LoggerFactory.getLogger(CacheRoutes.class);

    @Value(CACHE_QUEUE_ID) private String id;
    @Value(CACHE_QUEUE_URI) private String uri;
    @Value(CACHE_QUEUE_ID_RECYCLE) private String recycleId;
    @Value(CACHE_QUEUE_URI_RECYCLE) private String recycleUri;
    @Value(CACHE_TOPIC_ID_LOCAL_INVALIDATE) private String invalidateId;
    @Value(CACHE_TOPIC_URI_LOCAL_INVALIDATE) private String invalidateUri;
    @Value(CACHE_RECYCLE_QUARTZ_ID) private String recycleQuartzId;
    @Value(CACHE_RECYCLE_QUARTZ_URI) private String recycleQuartzUri;
    @Value(CACHE_RECYCLE_QUARTZ_CRONTAB) private String recycleCrontab;

    private CacheService cacheService;

    /**
     * Injects the {@link CacheService} dependency.
     *
     * @param cacheService the cache service bean to inject
     */
    @Autowired
    @Qualifier(CACHE_SERVICE)
    public void setCacheService(CacheService cacheService) {
        this.cacheService = cacheService;
    }

    /**
     * Configures the Apache Camel routes for the cache service.
     *
     * <p>Defines the following routes:</p>
     * <ul>
     *   <li><b>Cache Service route</b> ({@code PUBLIC.QUEUE.SERVICE.CACHE.V1}) — main
     *       request/reply route that dispatches cache operations to {@link #process(Exchange)}.</li>
     *   <li><b>Recycle Schedule route</b> — a Quartz-triggered route that fires on the
     *       configured cron expression and forwards an InOnly message to the Recycle
     *       Queue.</li>
     *   <li><b>Recycle Queue route</b> — consumes from the recycle queue and calls
     *       {@link CacheService#recycleNamespaces()} to purge expired namespaces.</li>
     *   <li><b>Local Invalidate topic route</b> — listens on the invalidation topic and
     *       evicts a single key from the local Hazelcast map.</li>
     * </ul>
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .process(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.uri)
                .id(this.id)
                .description("Chthonios Cache Service")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .process(this)
                .removeHeader(ENCRYPTION_PASSPHRASE)
                .removeHeader(ENCRYPTION_SALT)
                .removeHeader(ENCRYPTION_ITERATIONS);

        from (this.recycleQuartzUri+this.recycleCrontab)
                .id(this.recycleQuartzId)
                .description("Chthonios Cache Recycle Schedule.")
                .log("Scheduled cache recycle triggered.")
                .to(this.recycleUri+"?exchangePattern=InOnly");

        from (this.recycleUri)
                .id(this.recycleId)
                .bean(CACHE_SERVICE,"recycleNamespaces");

        from(this.invalidateUri)
                .id(this.invalidateId)
                .process(CORRELATION_PROCESSOR)
                .process(exchange -> {
                    IMap<String,Object> map = Cache.hazelcastInstance.getMap((String)exchange.getIn().getHeader(Headers.CACHE_NAMESPACE));
                    map.evict((String)exchange.getIn().getHeader(CACHE_KEY));
                });

    }

    /**
     * Dispatches a cache exchange to the appropriate {@link CacheService} operation
     * based on the {@code CACHE_OPERATION} header value.
     *
     * <p>Supported operations: {@code PUT}, {@code GET}, {@code EVICT}, {@code REMOVE},
     * {@code CLEAR}, {@code ADD}, {@code PUSH}, {@code POP}, {@code ENQUEUE},
     * {@code DEQUEUE}, {@code FIRST}, {@code LAST}, {@code SIZE}, {@code MAP},
     * {@code LIST}, {@code STASH}, {@code UNSTASH}. An unrecognised or absent operation header results in an error
     * body and exception headers being set on the exchange.</p>
     *
     * @param exchange the Camel exchange carrying request headers and body
     * @throws Exception if the delegated service operation throws
     */
    public void process(Exchange exchange) throws Exception {


        if (StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(CACHE_OPERATION)))
        {
            logger.info("Processing {} {} operation \"{}\".",CORRELATION_ID,exchange.getMessage().getHeader(CORRELATION_ID),exchange.getMessage().getHeader(CACHE_OPERATION));

            String result = "";
            switch ((String)exchange.getMessage().getHeader(CACHE_OPERATION)) {
                case CACHE_OPERATION_PUT:
                    cacheService.put(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            (String)exchange.getMessage().getHeader(CACHE_KEY),
                            unmarshallBodyToPlainString(exchange),
                            (String)exchange.getMessage().getHeader(CACHE_TTL),
                            (String)exchange.getMessage().getHeader(CACHE_IDLE)
                    );
                    break ;
                case CACHE_OPERATION_GET:
                    if (StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(CACHE_KEY))){
                        result = cacheService.get(
                                (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                                (String)exchange.getMessage().getHeader(CACHE_KEY)
                                );
                    } else {
                        result = cacheService.get(
                                (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                                Integer.parseInt((String)exchange.getMessage().getHeader(CACHE_INDEX))
                                );
                    }
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case CACHE_OPERATION_EVICT:
                    result = cacheService.evict(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            (String)exchange.getMessage().getHeader(CACHE_KEY)
                            );
                    // A missing key is empty, as it is for a get.
                    marshallBodyFromPlainString(exchange, Objects.toString(result, ""));
                    break ;
                case CACHE_OPERATION_REMOVE:
                    if (StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(CACHE_KEY))){
                        result = cacheService.remove(
                                (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                                (String)exchange.getMessage().getHeader(CACHE_KEY)
                                );
                    } else {
                        result = cacheService.remove(
                                (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                                (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                                Integer.parseInt((String)exchange.getMessage().getHeader(CACHE_INDEX))
                                );
                    }
                    // A missing key is empty, as it is for a get.
                    marshallBodyFromPlainString(exchange, Objects.toString(result, ""));
                    break ;
                case CACHE_OPERATION_CLEAR:
                    cacheService.clear(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                    );
                    break ;
                case CACHE_OPERATION_ADD:
                    result = cacheService.add(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            unmarshallBodyToPlainString(exchange),
                            Integer.parseInt((String)exchange.getMessage().getHeader(CACHE_INDEX))
                    );
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case CACHE_OPERATION_PUSH:
                    result = cacheService.push(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            unmarshallBodyToPlainString(exchange)
                            );
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case CACHE_OPERATION_POP:
                    result = cacheService.pop(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                            );
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case CACHE_OPERATION_ENQUEUE:
                    result = cacheService.enqueue(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS),
                            unmarshallBodyToPlainString(exchange)
                            );
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case CACHE_OPERATION_DEQUEUE:
                    result = cacheService.dequeue(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                            );
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case CACHE_OPERATION_FIRST:
                    result = cacheService.first(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                            );
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case CACHE_OPERATION_LAST:
                    result = cacheService.last(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                            );
                    marshallBodyFromPlainString(exchange,result);
                    break ;
                case CACHE_OPERATION_SIZE:
                    int size = cacheService.size(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                            );
                    setBody(exchange,size);
                    break ;
                case CACHE_OPERATION_MAP:
                    Map<String,String> map = cacheService.map(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                            );
                    setBody(exchange,map);
                    break ;

                case CACHE_OPERATION_LIST:
                    List<String> list = cacheService.list(
                            (String)exchange.getMessage().getHeader(Headers.CACHE_NAMESPACE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_PASSPHRASE),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_SALT),
                            (String)exchange.getMessage().getHeader(ENCRYPTION_ITERATIONS)
                            );
                    setBody(exchange,list);
                    break ;
                case CACHE_OPERATION_STASH:
                    // Stashed values are text: the reply must never turn one into a JSON object.
                    result = cacheService.stash(
                            stashValue(exchange),
                            (String)exchange.getMessage().getHeader(CACHE_TTL)
                    );
                    setBody(exchange,result);
                    break ;
                case CACHE_OPERATION_UNSTASH:
                    result = cacheService.unstash((String)exchange.getMessage().getHeader(CACHE_KEY));
                    setBody(exchange,result);
                    break ;
                default:
                    exchange.getMessage().setHeader(EXCEPTION,"CacheOperationSetIncorrectly");
                    exchange.getMessage().setHeader(EXCEPTION_MESSAGE,String.format("Header %s value (%s) not one of [%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s]."
                            ,CACHE_OPERATION,
                            exchange.getMessage().getHeader(CACHE_OPERATION),
                            CACHE_OPERATION_ADD, CACHE_OPERATION_CLEAR, CACHE_OPERATION_DEQUEUE, CACHE_OPERATION_ENQUEUE,
                            CACHE_OPERATION_EVICT, CACHE_OPERATION_FIRST, CACHE_OPERATION_GET, CACHE_OPERATION_LAST,
                            CACHE_OPERATION_LIST, CACHE_OPERATION_MAP, CACHE_OPERATION_POP, CACHE_OPERATION_PUSH,
                            CACHE_OPERATION_REMOVE, CACHE_OPERATION_SIZE, CACHE_OPERATION_STASH, CACHE_OPERATION_UNSTASH
                            ));
                    exchange.getMessage().setBody((String)exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
                    break;
            }
            logger.info("Completed {} {} operation \"{}\".",CORRELATION_ID,exchange.getMessage().getHeader(CORRELATION_ID),exchange.getMessage().getHeader(CACHE_OPERATION));
        } else {
            logger.error("Processing {} {}  failed. Header {} not set.",CORRELATION_ID,exchange.getMessage().getHeader(CORRELATION_ID), CACHE_OPERATION);

            exchange.getMessage().setHeader(EXCEPTION,"CacheOperationNotSet");
            exchange.getMessage().setHeader(EXCEPTION_MESSAGE,String.format("Header %s not set",CACHE_OPERATION));
            exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
        }
    }

    /**
     * Reads the text to stash. The parser's exception quotes the body, so it is replaced, without its
     * cause, to keep the secret out of logs and replies.
     */
    private String stashValue(Exchange exchange) throws Exception {
        try {
            return getBody(exchange, new TypeReference<String>() {});
        } catch (JacksonException e) {
            throw new BadRequestException("Stash value must be a JSON string.");
        }
    }

}
