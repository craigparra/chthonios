package org.chthonios.core.api;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.chthonios.core.sdk.Versions;
import org.chthonios.core.model.bom.Version;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.chthonios.core.conf.Properties.*;

/**
 * API (http protocol-bridge) for the {@link org.chthonios.core.bus.VersionsRoutes}.
 *
 * @since 1.0.0
 */
@Tag(name = "Versions API", description = "This API returns the version and bill of materials (software attestation) for this service audience (URI).",
        externalDocs = @ExternalDocumentation (
                description = "Source Code Repository",
                url = "https://github.com/craigparra/chthonios"))

@SecurityRequirements
@RestController()
@RequestMapping(VERSIONS_API_PATH)
@CrossOrigin
public class VersionsApi extends AbstractApi {

    static final Logger logger = LoggerFactory.getLogger(VersionsApi.class);
    @Value(VERSIONS_AUDIENCE) private String audience;

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return audience;
    }
    private Versions versions;

    /**
     * Injects the {@link Versions} SDK client dependency.
     *
     * @param versions the versions client provided by Spring
     */
    @Autowired
    public void setVersions(Versions versions) {
        this.versions = versions;
    }

    @GetMapping(value = VERSIONS_API_OPERATION_PATH, produces = {"application/json","text/plain"})
    @Operation(summary = "Get versions.",
            description= "Returns build and deployment versions, and bill of materials (software attestation) information for this service audience.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", array = @ArraySchema(schema = @Schema(implementation = Version.class))) }),
    } )


    /**
     * Returns formatted version and bill-of-materials information for this service.
     *
     * <p>The audience is taken from the request's {@code versions-audience} header if present,
     * otherwise falls back to the configured {@code VERSIONS_AUDIENCE} property value.</p>
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response
     * @return the serialised list of {@link Version} entries formatted per the {@code Accept} header
     * @throws Exception if the bus call fails or serialisation fails
     */
    public String getVersions(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return formatResponseContent(request,response,this.versions(request,response));
    }

    private List<Version> versions (HttpServletRequest request, HttpServletResponse response) throws Exception {
        return withRequestContext(response, versions.versions(
                request.getHeader(VERSIONS_AUDIENCE) !=null ? request.getHeader(VERSIONS_AUDIENCE) :audience)
        ).getBody();
    }
}
