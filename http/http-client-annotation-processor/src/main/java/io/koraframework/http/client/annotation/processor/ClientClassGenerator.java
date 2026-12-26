package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.*;
import org.jspecify.annotations.Nullable;
import io.koraframework.annotation.processor.common.*;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.io.Closeable;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.*;

public class ClientClassGenerator {
    private final ProcessingEnvironment processingEnv;
    private final Elements elements;
    private final Types types;

    // JVM limit is 255 parameter slots, 'this' included
    private static final int MAX_CONSTRUCTOR_PARAMETERS = 254;
    private static final int DEPENDENCIES_PER_HOLDER = 250;

    private final Pattern PATH_PARAM_PATTERN = Pattern.compile("\\{.+?}");

    public ClientClassGenerator(ProcessingEnvironment processingEnv) {
        this.processingEnv = processingEnv;
        this.elements = this.processingEnv.getElementUtils();
        this.types = this.processingEnv.getTypeUtils();
    }

    public TypeSpec generate(TypeElement element) {
        var typeName = HttpClientUtils.clientName(element);
        var methods = this.parseMethods(element);
        var builder = CommonUtils.extendsKeepAop(elements, element, typeName)
            .addAnnotation(AnnotationUtils.generated(ClientClassGenerator.class));

        var constructor = this.buildConstructor(builder, element, methods);
        builder.addMethod(this.groupDependencies(builder, element, constructor));
        builder.addField(String.class, "rootUrl", Modifier.PRIVATE, Modifier.FINAL);

        if (AnnotationUtils.findAnnotation(element, CommonClassNames.root) != null) {
            builder.addAnnotation(CommonClassNames.root);
        }
        if (AnnotationUtils.findAnnotation(element, CommonClassNames.component) != null) {
            builder.addAnnotation(CommonClassNames.component);
        }

        for (var method : methods) {
            builder.addField(httpClient, method.element().getSimpleName() + "Client", Modifier.PRIVATE, Modifier.FINAL);
            builder.addField(Duration.class, method.element().getSimpleName() + "RequestTimeout", Modifier.PRIVATE, Modifier.FINAL);
            builder.addField(String.class, method.element().getSimpleName() + "UriTemplate", Modifier.PRIVATE, Modifier.FINAL);
            var hasUriParameters = method.parameters.stream().anyMatch(p -> p instanceof Parameter.QueryParameter || p instanceof Parameter.PathParameter);
            if (!hasUriParameters) {
                builder.addField(URI.class, method.element().getSimpleName() + "Uri", Modifier.PRIVATE, Modifier.FINAL);
            }
            var methodSpec = this.buildMethod(builder, method);
            builder.addMethod(methodSpec);
        }
        return builder.build();
    }

    private MethodSpec buildMethod(TypeSpec.Builder builder, MethodData methodData) {
        var method = methodData.element();
        var b = CommonUtils.overridingKeepAop(method, methodData.type())
            .addException(httpClientException);
        var methodClientName = method.getSimpleName() + "Client";
        var httpRoute = AnnotationUtils.findAnnotation(method, HttpClientClassNames.httpRoute);
        var httpMethod = AnnotationUtils.<String>parseAnnotationValueWithoutDefault(httpRoute, "method");
        b.addStatement("var _client = this.$L", methodClientName);
        b.addStatement("var _headers = $T.of()", httpHeaders);
        b.addStatement("var _uriTemplate = this.$L", method.getSimpleName() + "UriTemplate");
        b.addStatement("var _requestTimeout = this.$L", method.getSimpleName() + "RequestTimeout");

        var hasPathParameters = methodData.parameters.stream().anyMatch(p -> p instanceof Parameter.PathParameter);
        var hasQueryParameters = methodData.parameters.stream().anyMatch(p -> p instanceof Parameter.QueryParameter);
        var bodyParameter = methodData.parameters.stream().filter(p -> p instanceof Parameter.BodyParameter)
            .findFirst()
            .map(Parameter.BodyParameter.class::cast)
            .orElse(null);

        if (hasPathParameters || hasQueryParameters) {
            var httpPath = Objects.requireNonNull(AnnotationUtils.<String>parseAnnotationValueWithoutDefault(httpRoute, "path"));
            final String uriWithPlaceholdersString;
            if (hasPathParameters) {
                b.addCode("var _uriNoQuery = this.rootUrl\n");
                var parts = this.parseRouteParts(httpPath, methodData.parameters);
                var uriWithPlaceholdersStringB = new StringBuilder();
                for (var routePart : parts) {
                    if (routePart.string() != null) {
                        uriWithPlaceholdersStringB.append(routePart.string);
                        b.addCode("  + $S\n", routePart.string());
                    } else {
                        uriWithPlaceholdersStringB.append("placeholder");
                        if (requiresConverter(methodData.parameterType(routePart.parameter.parameter()))) {
                            var converterName = getConverterName(methodData, routePart.parameter.parameter());
                            // Replace "+" with "%20" because URLEncoder.encode, following
                            // application/x-www-form-urlencoded rules, encodes spaces as "+".
                            b.addCode("  + $T.encode(this.$L.convert($N), $T.UTF_8, true)\n", httpClientEncoderUtils, converterName, routePart.parameter.parameter().getSimpleName(), StandardCharsets.class);
                        } else {
                            // Replace "+" with "%20" because URLEncoder.encode, following
                            // application/x-www-form-urlencoded rules, encodes spaces as "+".
                            b.addCode("  + $T.encode($T.toString($N), $T.UTF_8, true)\n", httpClientEncoderUtils, Objects.class, routePart.parameter.parameter().getSimpleName(), StandardCharsets.class);
                        }
                    }
                }
                uriWithPlaceholdersString = uriWithPlaceholdersStringB.toString();
                b.addCode(";\n");
            } else {
                Matcher matcher = PATH_PARAM_PATTERN.matcher(httpPath);
                final List<String> pathUnmatched = new ArrayList<>();
                while (matcher.find()) {
                    String group = matcher.group();
                    pathUnmatched.add(group);
                }

                if (!pathUnmatched.isEmpty()) {
                    throw new ProcessingErrorException(httpPathError(httpPath, "Path template contains parameters that have no matching @Path method parameter: " + pathUnmatched), method);
                }

                b.addStatement("var _uriNoQuery = this.rootUrl + $S", httpPath);
                uriWithPlaceholdersString = httpPath;
            }
            if (!hasQueryParameters) {
                b.addStatement("var _uri = $T.create(_uriNoQuery)", URI.class);
            } else {
                final URI uriWithPlaceholders;
                try {
                    uriWithPlaceholders = URI.create(uriWithPlaceholdersString);
                } catch (Exception e) {
                    throw new ProcessingErrorException(httpPathError(httpPath, "Path can't be converted to URI: " + e.getMessage()), method);
                }
                var hasQMark = uriWithPlaceholders.getQuery() != null;
                var hasFirstParam = hasQMark && !uriWithPlaceholders.getQuery().isBlank();
                b.addStatement("var _query = new $T($L, $L)", uriQueryBuilder, !hasQMark, hasFirstParam);
                for (var parameter : methodData.parameters) {
                    if (parameter instanceof Parameter.QueryParameter(var p, var queryParameterName)) {
                        boolean nullable = CommonUtils.isNullable(p);
                        if (nullable) {
                            b.beginControlFlow("if ($L != null)", p);
                        }
                        var targetLiteral = p.getSimpleName().toString();
                        var type = methodData.parameterType(p);
                        var isCollection = CommonUtils.isCollection(type);
                        if (isCollection) {
                            type = ((DeclaredType) type).getTypeArguments().getFirst();
                            var paramName = "_" + targetLiteral + "_element";
                            b.beginControlFlow("if ($N.isEmpty())", targetLiteral);
                            b.addStatement("_query.unsafeAdd($S)", URLEncoder.encode(queryParameterName, StandardCharsets.UTF_8));
                            b.nextControlFlow("else");
                            b.beginControlFlow("for (var $L : $L)", paramName, targetLiteral);
                            targetLiteral = paramName;
                        }

                        var isMap = CommonUtils.isMap(type);
                        if (isMap) {
                            var keyType = ((DeclaredType) type).getTypeArguments().get(0);
                            if (!String.class.getCanonicalName().equals(keyType.toString())) {
                                throw new ProcessingErrorException(mapKeyError("@Query", keyType.toString()), method);
                            }

                            type = ((DeclaredType) type).getTypeArguments().get(1);
                            var paramName = "_" + targetLiteral + "_element";
                            b.beginControlFlow("for (var $L : $L.entrySet())", paramName, targetLiteral);
                            targetLiteral = paramName;

                            b.beginControlFlow("if($L.getKey() != null && !$L.getKey().isBlank())", paramName, paramName);
                            b.beginControlFlow("if($L.getValue() == null)", paramName);
                            b.addStatement("_query.add($L.getKey())", paramName);
                            b.nextControlFlow("else");

                            if (!requiresConverter(type)) {
                                b.addStatement("_query.add($L.getKey(), $T.toString($L.getValue()))", paramName, Objects.class, targetLiteral);
                            } else if (CommonUtils.isCollection(type)) {
                                b.beginControlFlow("for (var _vv : $L.getValue())", targetLiteral);
                                if (type instanceof DeclaredType dt
                                    && !dt.getTypeArguments().isEmpty()
                                    && !requiresConverter(dt.getTypeArguments().get(0))) {
                                    b.beginControlFlow("if (_vv == null)");
                                    b.addStatement("_query.add($L.getKey())", paramName);
                                    b.nextControlFlow("else");
                                    b.addStatement("_query.add($L.getKey(), $T.toString(_vv))", paramName, Objects.class);
                                    b.endControlFlow();
                                } else {
                                    b.beginControlFlow("if (_vv == null)");
                                    b.addStatement("_query.add($L.getKey())", paramName);
                                    b.nextControlFlow("else");
                                    b.addStatement("_query.add($L.getKey(), this.$L.convert(_vv))", paramName, getConverterName(methodData, p));
                                    b.endControlFlow();
                                }
                                b.endControlFlow();
                            } else {
                                b.addStatement("_query.add($L.getKey(), this.$L.convert($L.getValue()))", paramName, getConverterName(methodData, p), targetLiteral);
                            }
                            b.endControlFlow().endControlFlow().endControlFlow();
                        } else {
                            if (isCollection) {
                                b.beginControlFlow("if ($L == null)", targetLiteral);
                                b.addStatement("_query.unsafeAdd($S)", URLEncoder.encode(queryParameterName, StandardCharsets.UTF_8));
                                b.nextControlFlow("else");
                            }
                            b.addCode("_query.unsafeAdd($S, $T.encode(", URLEncoder.encode(queryParameterName, StandardCharsets.UTF_8), URLEncoder.class);
                            if (requiresConverter(type)) {
                                b.addCode("this.$L.convert($L)", getConverterName(methodData, p), targetLiteral);
                            } else {
                                b.addCode("$T.toString($L)", Objects.class, targetLiteral);
                            }
                            b.addCode(", $T.UTF_8));\n", StandardCharsets.class);
                            if (isCollection) {
                                b.endControlFlow();
                            }
                        }

                        if (isCollection) {
                            b.endControlFlow().endControlFlow();
                        }

                        if (nullable) {
                            b.endControlFlow();
                        }
                    }
                }
                b.addStatement("var _uri = $T.create(_uriNoQuery + _query.build())", URI.class);
            }
        } else {
            b.addStatement("var _uri = this.$L", method.getSimpleName() + "Uri");
        }
        b.addCode("\n");
        for (var p : methodData.parameters()) {
            switch (p) {
                case Parameter.HeaderParameter(var parameter, var headerName) -> {
                    boolean nullable = CommonUtils.isNullable(parameter);
                    if (nullable) {
                        b.beginControlFlow("if ($L != null)", parameter);
                    }

                    var targetLiteral = parameter.getSimpleName().toString();
                    var type = methodData.parameterType(parameter);
                    var isList = CommonUtils.isCollection(type);
                    if (isList) {
                        type = ((DeclaredType) type).getTypeArguments().get(0);
                        var paramName = "_" + targetLiteral + "_element";
                        b.beginControlFlow("for (var $L : $L)", paramName, targetLiteral);
                        targetLiteral = paramName;
                    }

                    var isMap = CommonUtils.isMap(type);
                    if (isMap) {
                        var keyType = ((DeclaredType) type).getTypeArguments().get(0);
                        if (!String.class.getCanonicalName().equals(keyType.toString())) {
                            throw new ProcessingErrorException(mapKeyError("@Header", keyType.toString()), method);
                        }

                        type = ((DeclaredType) type).getTypeArguments().get(1);
                        b.beginControlFlow("for (var $L_header : $L.entrySet())", targetLiteral, targetLiteral);
                        b.beginControlFlow("if($L_header.getKey() != null && !$L_header.getKey().isBlank() && $L_header.getValue() != null)", targetLiteral, targetLiteral, targetLiteral);
                        if (requiresConverter(type)) {
                            b.addStatement("_headers.add($L_header.getKey(), this.$L.convert($L_header.getValue()))", targetLiteral, getConverterName(methodData, parameter), targetLiteral);
                        } else {
                            b.addStatement("_headers.add($L_header.getKey(), $L_header.getValue())", targetLiteral, targetLiteral);
                        }
                        b.endControlFlow().endControlFlow();
                    } else if (ClassName.get(type).equals(httpHeaders)) {
                        b.beginControlFlow("for (var $L_header : $L)", targetLiteral, targetLiteral);
                        b.addStatement("_headers.add($L_header.getKey(), $L_header.getValue())", targetLiteral, targetLiteral);
                        b.endControlFlow();
                    } else {
                        if (requiresConverter(type)) {
                            b.addCode("_headers.add($S, this.$L.convert($L));\n", headerName, getConverterName(methodData, parameter), targetLiteral);
                        } else {
                            b.addCode("_headers.add($S, $T.toString($L));\n", headerName, Objects.class, targetLiteral);
                        }
                    }

                    if (isList) {
                        b.endControlFlow();
                    }

                    if (nullable) {
                        b.endControlFlow();
                    }
                }
                case Parameter.CookieParameter(var parameter, var cookieName) -> {
                    boolean nullable = CommonUtils.isNullable(parameter);
                    if (nullable) {
                        b.beginControlFlow("if ($L != null)", parameter);
                    }

                    var targetLiteral = parameter.getSimpleName().toString();
                    var type = methodData.parameterType(parameter);
                    var isList = CommonUtils.isCollection(type);
                    if (isList) {
                        type = ((DeclaredType) type).getTypeArguments().get(0);
                        var paramName = "_" + targetLiteral + "_element";
                        b.beginControlFlow("for (var $L : $L)", paramName, targetLiteral);
                        targetLiteral = paramName;
                    }

                    var isMap = CommonUtils.isMap(type);
                    if (isMap) {
                        var keyType = ((DeclaredType) type).getTypeArguments().get(0);
                        if (!String.class.getCanonicalName().equals(keyType.toString())) {
                            throw new ProcessingErrorException(mapKeyError("@Cookie", keyType.toString()), method);
                        }

                        type = ((DeclaredType) type).getTypeArguments().get(1);
                        b.beginControlFlow("for (var $L_cookie : $L.entrySet())", targetLiteral, targetLiteral);
                        b.beginControlFlow("if($L_cookie.getKey() != null && !$L_cookie.getKey().isBlank() && $L_cookie.getValue() != null)", targetLiteral, targetLiteral, targetLiteral);
                        if (requiresConverter(type)) {
                            b.addStatement("_headers.add(\"Cookie\", $L_cookie.getKey() + \"=\" + this.$L.convert($L_cookie.getValue()))", targetLiteral, getConverterName(methodData, parameter), targetLiteral);
                        } else {
                            b.addStatement("_headers.add(\"Cookie\", $L_cookie.getKey() + \"=\" + $L_cookie.getValue())", targetLiteral, targetLiteral);
                        }
                        b.endControlFlow().endControlFlow();
                    } else if (ClassName.get(type).equals(httpCookie)) {
                        b.addStatement("_headers.add(\"Cookie\", $L.toValue())", targetLiteral);
                    } else {
                        if (requiresConverter(type)) {
                            b.addCode("_headers.add(\"Cookie\", \"$L=\" + this.$L.convert($L));\n", cookieName, getConverterName(methodData, parameter), targetLiteral);
                        } else {
                            b.addCode("_headers.add(\"Cookie\", \"$L=\" + $T.toString($L));\n", cookieName, Objects.class, targetLiteral);
                        }
                    }

                    if (isList) {
                        b.endControlFlow();
                    }

                    if (nullable) {
                        b.endControlFlow();
                    }
                }
                default -> {}
            }
        }
        if (bodyParameter == null) {
            b.addStatement("var _body = $T.empty()", httpBody);
        } else {
            var requestMapperName = method.getSimpleName() + "RequestMapper";
            b.addCode("\n");
            b.addStatement("final $T _body", httpBodyOutput);
            b.addCode("try {$>\n");
            var ref = findMapperField(builder, requestMapperName).modifiers().contains(Modifier.STATIC)
                ? CodeBlock.of("$T", implClassName(methodData.element))
                : CodeBlock.of("this");
            b.addCode("_body = $L.$N.apply($L);$<\n", ref, requestMapperName, bodyParameter.parameter());
            b.addCode("} catch (Exception __e) {$>\n");
            b.addCode("throw new $T(__e);$<\n", httpClientEncoderException);
            b.addCode("}\n");
        }

        b.addCode("\n");
        b.addStatement("var _request = $T.of($S, _uri, _uriTemplate, _headers, _body, _requestTimeout)", httpClientRequest, httpMethod);
        var returnType = methodData.type().getReturnType();
        if (CommonUtils.isMono(returnType) || CommonUtils.isCompletionStage(returnType)) {
            this.processingEnv.getMessager().printWarning("Method has async signature, this might not work correctly", method);
        }
        if (isStreamingResponse(returnType)) {
            b.beginControlFlow("try");
            b.addCode(mapStreamingResponse(builder, methodData, returnType));
        } else {
            b.beginControlFlow("try (var _response = _client.execute(_request))");
            b.addCode(mapBlockingResponse(builder, methodData, returnType));
        }
        b.nextControlFlow("catch (RuntimeException __e)")
            .addStatement("throw __e");
        b.nextControlFlow("catch (Exception __e)")
            .addStatement("throw new $T(__e)", httpClientUnknownException);
        b.endControlFlow();// try response
        return b.build();
    }

    private CodeBlock mapStreamingResponse(TypeSpec.Builder builder, MethodData methodData, TypeMirror returnType) {
        var b = CodeBlock.builder();
        var type = TypeName.get(returnType);
        var either = ClassName.get("io.koraframework.common", "Either");
        var entity = ClassName.get("io.koraframework.http.common", "HttpResponseEntity");
        b.addStatement("var _streamResponse = _client.execute(_request)");
        b.addStatement("$T _result", type);
        b.addStatement("boolean _hasBody");
        b.beginControlFlow("try");
        b.add("$T _mapper = _response -> {\n", ParameterizedTypeName.get(httpClientResponseMapper, type));
        b.indent().add(mapBlockingResponse(builder, methodData, returnType)).unindent();
        b.addStatement("}");
        b.addStatement("_result = _mapper.apply(_streamResponse)");
        b.addStatement("Object _value = _result");
        b.beginControlFlow("while (_value instanceof $T<?, ?> || _value instanceof $T<?>)", either, entity);
        b.addStatement("_value = _value instanceof $T<?, ?> _either ? _either.left() : (($T<?>) _value).body()", either, entity);
        b.endControlFlow();
        b.addStatement("_hasBody = _value != null");
        b.nextControlFlow("catch (Throwable _failure)");
        b.beginControlFlow("try");
        b.addStatement("_streamResponse.close()");
        b.nextControlFlow("catch (Throwable _closeFailure)");
        b.beginControlFlow("if (_failure != _closeFailure)");
        b.addStatement("_failure.addSuppressed(_closeFailure)");
        b.endControlFlow();
        b.endControlFlow();
        b.addStatement("throw _failure");
        b.endControlFlow();
        b.beginControlFlow("if (!_hasBody)");
        b.addStatement("_streamResponse.close()");
        b.endControlFlow();
        b.addStatement("return _result");
        return b.build();
    }

    private ClassName implClassName(ExecutableElement method) {
        return ClassName.get(
            elements.getPackageOf(method).getQualifiedName().toString(),
            HttpClientUtils.clientName((TypeElement) method.getEnclosingElement())
        );
    }

    private static FieldSpec findMapperField(TypeSpec.Builder builder, String mapperName) {
        for (var fieldSpec : builder.build().fieldSpecs()) { // todo find a better way
            if (fieldSpec.name().equals(mapperName)) {
                return fieldSpec;
            }
        }
        throw new IllegalStateException("Kora internal error: HTTP client generator can't find mapper field: " + mapperName);
    }

    private List<RoutePart> parseRouteParts(String httpPath, List<Parameter> parameters) {
        var parts = List.of(new RoutePart(null, httpPath));
        for (var parameter : parameters) {
            var newList = new ArrayList<RoutePart>();
            if (parameter instanceof Parameter.PathParameter p) {
                for (var part : parts) {
                    if (part.parameter != null) {
                        newList.add(part);
                    } else {
                        var from = 0;
                        var token = "{" + p.pathParameterName() + "}";
                        while (true) {
                            var idx = part.string.indexOf(token, from);
                            if (idx < 0) {
                                var str = part.string.substring(from);
                                if (!str.isEmpty()) {
                                    newList.add(new RoutePart(null, str));
                                }
                                break;
                            } else {
                                var str = part.string.substring(from, idx);
                                if (!str.isEmpty()) {
                                    newList.add(new RoutePart(null, str));
                                }
                                newList.add(new RoutePart(p, null));
                                from = idx + token.length();
                            }
                        }
                    }
                }
                parts = newList;
            }
        }
        return parts;
    }

    private record RoutePart(Parameter.@Nullable PathParameter parameter, @Nullable String string) {
        RoutePart {
            if (parameter != null && string != null) {
                throw new IllegalStateException("Kora internal error: HTTP client route part can't contain both path parameter and literal path segment");
            }
        }
    }

    private static String httpPathError(String httpPath, String problem) {
        return """
            HTTP client path is invalid:
              %s

            Problem:
              %s

            Hint:
              Every '{name}' placeholder in the path must have a matching method parameter annotated with @Path("name"), and the final path must be a valid URI path.

            Fix:
              Add the missing @Path parameter, rename the placeholder or annotation value so they match, or remove the unused placeholder.
            """.formatted(httpPath, problem);
    }

    private static String mapKeyError(String annotation, String keyType) {
        return """
            %s map parameter has unsupported key type:
              %s

            Problem:
              HTTP query, header, and cookie maps use map keys as HTTP names, so keys must be String.

            Hint:
              The map value type may be converted, but the key is used directly as the query/header/cookie name.

            Fix:
              Change the parameter type to Map<String, T>, or use separate annotated parameters for non-string keys.
            """.formatted(annotation, keyType);
    }


    private CodeBlock mapBlockingResponse(TypeSpec.Builder builder, MethodData methodData, TypeMirror resultType) {
        var b = CodeBlock.builder();
        if (methodData.responseMapper != null && methodData.responseMapper.mapperClass() != null && methodData.codeMappers().isEmpty()) {
            var responseMapperName = methodData.element.getSimpleName() + "ResponseMapper";
            var ref = findMapperField(builder, responseMapperName).modifiers().contains(Modifier.STATIC)
                ? CodeBlock.of("$T", implClassName(methodData.element))
                : CodeBlock.of("this");
            b.beginControlFlow("try");
            if (resultType.getKind() != TypeKind.VOID) {
                b.addStatement("return $L.$N.apply(_response)", ref, responseMapperName);
            } else {
                b.addStatement("$L.$N.apply(_response)", ref, responseMapperName);
            }
            b.nextControlFlow("catch ($T __e)", httpClientException);
            b.addStatement("throw __e");
            b.nextControlFlow("catch ($T __e)", Exception.class);
            b.addStatement("throw new $T(__e)", httpClientDecoderException);
            b.endControlFlow();
        } else if (methodData.codeMappers().isEmpty()) {
            b.addStatement("var _code = _response.code()");
            if (!isEitherResponse(resultType)) {
                b.beginControlFlow("if (_code >= 200 && _code < 300)");
            }
            if (resultType.getKind() == TypeKind.VOID) {
                b.addStatement("return");
            } else if (resultType instanceof DeclaredType dt && dt.asElement().toString().equals("java.lang.Void")) {
                b.addStatement("return null");
            } else {
                var responseMapperName = methodData.element().getSimpleName() + "ResponseMapper";
                var ref = findMapperField(builder, responseMapperName).modifiers().contains(Modifier.STATIC)
                    ? CodeBlock.of("$T", implClassName(methodData.element))
                    : CodeBlock.of("this");
                b.beginControlFlow("try");
                b.addStatement("return $L.$N.apply(_response)", ref, responseMapperName);
                b.nextControlFlow("catch ($T __e)", httpClientException);
                b.addStatement("throw __e");
                b.nextControlFlow("catch ($T __e)", Exception.class);
                b.addStatement("throw new $T(__e)", httpClientDecoderException);
                b.endControlFlow();
            }
            if (!isEitherResponse(resultType)) {
                b.nextControlFlow("else");
                b.addStatement("throw $T.fromResponse(_response)", httpClientResponseException);
                b.endControlFlow();
            }
        } else {
            b.addStatement("var _code = _response.code()");
            if (resultType.getKind() != TypeKind.VOID) {
                b.add("return ");
            }
            var isVoid = resultType.getKind() == TypeKind.VOID;
            b.add("switch (_code) {\n");
            ResponseCodeMapperData defaultMapper = null;
            for (var codeMapper : methodData.codeMappers()) {
                if (codeMapper.code() == -1) {
                    defaultMapper = codeMapper;
                } else {
                    var responseMapperName = "" + methodData.element().getSimpleName() + codeMapper.code() + "ResponseMapper";
                    var ref = findMapperField(builder, responseMapperName).modifiers().contains(Modifier.STATIC)
                        ? CodeBlock.of("$T", implClassName(methodData.element))
                        : CodeBlock.of("this");
                    if (isMapperAssignable(methodData.type().getReturnType(), codeMapper.type, codeMapper.mapper)) {
                        addResponseMapperCase(b, "case " + codeMapper.code(), CodeBlock.of("$L.$L.apply(_response)", ref, responseMapperName), isVoid);
                    } else {
                        b.add("  case $L -> throw $L.$L.apply(_response);\n", codeMapper.code(), ref, responseMapperName);
                    }
                }
            }
            if (defaultMapper == null) {
                b.add("  default -> {\n");
                b.add("    throw $T.fromResponse(_response);\n", httpClientResponseException);
                b.add("  }\n");
            } else {
                var responseMapperName = methodData.element().getSimpleName() + "DefaultResponseMapper";
                var ref = findMapperField(builder, responseMapperName).modifiers().contains(Modifier.STATIC)
                    ? CodeBlock.of("$T", implClassName(methodData.element))
                    : CodeBlock.of("this");
                if (isMapperAssignable(methodData.type().getReturnType(), defaultMapper.type, defaultMapper.mapper)) {
                    addResponseMapperCase(b, "default", CodeBlock.of("$L.$L.apply(_response)", ref, responseMapperName), isVoid);
                } else {
                    b.add("  default -> throw $L.$L.apply(_response);\n", ref, responseMapperName);
                }
            }
            b.add("};\n");
        }
        return b.build();
    }

    private void addResponseMapperCase(CodeBlock.Builder b, String label, CodeBlock applyExpr, boolean isVoid) {
        b.add("  $L -> {\n", label);
        b.add("    try {\n");
        if (isVoid) {
            b.add("      $L;\n", applyExpr);
        } else {
            b.add("      yield $L;\n", applyExpr);
        }
        b.add("    } catch ($T __e) {\n", httpClientException);
        b.add("      throw __e;\n");
        b.add("    } catch ($T __e) {\n", Exception.class);
        b.add("      throw new $T(__e);\n", httpClientDecoderException);
        b.add("    }\n");
        b.add("  }\n");
    }

    private MethodSpec buildConstructor(TypeSpec.Builder tb, TypeElement element, List<MethodData> methods) {
        var parameterConverters = parseParameterConverters(methods);

        var packageName = this.processingEnv.getElementUtils().getPackageOf(element).getQualifiedName().toString();
        var configClassName = HttpClientUtils.configName(element);
        var annotation = Objects.requireNonNull(AnnotationUtils.findAnnotation(element, httpClientAnnotation));
        var configPath = AnnotationUtils.<String>parseAnnotationValueWithoutDefault(AnnotationUtils.findAnnotation(element, httpClientAnnotation), "value");
        if (configPath == null || configPath.isBlank()) {
            var lowercaseName = new StringBuilder(element.getSimpleName());
            lowercaseName.setCharAt(0, Character.toLowerCase(lowercaseName.charAt(0)));
            configPath = "httpClient." + lowercaseName;
        }
        var telemetryTag = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(annotation, "telemetryTag");
        var httpClientTag = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(annotation, "httpClientTag");
        var clientParameter = ParameterSpec.builder(httpClient, "httpClient");
        if (httpClientTag != null) {
            clientParameter.addAnnotation(TagUtils.makeAnnotationSpec(httpClientTag));
        }
        var telemetryParameter = ParameterSpec.builder(httpClientTelemetryFactory, "telemetryFactory");
        if (telemetryTag != null) {
            telemetryParameter.addAnnotation(TagUtils.makeAnnotationSpec(telemetryTag));
        }
        record Interceptor(TypeName type, @Nullable AnnotationSpec tag) {}
        var interceptorParser = (Function<AnnotationMirror, Interceptor>) a -> {
            var interceptorType = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(a, "value");
            var interceptorTypeName = ClassName.get(Objects.requireNonNull(interceptorType));
            var interceptorTag = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(a, "tag");
            var interceptorTagAnnotationSpec = TagUtils.makeAnnotationSpec(interceptorTag);
            return new Interceptor(interceptorTypeName, interceptorTagAnnotationSpec);
        };

        var classInterceptors = AnnotationUtils.findAnnotations(element, interceptWithClassName, interceptWithContainerClassName)
            .stream()
            .map(interceptorParser)
            .toList();
        var interceptorsCounter = 0;
        var addedInterceptorsMap = new HashMap<Interceptor, String>();
        var builder = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(clientParameter.build())
            .addParameter(ClassName.get(packageName, configClassName), "config")
            .addParameter(telemetryParameter.build());
        for (var entry : parameterConverters.entrySet()) {
            var readerName = entry.getKey();
            var parameterizedTypeName = entry.getValue();
            tb.addField(parameterizedTypeName, readerName, Modifier.PRIVATE, Modifier.FINAL);
            builder.addParameter(parameterizedTypeName, readerName);
            builder.addStatement("this.$1L = $1L", readerName);
        }
        builder.addStatement("this.rootUrl = $T.requireNonNull(config.url())", Objects.class);

        for (var classInterceptor : classInterceptors) {
            if (addedInterceptorsMap.containsKey(classInterceptor)) {
                continue;
            }
            var name = "$interceptor" + (interceptorsCounter + 1);
            var p = ParameterSpec.builder(classInterceptor.type, name);
            if (classInterceptor.tag != null) {
                p.addAnnotation(classInterceptor.tag);
            }
            var parameter = p.build();
            builder.addParameter(parameter);
            addedInterceptorsMap.put(classInterceptor, name);
            interceptorsCounter++;
        }
        classInterceptors = new ArrayList<>(classInterceptors);
        Collections.reverse(classInterceptors);

        var mapperParameters = new HashMap<Map.Entry<TypeName, List<AnnotationSpec>>, ParameterSpec>();
        for (var methodData : methods) {
            var method = methodData.element();
            var methodInterceptors = AnnotationUtils.findAnnotations(methodData.element, interceptWithClassName, interceptWithContainerClassName)
                .stream()
                .map(interceptorParser)
                .filter(Predicate.not(classInterceptors::contains))
                .distinct()
                .toList();
            for (var parameter : methodData.parameters()) {
                if (parameter instanceof Parameter.BodyParameter bodyParameter) {
                    var requestMapperType = bodyParameter.mapper() != null && bodyParameter.mapper().mapperClass() != null
                        ? TypeName.get(bodyParameter.mapper().mapperClass())
                        : ParameterizedTypeName.get(httpClientRequestMapper, TypeName.get(methodData.parameterType(bodyParameter.parameter())).box());
                    var paramName = method.getSimpleName() + "RequestMapper";
                    tb.addField(requestMapperType, paramName, Modifier.PRIVATE, Modifier.FINAL);
                    var tags = bodyParameter.mapper() != null
                        ? bodyParameter.mapper().toTagAnnotation()
                        : null;
                    var constructorParameter = ParameterSpec.builder(requestMapperType, paramName);
                    if (tags != null) {
                        constructorParameter.addAnnotation(tags);
                    }
                    addMapperParameter(builder, mapperParameters, constructorParameter.build());
                }
            }
            var returnType = methodData.type().getReturnType();
            if (methodData.codeMappers().isEmpty()) {
                var responseMapperName = method.getSimpleName() + "ResponseMapper";
                if (methodData.responseMapper() != null && methodData.responseMapper().mapperClass() != null && CommonUtils.hasDefaultConstructorAndFinal(this.types, methodData.responseMapper().mapperClass())) {
                    var responseMapperTypeElement = (TypeElement) ((DeclaredType) methodData.responseMapper.mapperClass()).asElement();
                    var mapperClassName = ClassName.get(responseMapperTypeElement);
                    var b = !responseMapperTypeElement.getTypeParameters().isEmpty()
                        ? FieldSpec.builder(ParameterizedTypeName.get(mapperClassName, TypeName.get(returnType).box()), responseMapperName)
                        .initializer(CodeBlock.of("new $T<>()", mapperClassName))
                        : FieldSpec.builder(mapperClassName, responseMapperName)
                        .initializer(CodeBlock.of("new $T()", mapperClassName));
                    var responseMapperField = b.addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL).build();
                    tb.addField(responseMapperField);
                } else {
                    var isVoid = returnType.getKind() == TypeKind.VOID;
                    var isFutureOfVoid = (CommonUtils.isCompletionStage(returnType) || CommonUtils.isMono(returnType))
                                         && returnType instanceof DeclaredType dt
                                         && dt.getTypeArguments().get(0).toString().equals("java.lang.Void");
                    if (!isVoid && !isFutureOfVoid) {
                        final TypeName responseMapperType;
                        if (methodData.responseMapper() != null && methodData.responseMapper().mapperClass() != null) {
                            responseMapperType = TypeName.get(methodData.responseMapper().mapperClass());
                        } else if (CommonUtils.isMono(returnType) || CommonUtils.isCompletionStage(returnType)) {
                            responseMapperType = ParameterizedTypeName.get(
                                httpClientResponseMapper,
                                ParameterizedTypeName.get(
                                    ClassName.get(CompletionStage.class),
                                    ((ParameterizedTypeName) methodData.returnType()).typeArguments().get(0)
                                )
                            );
                        } else {
                            responseMapperType = ParameterizedTypeName.get(
                                httpClientResponseMapper,
                                methodData.returnType().box()
                            );
                        }

                        var responseMapperParameter = ParameterSpec.builder(responseMapperType, responseMapperName);
                        var responseMapperTags = methodData.responseMapper() != null
                            ? methodData.responseMapper().toTagAnnotation()
                            : null;
                        if (responseMapperTags != null) {
                            responseMapperParameter.addAnnotation(responseMapperTags);
                        }
                        tb.addField(responseMapperType, responseMapperName, Modifier.PRIVATE, Modifier.FINAL);
                        addMapperParameter(builder, mapperParameters, responseMapperParameter.build());
                    }
                }
            } else {
                for (var codeMapper : methodData.codeMappers()) {
                    var responseMapperName = "" + method.getSimpleName() + (codeMapper.code() > 0 ? codeMapper.code() : "Default") + "ResponseMapper";
                    if (codeMapper.mapper() != null && CommonUtils.hasDefaultConstructorAndFinal(this.types, codeMapper.mapper())) {
                        var mapperTypeElement = (TypeElement) codeMapper.mapper().asElement();
                        var mapperTypeName = ClassName.get(mapperTypeElement);
                        var b = mapperTypeElement.getTypeParameters().isEmpty()
                            ? FieldSpec.builder(mapperTypeName, responseMapperName)
                            .initializer(CodeBlock.of("new $T()", mapperTypeName))
                            : FieldSpec.builder(ParameterizedTypeName.get(mapperTypeName, TypeName.get(returnType).box()), responseMapperName)
                            .initializer(CodeBlock.of("new $T<>()", mapperTypeName));
                        var responseMapperField = b.addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL).build();
                        tb.addField(responseMapperField);
                    } else {
                        var responseMapperType = CommonUtils.isMono(returnType) || CommonUtils.isCompletionStage(returnType)
                            ? codeMapper.futureResponseMapperType(((DeclaredType) returnType).getTypeArguments().get(0))
                            : codeMapper.responseMapperType(returnType);
                        var responseMapperParameter = ParameterSpec.builder(responseMapperType, responseMapperName);
                        var responseMapperTags = methodData.responseMapper() != null
                            ? methodData.responseMapper().toTagAnnotation()
                            : null;
                        if (responseMapperTags != null) {
                            responseMapperParameter.addAnnotation(responseMapperTags);
                        }
                        tb.addField(responseMapperType, responseMapperName, Modifier.PRIVATE, Modifier.FINAL);
                        addMapperParameter(builder, mapperParameters, responseMapperParameter.build());
                    }
                }
            }
            var name = method.getSimpleName();
            var operationConfigName = name + "OperationConfig";
            var httpRoute = AnnotationUtils.findAnnotation(method, HttpClientClassNames.httpRoute);
            var httpPath = AnnotationUtils.parseAnnotationValueWithoutDefault(httpRoute, "path");
            builder.addCode("var $L = config.apply(httpClient, $S, $T.class, $S, config.$L(), telemetryFactory, $S);\n", operationConfigName, configPath, element, name, name, httpPath);
            builder.addCode("this.$LUriTemplate = $L.url();\n", name, operationConfigName);
            var hasUriParameters = methodData.parameters().stream().anyMatch(p -> p instanceof Parameter.QueryParameter || p instanceof Parameter.PathParameter);
            if (!hasUriParameters) {
                builder.addCode("this.$LUri = $T.create($L.url());\n", name, URI.class, operationConfigName);
            }
            builder.addCode("this.$LClient = $L.client()", name, operationConfigName);
            if (!methodInterceptors.isEmpty() || !classInterceptors.isEmpty()) {
                builder.addCode("\n");
                for (var methodInterceptor : methodInterceptors) {
                    if (addedInterceptorsMap.containsKey(methodInterceptor)) {
                        continue;
                    }
                    var interceptorName = "$interceptor" + (interceptorsCounter + 1);
                    var p = ParameterSpec.builder(methodInterceptor.type, interceptorName);
                    if (methodInterceptor.tag != null) {
                        p.addAnnotation(methodInterceptor.tag);
                    }
                    var parameter = p.build();
                    builder.addParameter(parameter);
                    addedInterceptorsMap.put(methodInterceptor, interceptorName);
                    interceptorsCounter++;
                }
                methodInterceptors = new ArrayList<>(methodInterceptors);
                Collections.reverse(methodInterceptors);
                for (var methodInterceptor : methodInterceptors) {
                    var interceptorName = addedInterceptorsMap.get(methodInterceptor);
                    builder.addCode("  .with($L)\n", interceptorName);
                }
                for (var classInterceptor : classInterceptors) {
                    var interceptorName = addedInterceptorsMap.get(classInterceptor);
                    builder.addCode("  .with($L)\n", interceptorName);
                }
            }
            builder.addCode(";\n");
            builder.addCode("this.$LRequestTimeout = $L.requestTimeout();\n", name, operationConfigName);
        }

        return builder.build();
    }

    private static void addMapperParameter(MethodSpec.Builder constructor,
                                           Map<Map.Entry<TypeName, List<AnnotationSpec>>, ParameterSpec> parameters,
                                           ParameterSpec mapper) {
        var existing = parameters.putIfAbsent(Map.entry(mapper.type(), mapper.annotations()), mapper);
        if (existing == null) {
            constructor.addParameter(mapper);
        }
        constructor.addStatement("this.$N = $N", mapper, existing == null ? mapper : existing);
    }

    /**
     * A JVM method can't take more than 255 parameter slots ('this' included), so a client with hundreds of operations
     * would generate a constructor javac rejects with "too many parameters". Above the limit, every dependency except
     * httpClient/config/telemetryFactory is moved into nested holder classes that the http client extension provides.
     */
    private MethodSpec groupDependencies(TypeSpec.Builder tb, TypeElement element, MethodSpec constructor) {
        var parameters = constructor.parameters();
        if (parameters.size() <= MAX_CONSTRUCTOR_PARAMETERS) {
            return constructor;
        }
        var packageName = elements.getPackageOf(element).getQualifiedName().toString();
        var fixed = parameters.subList(0, 3);
        var dependencies = parameters.subList(3, parameters.size());
        var b = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameters(fixed);
        for (int i = 0; i * DEPENDENCIES_PER_HOLDER < dependencies.size(); i++) {
            var group = dependencies.subList(i * DEPENDENCIES_PER_HOLDER, Math.min((i + 1) * DEPENDENCIES_PER_HOLDER, dependencies.size()));
            var holderName = HttpClientUtils.DEPENDENCIES_HOLDER_PREFIX + i;
            var holderParameter = "dependencies" + i;
            var holder = TypeSpec.classBuilder(holderName)
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL);
            var holderConstructor = MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameters(group);
            for (var p : group) {
                holder.addField(p.type(), p.name(), Modifier.FINAL);
                holderConstructor.addStatement("this.$1N = $1N", p.name());
                b.addStatement("var $1N = $2N.$1N", p.name(), holderParameter);
            }
            tb.addType(holder.addMethod(holderConstructor.build()).build());
            b.addParameter(ClassName.get(packageName, HttpClientUtils.clientName(element), holderName), holderParameter);
        }
        return b.addCode(constructor.code()).build();
    }

    private boolean isMapperAssignable(TypeMirror resultType, @Nullable TypeMirror mappingType, @Nullable DeclaredType mappingMapper) {
        if (mappingType == null && mappingMapper == null) {
            return true;
        }

        if (mappingType != null) {
            return types.isAssignable(mappingType, resultType);
        }
        var responseMapperType = TypeUtils.findSupertype(processingEnv, mappingMapper, httpClientResponseMapper);
        var typeArg = responseMapperType.getTypeArguments().get(0);
        if (CommonUtils.isCompletionStage(typeArg)) {
            typeArg = ((DeclaredType) typeArg).getTypeArguments().get(0);
        }
        return typeArg.getKind() == TypeKind.TYPEVAR || types.isAssignable(resultType, typeArg);
    }

    private boolean isStreamingResponse(TypeMirror resultType) {
        if (resultType instanceof DeclaredType type
            && (type.asElement().toString().equals("io.koraframework.http.common.HttpResponseEntity")
                || type.asElement().toString().equals("io.koraframework.common.Either"))) {
            return !type.getTypeArguments().isEmpty() && isStreamingResponse(type.getTypeArguments().getFirst());
        }
        return types.isAssignable(resultType, elements.getTypeElement(Closeable.class.getCanonicalName()).asType());
    }

    private boolean isEitherResponse(TypeMirror resultType) {
        if ((CommonUtils.isCompletionStage(resultType) || CommonUtils.isMono(resultType)) && resultType instanceof DeclaredType dt) {
            resultType = dt.getTypeArguments().getFirst();
        }
        if (!(resultType instanceof DeclaredType responseType)) {
            return false;
        }
        if (responseType.asElement().toString().equals("io.koraframework.common.Either")) {
            return true;
        }
        if (!responseType.asElement().toString().equals("io.koraframework.http.common.HttpResponseEntity")) {
            return false;
        }
        var bodyType = responseType.getTypeArguments().getFirst();
        return bodyType instanceof DeclaredType bodyDeclaredType
               && bodyDeclaredType.asElement().toString().equals("io.koraframework.common.Either");
    }

    record ResponseCodeMapperData(int code, @Nullable TypeMirror type, @Nullable DeclaredType mapper) {
        public TypeName responseMapperType(TypeMirror returnType) {
            if (this.mapper() != null) {
                var mapperElement = (TypeElement) this.mapper().asElement();
                if (mapperElement.getTypeParameters().isEmpty()) {
                    return TypeName.get(this.mapper());
                } else {
                    if (this.type() != null) {
                        var publisherParam = TypeName.get(this.type());
                        return ParameterizedTypeName.get(ClassName.get(mapperElement), publisherParam);
                    } else {
                        var publisherParam = TypeName.get(returnType).box();
                        return ParameterizedTypeName.get(ClassName.get(mapperElement), publisherParam);
                    }
                }
            }
            if (this.type() != null) {
                var publisherParam = TypeName.get(this.type());
                return ParameterizedTypeName.get(httpClientResponseMapper, publisherParam.box());
            } else {
                var publisherParam = TypeName.get(returnType);
                return ParameterizedTypeName.get(httpClientResponseMapper, publisherParam.box());
            }
        }

        public TypeName futureResponseMapperType(TypeMirror returnType) {
            if (this.mapper() != null) {
                var mapperElement = (TypeElement) this.mapper().asElement();
                if (mapperElement.getTypeParameters().isEmpty()) {
                    return TypeName.get(this.mapper());
                } else {
                    if (this.type() != null) {
                        var publisherParam = TypeName.get(this.type());
                        return ParameterizedTypeName.get(ClassName.get(mapperElement), publisherParam);
                    } else {
                        var publisherParam = TypeName.get(returnType);
                        return ParameterizedTypeName.get(ClassName.get(mapperElement), publisherParam);
                    }
                }
            }
            if (this.type() != null) {
                var publisherParam = TypeName.get(this.type());
                return ParameterizedTypeName.get(httpClientResponseMapper, ParameterizedTypeName.get(ClassName.get(CompletionStage.class), publisherParam));
            } else {
                var publisherParam = TypeName.get(returnType);
                return ParameterizedTypeName.get(httpClientResponseMapper, ParameterizedTypeName.get(ClassName.get(CompletionStage.class), publisherParam));
            }
        }
    }

    record MethodData(
        ExecutableElement element,
        ExecutableType type,
        TypeName returnType,
        CommonUtils.@Nullable MappingData responseMapper,
        List<ResponseCodeMapperData> codeMappers,
        List<Parameter> parameters) {

        TypeMirror parameterType(VariableElement parameter) {
            return this.type.getParameterTypes().get(this.element.getParameters().indexOf(parameter));
        }
    }

    private List<MethodData> parseMethods(TypeElement element) {
        var result = new ArrayList<MethodData>();
        for (var enclosedElement : elements.getAllMembers(element)) {
            if (enclosedElement.getKind() != ElementKind.METHOD) {
                continue;
            }
            var method = (ExecutableElement) enclosedElement;
            if (method.getModifiers().contains(Modifier.DEFAULT) || method.getModifiers().contains(Modifier.STATIC)) {
                continue;
            }
            if (method.getEnclosingElement().toString().equals("java.lang.Object")) {
                continue;
            }
            if (result.stream().anyMatch(n -> n.element().equals(method))) {
                continue;
            }
            var methodName = method.getSimpleName().toString();
            if (RESERVED_METHOD_NAMES.contains(methodName)) {
                throw new ProcessingErrorException(reservedMethodNameError(element, methodName), method);
            }
            if (result.stream().anyMatch(n -> n.element().getSimpleName().contentEquals(methodName))) {
                throw new ProcessingErrorException(overloadedMethodError(element, methodName), method);
            }
            var methodType = (ExecutableType) types.asMemberOf((DeclaredType) element.asType(), method);
            var parameters = new ArrayList<Parameter>();
            for (int i = 0; i < method.getParameters().size(); i++) {
                var parameter = Parameter.parse(method, i);
                parameters.add(parameter);
            }
            var returnType = TypeName.get(methodType.getReturnType());
            var responseCodeMappers = this.parseMapperData(method);

            var responseMapper = CommonUtils.parseMapping(method).getMapping(httpClientResponseMapper);
            result.add(new MethodData(method, methodType, returnType, responseMapper, responseCodeMappers, parameters));
        }
        return result;
    }

    // accessors that the generated config interface inherits from DeclarativeHttpClientConfig
    private static final Set<String> RESERVED_METHOD_NAMES = Set.of("url", "telemetry", "requestTimeout");

    private static String reservedMethodNameError(TypeElement client, String methodName) {
        return """
            HTTP client method name is reserved:
              %s.%s

            Problem:
              Per-method config is generated as an accessor named after the method, and '%s' is already a client-level config property.

            Fix:
              Rename the method; the route path does not depend on the method name.
            """.formatted(client.getSimpleName(), methodName, methodName);
    }

    private static String overloadedMethodError(TypeElement client, String methodName) {
        return """
            HTTP client methods can't be overloaded:
              %s.%s

            Problem:
              Method '%s' is declared more than once, but generated fields and per-method config are keyed by the method name.

            Fix:
              Give each HTTP client method a unique name.
            """.formatted(client.getSimpleName(), methodName, methodName);
    }

    private List<ResponseCodeMapperData> parseMapperData(ExecutableElement element) {
        var annotations = AnnotationUtils.findAnnotations(element, responseCodeMapper, responseCodeMappers);
        if (annotations.isEmpty()) {
            return List.of();
        }
        return annotations.stream()
            .map(a -> this.parseMapperData(element, a))
            .toList();
    }

    private ResponseCodeMapperData parseMapperData(ExecutableElement method, AnnotationMirror annotation) {
        var code = Objects.requireNonNull(AnnotationUtils.<Integer>parseAnnotationValueWithoutDefault(annotation, "code"));
        var type = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(annotation, "type");
        var mapper = AnnotationUtils.<DeclaredType>parseAnnotationValueWithoutDefault(annotation, "mapper");
        if (mapper == null && type == null) {
            var returnType = method.getReturnType();
            if (returnType.getKind() == TypeKind.VOID) {
                returnType = elements.getTypeElement("java.lang.Void").asType();
            }
            return new ResponseCodeMapperData(code, null, null);
        }
        return new ResponseCodeMapperData(code, type, mapper);
    }

    private Map<String, ParameterizedTypeName> parseParameterConverters(List<MethodData> methods) {
        var result = new HashMap<String, ParameterizedTypeName>();
        for (var method : methods) {
            for (var parameter : method.parameters) {
                if (parameter instanceof Parameter.PathParameter pathParameter) {
                    var type = method.parameterType(pathParameter.parameter());
                    if (requiresConverter(type)) {
                        result.put(getConverterName(method, pathParameter.parameter()), getConverterTypeName(type));
                    }
                }
                if (parameter instanceof Parameter.QueryParameter queryParameter) {
                    var type = method.parameterType(queryParameter.parameter());
                    if (CommonUtils.isMap(type)) {
                        type = ((DeclaredType) type).getTypeArguments().get(1);
                    }
                    if (CommonUtils.isCollection(type)) {
                        type = ((DeclaredType) type).getTypeArguments().get(0);
                    }

                    if (requiresConverter(type)) {
                        result.put(getConverterName(method, queryParameter.parameter()), getConverterTypeName(type));
                    }
                }
                if (parameter instanceof Parameter.HeaderParameter headerParameter) {
                    var type = method.parameterType(headerParameter.parameter());
                    if (CommonUtils.isCollection(type)) {
                        type = ((DeclaredType) type).getTypeArguments().get(0);
                    } else if (CommonUtils.isMap(type)) {
                        type = ((DeclaredType) type).getTypeArguments().get(1);
                    }

                    if (requiresConverter(type) && !ClassName.get(method.parameterType(headerParameter.parameter())).equals(httpHeaders)) {
                        result.put(getConverterName(method, headerParameter.parameter()), getConverterTypeName(type));
                    }
                }
                if (parameter instanceof Parameter.CookieParameter cookieParameter) {
                    var type = method.parameterType(cookieParameter.parameter());
                    if (CommonUtils.isCollection(type)) {
                        type = ((DeclaredType) type).getTypeArguments().get(0);
                    } else if (CommonUtils.isMap(type)) {
                        type = ((DeclaredType) type).getTypeArguments().get(1);
                    }

                    if (requiresConverter(type) && !ClassName.get(method.parameterType(cookieParameter.parameter())).equals(httpCookie)) {
                        result.put(getConverterName(method, cookieParameter.parameter()), getConverterTypeName(type));
                    }
                }
            }
        }
        return result;
    }

    private final Set<String> primitiveTypes = Set.of("java.lang.String", "java.lang.Integer", "java.lang.Long", "java.lang.Boolean");

    private boolean requiresConverter(TypeMirror type) {
        if (type.getKind().isPrimitive()) {
            return false;
        }
        if (type instanceof DeclaredType dt) {
            return !primitiveTypes.contains(dt.asElement().toString());
        }
        return false;
    }

    private String getConverterName(MethodData method, VariableElement parameter) {
        return method.element.getSimpleName().toString() + "_" + method.element.getParameters().indexOf(parameter) + "Converter";
    }

    private ParameterizedTypeName getConverterTypeName(TypeMirror type) {
        return ParameterizedTypeName.get(stringParameterConverter, TypeName.get(type));
    }
}
