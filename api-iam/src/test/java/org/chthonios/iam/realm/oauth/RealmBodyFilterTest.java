package org.chthonios.iam.realm.oauth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sends bodies to a real server that takes large uploads, as the monolith's does. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {"chthonios.service.iam.api.path=iam",
        "spring.servlet.multipart.max-file-size=1000MB", "spring.servlet.multipart.max-request-size=1000MB",
        "server.tomcat.max-swallow-size=-1"})
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class RealmBodyFilterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOKEN = "POST /iam/realms/default/oauth2/token";
    private static final String PATS = "POST /iam/realms/default/tokens";
    private static final String MULTIPART = "multipart/form-data; boundary=b";
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String BOB = basic("bob", "bobspassword");
    private static final String PARTS = "--b\r\nContent-Disposition: form-data; name=\"grant_type\"\r\n\r\n"
            + "client_credentials\r\n--b\r\nContent-Disposition: form-data; name=\"f\"; filename=\"f\"\r\n\r\n";

    @TempDir
    private static Path uploads;

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void uploads(DynamicPropertyRegistry properties) {
        properties.add("spring.servlet.multipart.location", () -> uploads.toString());
    }

    /**
     * @param early  whether it came before the body ended
     * @param stored whether the server had written a file by then
     */
    private record Reply(String head, String text, boolean early, boolean stored) {

        int status() {
            return Integer.parseInt(head.split(" ")[1]);
        }

        JsonNode body() {
            return JSON.readTree(text);
        }
    }

    private static String head(String line, String authorization, String... headers) {
        StringBuilder head = new StringBuilder(line).append(" HTTP/1.1\r\nHost: localhost\r\n");
        if (authorization != null) {
            head.append("Authorization: ").append(authorization).append("\r\n");
        }
        for (String header : headers) {
            head.append(header).append("\r\n");
        }
        return head.append("\r\n").toString();
    }

    private static boolean stored() throws IOException {
        try (Stream<Path> files = Files.list(uploads)) {
            return files.findAny().isPresent();
        }
    }

    private static void chunk(OutputStream out, byte[] bytes) throws IOException {
        out.write((Integer.toHexString(bytes.length) + "\r\n").getBytes(ISO_8859_1));
        out.write(bytes);
        out.write("\r\n".getBytes(ISO_8859_1));
        out.flush();
    }

    private static byte[] letters(int count) {
        return "x".repeat(count).getBytes(ISO_8859_1);
    }

    /** Sends a request with its whole body, if it has one. */
    private Reply send(String head, String body) throws IOException {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(30_000);
            socket.getOutputStream().write((head + body).getBytes(ISO_8859_1));
            return read(socket.getInputStream(), false, false);
        }
    }

    /**
     * Sends 1.5 MiB of a body in chunks and waits for a reply, or for a file, before it ends the body.
     *
     * @param more how many MiB to send after the reply
     */
    private Reply stream(String line, String authorization, String type, int more) throws Exception {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            out.write(head(line, authorization, "Content-Type: " + type, "Transfer-Encoding: chunked")
                    .getBytes(ISO_8859_1));
            boolean parts = type.toLowerCase().startsWith("multipart");
            chunk(out, (parts ? PARTS : "grant_type=client_credentials&colour=").getBytes(ISO_8859_1));
            for (int i = 0; i < 3; i++) {
                chunk(out, letters(1 << 19));
            }
            long end = System.nanoTime() + 2_000_000_000L;
            boolean stored = false;
            while (in.available() == 0 && !stored && System.nanoTime() < end) {
                stored = stored();
                Thread.onSpinWait();
            }
            boolean early = in.available() > 0;
            for (int i = 0; i < more; i++) {
                chunk(out, letters(1 << 20));
                stored |= stored();
            }
            if (parts) {
                chunk(out, "\r\n--b--\r\n".getBytes(ISO_8859_1));
            }
            out.write("0\r\n\r\n".getBytes(ISO_8859_1));
            return read(in, early, stored || stored());
        }
    }

    /** Reads one reply, which is all there is when the server closes the connection. */
    private static Reply read(InputStream in, boolean early, boolean stored) throws IOException {
        StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            int next = in.read();
            assertTrue(next >= 0, () -> "The connection ended: " + head);
            head.append((char) next);
        }
        String said = head.toString();
        String text;
        Matcher length = Pattern.compile("Content-Length: (\\d+)").matcher(said);
        if (said.contains("Connection: close")) {
            text = new String(in.readAllBytes(), ISO_8859_1);
        } else if (length.find()) {
            text = new String(in.readNBytes(Integer.parseInt(length.group(1))), ISO_8859_1);
        } else {
            StringBuilder rest = new StringBuilder();
            while (said.contains("Transfer-Encoding: chunked") && rest.indexOf("\r\n0\r\n\r\n") < 0) {
                rest.append((char) in.read());
            }
            text = rest.toString();
        }
        // The replies are short enough to be one chunk.
        int from = text.indexOf('{');
        return new Reply(said, from < 0 ? "" : text.substring(from, text.lastIndexOf('}') + 1), early, stored);
    }

    private String bearer() throws IOException {
        String form = "grant_type=client_credentials";
        Reply reply = send(head(TOKEN, BOB, "Content-Type: " + FORM, "Content-Length: " + form.length()), form);
        assertEquals(200, reply.status(), reply.text());
        return "Bearer " + reply.body().get("access_token").asString();
    }

    private static void refused(Reply reply, String reason) {
        assertFalse(reply.stored(), "The server wrote a file");
        assertEquals(400, reply.status(), reply.text());
        assertEquals("invalid_request", reply.body().get("error").asString());
        assertTrue(reply.body().get("error_description").asString().contains(reason), reply.text());
        assertTrue(reply.head().contains("Content-Type: application/json"), reply.head());
        assertTrue(reply.early(), "The server read the body first");
    }

    static List<Arguments> unsized() {
        List<Arguments> all = new ArrayList<>();
        for (String line : List.of(TOKEN, PATS)) {
            for (boolean signedIn : new boolean[]{true, false}) {
                for (String type : List.of(MULTIPART, "Multipart/Form-DATA ; Boundary=b", "multipart/mixed; boundary=b",
                        FORM, "Application/X-WWW-Form-Urlencoded ; charset=UTF-8")) {
                    all.add(Arguments.of(line, signedIn, type));
                }
            }
        }
        return all;
    }

    @ParameterizedTest
    @MethodSource("unsized")
    void anUploadOrAFormWithoutALengthIsRefusedUnread(String line, boolean signedIn, String type) throws Exception {
        String authorization = !signedIn ? null : line.equals(TOKEN) ? BOB : bearer();
        refused(stream(line, authorization, type, 0), type.toLowerCase().startsWith("m") ? "upload" : "Content-Length");
    }

    /** Spring reads the form of a PUT, PATCH or DELETE before its security filters run. */
    @ParameterizedTest
    @ValueSource(strings = {"PUT /iam/realms/staff/admin/users/x", "PATCH /iam/realms/staff/admin/users/x",
            "DELETE /iam/realms/default/tokens/x", "GET /iam/realms/default/groups", "POST /iam/realms/nowhere/tokens",
            "PUT /iam/realms/nowhere/tokens", "POST /iam/realms/default/nothing", "PUT /iam/realms/default/nothing",
            "PUT /iam/realms", "PUT /iam/%72ealms/default/tokens", "PUT /iam/realms;a=b/default/tokens",
            "PUT /iam//realms/default/tokens", "PUT /iam/auth/../realms/default/tokens"})
    void soItIsForEveryMethodAndPath(String line) throws Exception {
        refused(stream(line, null, MULTIPART, 0), "upload");
        refused(stream(line, null, FORM, 0), "Content-Length");
    }

    @ParameterizedTest
    @ValueSource(strings = {TOKEN, "PUT /iam/realms/staff/admin/users/x", "PUT /iam/realms/nowhere/tokens"})
    void aFormThatSaysItIsTooLongIsRefusedUnread(String line) throws Exception {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(5_000);
            socket.getOutputStream().write(head(line, BOB, "Content-Type: " + FORM, "Content-Length: 1048577")
                    .getBytes(ISO_8859_1));
            byte[] start = socket.getInputStream().readNBytes(12);
            assertEquals("HTTP/1.1 400", new String(start, ISO_8859_1));
        }
    }

    @Test
    void anUploadWithALengthIsRefusedToo() throws Exception {
        String body = PARTS + "x\r\n--b--\r\n";
        Reply reply = send(head(TOKEN, BOB, "Content-Type: " + MULTIPART, "Content-Length: " + body.length()), body);
        assertEquals(400, reply.status(), reply.text());
        assertTrue(reply.text().contains("upload"), reply.text());
    }

    /** The server goes on reading and throws away what it reads, because the limit for that is off. */
    @Test
    void theConnectionClosesWhenTheRestOfTheBodyHasCome() throws Exception {
        Reply reply = stream(PATS, null, MULTIPART, 100);
        refused(reply, "upload");
        assertTrue(reply.head().contains("Connection: close"), reply.head());
    }

    /** As {@code curl -X POST} sends it. */
    @Test
    void aFormWithoutABodyNeedsNoLength() throws Exception {
        Reply token = send(head(TOKEN, basic("viewer", "viewer-secret"), "Content-Type: " + FORM), "");
        assertEquals(400, token.status());
        assertEquals("invalid_request", token.body().get("error").asString());
        assertFalse(token.text().contains("Content-Length"), token.text());

        String form = "grant_type=client_credentials";
        Reply head = send(head("POST /iam/realms/staff/oauth2/token", basic("head", "filepass"),
                "Content-Type: " + FORM, "Content-Length: " + form.length()), form);
        String bearer = "Bearer " + head.body().get("access_token").asString();
        assertEquals(204, send(head("POST /iam/realms/staff/admin/keys/rotate", bearer, "Content-Type: " + FORM), "")
                .status());
    }

    @ParameterizedTest
    @CsvSource({"100,201", "1048577,400"})
    void jsonInChunksStillWorksUpToTheLimit(int length, int status) throws Exception {
        String pat = "{\"name\":\"ci\",\"audience\":[\"" + IAC + "\"]}";
        String body = pat + " ".repeat(length - pat.length());
        Reply reply = send(head(PATS, bearer(), "Content-Type: application/json", "Transfer-Encoding: chunked"),
                Integer.toHexString(length) + "\r\n" + body + "\r\n0\r\n\r\n");
        assertEquals(status, reply.status(), reply.text());
    }

    /** Uploads elsewhere, such as IAC's documents, are the server's to limit. */
    @Test
    void nothingChangesOutsideTheRealms() throws Exception {
        Reply reply = stream("POST /iam/auth/token", null, MULTIPART, 0);
        assertTrue(reply.stored());
        assertFalse(reply.text().contains("upload"), reply.text());
        Reply form = stream("PUT /iam/realmsandmore", null, FORM, 0);
        assertFalse(form.early());
    }
}
