package org.chthonios.iam.realm.bus;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.oauth.OAuthErrors;
import org.springframework.http.HttpHeaders;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Keeps a response in memory. As with a server's, its status and headers do not change once it is committed, so a
 * failure after that cannot pass for an answer, and what is written after an error is ignored. Where a server would show
 * its error page, the body is the JSON of every other refusal. What Spring does not need throws
 * {@link UnsupportedOperationException}.
 *
 * @since 1.0.0
 */
final class InMemoryResponse implements HttpServletResponse {

    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private final ServletOutputStream out = new Out();
    private final PrintWriter writer = new PrintWriter(new OutputStreamWriter(out, UTF_8));
    private final Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private int status = SC_OK;
    private boolean committed;
    private boolean ended;

    /**
     * @return what was written, which is empty when there is no body
     */
    String body() {
        writer.flush();
        return body.toString(UTF_8);
    }

    /** Leaves the body and the headers out, because they may hold a token or a secret. */
    @Override
    public String toString() {
        return "InMemoryResponse[status=" + status + "]";
    }

    @Override
    public int getStatus() {
        return status;
    }

    @Override
    public void setStatus(int status) {
        if (!committed) {
            this.status = status;
        }
    }

    @Override
    public void sendError(int status) throws IOException {
        resetBuffer();
        OAuthErrors.write(this, status);
        writer.flush();
        committed = true;
        ended = true;
    }

    @Override
    public void sendError(int status, String message) throws IOException {
        sendError(status);
    }

    @Override
    public boolean containsHeader(String name) {
        return headers.containsKey(name);
    }

    @Override
    public String getHeader(String name) {
        List<String> values = headers.get(name);
        return values == null ? null : values.getFirst();
    }

    @Override
    public Collection<String> getHeaders(String name) {
        return List.copyOf(headers.getOrDefault(name, List.of()));
    }

    @Override
    public Collection<String> getHeaderNames() {
        return List.copyOf(headers.keySet());
    }

    @Override
    public void setHeader(String name, String value) {
        if (!committed) {
            headers.remove(name);
            addHeader(name, value);
        }
    }

    @Override
    public void addHeader(String name, String value) {
        if (!committed && value != null) {
            headers.computeIfAbsent(name, added -> new ArrayList<>()).add(value);
        }
    }

    @Override
    public void setIntHeader(String name, int value) {
        setHeader(name, String.valueOf(value));
    }

    @Override
    public void addIntHeader(String name, int value) {
        addHeader(name, String.valueOf(value));
    }

    @Override
    public String getContentType() {
        return getHeader(HttpHeaders.CONTENT_TYPE);
    }

    @Override
    public void setContentType(String type) {
        setHeader(HttpHeaders.CONTENT_TYPE, type);
    }

    @Override
    public void setContentLength(int length) {
        setContentLengthLong(length);
    }

    @Override
    public void setContentLengthLong(long length) {
        setHeader(HttpHeaders.CONTENT_LENGTH, String.valueOf(length));
    }

    @Override
    public String getCharacterEncoding() {
        return UTF_8.name();
    }

    /** The response is always UTF-8. */
    @Override
    public void setCharacterEncoding(String encoding) {
    }

    @Override
    public ServletOutputStream getOutputStream() {
        return out;
    }

    @Override
    public PrintWriter getWriter() {
        return writer;
    }

    @Override
    public int getBufferSize() {
        return 0;
    }

    /** The buffer grows as needed. */
    @Override
    public void setBufferSize(int size) {
    }

    @Override
    public void flushBuffer() {
        writer.flush();
        committed = true;
    }

    @Override
    public boolean isCommitted() {
        return committed;
    }

    @Override
    public void resetBuffer() {
        if (committed) {
            throw new IllegalStateException("The response is already committed");
        }
        writer.flush();
        body.reset();
    }

    @Override
    public void reset() {
        resetBuffer();
        headers.clear();
        status = SC_OK;
    }

    @Override
    public Locale getLocale() {
        return Locale.getDefault();
    }

    /** No reply depends on it. */
    @Override
    public void setLocale(Locale locale) {
    }

    /** There is no session to add to an address. */
    @Override
    public String encodeURL(String url) {
        return url;
    }

    @Override
    public String encodeRedirectURL(String url) {
        return url;
    }

    @Override
    public void addCookie(Cookie cookie) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void sendRedirect(String location, int status, boolean clearBuffer) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void setDateHeader(String name, long date) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void addDateHeader(String name, long date) {
        throw new UnsupportedOperationException();
    }

    private final class Out extends ServletOutputStream {

        @Override
        public void write(int b) {
            if (!ended) {
                body.write(b);
            }
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            if (!ended) {
                body.write(bytes, offset, length);
            }
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setWriteListener(WriteListener listener) {
            throw new UnsupportedOperationException();
        }
    }
}
