package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.TypeUtils;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.io.Closeable;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.*;

final class ResponseMappingGenerator {

    private final ProcessingEnvironment processingEnv;
    private final Elements elements;
    private final Types types;

    ResponseMappingGenerator(ProcessingEnvironment processingEnv) {
        this.processingEnv = processingEnv;
        this.elements = processingEnv.getElementUtils();
        this.types = processingEnv.getTypeUtils();
    }

    void addResponse(MethodSpec.Builder b, TypeSpec.Builder builder, MethodData methodData) {
        var returnType = methodData.type().getReturnType();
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
        b.endControlFlow();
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

    private CodeBlock mapBlockingResponse(TypeSpec.Builder builder, MethodData methodData, TypeMirror resultType) {
        var b = CodeBlock.builder();
        if (methodData.responseMapper() != null && methodData.responseMapper().mapperClass() != null && methodData.codeMappers().isEmpty()) {
            var responseMapperName = methodData.element().getSimpleName() + "ResponseMapper";
            var ref = MapperFields.reference(builder, methodData, responseMapperName);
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
                var ref = MapperFields.reference(builder, methodData, responseMapperName);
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
                    var ref = MapperFields.reference(builder, methodData, responseMapperName);
                    if (isMapperAssignable(methodData.type().getReturnType(), codeMapper.type(), codeMapper.mapper())) {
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
                var ref = MapperFields.reference(builder, methodData, responseMapperName);
                if (isMapperAssignable(methodData.type().getReturnType(), defaultMapper.type(), defaultMapper.mapper())) {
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
}
