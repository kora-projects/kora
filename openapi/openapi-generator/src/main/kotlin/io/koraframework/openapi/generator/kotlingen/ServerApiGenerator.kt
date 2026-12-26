package io.koraframework.openapi.generator.kotlingen

import com.squareup.kotlinpoet.*
import io.koraframework.openapi.generator.SecurityData
import org.apache.commons.lang3.StringUtils
import org.openapitools.codegen.CodegenOperation
import org.openapitools.codegen.model.OperationsMap

class ServerApiGenerator() : AbstractKotlinGenerator<OperationsMap>() {
    override fun generate(ctx: OperationsMap): FileSpec {
        val b = TypeSpec.classBuilder(ctx["classname"] as String + "Controller")
            .addAnnotation(generated())
            .addAnnotation(Classes.component.asKt())
        if (!params.prefixPath.isNullOrEmpty()) {
            b.addAnnotation(AnnotationSpec.builder(Classes.httpController.asKt()).addMember("%S", params.prefixPath!!).build())
        } else {
            b.addAnnotation(AnnotationSpec.builder(Classes.httpController.asKt()).build())
        }
        val allowAspects = params.enableValidation || hasAdditionalMethodAnnotations()
        if (allowAspects) {
            b.addModifiers(KModifier.OPEN)
        }
        val delegate = ClassName(apiPackage, ctx.get("classname") as String + "Delegate")
        b.addProperty(PropertySpec.builder("delegate", delegate).initializer("delegate").build())
        b.primaryConstructor(
            FunSpec.constructorBuilder()
                .addParameter("delegate", delegate)
                .build()
        )
        for (operation in ctx.operations.operation) {
            b.addFunction(buildFunction(ctx, operation))
            if (operation.hasFormParams) {
                b.addType(buildFormParamsRecord(ctx, operation, params.enableValidation))
            }
        }
        return FileSpec.get(apiPackage, b.build())
    }

    private fun hasAdditionalMethodAnnotations(): Boolean {
        return params.extensions.global()?.additionalMethodAnnotations()?.isNotEmpty() == true
            || params.extensions.tags().values.any { it.additionalMethodAnnotations().isNotEmpty() }
            || params.extensions.operations().values.any { it.additionalMethodAnnotations().isNotEmpty() }
    }

    private fun buildFunction(ctx: OperationsMap, operation: CodegenOperation): FunSpec {
        val b = FunSpec.builder(operation.operationId)
            .addKdoc(buildFunctionKdoc(ctx, operation))
        if (operation.isDeprecated) {
            // the delegate method is @Deprecated, and Kotlin warns on its use even inside a @Deprecated caller
            b.addAnnotation(AnnotationSpec.builder(Suppress::class).addMember("%S", "DEPRECATION").build())
        }
        val allowAspects = params.enableValidation || hasAdditionalMethodAnnotations()
        if (allowAspects) {
            b.addModifiers(KModifier.OPEN)
        }
        buildAdditionalMethodAnnotations(ctx, operation).forEach { b.addAnnotation(it) }
        this.buildImplicitHeaders(operation).forEach { b.addAnnotation(it) }
        b.addAnnotation(buildRouteAnnotation(operation))
        buildMethodAuth(operation)?.let { auth ->
            b.addAnnotation(auth)
        }
        if (params.enableValidation) {
            if (params.enableValidationInterceptor) {
                b.addAnnotation(AnnotationSpec.builder(Classes.interceptWith.asKt()).addMember("value = %T::class", Classes.validationHttpServerInterceptor.asKt()).build())
            }
            b.addAnnotation(AnnotationSpec.builder(Classes.validate.asKt()).build())
        }
        this.buildInterceptors(ctx, operation, Classes.httpServerInterceptor.asKt()).forEach(b::addAnnotation)
        b.addAnnotation(
            AnnotationSpec.builder(Classes.mapping.asKt())
                .addMember("value = %T::class", ClassName(apiPackage, ctx.get("classname") as String + "ServerResponseMappers", StringUtils.capitalize(operation.operationId) + "ApiResponseMapper"))
                .build()
        )
        b.addCode("return this.delegate.%N(", operation.operationId)
        var hasParams = false
        if (params.requestInDelegateParams) {
            hasParams = true
            b.addCode("_serverRequest")
            b.addParameter("_serverRequest", Classes.httpServerRequest.asKt())
        }
        if (hasRawBodyHeaders(operation)) {
            if (hasParams) {
                b.addCode(", ")
            }
            b.addCode("_headers")
            b.addParameter("_headers", Classes.httpHeaders.asKt())
            hasParams = true
        }
        for (param in operation.allParams) {
            if (param.isFormParam) {
                continue // form params are handled separately
            }
            if (param.isHeaderParam && operation.implicitHeadersParams != null && operation.implicitHeadersParams.any { it.paramName.equals(param.paramName) }) {
                continue
            }
            b.addParameter(this.buildParameter(ctx, operation, param))
            if (hasParams) {
                b.addCode(", ")
            }
            b.addCode("%N", param.paramName)
            hasParams = true
        }
        if (operation.hasFormParams) {
            val className = ClassName(
                apiPackage, ctx.get("classname") as String + "Controller", StringUtils.capitalize(operation.operationId) + "FormParam"
            )
            val mapper = ClassName(
                apiPackage, ctx.get("classname") as String + "ServerRequestMappers", StringUtils.capitalize(operation.operationId) + "FormParamRequestMapper"
            )
            var parameter = ParameterSpec.builder("form", className)
                .addAnnotation(
                    AnnotationSpec.builder(Classes.mapping.asKt())
                        .addMember("value = %T::class", mapper)
                        .build()
                )
                .build()
            if (params.enableValidation) {
                parameter = parameter.toBuilder().addAnnotation(Classes.valid.asKt()).build()
            }
            b.addParameter(parameter)
            if (hasParams) {
                b.addCode(", ")
            }
            b.addCode("%N", parameter.name)
        }
        b.addCode(")\n")
        b.returns(ClassName(apiPackage, ctx.get("classname").toString() + "Responses", StringUtils.capitalize(operation.operationId) + "ApiResponse"))
        return b.build()
    }

    private fun buildMethodAuth(operation: CodegenOperation): AnnotationSpec? {
        val securityRequirement = security.securityRequirementByOperation[operation.operationId]
        if (!SecurityData.hasNonAnonymousRequirements(securityRequirement)) {
            return null
        }
        val operationSecurityRequirement = security.securityRequirementByOperation[operation.operationId]
        val authTag = security.interceptorTagBySecurityRequirement[operationSecurityRequirement]
        if (authTag == null) {
            return null
        }
        return AnnotationSpec
            .builder(Classes.interceptWith.asKt())
            .addMember("value = %T::class", Classes.httpServerInterceptor.asKt())
            .addMember("tag = %T::class", ClassName(apiPackage, "ApiSecurity", authTag))
            .build();

    }
}
