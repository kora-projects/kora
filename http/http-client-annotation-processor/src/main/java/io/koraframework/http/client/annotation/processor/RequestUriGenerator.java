package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.MethodSpec;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import org.jspecify.annotations.Nullable;

import javax.lang.model.type.DeclaredType;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.httpClientEncoderUtils;
import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.uriQueryBuilder;

final class RequestUriGenerator {

    private static final Pattern PATH_PARAM_PATTERN = Pattern.compile("\\{.+?}");

    private RequestUriGenerator() {}

    static void addUri(MethodSpec.Builder b, MethodData methodData) {
        var method = methodData.element();
        var hasPathParameters = methodData.parameters().stream().anyMatch(p -> p instanceof Parameter.PathParameter);
        var hasQueryParameters = methodData.parameters().stream().anyMatch(p -> p instanceof Parameter.QueryParameter);
        if (hasPathParameters || hasQueryParameters) {
            var httpRoute = AnnotationUtils.findAnnotation(method, HttpClientClassNames.httpRoute);
            var httpPath = Objects.requireNonNull(AnnotationUtils.<String>parseAnnotationValueWithoutDefault(httpRoute, "path"));
            final String uriWithPlaceholdersString;
            if (hasPathParameters) {
                b.addCode("var _uriNoQuery = this.rootUrl\n");
                var parts = parseRouteParts(httpPath, methodData.parameters());
                var uriWithPlaceholdersStringB = new StringBuilder();
                for (var routePart : parts) {
                    if (routePart.string() != null) {
                        uriWithPlaceholdersStringB.append(routePart.string());
                        b.addCode("  + $S\n", routePart.string());
                    } else {
                        uriWithPlaceholdersStringB.append("placeholder");
                        if (ParameterConverters.requiresConverter(methodData.parameterType(routePart.parameter().parameter()))) {
                            var converterName = ParameterConverters.converterName(methodData, routePart.parameter().parameter());
                            // Replace "+" with "%20" because URLEncoder.encode, following
                            // application/x-www-form-urlencoded rules, encodes spaces as "+".
                            b.addCode("  + $T.encode(this.$L.convert($N), $T.UTF_8, true)\n", httpClientEncoderUtils, converterName, routePart.parameter().parameter().getSimpleName(), StandardCharsets.class);
                        } else {
                            // Replace "+" with "%20" because URLEncoder.encode, following
                            // application/x-www-form-urlencoded rules, encodes spaces as "+".
                            b.addCode("  + $T.encode($T.toString($N), $T.UTF_8, true)\n", httpClientEncoderUtils, Objects.class, routePart.parameter().parameter().getSimpleName(), StandardCharsets.class);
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
                for (var parameter : methodData.parameters()) {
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
                            type = HttpClientUtils.mapValueType((DeclaredType) type, "@Query", method);
                            var paramName = "_" + targetLiteral + "_element";
                            b.beginControlFlow("for (var $L : $L.entrySet())", paramName, targetLiteral);
                            targetLiteral = paramName;

                            b.beginControlFlow("if($L.getKey() != null && !$L.getKey().isBlank())", paramName, paramName);
                            b.beginControlFlow("if($L.getValue() == null)", paramName);
                            b.addStatement("_query.add($L.getKey())", paramName);
                            b.nextControlFlow("else");

                            if (!ParameterConverters.requiresConverter(type)) {
                                b.addStatement("_query.add($L.getKey(), $T.toString($L.getValue()))", paramName, Objects.class, targetLiteral);
                            } else if (CommonUtils.isCollection(type)) {
                                b.beginControlFlow("for (var _vv : $L.getValue())", targetLiteral);
                                if (type instanceof DeclaredType dt
                                    && !dt.getTypeArguments().isEmpty()
                                    && !ParameterConverters.requiresConverter(dt.getTypeArguments().get(0))) {
                                    b.beginControlFlow("if (_vv == null)");
                                    b.addStatement("_query.add($L.getKey())", paramName);
                                    b.nextControlFlow("else");
                                    b.addStatement("_query.add($L.getKey(), $T.toString(_vv))", paramName, Objects.class);
                                    b.endControlFlow();
                                } else {
                                    b.beginControlFlow("if (_vv == null)");
                                    b.addStatement("_query.add($L.getKey())", paramName);
                                    b.nextControlFlow("else");
                                    b.addStatement("_query.add($L.getKey(), this.$L.convert(_vv))", paramName, ParameterConverters.converterName(methodData, p));
                                    b.endControlFlow();
                                }
                                b.endControlFlow();
                            } else {
                                b.addStatement("_query.add($L.getKey(), this.$L.convert($L.getValue()))", paramName, ParameterConverters.converterName(methodData, p), targetLiteral);
                            }
                            b.endControlFlow().endControlFlow().endControlFlow();
                        } else {
                            if (isCollection) {
                                b.beginControlFlow("if ($L == null)", targetLiteral);
                                b.addStatement("_query.unsafeAdd($S)", URLEncoder.encode(queryParameterName, StandardCharsets.UTF_8));
                                b.nextControlFlow("else");
                            }
                            b.addCode("_query.unsafeAdd($S, $T.encode(", URLEncoder.encode(queryParameterName, StandardCharsets.UTF_8), URLEncoder.class);
                            if (ParameterConverters.requiresConverter(type)) {
                                b.addCode("this.$L.convert($L)", ParameterConverters.converterName(methodData, p), targetLiteral);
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
    }

    private static List<RoutePart> parseRouteParts(String httpPath, List<Parameter> parameters) {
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
}
