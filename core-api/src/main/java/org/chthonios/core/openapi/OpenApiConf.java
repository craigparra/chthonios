package org.chthonios.core.openapi;

import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;

/**
 * Configuration for OpenAPI customisations that are common across Controllers
 *
 * @since 1.0.0
 * */
@OpenAPIDefinition(info = @Info(title = "Chthonios", version = "v1",
        description = "The HTTP API of the Chthonios services in this deployment."),
        externalDocs = @ExternalDocumentation(description = "Source Code Repository",
                url = "https://github.com/craigparra/chthonios"))
@Configuration
public class OpenApiConf {
    /** The scheme that operations use unless they name another. */
    public static final String BEARER = "bearerAuth";
    /** HTTP Basic, for an OAuth client's ID and secret or, where a service allows it, a person's sign-in. */
    public static final String BASIC = "basicAuth";

    static {
        // Arbitrary JSON, not a bean with Jackson's accessors as its properties.
        SpringDocUtils.getConfig().replaceWithClass(JsonNode.class, Object.class);
    }

    /** Declares the security schemes, and the bearer token as the default. */
    @Bean
    public OpenAPI customizeOpenAPI() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList(BEARER))
                .components(new Components()
                        .addSecuritySchemes(BEARER, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer"))
                        .addSecuritySchemes(BASIC, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("basic")));
    }

    /** Leaves out a path that only repeats another with a trailing slash. */
    @Bean
    public OpenApiCustomizer withoutTrailingSlashes() {
        return api -> api.getPaths().keySet().removeIf(path -> path.endsWith("/")
                && api.getPaths().containsKey(path.substring(0, path.length() - 1)));
    }
}
