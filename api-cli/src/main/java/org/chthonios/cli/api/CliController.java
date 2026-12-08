package org.chthonios.cli.api;

import org.chthonios.cli.CliUtils;
import org.chthonios.cli.model.CliRequest;
import org.chthonios.cli.sdk.Cli;
import org.chthonios.core.api.AbstractApi;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CLI_ARGS;
import static org.chthonios.core.conf.Properties.AUDIENCE_CLI;
import static org.chthonios.core.conf.Properties.CLI_API_PATH;

@OpenAPIDefinition(info = @Info(title = "Chthonios"))
@Tag(name = "CLI Service", description = "CLI service interface.", externalDocs = @ExternalDocumentation(description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
/**
 * REST controller exposing the Chthonios CLI service over HTTP.
 *
 * <p>Accepts CLI commands via HTTP GET (query parameters) and POST (form-encoded or body),
 * translates them into a {@link CliRequest}, and delegates
 * execution to the {@link Cli} service adapter.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@RestController()
@RequestMapping(CLI_API_PATH)
@CrossOrigin
public class CliController extends AbstractApi {

    private static final Logger logger = (Logger) LoggerFactory.getLogger(CliController.class);

    @Value(AUDIENCE_CLI)
    private String audience;

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return audience;
    }

    @Autowired
    Cli cliServiceAdapter;

    @GetMapping(value = "/", produces = {"text/plain", "text/html", "application/json", "application/yaml"})
    @Operation(summary = "Executes a command on Chthonios",
            description = "Executes a command on Chthonios")

    /**
     * Handles HTTP GET requests by parsing CLI arguments from query parameters.
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @return the formatted CLI response
     * @throws Exception if command execution fails
     */
    public Object getExecute(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return formatResponseContent(request, response, this.execute(request, response, null));
    }

    @PostMapping(value = "/", consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, "text/plain", "text/html", "application/json", "application/yaml"}, produces = {"text/html", "text/plain", "application/json", "application/yaml"})
    @Operation(summary = "Executes a command on Chthonios",
            description = "Executes a command on Chthonios")

    /**
     * Handles HTTP POST requests with an optional request body payload.
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @param content  the request body (file content, JSON, YAML, or plain text)
     * @return the formatted CLI response
     * @throws Exception if command execution fails
     */
    public Object postExecute(HttpServletRequest request, HttpServletResponse response, @RequestBody String content) throws Exception {
        return formatResponseContent(request, response, this.execute(request, response, content));
    }

    @PostMapping(value = "/parse", consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE}, produces = {"text/html", "text/plain"})
    @Operation(summary = "Parses a command line and redirects",
            description = "Parses a command line and redirects")

    /**
     * Parses a command-line string and issues a permanent redirect to the equivalent GET URL.
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @param args     the raw command-line string to parse and redirect
     * @return an empty response body (redirect is set on the response)
     * @throws Exception if URL construction fails
     */
    public Object postParse(HttpServletRequest request, HttpServletResponse response, @RequestParam String args) throws Exception {
        String base = request.getRequestURL().toString();
        if (!"/".equalsIgnoreCase(request.getRequestURI())) {
            base = base.replace(request.getRequestURI(), "") + request.getContextPath() + "?";
        }
        var array = CliUtils.parseCommandLine(args);
        StringBuilder result = new StringBuilder(base);
        for (String arg : array) {
            result.append(URLEncoder.encode(arg, StandardCharsets.UTF_8));
            result.append("&");
        }
        response.setStatus(HttpStatus.PERMANENT_REDIRECT.value());
        response.setHeader("location", result.toString());
        response.setHeader("Content-Type", "text/html");

        return formatResponseContent(request, response, "");
    }


    /**
     * Extracts CLI arguments and headers, then delegates to the CLI service adapter.
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @param content  optional request body content
     * @return the CLI execution result
     * @throws Exception if execution fails
     */
    protected Object execute(HttpServletRequest request, HttpServletResponse response, String content) throws Exception {
        Map<String, String> headers = getHeaders(request, true);
        var args = getArgs(request, headers);
        return withRequestContext(
                response,
                cliServiceAdapter.execute(args, unmarshallRequestContent(request, content), headers)).getBody();
    }

    private String[] getArgs(HttpServletRequest request, Map<String, String> headers) {

        var args = new ArrayList<String>();
        //extract cli args from custom header values and remove
        var keys = headers.keySet().stream().toList();
        var size = keys.size();
        for (int i = 1; i < size + 1; i++) {
            var key = CLI_ARGS + i;
            if (headers.containsKey(key)) {
                args.add(headers.get(key));
                headers.remove(key);
            }
        }

        //add query parameter as tuples, or singles
        var queryParams = request.getParameterMap().entrySet().stream().toList();

        for (var tuple : queryParams) {
            var key = tuple.getKey();
            var val = tuple.getValue()[0];
            if (StringUtils.isNotEmpty(val))
                args.add(key + "=" + val);
            else
                args.add(key);
        }
        return args.toArray(new String[args.size()]);
    }

    @Override
    /**
     * Formats the CLI response body according to the {@code Accept} header.
     *
     * <p>Supports {@code application/json}, {@code application/yaml}, {@code text/plain},
     * and {@code text/html}; defaults to JSON when no matching MIME type is found.
     *
     * @param <T>      the type of the content object
     * @param request  the HTTP servlet request (used to inspect the Accept header)
     * @param response the HTTP servlet response (used to set Content-Type)
     * @param content  the response content to format
     * @return the serialised response string
     * @throws Exception if serialisation fails
     */
    protected <T> String formatResponseContent(HttpServletRequest request, HttpServletResponse response, T content) throws Exception {
        if (StringUtils.isNotEmpty(response.getHeader("Content-Type"))) {
            return content.toString();
        }

        String accepts = request.getHeader("Accept");
        if (accepts != null) {
            String res = null;
            // The list of MIME-types acceptable by the client
            String[] acceptable = accepts.split(",");
            // Return the first applicable format (default JSON)
            for (String mime : acceptable) {
                switch (mime) {
                    case "json":
                    case "application/json":
                        res = toJson(content);
                        response.setHeader("Content-Type", "application/json");
                        break;
                    case "yaml":
                    case "application/yaml":
                        res = toYaml(content);
                        response.setHeader("Content-Type", "application/yaml");
                        break;
                    case "text":
                    case "text/plain":
                        res = content.toString();
                        response.setHeader("Content-Type", "text/plain");
                    case "text/html":
                        res = content.toString();
                        response.setHeader("Content-Type", "text/html");
                }
            }
            if (res == null) {
                res = toJson(content);
                response.setHeader("Content-Type", "application/json");
            }
            return res;
        } else {
            response.setHeader("Content-Type", "application/json");
            return toJson(content);
        }
    }

}
