package io.koraframework.openapi.generator;

import io.koraframework.openapi.generator.common.FormParts;
import io.koraframework.openapi.generator.javagen.FormPartsModuleGenerator;
import org.openapitools.codegen.CodegenOperation;
import org.openapitools.codegen.CodegenParameter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

final class FormPartConverters {

    private static final Logger logger = LoggerFactory.getLogger(KoraCodegen.class);

    // form parts with a converter tagged by the media type of the part, see ApiFormPartsModule
    private final List<String> defaultConverters = new ArrayList<>();
    private final List<String> requiredConverters = new ArrayList<>();

    boolean isEmpty() {
        return defaultConverters.isEmpty() && requiredConverters.isEmpty();
    }

    void add(CodegenOperation op, CodegenParameter p, String tag) {
        var part = "  - " + op.operationId + "." + p.baseName + " (" + FormParts.formPartContentType(p) + "): @Tag(" + FormPartsModuleGenerator.CLASS_NAME + "." + tag + ".class) " + p.dataType;
        (FormParts.hasDefaultFormPartConverter(p) ? defaultConverters : requiredConverters).add(part);
    }

    void log(boolean isClient) {
        var converter = isClient ? "HttpClientParameterWriter" : "HttpServerParameterReader";
        if (!defaultConverters.isEmpty()) {
            logger.info("Form parts of a JSON-like media type are converted with the @Json {} by default components of {}, provide own component with the tag to override:\n{}",
                converter, FormPartsModuleGenerator.CLASS_NAME, String.join("\n", defaultConverters));
        }
        if (!requiredConverters.isEmpty()) {
            logger.info("Form parts of a non-JSON media type have no default converter, provide a {} component with the tag for each of them:\n{}",
                converter, String.join("\n", requiredConverters));
        }
    }
}
