package io.koraframework.openapi.generator.javagen;

import com.palantir.javapoet.*;
import io.koraframework.openapi.generator.common.Classes;
import org.openapitools.codegen.CodegenOperation;
import org.openapitools.codegen.model.OperationsMap;
import io.koraframework.openapi.generator.common.DelegateMethodBodyMode;

import javax.lang.model.element.Modifier;

public class ServerApiDelegateGenerator extends AbstractJavaGenerator<OperationsMap> {
    @Override
    public JavaFile generate(OperationsMap ctx) {
        var b = TypeSpec.interfaceBuilder(ctx.get("classname") + "Delegate")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(generated());

        for (var operation : ctx.getOperations().getOperation()) {
            b.addMethod(buildMethod(ctx, operation));
            if (operation.getHasFormParams()) {
                b.addType(buildFormParamsRecord(ctx, operation));
            }
        }


        return JavaFile.builder(apiPackage, b.build()).build();
    }

    private MethodSpec buildMethod(OperationsMap ctx, CodegenOperation operation) {
        var b = MethodSpec.methodBuilder(operation.operationId)
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc(buildMethodJavadoc(ctx, operation))
            .addException(Exception.class);
        if (operation.isDeprecated) {
            b.addAnnotation(Deprecated.class);
        }
        if (params.delegateMethodBodyMode != DelegateMethodBodyMode.NONE) {
            b.addModifiers(Modifier.DEFAULT);
        } else {
            b.addModifiers(Modifier.ABSTRACT);
        }
        this.buildAdditionalMethodAnnotations(ctx, operation).forEach(b::addAnnotation);
        this.buildImplicitHeaders(operation).forEach(b::addAnnotation);
        b.addAnnotation(this.buildHttpRoute(operation));
        if (params.delegateMethodBodyMode == DelegateMethodBodyMode.THROW_EXCEPTION) {
            b.addStatement("throw new UnsupportedOperationException($S)", "Not yet implemented");
        }
        if (params.requestInDelegateParams) {
            b.addParameter(Classes.httpServerRequest, "_serverRequest");
        }
        if (hasRawBodyHeaders(operation)) {
            b.addParameter(Classes.httpHeaders, "_headers");
        }
        b.addParameters(buildOperationParameters(ctx, operation));
        b.returns(ClassName.get(apiPackage, ctx.get("classname").toString() + "Responses", capitalize(operation.operationId) + "ApiResponse"));
        return b.build();
    }
}
