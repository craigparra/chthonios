package org.chthonios.iac.api;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

import static org.chthonios.core.conf.Properties.IAC_REQUEST_EXPRESSIONS;

/**
 * Decides whether a request may carry an expression in its field selectors and output transformers.
 *
 * <p>These expressions run in the server, in Groovy and other languages, for anyone who may read a resource. They
 * are off unless {@code chthonios.service.iac.request-expressions=true}. The built-in {@code ctl(...)} table runs no
 * code and is always allowed. HTTP and the bus both check here. Stored index policies don't.</p>
 *
 * @since 1.0.0
 */
@Component
public class RequestExpressions {

    private static final Pattern TABLE = Pattern.compile("ctl\\([A-Za-z -]*\\)");

    private final boolean allowed;

    /** Creates the check with this server's setting. */
    public RequestExpressions(@Value(IAC_REQUEST_EXPRESSIONS) boolean allowed) {
        this.allowed = allowed;
    }

    /**
     * Refuses selectors that hold an expression when this server doesn't accept them.
     *
     * @param selectors the request's selectors, or {@code null}
     * @throws BadRequestException if one is an expression and expressions are off
     */
    public void check(ResourceSelectors selectors) throws BadRequestException {
        if (selectors == null) return;
        check("fieldSelector", selectors.getFieldSelectors());
        check("outputTransformer", selectors.getOutputTransformers());
    }

    private void check(String parameter, List<String> values) throws BadRequestException {
        if (values == null) return;
        for (String value : values) if (value != null) check(parameter, value);
    }

    /**
     * Refuses an expression when this server doesn't accept them.
     *
     * @param parameter the query parameter's name
     * @param value     the query parameter's value
     * @throws BadRequestException if the value is an expression and expressions are off
     */
    public void check(String parameter, String value) throws BadRequestException {
        if (!allowed && !TABLE.matcher(value.trim()).matches()) {
            throw new BadRequestException(parameter + ": this server does not accept expressions in requests.");
        }
    }
}
