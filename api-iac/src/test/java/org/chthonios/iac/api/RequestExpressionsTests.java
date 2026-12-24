package org.chthonios.iac.api;

import org.chthonios.core.lang.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.StandardEnvironment;

import static org.chthonios.core.conf.Properties.IAC_REQUEST_EXPRESSIONS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Which values a request may carry in its field selectors and output transformers. */
class RequestExpressionsTests {

    @ParameterizedTest
    @ValueSource(strings = {"groovy(6*7)", " GROOVY (6*7)", "Namespace=groovy(6*7)", "python(1)", "js(1)", "jq(.kind)",
            "jsonpath($.kind)", "simple(${body})", "${camelContext.version}", "kind == 'x'",
            "ctl(get)groovy(1)", "ctl(get) ${body}", "ctl(get)\n${body}"})
    void refusesEveryExpressionWhenOff(String value) {
        var e = assertThrows(BadRequestException.class, () -> new RequestExpressions(false).check("output", value));
        assertEquals("output: this server does not accept expressions in requests.", e.getMessage());
    }

    @Test
    void isOffUnlessAServerTurnsItOn() {
        assertEquals("false", new StandardEnvironment().resolvePlaceholders(IAC_REQUEST_EXPRESSIONS));
    }

    @Test
    void keepsTheBuiltInTableWhenOff() {
        assertDoesNotThrow(() -> new RequestExpressions(false).check("o", "ctl(get)"));
    }

    @Test
    void allowsExpressionsWhenOn() {
        assertDoesNotThrow(() -> new RequestExpressions(true).check("f", "groovy(1)"));
    }
}
