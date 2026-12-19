package org.chthonios.mail.bus;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Loopback SMTP endpoint. Capture envelope commands independently of the transmitted MIME headers. */
public final class SmtpCapture implements AutoCloseable {
    /** How the test server behaves. */
    public enum Mode { ACCEPT, REFUSE_SECOND, REFUSE_DATA, LOSE_REPLY, ADVERTISE_TLS, REQUIRE_TLS, REQUIRE_AUTH, SUPPORT_UTF8 }

    private final Mode mode;
    private final ServerSocket server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
    private final Thread listener;
    private volatile IOException failure;
    final AtomicInteger connections = new AtomicInteger();
    final List<String> senders = new CopyOnWriteArrayList<>();
    final List<String> recipients = new CopyOnWriteArrayList<>();
    final List<byte[]> data = new CopyOnWriteArrayList<>();
    volatile boolean smtpUtf8;
    volatile boolean starttls;
    volatile boolean authenticated;

    /** Starts an SMTP server that records what it receives. */
    public SmtpCapture(Mode mode) throws IOException {
        this.mode = mode;
        listener = Thread.startVirtualThread(() -> {
            while (!server.isClosed()) {
                try (var client = server.accept()) {
                    connections.incrementAndGet();
                    serve(client);
                } catch (IOException e) {
                    if (!server.isClosed()) failure = e;
                    return;
                }
            }
        });
    }

    /** Returns the port that the server listens on. */
    public int port() { return server.getLocalPort(); }
    /** Returns the recipients it was given. */
    public List<String> envelopeRecipients() { return List.copyOf(recipients); }
    /** Returns how many messages it received. */
    public int dataCount() { return data.size(); }

    /** Returns the first message it received. */
    public MimeMessage message() throws Exception {
        return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(data.getFirst()));
    }

    private void serve(Socket client) throws IOException {
        starttls = false;
        authenticated = false;
        smtpUtf8 = false;
        client.setSoTimeout(5000);
        var in = new BufferedReader(new InputStreamReader(client.getInputStream(), ISO_8859_1));
        var out = new PrintWriter(client.getOutputStream(), true, ISO_8859_1);
        out.print("220 localhost ready\r\n");
        out.flush();
        String line;
        while ((line = in.readLine()) != null) {
            String response = "250 OK";
            if (line.startsWith("EHLO")) {
                response = switch (mode) {
                    case ADVERTISE_TLS, REQUIRE_TLS -> starttls ? "250 localhost" : "250-localhost\r\n250 STARTTLS";
                    case SUPPORT_UTF8 -> "250-localhost\r\n250 SMTPUTF8";
                    case REQUIRE_AUTH -> "250-localhost\r\n250 AUTH PLAIN";
                    default -> "250 localhost";
                };
            } else if (mode == Mode.REQUIRE_AUTH && line.startsWith("AUTH PLAIN ")) {
                String credentials = new String(Base64.getDecoder().decode(line.substring(11)), ISO_8859_1);
                authenticated = credentials.endsWith("\0relay-user\0relay-password");
                response = authenticated ? "235 authenticated" : "535 denied";
            } else if (line.equals("STARTTLS")) {
                starttls = true;
                if (mode == Mode.REQUIRE_TLS) {
                    out.print("220 upgrade\r\n");
                    out.flush();
                    var sockets = (SSLSocketFactory) SSLSocketFactory.getDefault();
                    var tls = (SSLSocket) sockets.createSocket(client, "localhost", client.getPort(), true);
                    tls.setUseClientMode(false);
                    tls.startHandshake();
                    in = new BufferedReader(new InputStreamReader(tls.getInputStream(), ISO_8859_1));
                    out = new PrintWriter(tls.getOutputStream(), true, ISO_8859_1);
                    continue;
                }
                response = "454 TLS unavailable";
            } else if (line.startsWith("MAIL FROM:")) {
                if (mode == Mode.REQUIRE_TLS && !starttls) response = "530 TLS required";
                smtpUtf8 = line.contains(" SMTPUTF8");
                senders.add(path(line));
                if (mode == Mode.REQUIRE_AUTH && !authenticated) response = "530 authenticate first";
            } else if (line.startsWith("RCPT TO:")) {
                recipients.add(path(line));
                if (mode == Mode.REFUSE_SECOND && recipients.size() == 2) response = "550 secret refusal";
            } else if (line.equals("DATA")) {
                out.print("354 continue\r\n");
                out.flush();
                var message = new StringBuilder();
                while ((line = in.readLine()) != null && !line.equals(".")) {
                    message.append(line.startsWith(".") ? line.substring(1) : line).append("\r\n");
                }
                if (line == null) return;
                data.add(message.toString().getBytes(ISO_8859_1));
                if (mode == Mode.LOSE_REPLY) return;
                if (mode == Mode.REFUSE_DATA) response = "554 secret refusal";
            } else if (line.equals("QUIT")) {
                out.print("221 bye\r\n");
                out.flush();
                return;
            }
            out.print(response + "\r\n");
            out.flush();
        }
    }

    private static String path(String line) {
        String address = line.substring(line.indexOf('<') + 1, line.indexOf('>'));
        return new String(address.getBytes(ISO_8859_1), UTF_8);
    }

    @Override public void close() throws Exception {
        server.close();
        listener.join(6000);
        if (listener.isAlive()) throw new AssertionError("SMTP listener still running");
        if (failure != null) throw failure;
    }
}
