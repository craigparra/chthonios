package org.chthonios.iam.realm.oauth;

import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the JSON bodies of requests to a realm. A field that is left out has a meaning, so a misspelt, repeated or
 * wrongly typed one is refused rather than ignored.
 *
 * @since 1.0.0
 */
public final class StrictJson {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfigDefaults(config -> {
                for (CoercionInputShape shape : CoercionInputShape.values()) {
                    config.setCoercion(shape, CoercionAction.Fail);
                }
            }).build();

    private StrictJson() {
    }

    /**
     * @param body the body, or null when there was none
     * @param type what it must be
     * @param <T>  what it must be
     * @return what the body says
     * @throws org.springframework.security.oauth2.core.OAuth2AuthenticationException {@code invalid_request} when it is
     *                                                                                anything else
     */
    public static <T> T read(byte[] body, Class<T> type) {
        T request;
        try {
            request = body == null ? null : MAPPER.readValue(body, type);
        } catch (JacksonException e) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        if (request == null) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        return request;
    }
}
