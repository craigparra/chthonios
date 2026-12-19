package org.chthonios.iam.realm.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The body of every refusal that {@link OAuthErrors} writes, for the API description.
 *
 * @param error       the OAuth error code
 * @param description what it means
 */
@Schema(name = "IamRefusal")
public record Refusal(@Schema(example = "invalid_request") String error,
                      @JsonProperty("error_description") String description) {
}
