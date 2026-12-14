package org.chthonios.core.api;

import org.chthonios.core.auth.CallerContext;
import org.chthonios.core.sdk.Policy;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.UseOnceToken;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.camel.ExchangeTimedOutException;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.ExceptionHandler;
import tools.jackson.dataformat.yaml.YAMLFactory;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAM_API_AUTH_REALM;
import static org.chthonios.core.lang.ExceptionUtils.loggingIsNotSuppressedFor;
import static java.lang.String.format;

/**
 * Abstract api handling:
 * <ul>
 *      <li>marshalling and unmarshalling from plain text, JSON and YAML,</li>
 *      <li>conversion of path and query parameters to bus headers,</li>
 *      <li>canonical exception handling, and</li>
 *      <li>optional basic authentication (via use once tokens).</li>
 * </ul>
 *
 * <p>Each API subclass generally forwards to a route on the bus, passing a {@link org.chthonios.core.model.RemoteExchange} is passed,
 * via a paired client SDK class.</p>
 *
 * @since 1.0.0
 */
@Component
public abstract class AbstractApi {

    Logger logger = LoggerFactory.getLogger(AbstractApi.class);

    @Value(IAM_API_AUTH_REALM) protected String realm;

    protected Policy policy;
    protected UseOnceToken useOnceToken;
    protected ObjectMapper objectMapper;
    protected YAMLFactory yamlFactory;

    /**
     * Returns the {@link Policy} used for validating token exchange.
     *
     * @return the injected {@code Policy} component
     */
    public Policy getPolicy() {
        return policy;
    }

    /**
     * Injects the {@link Policy} dependency.
     *
     * @param policy the policy exchange component provided by Spring
     */
    @Autowired
    public void setPolicy(Policy policy) {
        this.policy = policy;
    }

    /**
     * Returns the {@link UseOnceToken} used for basic-auth token exchange.
     *
     * @return the injected {@code UseOnceToken} component
     */
    public UseOnceToken getUseOnceToken() {
        return useOnceToken;
    }

    /**
     * Injects the {@link UseOnceToken} dependency.
     *
     * @param useOnceToken the token exchange component provided by Spring
     */
    @Autowired
    public void setUseOnceToken(UseOnceToken useOnceToken) {
        this.useOnceToken = useOnceToken;
    }


    /**
     * Returns the {@link ObjectMapper} used for JSON serialisation and deserialisation.
     *
     * @return the injected Jackson {@code ObjectMapper}
     */
    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }

    /**
     * Injects the {@link ObjectMapper} dependency.
     *
     * @param objectMapper the Jackson mapper provided by Spring
     */
    @Autowired
    public void setObjectMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Returns the {@link YAMLFactory} used for YAML parsing.
     *
     * @return the injected {@code YAMLFactory}
     */
    public YAMLFactory getYamlFactory() {
        return yamlFactory;
    }

    /**
     * Injects the {@link YAMLFactory} dependency.
     *
     * @param yamlFactory the YAML factory provided by Spring
     */
    @Autowired
    public void setYamlFactory(YAMLFactory yamlFactory) {
        this.yamlFactory = yamlFactory;
    }

    /**
     * Identifies the service audience for policy checks requested by this controller.
     *
     * @return the configured audience, or null when the controller uses no audience
     */
    protected abstract String getAudience();

    /** Returns whether clients may sign in with Basic credentials at this service. */
    protected boolean offersBasic() {
        return false;
    }

    private void challenge(HttpServletResponse response) {
        response.addHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        if (offersBasic()) {
            response.addHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"" + realm + "\"");
        }
    }

    /**
     * Builds a serialised error response for the given exception, sets the appropriate HTTP
     * status code on {@code response}, logs unexpected errors, and formats the body according
     * to the client's {@code Accept} header.
     *
     * @param request   the current HTTP servlet request
     * @param response  the current HTTP servlet response (status code is mutated)
     * @param exception the exception to convert to a response body
     * @return the formatted response body string
     * @throws Exception if response content formatting fails
     */
    protected String getExceptionResponse(HttpServletRequest request, HttpServletResponse response, Exception exception) throws Exception{
        String message = switch (exception) {
            case RemoteException e -> {
                setCodeForException(request, response, e);
                yield e.getMessage();
            }
            case ExchangeTimedOutException e -> {
                setCodeForException(request, response, e);
                yield "Operation timed out.";
            }
            default -> {
                setCodeForException(request, response, exception);
                yield exception.getMessage();
            }
        };

        if (loggingIsNotSuppressedFor(exception)){
            logger.error("Exception raised handling request to {}: {}\n\"Caused by: {}",
                    request.getRequestURI(),
                    message,
                    exception.getClass()+(StringUtils.isNotEmpty(ExceptionUtils.getStackTrace(exception)) ? "\n" + ExceptionUtils.getStackTrace(exception) : ""));

        }

        if (message != null && ((message.trim().startsWith("{") && message.trim().endsWith("}")) || (message.trim().startsWith("[") && message.trim().endsWith("]")))) {
            try {
                var content = fromJsonToObject(message);
                return formatResponseContent(request, response, content);
            } catch (Exception e) {
                logger.error(format("Exception raised converting exception response to JSON: %s",e.getMessage()), e);
            }
        }
        return formatResponseContent(request, response, message);
    }

    /**
     * Formats the response content according to the client's {@code Accept} header.
     *
     * <p>Defaults to JSON if the {@code Accept} header is absent or none of the listed MIME types
     * match {@code json}, {@code yaml}, or {@code text/plain}. Sets the {@code Content-Type}
     * response header to match the chosen format.</p>
     *
     * @param <T>      the type of the content to serialise
     * @param request  the current HTTP servlet request (used to read the {@code Accept} header)
     * @param response the current HTTP servlet response (the {@code Content-Type} header is set)
     * @param content  the content to format
     * @return the formatted string representation of {@code content}
     * @throws Exception if JSON or YAML serialisation fails
     */
    protected <T> String formatResponseContent(HttpServletRequest request, HttpServletResponse response, T content) throws Exception {

        if (StringUtils.isNotEmpty(response.getHeader(HttpHeaders.CONTENT_TYPE))) {
            return content.toString();
        }

        String accepts = request.getHeader("Accept");
        if (accepts != null) {
            String res = null;
            // The list of MIME-types acceptable by the client
            String[] acceptable = accepts.split(",");
            // Return the first applicable format (default JSON)
            for (String mime : acceptable) {
                switch (mime) {
                    case "json":
                    case "application/json":
                        res = toJson(content);
                        response.setHeader("Content-Type", "application/json");
                        break;
                    case "yaml":
                    case "application/yaml":
                        res = toYaml(content);
                        response.setHeader("Content-Type", "application/yaml");
                        break;
                    case "text":
                    case "text/plain":
                        res = content.toString();
                        response.setHeader("Content-Type","text/plain");
                }
            }
            if (res == null) {
                res = toJson(content);
                response.setHeader("Content-Type","application/json");
            }
            return res;
        } else {
            response.setHeader("Content-Type","application/json");
            return toJson(content);
        }
    }

    /**
     * Normalises the request body string according to the request's {@code Content-Type} header.
     *
     * <p>JSON content is unwrapped (outer string quotes stripped); YAML and plain-text content
     * is returned unchanged.</p>
     *
     * @param request the current HTTP servlet request (used to read {@code Content-Type})
     * @param string  the raw request body string
     * @return the normalised request body
     * @throws Exception if JSON parsing fails
     */
    protected String formatRequestContent(HttpServletRequest request, String string) throws Exception {
        String mime = request.getHeader(HttpHeaders.CONTENT_TYPE) != null ? request.getHeader(HttpHeaders.CONTENT_TYPE) : "text/plain";
        return switch (mime) {
            case "json", "application/json" -> fromJson(string);
            case "text", "text/plain" -> string;
            default -> string;
        };
    }

    /**
     * Deserialises the request body into a Java object based on the {@code Content-Type} header.
     *
     * <p>JSON bodies are deserialised via Jackson; YAML bodies via the YAMLFactory parser;
     * plain-text bodies are returned as-is.</p>
     *
     * @param request the current HTTP servlet request (used to read {@code Content-Type})
     * @param string  the raw request body string
     * @return the deserialised object, or the original string for plain-text content
     * @throws Exception if JSON or YAML deserialisation fails
     */
    protected Object unmarshallRequestContent(HttpServletRequest request, String string) throws Exception {
        String mime = request.getHeader(HttpHeaders.CONTENT_TYPE) != null ? request.getHeader(HttpHeaders.CONTENT_TYPE) : "text/plain";
        Object result = null;
        switch (mime) {
            case "json":
            case "application/json":
            case "application/json;charset=UTF-8":
                if (StringUtils.isNotEmpty(string) && string.startsWith("\"") && string.endsWith("\"")) {
                    result = string.substring(1, string.length() - 1);
                } else {
                    result = this.fromJsonToObject(string);
                }
                break;
            case "yaml":
            case "application/yaml":
            case "application/yaml;charset=UTF-8":
                result = fromYaml(string);
                break;
            case "text":
            case "text/plain":
            default:
                result = string;
        }

        return result;
    }

    /**
     * Prepares an HTTP input value for string storage. Text is stored verbatim and other values are
     * serialised as JSON.
     *
     * @param value value to store
     * @return the string representation for storage
     * @throws Exception if JSON serialisation fails
     */
    protected String storedValue(Object value) throws Exception {
        return value instanceof String text ? text : toJson(value);
    }

    // Single-value reads from string-backed stores expose JSON objects and preserve plain text.
    /**
     * Recovers a JSON object from stored text for an HTTP reply. A null reference or JSON null yields
     * null. Other text, including malformed object text, is returned verbatim.
     *
     * @param value stored text, possibly null
     * @return the decoded map, null, or the original string
     */
    protected Object responseValue(String value) {
        if (value == null || "null".equals(value.strip())) {
            return null;
        }
        if (value.stripLeading().startsWith("{")) {
            try {
                return objectMapper.readValue(value, Map.class);
            } catch (JacksonException ignored) {
                // Plain text may also begin with a brace.
            }
        }
        return value;
    }

    /**
     * Deserialises a JSON string into a {@link String} value.
     *
     * @param json the JSON-encoded string to parse
     * @return the unquoted string value
     * @throws Exception if JSON parsing fails
     */
    protected String fromJson (String json) throws Exception {
        return objectMapper.readValue(json, new TypeReference<>(){});
    }

    /**
     * Parses a YAML string and returns the deserialised Java object(s).
     *
     * @param yaml the YAML-encoded string to parse
     * @return a list of deserialised Java objects
     * @throws Exception if YAML parsing fails
     */
    protected Object fromYaml (String yaml) throws Exception {
        JsonParser yamlParser = yamlFactory.createParser(yaml);
        return objectMapper.readValues(yamlParser,Object.class).readAll();
    }

    /**
     * Serialises the given content object to a JSON string.
     *
     * @param <T>     the type of the content to serialise
     * @param content the object to convert to JSON
     * @return the JSON string representation of {@code content}
     * @throws Exception if serialisation fails
     */
    protected <T> String toJson (T content) throws Exception {
        ObjectWriter ow = objectMapper.writer();
        return ow.writeValueAsString(content);
    }

    /**
     * Serialises the given content object to a YAML string.
     *
     * <p>Uses minimised quotes and literal block style for readability.</p>
     *
     * @param <T>     the type of the content to serialise
     * @param content the object to convert to YAML
     * @return the YAML string representation of {@code content}
     * @throws Exception if serialisation fails
     */
    protected <T> String toYaml (T content) throws Exception {
        var yf = YAMLFactory.builder()
                .enable(YAMLWriteFeature.MINIMIZE_QUOTES)
                .enable(YAMLWriteFeature.LITERAL_BLOCK_STYLE)
                .build();
        ObjectMapper mapper = new ObjectMapper(yf);
        ObjectWriter ow = mapper.writer();
        return ow.writeValueAsString(content);
    }

    /**
     * Deserialises a JSON string into a generic {@link Object}.
     *
     * @param json the JSON string to parse
     * @return the deserialised Java object (Map, List, String, Number, Boolean, or null)
     * @throws Exception if JSON parsing fails
     */
    protected Object fromJsonToObject (String json) throws Exception {
        return objectMapper.readValue(json, new TypeReference<Object>(){});
    }

    /**
     * Maps a generic exception to an HTTP status code and sets it on the response.
     *
     * <p>Handles Spring MVC validation, type-conversion, Apache Camel timeout, and Chthonios
     * domain exceptions. Defaults to {@code 500 Internal Server Error} for unknown types.</p>
     *
     * @param request  the current HTTP servlet request (reserved for future use)
     * @param response the current HTTP servlet response (status code is mutated)
     * @param e        the exception to classify
     */
    protected void setCodeForException(HttpServletRequest request, HttpServletResponse response, Exception e){
        setCodeForExceptionName(response, e.getClass().getName());
    }

    /**
     * Maps a {@link RemoteException} to an HTTP status code and sets it (plus any
     * {@code WWW-Authenticate} headers) on the response.
     *
     * <p>Handles all Chthonios authentication, authorisation, and domain exception types propagated
     * across the bus. Defaults to {@code 500 Internal Server Error} for unrecognised names.</p>
     *
     * @param request  the current HTTP servlet request (reserved for future use)
     * @param response the current HTTP servlet response (status code and headers are mutated)
     * @param re       the remote exception carrying the original exception class name and message
     */
    protected void setCodeForException(HttpServletRequest request, HttpServletResponse response, RemoteException re){
        setCodeForExceptionName(response, re.getRemoteExceptionName());
    }

    /**
     * Maps a local or remote exception name to an HTTP status and adds authentication challenges for
     * credential failures.
     *
     * @param response response to update
     * @param name exception name used by the bus error mapping
     */
    private void setCodeForExceptionName(HttpServletResponse response, String name) {
        int code;
        switch (name) {
            case "org.chthonios.core.lang.InvalidCredentialException" :
            case "org.chthonios.core.lang.UnauthenticatedAccessException" :
            case "EncryptionOperationNotPossible":
            case "io.jsonwebtoken.security.SignatureException":
            case "java.lang.IllegalAccessException" :
            case "org.springframework.security.authentication.BadCredentialsException":
            case "org.springframework.security.authentication.DisabledException":
            case "org.springframework.security.authentication.LockedException":
            case "org.springframework.security.oauth2.jwt.BadJwtException":
            case "org.springframework.security.oauth2.jwt.JwtException":
            case "org.springframework.security.oauth2.jwt.JwtValidationException":
                code = HttpStatus.UNAUTHORIZED.value();
                challenge(response);
                break;
            case "org.springframework.security.authentication.AuthenticationServiceException":
            case "org.chthonios.core.lang.ServiceUnavailableException" :
                code = HttpStatus.SERVICE_UNAVAILABLE.value();
                break;
            case "org.springframework.security.access.AccessDeniedException":
            case "org.chthonios.core.lang.UnauthorisedAccessException" :
            case "io.jsonwebtoken.ExpiredJwtException":
            case "io.jsonwebtoken.PrematureJwtException":
                code = HttpStatus.FORBIDDEN.value();
                response.addHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                break;
            case "org.springframework.web.bind.MissingServletRequestParameterException":
            case "org.springframework.web.bind.MethodArgumentNotValidException":
            case "org.springframework.web.method.annotation.MethodArgumentTypeMismatchException":
            case "org.chthonios.adapter.slackbot.web.SlackVerificationException":
            case "org.apache.camel.BadRequestException":
            case "org.chthonios.core.lang.BadRequestException" :
            case "EncryptionOperationSetIncorrectly":
            case "EncryptionOperationNotSet":
            case "java.lang.IllegalStateException":
            case "java.time.format.DateTimeParseException":
            case "java.lang.NumberFormatException":
            case "java.lang.IllegalArgumentException":
            case "org.apache.camel.TypeConversionException":
            case "tools.jackson.core.exc.StreamReadException":
            case "tools.jackson.databind.exc.InvalidFormatException":
            case "tools.jackson.databind.exc.MismatchedInputException":
            case "org.springframework.http.converter.HttpMessageNotReadableException":
                code = HttpStatus.BAD_REQUEST.value();
                break;
            case "org.springframework.web.HttpMediaTypeNotSupportedException":
                code = HttpStatus.UNSUPPORTED_MEDIA_TYPE.value();
                break;
            case "org.chthonios.core.lang.ConflictException" :
                code = HttpStatus.CONFLICT.value();
                break;
            case "org.hibernate.ObjectNotFoundException":
            case "jakarta.persistence.NoResultException":
            case "org.chthonios.core.lang.ResourceNotFoundException":
                code = HttpStatus.NOT_FOUND.value();
                break;
            case "org.apache.camel.ExchangeTimedOutException":
                code = HttpStatus.GATEWAY_TIMEOUT.value();
                break;
            default :
                code = HttpStatus.INTERNAL_SERVER_ERROR.value();
                break;
        }
        response.setStatus(code);
    }

    /**
     * Resolves an operation argument by giving a present HTTP header precedence over the parameter.
     *
     * @param request incoming HTTP request
     * @param header header name
     * @param parameter parameter to use when the header is absent
     * @return the selected value, possibly null
     */
    protected String headerOrParameter(HttpServletRequest request, String header, String parameter) {
        String value = request.getHeader(header);
        return value == null ? parameter : value;
    }

    /**
     * Reads message headers and uses a bearer token when the request has no explicit IAM token.
     * Preserves the caller's correlation ID or generates one for this request.
     *
     * @param request incoming HTTP request
     * @return message headers for the service operation
     * @throws Exception if the request context cannot be cleared
     */
    protected Map<String,String> getHeaders(HttpServletRequest request) throws Exception {
        return getHeaders(request,false, false);
    }

    /**
     * Extracts Chthonios bus headers from the HTTP request, optionally supporting Basic authentication.
     *
     * <p>When {@code allowBasicAuth} is {@code true}, Basic credentials are exchanged for a
     * use-once JWT via {@link UseOnceToken} and the resulting token is stored under
     * {@code IAM_TOKEN}.</p>
     *
     * @param request       the current HTTP servlet request
     * @param allowBasicAuth {@code true} to accept and exchange Basic auth credentials
     * @return an ordered map of header name → value for all recognised Chthonios headers
     * @throws Exception if use-once token exchange fails
     */
    protected Map<String,String> getHeaders(HttpServletRequest request, boolean allowBasicAuth) throws Exception {
        return getHeaders(request,allowBasicAuth, false);
    }

    /**
     * Builds message headers for a REST operation with optional caller authentication.
     *
     * @param request incoming HTTP request
     * @param allowBasicAuth whether to exchange Basic credentials for a use-once token
     * @param authorize whether to check a supplied token against the controller's audience
     * @return the message headers, including the correlation ID
     * @throws Exception if credential exchange or the policy check fails
     */
    protected Map<String,String> getHeaders(HttpServletRequest request, boolean allowBasicAuth, boolean authorize) throws Exception {
        return getHeaders(request,allowBasicAuth, authorize, false);
    }

    /**
     * Builds REST operation headers and assigns a correlation ID. Services with a security chain
     * use its checked caller. Other services can still request a policy check or Basic exchange.
     *
     * @param request incoming HTTP request
     * @param allowBasicAuth whether to exchange Basic credentials for a use-once token
     * @param authorize whether to apply the audience policy
     * @param mandatory whether to invoke the enabled policy check even when the request has no token
     * @return the message headers, including the supplied, recovered or generated correlation ID
     * @throws Exception if credential exchange or the policy check fails
     */
    protected Map<String,String> getHeaders(HttpServletRequest request, boolean allowBasicAuth, boolean authorize, boolean mandatory) throws Exception {
        clear();

        var headers = readMessageHeaders(request);
        headers.remove(IAM_AUTHORIZATION);

        String correlationId = headers.get(CORRELATION_ID);
        String auth = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            headers.putIfAbsent(IAM_TOKEN, auth.substring(7));
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null) {
            CallerContext.apply(objectMapper);
            // An open proxy can forward credentials even under a shared anonymous security context.
            if (!(authentication instanceof AnonymousAuthenticationToken)) {
                headers.remove(IAM_TOKEN);
            }
            if (StringUtils.isBlank(correlationId)) {
                correlationId = (String) request.getAttribute(CORRELATION_ID);
            }
            headers.put(CORRELATION_ID, StringUtils.isBlank(correlationId) ? UUID.randomUUID().toString() : correlationId);
            return headers;
        }
        try {
            if (allowBasicAuth && auth != null && auth.startsWith("Basic ")) {
                if (StringUtils.isNotBlank(correlationId)) {
                    ThreadLocalState.putCorrelationId(correlationId);
                }
                var exchange = useOnceToken.getAuthenticatedToken(auth);
                headers.putIfAbsent(IAM_TOKEN, exchange.getBody());
                if (StringUtils.isBlank(correlationId)) {
                    correlationId = exchange.getHeader(CORRELATION_ID);
                }
            }
            if (authorize && (mandatory || headers.containsKey(IAM_TOKEN))) {
                if (StringUtils.isNotBlank(correlationId)) {
                    ThreadLocalState.putCorrelationId(correlationId);
                }
                var exchange = policy.authorise(getAudience(), headers.get(IAM_TOKEN));
                if (StringUtils.isBlank(correlationId)) {
                    correlationId = exchange.getHeader(CORRELATION_ID);
                }
            }
        } catch (Exception e) {
            CallerContext.clear();
            throw e;
        }
        headers.put(CORRELATION_ID, StringUtils.isBlank(correlationId) ? UUID.randomUUID().toString() : correlationId);
        return headers;
    }

    /**
     * Collects the first value of each Chthonios message header under its lowercase name. The cluster
     * passphrase and caller-supplied identity are omitted. Realm messages carry their own authorization.
     *
     * @param request incoming HTTP request
     * @return mutable message headers in request enumeration order
     */
    protected Map<String, String> readMessageHeaders(HttpServletRequest request) {
        var headers = new LinkedHashMap<String, String>();
        request.getHeaderNames().asIterator().forEachRemaining(name -> {
            String key = name.toLowerCase(Locale.ROOT);
            if (key.startsWith("x-chth-") && !key.startsWith("x-chth-iam-auth-") && !CLUSTER_PASSPHRASE.equals(key)) {
                headers.put(key, request.getHeader(name));
            }
        });
        return headers;
    }

    /**
     * Copies single-line Chthonios reply headers, omitting credentials and caller identity.
     *
     * @param response response to update
     * @param headers reply headers supplied by the SDK
     */
    protected void writeMessageHeaders(HttpServletResponse response, Map<String, Object> headers) {
        headers.forEach((name, value) -> {
            if (value != null && name.toLowerCase(Locale.ROOT).startsWith("x-chth-")
                    && !sensitive(name)) {
                String text = value.toString();
                if (!text.contains("\r") && !text.contains("\n")) {
                    response.setHeader(name, text);
                }
            }
        });
    }

    private static boolean sensitive(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return key.contains("secret") || key.contains("password") || key.contains("passphrase")
                || key.contains("authorization") || key.endsWith("-token") || key.startsWith("x-chth-iam-auth-");
    }

    /**
     * Copies reply headers other than credentials and caller identity onto the HTTP response.
     *
     * @param <T>            the type of the exchange body
     * @param response       the current HTTP servlet response
     * @param remoteExchange the exchange whose headers should be propagated to the response
     * @return the same {@code remoteExchange} for fluent chaining
     */
    protected <T> RemoteExchange<T> withRequestContext(HttpServletResponse response, RemoteExchange<T> remoteExchange) {
        remoteExchange.getHeaders().forEach((key, value) -> {
            if (!sensitive(key)) {
                response.setHeader(key, value);
            }
        });
        return remoteExchange;
    }

    /**
     * Runs the service operation with a correlation ID and clears thread-local state on exit,
     * including exceptional completion. Removes credential headers from the supplied map before
     * writing response headers.
     *
     * @param <T> service result type
     * @param response response to receive the filtered headers
     * @param headers mutable request headers, updated with the effective correlation ID
     * @param operation service call to execute
     * @return the value returned by the service call
     * @throws Exception if the service call fails
     */
    protected <T> T withRequestContext(HttpServletResponse response, Map<String, String> headers,
                                       Callable<T> operation) throws Exception {
        try {

            headers.keySet().removeIf(AbstractApi::sensitive);

            ThreadLocalState.putCorrelationId(headers.computeIfAbsent(CORRELATION_ID, key -> UUID.randomUUID().toString()));

            headers.forEach(response::setHeader);
            return operation.call();
        } finally {
            CallerContext.clear();
        }
    }

    /**
     * Challenges the client with a {@code 401 Unauthorized} response if no credentials are
     * present in the request.
     *
     * <p>Equivalent to calling {@link #basicAuthChallenge(HttpServletRequest, HttpServletResponse, String, String)}
     * with {@code null} username and password.</p>
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response
     * @return {@code true} if a challenge was issued (no credentials found); {@code false} otherwise
     */
    protected boolean basicAuthChallenge (HttpServletRequest request, HttpServletResponse response) {
        return basicAuthChallenge(request,response, null, null);
    }

    /**
     * Challenges the client with a {@code 401 Unauthorized} response if no credentials are
     * present in the request (neither headers nor explicit username/password parameters).
     *
     * <p>Credentials are considered present if any of the following are non-empty:
     * the {@code Authorization} header (case-insensitive), the {@code x-chth-iam-token}
     * header, the {@code x-chth-iam-username} header, the {@code x-chth-iam-password}
     * header, or the supplied {@code username} / {@code password} arguments.</p>
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response (status code and headers are mutated on challenge)
     * @param username an explicit username credential to check, or {@code null}
     * @param password an explicit password credential to check, or {@code null}
     * @return {@code true} if a challenge was issued; {@code false} if credentials were found
     */
    protected boolean basicAuthChallenge (HttpServletRequest request, HttpServletResponse response, String username, String password){
        if (StringUtils.isAllEmpty(
                request.getHeader(HttpHeaders.AUTHORIZATION.toLowerCase()),
                request.getHeader(HttpHeaders.AUTHORIZATION),
                username,
                password,
                request.getHeader(IAM_TOKEN),
                request.getHeader(IAM_USERNAME),
                request.getHeader(IAM_PASSWORD))){
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            challenge(response);
            return true;
        }
        return false;
    }

    /**
     * Spring MVC exception handler — delegates to {@link #getExceptionResponse} and clears
     * the {@link org.chthonios.core.lang.ThreadLocalState} before returning.
     *
     * @param req the current HTTP servlet request
     * @param res the current HTTP servlet response
     * @param ex  the exception raised during request processing
     * @return the formatted error response body
     * @throws Exception if response formatting fails
     */
    @ExceptionHandler(Exception.class)
    protected String handleException(HttpServletRequest req, HttpServletResponse res, Exception ex) throws Exception{
        clear();
        return this.getExceptionResponse(req, res, ex);
    }

    /**
     * Clears the {@link org.chthonios.core.lang.ThreadLocalState} at the start and
     * end of each request to prevent data leakage between threads.
     *
     * @throws Exception if the state-clear operation fails
     */
    protected void clear () throws Exception {
        CallerContext.clear();
    }
}
