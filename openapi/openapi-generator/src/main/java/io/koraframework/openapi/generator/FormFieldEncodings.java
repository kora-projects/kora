package io.koraframework.openapi.generator;

import io.koraframework.openapi.generator.common.FormParts;
import io.swagger.v3.oas.models.media.MediaType;
import org.openapitools.codegen.CodegenOperation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Map;

final class FormFieldEncodings {

    private static final Logger logger = LoggerFactory.getLogger(KoraCodegen.class);

    private FormFieldEncodings() {}

    static void apply(CodegenOperation op, Map<String, MediaType> contents) {
        for (var content : contents.entrySet()) {
            var encodings = content.getValue().getEncoding();
            if (encodings == null) {
                continue;
            }
            var urlEncoded = content.getKey().toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded");
            for (var p : op.formParams) {
                var encoding = encodings.get(p.baseName);
                if (encoding == null) {
                    continue;
                }
                if (encoding.getHeaders() != null && !encoding.getHeaders().isEmpty()) {
                    logger.warn("`encoding.headers` of form field `{}` in operation `{}` are not supported: headers {} of the part are neither sent nor read",
                        p.baseName, op.operationId, encoding.getHeaders().keySet());
                }
                if (urlEncoded && encoding.getExplode() != null) {
                    p.vendorExtensions.put(FormParts.FORM_EXPLODE_EXTENSION, encoding.getExplode());
                }
            }
        }
    }
}
