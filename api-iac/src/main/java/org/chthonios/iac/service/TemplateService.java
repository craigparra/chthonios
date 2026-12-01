package org.chthonios.iac.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.iac.model.core.Template;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.nio.charset.Charset;

import static org.chthonios.core.conf.Components.*;

@Component
public class TemplateService {

    public static final String MODE_HTML = "html";
    public static final String MODE_JS = "js";
    public static final String MODE_TEXT = "text";

    private final SpringTemplateEngine textTemplateEngine;
    private final SpringTemplateEngine htmlTemplateEngine;
    private final SpringTemplateEngine jsTemplateEngine;
    private final ObjectMapper objectMapper;

    public TemplateService(@Qualifier(IAC_TEMPLATE_ENGINE_TEXT) SpringTemplateEngine textTemplateEngine,
                           @Qualifier(IAC_TEMPLATE_ENGINE_HTML) SpringTemplateEngine htmlTemplateEngine,
                           @Qualifier(IAC_TEMPLATE_ENGINE_JS) SpringTemplateEngine jsTemplateEngine,
                           ObjectMapper objectMapper) {
        this.textTemplateEngine = textTemplateEngine;
        this.htmlTemplateEngine = htmlTemplateEngine;
        this.jsTemplateEngine = jsTemplateEngine;
        this.objectMapper = objectMapper;
    }

    public String process(Template template, Object context) throws Exception {
        return process(template.spec.mode, template.spec.definition, context);
    }

    public String process(String mode, String definition, Object context) throws Exception {
        var thContext = new Context();
        thContext.setVariables(objectMapper.convertValue(context, new TypeReference<>(){}));

        SpringTemplateEngine templateEngine = switch (mode) {
            case MODE_HTML -> htmlTemplateEngine;
            case MODE_JS -> jsTemplateEngine;
            default -> textTemplateEngine;
        };

        if (mode.equals("text"))
            definition = definition.replace(">.\n", "").replace(">.", "");

        return templateEngine.process(definition, thContext);
    }
}
