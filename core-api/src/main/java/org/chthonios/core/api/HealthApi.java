package org.chthonios.core.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.chthonios.core.bus.Headers;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.Health;
import org.chthonios.core.sdk.Ready;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;

/**
 * API (http protocol-bridge) for the {@link org.chthonios.core.bus.HealthRoutes}.
 *
 * @since 1.0.0
 */
@Tag(name = "Health API", description = "Legacy startup, readiness and liveness probes enabled by the health-api profile.",
        externalDocs = @ExternalDocumentation (
                description = "Source Code Repository",
                url = "https://github.com/craigparra/chthonios"))
@Profile("health-api")
@SecurityRequirements
@RestController
@RequestMapping(HEALTH_API_PATH)
@CrossOrigin
public class HealthApi extends AbstractApi {

    @Value(HEALTH_MAX_STARTUP_ATTEMPTS) private int maxStartupAttempts;

    @Value(VERSIONS_AUDIENCE)
    private String audience;

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return audience;
    }

    private Health health;
    private Ready ready;
    private int startupAttempts = 0;

    /**
     * Injects the {@link Health} SDK client dependency.
     *
     * @param health the health-check client provided by Spring
     */
    @Autowired
    public void setHealth(Health health) {
        this.health = health;
    }

    /**
     * Injects the {@link Ready} SDK client dependency.
     *
     * @param ready the readiness-check client provided by Spring
     */
    @Autowired
    public void setReady(Ready ready) {
        this.ready = ready;
    }
    @GetMapping(value = "/startupz", produces = {"application/json", "text/plain"})
    @Operation(summary = "Get startup", description= "Returns 'Ok' when the service has started")
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Ok",
                    content = {@Content(
                            mediaType = "application/json",
                            schema = @Schema(
                                    type = "string", example = "Ok"
                            )
                    )}
            ),
            @ApiResponse(responseCode = "503", description = "Not ready", content = @Content(mediaType = "application/json", schema = @Schema(type = "string"))),
    })
    private String startup(HttpServletRequest request, HttpServletResponse response) throws Exception {
        try {
            ready.check();

            return formatResponseContent(
                    request,
                    response,
                    withRequestContext(response, health.health(request.getHeader(Headers.HEALTH_CATEGORY))).getBody());

        } catch (ServiceUnavailableException e) {
            startupAttempts++;
            if (startupAttempts >= maxStartupAttempts){
                throw new ServiceUnavailableException(format("Max startup probe attempts (%s) reached, giving up: %s", maxStartupAttempts,e.getMessage()));
            }
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return formatResponseContent(
                    request,
                    response,
                    withRequestContext(response, new RemoteExchange<>(e.getMessage())));
        }

    }

    @GetMapping(value = "/readyz", produces = {"application/json", "text/plain"})
    @Operation(summary = "Get readiness", description = "Returns 'Ok' when the service can take requests")
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Ok",
                    content = {@Content(
                            mediaType = "application/json",
                            schema = @Schema(
                                    type = "string", example = "Ok"
                            )
                    )}
            ),
            @ApiResponse(responseCode = "503", description = "Not ready", content = @Content(mediaType = "application/json", schema = @Schema(type = "string"))),
    })
    private String ready (HttpServletRequest request, HttpServletResponse response) throws Exception {
        ready.check();
        return formatResponseContent(
                request,
                response,"Ok");
    }

    @GetMapping(value = "/livez", produces = {"application/json", "text/plain"})
    @Operation(summary = "Get liveness", description= "Returns 'Ok' when the service is available")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok")
    })
    private String liveness(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return formatResponseContent(
                request,
                response,"Ok");
    }
}
