package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import io.koraframework.annotation.processor.common.CommonUtils;

import javax.lang.model.type.DeclaredType;
import java.util.Objects;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.httpCookie;
import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.httpHeaders;

final class RequestHeadersGenerator {

    private RequestHeadersGenerator() {}

    static void addHeaders(MethodSpec.Builder b, MethodData methodData) {
        var method = methodData.element();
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
                        type = HttpClientUtils.mapValueType((DeclaredType) type, "@Header", method);
                        b.beginControlFlow("for (var $L_header : $L.entrySet())", targetLiteral, targetLiteral);
                        b.beginControlFlow("if($L_header.getKey() != null && !$L_header.getKey().isBlank() && $L_header.getValue() != null)", targetLiteral, targetLiteral, targetLiteral);
                        if (ParameterConverters.requiresConverter(type)) {
                            b.addStatement("_headers.add($L_header.getKey(), this.$L.convert($L_header.getValue()))", targetLiteral, ParameterConverters.converterName(methodData, parameter), targetLiteral);
                        } else {
                            b.addStatement("_headers.add($L_header.getKey(), $L_header.getValue())", targetLiteral, targetLiteral);
                        }
                        b.endControlFlow().endControlFlow();
                    } else if (ClassName.get(type).equals(httpHeaders)) {
                        b.beginControlFlow("for (var $L_header : $L)", targetLiteral, targetLiteral);
                        b.addStatement("_headers.add($L_header.getKey(), $L_header.getValue())", targetLiteral, targetLiteral);
                        b.endControlFlow();
                    } else {
                        if (ParameterConverters.requiresConverter(type)) {
                            b.addCode("_headers.add($S, this.$L.convert($L));\n", headerName, ParameterConverters.converterName(methodData, parameter), targetLiteral);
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
                        type = HttpClientUtils.mapValueType((DeclaredType) type, "@Cookie", method);
                        b.beginControlFlow("for (var $L_cookie : $L.entrySet())", targetLiteral, targetLiteral);
                        b.beginControlFlow("if($L_cookie.getKey() != null && !$L_cookie.getKey().isBlank() && $L_cookie.getValue() != null)", targetLiteral, targetLiteral, targetLiteral);
                        if (ParameterConverters.requiresConverter(type)) {
                            b.addStatement("_headers.add(\"Cookie\", $L_cookie.getKey() + \"=\" + this.$L.convert($L_cookie.getValue()))", targetLiteral, ParameterConverters.converterName(methodData, parameter), targetLiteral);
                        } else {
                            b.addStatement("_headers.add(\"Cookie\", $L_cookie.getKey() + \"=\" + $L_cookie.getValue())", targetLiteral, targetLiteral);
                        }
                        b.endControlFlow().endControlFlow();
                    } else if (ClassName.get(type).equals(httpCookie)) {
                        b.addStatement("_headers.add(\"Cookie\", $L.toValue())", targetLiteral);
                    } else {
                        if (ParameterConverters.requiresConverter(type)) {
                            b.addCode("_headers.add(\"Cookie\", \"$L=\" + this.$L.convert($L));\n", cookieName, ParameterConverters.converterName(methodData, parameter), targetLiteral);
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
    }
}
