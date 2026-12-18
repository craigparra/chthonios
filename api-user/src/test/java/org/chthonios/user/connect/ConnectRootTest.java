package org.chthonios.user.connect;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The gateway serves the connect pages at {@code /user/connect/...} and IAM's return at {@code /user/login/callback},
 * so the browser-facing root must be an origin followed by exactly {@code /user}. A deeper path would send every
 * provider back to a page that does not exist.
 */
class ConnectRootTest {
    private static ConnectService service(String root, String base) {
        return new ConnectService(null, null, null, root, base);
    }

    @Test
    void rootIsAnOriginFollowedByUser() {
        for (String root : List.of("https://chthonios.example.org/user", "https://chthonios.example.org/user/",
                "https://chthonios.example.org:8443/user", "http://127.0.0.1:8080/user", "http://localhost/user")) {
            assertTrue(service(root, "").enabled(), root);
        }
        assertTrue(service("", "https://chthonios.example.org").enabled());
        assertTrue(service("", "https://chthonios.example.org/").enabled());
        assertFalse(service("", "").enabled());

        for (String root : List.of("https://chthonios.example.org/gw/user", "https://chthonios.example.org/users",
                "https://chthonios.example.org/xuser", "https://chthonios.example.org/user/user",
                "https://chthonios.example.org", "http://chthonios.example.org/user",
                "https://chthonios.example.org/user?x=1")) {
            var failure = assertThrows(IllegalArgumentException.class, () -> service(root, ""), root);
            assertFalse(failure.getMessage().contains("example"), "quoted the setting");
        }
        assertThrows(IllegalArgumentException.class, () -> service("", "https://chthonios.example.org/gw"));
    }
}
