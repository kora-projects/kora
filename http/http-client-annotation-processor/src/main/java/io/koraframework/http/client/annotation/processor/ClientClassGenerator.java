package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.CommonUtils;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import java.net.URI;
import java.time.Duration;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.*;

public class ClientClassGenerator {
    private final ProcessingEnvironment processingEnv;
    private final ClientMethodParser methodParser;
    private final ClientConstructorGenerator constructorGenerator;
    private final ResponseMappingGenerator responseMapping;

    public ClientClassGenerator(ProcessingEnvironment processingEnv) {
        this.processingEnv = processingEnv;
        this.methodParser = new ClientMethodParser(processingEnv);
        this.constructorGenerator = new ClientConstructorGenerator(processingEnv);
        this.responseMapping = new ResponseMappingGenerator(processingEnv);
    }

    public TypeSpec generate(TypeElement element) {
        var typeName = HttpClientUtils.clientName(element);
        var methods = this.methodParser.parseMethods(element);
        var builder = CommonUtils.extendsKeepAop(this.processingEnv.getElementUtils(), element, typeName)
            .addAnnotation(AnnotationUtils.generated(ClientClassGenerator.class));

        builder.addMethod(this.constructorGenerator.buildConstructor(builder, element, methods));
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
            var hasUriParameters = method.parameters().stream().anyMatch(p -> p instanceof Parameter.QueryParameter || p instanceof Parameter.PathParameter);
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

        var bodyParameter = methodData.parameters().stream().filter(p -> p instanceof Parameter.BodyParameter)
            .findFirst()
            .map(Parameter.BodyParameter.class::cast)
            .orElse(null);

        RequestUriGenerator.addUri(b, methodData);
        b.addCode("\n");
        RequestHeadersGenerator.addHeaders(b, methodData);
        if (bodyParameter == null) {
            b.addStatement("var _body = $T.empty()", httpBody);
        } else {
            var requestMapperName = method.getSimpleName() + "RequestMapper";
            b.addCode("\n");
            b.addStatement("final $T _body", httpBodyOutput);
            b.addCode("try {$>\n");
            var ref = MapperFields.reference(builder, methodData, requestMapperName);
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
        this.responseMapping.addResponse(b, builder, methodData);
        return b.build();
    }
}
