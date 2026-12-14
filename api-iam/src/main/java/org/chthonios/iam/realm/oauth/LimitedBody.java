package org.chthonios.iam.realm.oauth;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * A request whose body ends with a refusal when it is longer than a request to a realm may be. A body sent in chunks
 * does not say how long it is, so only reading it can tell.
 *
 * @since 1.0.0
 */
public final class LimitedBody extends HttpServletRequestWrapper {

    /** The most bytes a body may have, over HTTP and over the bus: 1 MiB. */
    public static final int MAX_BYTES = 1 << 20;

    private ServletInputStream in;

    /**
     * @param request the request
     */
    LimitedBody(HttpServletRequest request) {
        super(request);
    }

    /**
     * @param bytes how long a body is
     * @throws org.springframework.security.oauth2.core.OAuth2AuthenticationException {@code invalid_request} when that
     *                                                                                is too long
     */
    public static void require(long bytes) {
        if (bytes > MAX_BYTES) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST, "The body is larger than 1 MiB.");
        }
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        if (in == null) {
            in = new Limited(super.getInputStream());
        }
        return in;
    }

    @Override
    public BufferedReader getReader() throws IOException {
        String encoding = getCharacterEncoding();
        return new BufferedReader(new InputStreamReader(getInputStream(),
                encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding)));
    }

    private static final class Limited extends ServletInputStream {

        private final ServletInputStream in;
        private long read;

        private Limited(ServletInputStream in) {
            this.in = in;
        }

        @Override
        public int read() throws IOException {
            int next = in.read();
            if (next >= 0) {
                require(++read);
            }
            return next;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            // One byte more than is allowed tells whether the body goes on.
            int count = in.read(target, offset, (int) Math.min(length, MAX_BYTES + 1 - read));
            if (count > 0) {
                read += count;
                require(read);
            }
            return count;
        }

        @Override
        public int available() throws IOException {
            return in.available();
        }

        @Override
        public void close() throws IOException {
            in.close();
        }

        @Override
        public boolean isFinished() {
            return in.isFinished();
        }

        @Override
        public boolean isReady() {
            return in.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            in.setReadListener(listener);
        }
    }
}
