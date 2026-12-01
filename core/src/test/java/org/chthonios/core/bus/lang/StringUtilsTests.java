package org.chthonios.core.bus.lang;

import org.chthonios.core.lang.StringUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;

@ActiveProfiles(PROFILE_UNIT_TEST)
public class StringUtilsTests {

    @Test
    public void toSlug() {
        String[] testStrings = {
                "Hello World! This is a Test.",
                "   Multiple   Spaces    Between   Words   ",
                "Product Price: $99.99 (Discounted & Free Shipping!)",
                "pre-existing-dashes_and_underscores",
                "What?! Is this real life? Run... now!!!",
                "Café, façade, naïve, and résumé",
                "https://example.com",
                " A ",
                "SELECT * FROM users WHERE id = 1;",
                "   \n   \t   ",
                "Launch - Deployment Is Sad"
        };

        String[] expected = {
                "hello-world-this-is-a-test",
                "multiple-spaces-between-words",
                "product-price-9999-discounted-free-shipping",
                "pre-existing-dashes-and-underscores",
                "what-is-this-real-life-run-now",
                "cafe-facade-naive-and-resume",
                "httpsexamplecom",
                "a",
                "select-from-users-where-id-1",
                "",
                "launch-deployment-is-sad"
        };

        for (int i = 0; i < testStrings.length; i++) {
            Assertions.assertEquals(expected[i], StringUtils.toSlug(testStrings[i]));
        }
    }
}
