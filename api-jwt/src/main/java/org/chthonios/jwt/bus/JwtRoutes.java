package org.chthonios.jwt.bus;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.jwt.service.TokenIssuerService;
import io.jsonwebtoken.JwtBuilder;
import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;

/**
 * Apache Camel route builder and processor for the Chthonios JSON Web Token service.
 *
 * <p>Defines a single JMS route that listens on the configured JWT queue URI. The route:
 * <ol>
 *   <li>Applies correlation ID tracking via {@code CORRELATION_PROCESSOR}.</li>
 *   <li>Defaults the operation to token issuance.</li>
 *   <li>Dispatches to {@link #process(Exchange)} which switches on the
 *       {@code JWT_OPERATION} header to invoke one of three operations:
 *       {@code issue} (the default), {@code verify}, or {@code keys}.</li>
 *   <li>Strips the passphrase header from the exchange before returning.</li>
 * </ol>
 * All exceptions are handled by {@code EXCEPTION_PROCESSOR} with continuation enabled.</p>
 *
 * @since 1.0.0
 */
@Component
public class JwtRoutes extends AbstractProcessor {

    Logger logger = LoggerFactory.getLogger(JwtRoutes.class);

    @Value(JWT_QUEUE_ID) private String id;
    @Value(JWT_QUEUE_URI) private String uri;

    @Autowired
    TokenIssuerService tokenIssuerService;

    /**
     * Configures the JWT Camel route and exception-handling policy.
     *
     * <p>Registers an {@code onException} handler that delegates to {@code EXCEPTION_PROCESSOR}
     * and continues route execution. Defines the main JWT JMS consumer route that normalises
     * headers and dispatches to {@link #process(Exchange)}.</p>
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.uri)
                .id(this.id)
                .description("Chthonios JSON Web Token Service")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .setHeader(JWT_OPERATION).groovy("headers['"+JWT_OPERATION+"']?:'"+JWT_OPERATION_ISSUE+"'")
                .process(this)
                .removeHeader(JWT_ISSUER_PASSPHRASE);
    }

    /**
     * Processes a JWT operation exchange by dispatching on the {@code JWT_OPERATION} header.
     *
     * <p>Supported operations:
     * <ul>
     *   <li>{@code JWT_OPERATION_ISSUE} — builds and signs a JWT, storing the
     *       token in the exchange body and JWT header/claims in response headers.</li>
     *   <li>{@code JWT_OPERATION_VERIFY} — verifies and parses a signed JWT,
     *       storing the claims map in the exchange body.</li>
     *   <li>{@code JWT_OPERATION_KEYS} — exports the issuer's PEM-encoded signing
     *       keys into the exchange body.</li>
     * </ul>
     * If the operation header is absent or unrecognised, an exception header and message
     * are set on the exchange.</p>
     *
     * @param exchange the Camel exchange carrying JWT operation headers and optional body
     * @throws Exception if any underlying service call fails
     */
    public void process(Exchange exchange) throws Exception {
        if (StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(JWT_OPERATION)))
        {
            Object result = null;
            logger.info("Processing "+CORRELATION_ID+" "+exchange.getMessage().getHeader(CORRELATION_ID)+" operation \""+exchange.getMessage().getHeader(JWT_OPERATION)+"\".");

            var message = exchange.getMessage();
            String issuer = message.getHeader(JWT_ISSUER, String.class);
            String passphrase = message.getHeader(JWT_ISSUER_PASSPHRASE, String.class);
            String algorithm = message.getHeader(JWT_ALGORITHM, String.class);

            switch ((String)exchange.getMessage().getHeader(JWT_OPERATION)) {
                case JWT_OPERATION_ISSUE:
                    Map<String,Object> out = new LinkedHashMap<>();
                    if (StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(JWT_CONTENT_TYPE))){
                        out = this.tokenIssuerService.issueToken(
                                issuer, passphrase, algorithm,
                                // The SDK sends content as a header, with a body that is never null.
                                message.getHeader(JWT_CONTENT) != null
                                        ? message.getHeader(JWT_CONTENT, String.class) : message.getBody(String.class),
                                message.getHeader(JWT_CONTENT_TYPE, String.class)
                        );

                    } else {
                        List<String> audience = null;
                        if( StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(JWT_AUDIENCE))){
                            audience = fromJSON((String)exchange.getMessage().getHeader(JWT_AUDIENCE), new TypeReference<List<String>>(){});
                        }
                        Map<String,Object> claims = null;
                        if (StringUtils.isNotEmpty((String)exchange.getMessage().getHeader(JWT_CLAIMS))){
                            claims =  fromJSON((String)exchange.getMessage().getHeader(JWT_CLAIMS), new TypeReference<Map<String,Object>>(){});
                        }
                        out = this.tokenIssuerService.issueToken(
                                issuer, passphrase, algorithm,
                                (String) exchange.getMessage().getHeader(JWT_SUBJECT),
                                audience,
                                (String)exchange.getMessage().getHeader(JWT_ID),
                                exchange.getMessage().getHeader(JWT_ISSUED_AT) != null ? Long.valueOf((String)exchange.getMessage().getHeader(JWT_ISSUED_AT)) : null ,
                                exchange.getMessage().getHeader(JWT_EXPIRATION) != null ? Long.valueOf((String)exchange.getMessage().getHeader(JWT_EXPIRATION)): null ,
                                exchange.getMessage().getHeader(JWT_NOT_BEFORE) != null ? Long.valueOf((String)exchange.getMessage().getHeader(JWT_NOT_BEFORE)): null ,
                                claims
                        );

                        exchange.getMessage().setHeader(JWT_CLAIMS, toJSON(((JwtBuilder) out.get("jwtBuilder")).claims()));
                    }
                    exchange.getMessage().setHeader(JWT_HEADER, toJSON(((JwtBuilder) out.get("jwtBuilder")).header()));
                    setBody(exchange, out.get("token"));
                    break ;
                case JWT_OPERATION_VERIFY:
                    result = this.tokenIssuerService.getIssuedClaims(
                            issuer, passphrase, algorithm,
                            (String)exchange.getMessage().getHeader(JWT_TOKEN)
                    );
                    exchange.getMessage().setHeader(JWT_CLAIMS, toJSON(result));
                    setBody(exchange, result);
                    break;
                case JWT_OPERATION_KEYS:
                    result = this.tokenIssuerService.getIssuerKeys(issuer, passphrase, algorithm,
                            Boolean.parseBoolean(message.getHeader(JWT_INCLUDE_PRIVATE, String.class)));
                    setBody(exchange, result);
                    break;
                default:
                    exchange.getMessage().setHeader(EXCEPTION,"JwtOperationSetIncorrectly");
                    exchange.getMessage().setHeader(EXCEPTION_MESSAGE,"Header "+JWT_OPERATION+" value ("+
                            exchange.getMessage().getHeader(JWT_OPERATION)+") not one of ["
                            +JWT_OPERATION_ISSUE+"|"
                            +JWT_OPERATION_VERIFY+"|"
                            +JWT_OPERATION_KEYS+"]");
                    exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
                    break;
            }
            logger.info("Completed "+CORRELATION_ID+" "+exchange.getMessage().getHeader(CORRELATION_ID)+" operation \""
                    +exchange.getMessage().getHeader(JWT_OPERATION)+"\".");

        } else {
            exchange.getMessage().setHeader(EXCEPTION,"EncryptionOperationNotSet");
            exchange.getMessage().setHeader(EXCEPTION_MESSAGE,"Header "+JWT_OPERATION+" not set.");
            exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
        }
    }
}
