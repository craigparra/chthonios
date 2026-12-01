package org.chthonios.core.openapi;

import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;

/**
 * Configuration for OpenAPI customisations that are common across Controllers
 *
 * @since 1.0.0
 * */
@OpenAPIDefinition(info = @Info(title = "Chthonios"), externalDocs = @ExternalDocumentation(description = "Source Code Repository", url = "https://github.com/craigparra/chthonios/blob/README.md"))
@Configuration
public class OpenApiConf {

    @Bean
    public OpenAPI customizeOpenAPI() {
        String securitySchemeName = "bearerAuth";
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement()
                        .addList(securitySchemeName))
                .components(new Components()
                        .addSecuritySchemes(securitySchemeName, new SecurityScheme()
                                .name(securitySchemeName)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")));
    }

    @Bean
    public OperationCustomizer globalOperationConf() {
        return (Operation operation, HandlerMethod handlerMethod) -> operation.addParametersItem(new Parameter()
                .in(ParameterIn.HEADER.toString())
                .name("x-chth-jwt-algorithm")
                .description("The JWT signing algorithm to use (optional)")
                .schema(new StringSchema()));
    }
}
