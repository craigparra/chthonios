package org.chthonios.iam.realm.bus;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ReadListener;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletConnection;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpUpgradeHandler;
import jakarta.servlet.http.Part;
import org.chthonios.iam.realm.oauth.OAuthErrors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * An HTTP request made from a message, which never travels over a network. A message can set the realm, the operation,
 * the {@code Authorization} header and the operation's fields, and nothing else. There is no session, and what Spring
 * does not need throws {@link UnsupportedOperationException}.
 *
 * <p>One rule holds for every field that HTTP has in the path, the query or a form: it must be text. Null, a number, a
 * boolean or an object is refused as {@code invalid_request}, and so is text that is not valid Unicode. A query or form
 * field may also be a list of texts, which sends it once for each; an empty list is refused, because it would send
 * nothing. A path field may not be missing or blank, and always stays one segment of the path. A JSON body is passed on
 * as it is, for the endpoint to judge.</p>
 *
 * @since 1.0.0
 */
final class InMemoryRequest implements HttpServletRequest {

    private static final Pattern REALM = Pattern.compile("[a-z0-9-]+");
    private static final Pattern PATH_FIELD = Pattern.compile("\\{(\\w+)}");
    private static final Pattern HALF_A_PAIR = Pattern.compile("\\p{Cs}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String method;
    private final String uri;
    private final String decodedPath;
    private final String query;
    private final Map<String, String> headers;
    private final Map<String, String[]> parameters;
    private final byte[] body;
    private final ServletContext context;
    private final Map<String, Object> attributes = new HashMap<>();

    private InMemoryRequest(String method, String uri, String decodedPath, String query, Map<String, String> headers,
                            Map<String, String[]> parameters, byte[] body, ServletContext context) {
        this.method = method;
        this.uri = uri;
        this.decodedPath = decodedPath;
        this.query = query;
        this.headers = headers;
        this.parameters = Collections.unmodifiableMap(parameters);
        this.body = body;
        this.context = context;
    }

    /**
     * @param root          the path the realms are served under
     * @param realm         the realm's name
     * @param operation     what to ask for
     * @param authorization the value of the {@code Authorization} header, or null for none
     * @param fields        the message's fields
     * @param context       the application's servlet context
     * @return the request
     * @throws org.springframework.security.oauth2.core.OAuth2AuthenticationException {@code invalid_request} when the
     *                                                                                realm or a field cannot be used
     */
    static InMemoryRequest of(String root, String realm, RealmOperation operation, String authorization,
                              ObjectNode fields, ServletContext context) {
        if (!isRealm(realm)) {
            throw invalid();
        }
        ObjectNode rest = fields.deepCopy();
        String base = root + "/" + realm;
        StringBuilder encoded = new StringBuilder(base);
        StringBuilder decoded = new StringBuilder(base);
        Matcher names = PATH_FIELD.matcher(operation.path);
        int end = 0;
        while (names.find()) {
            String value = text(rest.remove(names.group(1)));
            if (value.isBlank()) {
                throw invalid();
            }
            String fixed = operation.path.substring(end, names.start());
            encoded.append(fixed).append(encode(value));
            decoded.append(fixed).append(value);
            end = names.end();
        }
        encoded.append(operation.path.substring(end));
        decoded.append(operation.path.substring(end));

        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (authorization != null) {
            headers.put(HttpHeaders.AUTHORIZATION, authorization);
        }
        Map<String, String[]> parameters = Map.of();
        String query = null;
        byte[] body = new byte[0];
        switch (operation.kind) {
            case FORM -> {
                parameters = parameters(rest);
                headers.put(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE);
            }
            case QUERY -> {
                parameters = parameters(rest);
                query = parameters.isEmpty() ? null : query(parameters);
            }
            case JSON -> {
                body = json(rest);
                headers.put(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
            }
        }
        return new InMemoryRequest(operation.method.name(), encoded.toString(), decoded.toString(), query, headers,
                parameters, body, context);
    }

    /**
     * @param name a realm's name, or null
     * @return whether it can be one, so it cannot change the path
     */
    static boolean isRealm(String name) {
        return name != null && REALM.matcher(name).matches();
    }

    // Text that is not valid Unicode can only be written as an escape. Nothing else is escaped that need not be, so the
    // body does not get longer than the message's.
    private static byte[] json(ObjectNode fields) {
        return HALF_A_PAIR.matcher(JSON.writeValueAsString(fields)).replaceAll(half ->
                "\\\\u%04x".formatted((int) half.group().charAt(0))).getBytes(UTF_8);
    }

    private static Map<String, String[]> parameters(ObjectNode fields) {
        Map<String, String[]> parameters = new LinkedHashMap<>();
        fields.properties().forEach(field -> {
            requireUnicode(field.getKey());
            JsonNode value = field.getValue();
            List<String> texts = new ArrayList<>();
            if (value.isArray()) {
                value.forEach(each -> texts.add(text(each)));
            } else {
                texts.add(text(value));
            }
            if (texts.isEmpty()) {
                throw invalid();
            }
            parameters.put(field.getKey(), texts.toArray(String[]::new));
        });
        return parameters;
    }

    private static String query(Map<String, String[]> parameters) {
        return parameters.entrySet().stream().flatMap(field -> Stream.of(field.getValue())
                .map(value -> encode(field.getKey()) + "=" + encode(value))).collect(Collectors.joining("&"));
    }

    // Leaves only letters, digits and -._~ as they are, so no value can begin another part of the address.
    private static String encode(String value) {
        return UriUtils.encode(value, UTF_8);
    }

    private static String text(JsonNode value) {
        if (value == null || !value.isString()) {
            throw invalid();
        }
        return requireUnicode(value.stringValue());
    }

    // Encoding would turn half a surrogate pair into a question mark, and so name something else.
    private static String requireUnicode(String text) {
        if (!UTF_8.newEncoder().canEncode(text)) {
            throw invalid();
        }
        return text;
    }

    private static RuntimeException invalid() {
        return OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
    }

    /** Leaves out the headers and fields, which may hold credentials, and the path, which may hold what was sent. */
    @Override
    public String toString() {
        return "InMemoryRequest[" + method + "]";
    }

    @Override
    public String getMethod() {
        return method;
    }

    @Override
    public String getRequestURI() {
        return uri;
    }

    @Override
    public StringBuffer getRequestURL() {
        return new StringBuffer(getScheme()).append("://").append(getServerName()).append(uri);
    }

    @Override
    public String getContextPath() {
        return "";
    }

    /** Decoded, as a server gives it. */
    @Override
    public String getServletPath() {
        return decodedPath;
    }

    @Override
    public String getPathInfo() {
        return null;
    }

    @Override
    public String getPathTranslated() {
        return null;
    }

    @Override
    public String getQueryString() {
        return query;
    }

    @Override
    public String getHeader(String name) {
        return headers.get(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
        String value = headers.get(name);
        return Collections.enumeration(value == null ? List.of() : List.of(value));
    }

    @Override
    public Enumeration<String> getHeaderNames() {
        return Collections.enumeration(headers.keySet());
    }

    /** None of the headers a message can set is a date. */
    @Override
    public long getDateHeader(String name) {
        return -1;
    }

    /** None of the headers a message can set is a number. */
    @Override
    public int getIntHeader(String name) {
        return -1;
    }

    @Override
    public String getParameter(String name) {
        String[] values = parameters.get(name);
        return values == null ? null : values[0];
    }

    @Override
    public Enumeration<String> getParameterNames() {
        return Collections.enumeration(parameters.keySet());
    }

    @Override
    public String[] getParameterValues(String name) {
        return parameters.get(name);
    }

    @Override
    public Map<String, String[]> getParameterMap() {
        return parameters;
    }

    @Override
    public Object getAttribute(String name) {
        return attributes.get(name);
    }

    @Override
    public Enumeration<String> getAttributeNames() {
        return Collections.enumeration(List.copyOf(attributes.keySet()));
    }

    @Override
    public void setAttribute(String name, Object value) {
        if (value == null) {
            attributes.remove(name);
        } else {
            attributes.put(name, value);
        }
    }

    @Override
    public void removeAttribute(String name) {
        attributes.remove(name);
    }

    @Override
    public String getCharacterEncoding() {
        return UTF_8.name();
    }

    /** The request is always UTF-8. */
    @Override
    public void setCharacterEncoding(String encoding) {
    }

    @Override
    public String getContentType() {
        return headers.get(HttpHeaders.CONTENT_TYPE);
    }

    @Override
    public int getContentLength() {
        return body.length;
    }

    @Override
    public long getContentLengthLong() {
        return body.length;
    }

    /** A form is already in the parameters, as it is once a server has read it. */
    @Override
    public ServletInputStream getInputStream() {
        ByteArrayInputStream in = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public int read() {
                return in.read();
            }

            @Override
            public int read(byte[] target, int offset, int length) {
                return in.read(target, offset, length);
            }

            @Override
            public boolean isFinished() {
                return in.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener listener) {
                throw new UnsupportedOperationException();
            }
        };
    }

    @Override
    public ServletContext getServletContext() {
        return context;
    }

    @Override
    public DispatcherType getDispatcherType() {
        return DispatcherType.REQUEST;
    }

    @Override
    public String getProtocol() {
        return "HTTP/1.1";
    }

    @Override
    public String getScheme() {
        return "http";
    }

    @Override
    public String getServerName() {
        return "localhost";
    }

    @Override
    public int getServerPort() {
        return 80;
    }

    @Override
    public boolean isSecure() {
        return false;
    }

    /** No address, and not a local one, because a local one might be trusted. */
    @Override
    public String getRemoteAddr() {
        return "0.0.0.0";
    }

    @Override
    public String getRemoteHost() {
        return getRemoteAddr();
    }

    /** The server's own language, as when a client names none. */
    @Override
    public Locale getLocale() {
        return Locale.getDefault();
    }

    @Override
    public Enumeration<Locale> getLocales() {
        return Collections.enumeration(List.of(getLocale()));
    }

    @Override
    public String getAuthType() {
        return null;
    }

    @Override
    public String getRemoteUser() {
        return null;
    }

    @Override
    public Principal getUserPrincipal() {
        return null;
    }

    @Override
    public boolean isUserInRole(String role) {
        return false;
    }

    @Override
    public Cookie[] getCookies() {
        return null;
    }

    @Override
    public HttpSession getSession(boolean create) {
        if (create) {
            throw new UnsupportedOperationException();
        }
        return null;
    }

    @Override
    public HttpSession getSession() {
        return getSession(true);
    }

    @Override
    public String getRequestedSessionId() {
        return null;
    }

    @Override
    public boolean isRequestedSessionIdValid() {
        return false;
    }

    @Override
    public boolean isAsyncStarted() {
        return false;
    }

    @Override
    public boolean isAsyncSupported() {
        return false;
    }

    @Override
    public AsyncContext startAsync() {
        throw new UnsupportedOperationException();
    }

    @Override
    public AsyncContext startAsync(ServletRequest request, ServletResponse response) {
        throw new UnsupportedOperationException();
    }

    @Override
    public AsyncContext getAsyncContext() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String changeSessionId() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean isRequestedSessionIdFromCookie() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean isRequestedSessionIdFromURL() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean authenticate(HttpServletResponse response) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void login(String username, String password) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void logout() {
        throw new UnsupportedOperationException();
    }

    @Override
    public Collection<Part> getParts() {
        throw new UnsupportedOperationException();
    }

    @Override
    public Part getPart(String name) {
        throw new UnsupportedOperationException();
    }

    @Override
    public <T extends HttpUpgradeHandler> T upgrade(Class<T> type) {
        throw new UnsupportedOperationException();
    }

    @Override
    public BufferedReader getReader() {
        throw new UnsupportedOperationException();
    }

    @Override
    public RequestDispatcher getRequestDispatcher(String path) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int getRemotePort() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getLocalName() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getLocalAddr() {
        throw new UnsupportedOperationException();
    }

    @Override
    public int getLocalPort() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getRequestId() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getProtocolRequestId() {
        throw new UnsupportedOperationException();
    }

    @Override
    public ServletConnection getServletConnection() {
        throw new UnsupportedOperationException();
    }
}
