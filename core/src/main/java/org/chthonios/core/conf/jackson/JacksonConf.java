package org.chthonios.core.conf.jackson;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

import static tools.jackson.databind.DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES;
import static tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES;
import static tools.jackson.databind.cfg.DateTimeFeature.*;

/**
 * <p>Configuration for Jackson ObjectMapper, responsible for marhsalling and
 * unmarshalling to the canonical internal JSON wire format, and for the YAMLFactory for
 * api YAML content-type support.</p>
 *
 * @since 1.0.0
 */
@Configuration
public class JacksonConf {

    /**
     * Returns the primary {@link JsonMapper} configured for the canonical Chthonios JSON wire format.
     *
     * <p>The mapper always includes {@code null} fields, uses ISO-8601 date strings, and ignores
     * unknown properties on deserialisation.</p>
     *
     * @return the configured primary {@link JsonMapper} bean
     */
    @Bean
    public JsonMapper objectMapper() {
        return JsonMapper.builder()
                .changeDefaultPropertyInclusion(incl ->
                incl.withValueInclusion(JsonInclude.Include.ALWAYS))
                .configure(ADJUST_DATES_TO_CONTEXT_TIME_ZONE, false)
                .configure(WRITE_DATES_AS_TIMESTAMPS, false)
                .configure(FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(FAIL_ON_NULL_FOR_PRIMITIVES, false)
                .build();
    }

    /**
     * Returns a {@link YAMLFactory} configured to suppress the YAML document-start marker
     * ({@code ---}) in generated output.
     *
     * @return the configured {@link YAMLFactory} bean
     */
    @Bean ()
    public YAMLFactory yamlFactory() {
        return YAMLFactory.builder().disable(YAMLWriteFeature.WRITE_DOC_START_MARKER).build();
    }

}
