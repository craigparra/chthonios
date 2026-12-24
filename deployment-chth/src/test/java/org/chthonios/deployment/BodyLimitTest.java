package org.chthonios.deployment;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks that a caller can't fill the server's memory with a long body. */
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("standalone")
class BodyLimitTest {

    private static final int LIMIT = 2_000_000;

    @Value("${local.server.port}")
    private int port;

    @Test
    void refusesALongBody() throws Exception {
        assertEquals(413, post("/iac/resources", "application/json", BodyPublishers.ofByteArray(json(LIMIT + 1))));
    }

    @Test
    void refusesALongBodyWithoutALength() throws Exception {
        assertEquals(413, post("/iac/resources", "application/json",
                BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(json(LIMIT + 1)))));
    }

    /** A label the caller chooses must not lift the limit. */
    @Test
    void refusesALongBodyThatClaimsToBeAForm() throws Exception {
        assertEquals(413, post("/iac/resources", "application/x-www-form-urlencoded",
                BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(json(LIMIT + 1)))));
    }

    @Test
    void refusesPathsThatClimbOutOfIam() throws Exception {
        assertEquals(413, post("/iam/../iac/resources", "application/x-www-form-urlencoded",
                BodyPublishers.ofByteArray(json(LIMIT + 1))));
    }

    @Test
    void leavesFormsToIam() throws Exception {
        assertEquals(401, post("/iam/realms/default/oauth2/token", "application/x-www-form-urlencoded",
                BodyPublishers.ofString("grant_type=client_credentials&client_id=nobody&client_secret=wrong")));
    }

    @Test
    void letsABodyOfTheLimitThrough() throws Exception {
        assertEquals(401, post("/iac/resources", "application/json", BodyPublishers.ofByteArray(json(LIMIT))));
    }

    @Test
    void refusesALongDocument() throws Exception {
        assertEquals(413, upload(21_000_000));
    }

    @Test
    void letsADocumentLongerThanABodyThrough() throws Exception {
        assertEquals(401, upload(LIMIT + 1));
    }

    private static byte[] json(int length) {
        String start = "{\"apiVersion\":\"iac.chthonios.org/v1\",\"kind\":\"Resource\",\"metadata\":{\"name\":\"long\"},\"spec\":{\"x\":\"";
        return (start + "x".repeat(length - start.length() - 3) + "\"}}").getBytes(StandardCharsets.UTF_8);
    }

    private int upload(int length) throws Exception {
        var start = "--b\r\nContent-Disposition: form-data; name=\"document\"; filename=\"x.txt\"\r\nContent-Type: text/plain\r\n\r\n";
        return post("/iac/documents/lab", "multipart/form-data; boundary=b", BodyPublishers.ofByteArrays(List.of(
                start.getBytes(StandardCharsets.UTF_8), new byte[length], "\r\n--b--\r\n".getBytes(StandardCharsets.UTF_8))));
    }

    private int post(String path, String type, BodyPublisher body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", type)
                .header("Accept", "application/json").POST(body).build();
        try (var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }
}
