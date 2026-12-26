package io.koraframework.openapi.generator;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.koraframework.common.Either;
import io.koraframework.http.client.common.exception.HttpClientResponseException;
import io.koraframework.http.client.common.HttpClient;
import io.koraframework.http.client.common.declarative.DeclarativeHttpClientOperationData;
import io.koraframework.http.client.common.declarative.HttpClientOperationConfig;
import io.koraframework.http.client.common.interceptor.HttpClientInterceptor;
import io.koraframework.http.client.common.response.SimpleHttpClientResponse;
import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;
import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapperModule;
import io.koraframework.http.client.common.telemetry.HttpClientTelemetryFactory;
import io.koraframework.http.client.symbol.processor.HttpClientSymbolProcessorProvider;
import io.koraframework.http.common.HttpResponseEntity;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.body.StreamingHttpBodyInput;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.annotation.processor.common.JavaCompilation;
import io.koraframework.annotation.processor.common.TestUtils;
import io.koraframework.aop.annotation.processor.AopAnnotationProcessor;
import io.koraframework.http.client.annotation.processor.HttpClientAnnotationProcessor;
import io.koraframework.json.annotation.processor.JsonAnnotationProcessor;
import io.koraframework.json.ksp.JsonSymbolProcessorProvider;
import io.koraframework.kora.app.annotation.processor.KoraAppProcessor;
import io.koraframework.ksp.common.KotlinCompilation;
import io.koraframework.validation.annotation.processor.ValidAnnotationProcessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.tools.Diagnostic;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class HttpClientJavaOpenapiTest extends BaseJavaOpenapiTest {
    @ParameterizedTest
    @CsvSource({"java-client,BODY,SEALED,false", "java-client,BODY,SUCCESSFUL,false", "java-client,BODY,SEALED,true",
        "java-client,BODY,SUCCESSFUL,true", "java-client,BYTES,SEALED,false",
        "kotlin-client,BODY,SEALED,false", "kotlin-client,BODY,SUCCESSFUL,false", "kotlin-client,BODY,SEALED,true",
        "kotlin-client,BODY,SUCCESSFUL,true", "kotlin-client,BYTES,SEALED,false"})
    void rawResponseBodyHasExpectedOwnership(String mode, String rawBodyMode, String responseMode, boolean mixed) throws Exception {
        var name = "petstoreV3_streaming_response";
        var streaming = !mixed && rawBodyMode.equals("BODY");
        var successful = responseMode.equals("SUCCESSFUL");
        var spec = getClass().getResource("/example/" + name + ".yaml");
        if (mixed) {
            var mixedSpec = openapiSourcesDir.resolve("mixed.yaml");
            Files.writeString(mixedSpec, Files.readString(Path.of(spec.toURI())) + "        '204': {description: No content}\n");
            spec = mixedSpec.toUri().toURL();
        }
        var logger = (Logger) LoggerFactory.getLogger(KoraCodegen.class);
        var messages = new ListAppender<ILoggingEvent>();
        messages.start();
        logger.addAppender(messages);
        List<File> files;
        try {
            files = generate(name, mode, spec.toExternalForm(),
                new SwaggerParams.Options().setRawBodyMode(rawBodyMode).setClientResponseMode(responseMode));
        } finally {
            logger.detachAppender(messages);
            messages.stop();
        }
        if (mixed && rawBodyMode.equals("BODY")) {
            assertTrue(messages.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                && event.getFormattedMessage().contains("Operation 'download' uses BYTES")));
        }
        var classes = compileRawClient(mode, files);

        var apiPackage = "io.koraframework.openapi.generator." + name + "." + mode.replace('-', '_') + ".api.";
        var payload = "streamed download".getBytes(StandardCharsets.UTF_8);
        var responseClosed = new AtomicBoolean();
        var streamClosed = new AtomicBoolean();
        var status = new AtomicInteger(200);
        var stream = new InputStream() {
            private final ByteArrayInputStream delegate = new ByteArrayInputStream(payload);

            @Override
            public int read() throws IOException {
                if (streamClosed.get() || responseClosed.get()) {
                    throw new IOException("stream closed");
                }
                return delegate.read();
            }

            @Override
            public void close() {
                streamClosed.set(true);
            }
        };
        HttpClient client = request -> new SimpleHttpClientResponse(status.get(), HttpHeaders.of("x-filename", "test.bin", "close", "header-value"),
            status.get() == 200 ? new StreamingHttpBodyInput("application/octet-stream", payload.length, stream) : HttpBody.empty(),
            () -> responseClosed.set(true));
        var configType = classes.loadClass(apiPackage + "$DefaultApi_Config");
        var operationConfig = Proxy.newProxyInstance(classes, new Class<?>[]{HttpClientOperationConfig.class},
            (proxy, method, args) -> null);
        var config = Proxy.newProxyInstance(classes, new Class<?>[]{configType}, (proxy, method, args) -> switch (method.getName()) {
            case "url" -> "http://localhost";
            case "apply" -> new DeclarativeHttpClientOperationData(client, "http://localhost/download", null);
            case "download" -> operationConfig;
            default -> null;
        });
        var mappers = new HttpClientResponseMapperModule() {};
        var delegate = streaming ? mappers.httpClientResponseInputStreamMapper() : mappers.httpClientResponseByteArrayMapper();
        var mapperPrefix = apiPackage + "DefaultApiClientResponseMappers$";
        var mapper = classes.loadClass(mapperPrefix + "Download200ApiResponseMapper").getConstructors()[0].newInstance(delegate);
        var errorMapper = classes.loadClass(mapperPrefix + "Download400ApiResponseMapper").getConstructor().newInstance();
        var emptyMapper = mixed ? classes.loadClass(mapperPrefix + "Download204ApiResponseMapper").getConstructor().newInstance() : null;
        HttpClientTelemetryFactory telemetry = (nameArg, operation, telemetryConfig) -> null;
        HttpClientInterceptor interceptor = (chain, request) -> chain.process(request);
        var constructor = classes.loadClass(apiPackage + "$DefaultApi_ClientImpl").getConstructors()[0];
        var arguments = new ArrayList<Object>(List.of(client, config, telemetry));
        var statusMappers = new java.util.HashMap<>(Map.of("Download200ApiResponseMapper", mapper, "Download400ApiResponseMapper", errorMapper));
        if (emptyMapper != null) {
            statusMappers.put("Download204ApiResponseMapper", emptyMapper);
        }
        for (var parameter : constructor.getParameterTypes()) {
            switch (parameter.getSimpleName()) {
                case "Download200ApiResponseMapper" -> arguments.add(mapper);
                case "Download204ApiResponseMapper" -> arguments.add(emptyMapper);
                case "Download400ApiResponseMapper" -> arguments.add(errorMapper);
                case "DownloadSuccessfulResponseMapper", "DownloadStreamingResponseMapper" -> {
                    var aggregate = parameter.getConstructors()[0];
                    var delegates = java.util.Arrays.stream(aggregate.getParameterTypes())
                        .map(type -> statusMappers.get(type.getSimpleName())).toArray();
                    arguments.add(aggregate.newInstance(delegates));
                }
                case "HttpClientInterceptor" -> arguments.add(interceptor);
            }
        }
        var implementation = constructor.newInstance(arguments.toArray());

        var download = implementation.getClass().getMethod("download");
        var result = download.invoke(implementation);
        var response = streaming && !successful ? assertInstanceOf(Either.Left.class, result).value() : result;
        assertFalse(response instanceof AutoCloseable);
        assertEquals(streaming, response instanceof HttpResponseEntity<?>);
        var contentAccessor = mode.equals("java-client") ? "content" : "getContent";
        var content = response instanceof HttpResponseEntity<?> entity
            ? entity.body()
            : response.getClass().getMethod(contentAccessor).invoke(response);
        if (streaming) {
            try (var input = assertInstanceOf(InputStream.class, content)) {
                assertFalse(responseClosed.get());
                assertFalse(streamClosed.get());
                assertArrayEquals(payload, input.readAllBytes());
            }
        } else {
            assertArrayEquals(payload, assertInstanceOf(byte[].class, content));
        }
        assertTrue(responseClosed.get());
        assertTrue(streamClosed.get());
        if (response instanceof HttpResponseEntity<?> entity) {
            assertEquals(200, entity.code());
            assertEquals("test.bin", entity.headers().getFirst("x-filename"));
            assertEquals("header-value", entity.headers().getFirst("close"));
        } else {
            var headerAccessor = mode.equals("java-client") ? "xFilename" : "getXFilename";
            assertEquals("test.bin", response.getClass().getMethod(headerAccessor).invoke(response));
            var closeHeaderAccessor = mode.equals("java-client") ? "close" : "getClose";
            assertEquals("header-value", response.getClass().getMethod(closeHeaderAccessor).invoke(response));
        }

        status.set(400);
        responseClosed.set(false);
        if (successful) {
            var failure = assertThrows(InvocationTargetException.class, () -> download.invoke(implementation));
            assertEquals(400, assertInstanceOf(HttpClientResponseException.class, failure.getCause()).getCode());
        } else {
            var error = download.invoke(implementation);
            if (streaming) {
                error = assertInstanceOf(Either.Right.class, error).value();
            }
            assertEquals("Download400ApiResponse", error.getClass().getSimpleName());
        }
        assertTrue(responseClosed.get());
    }

    @ParameterizedTest
    @CsvSource({"java-client,BODY", "java-client,BYTES", "kotlin-client,BODY", "kotlin-client,BYTES"})
    void successfulModeCompilesWithHomogeneousAndMixedRawResponses(String mode, String rawBodyMode) throws Exception {
        var files = generate("petstoreV3_bare_object_successful_" + rawBodyMode.toLowerCase(Locale.ROOT), mode,
            getClass().getResource("/example/petstoreV3_bare_object.yaml").toExternalForm(),
            new SwaggerParams.Options().setRawBodyMode(rawBodyMode).setClientResponseMode("SUCCESSFUL"));
        compileRawClient(mode, files);
    }

    private ClassLoader compileRawClient(String mode, List<File> files) throws Exception {
        if (mode.equals("java-client")) {
            return new JavaCompilation()
                .withProcessor(new JsonAnnotationProcessor(), new HttpClientAnnotationProcessor())
                .withSources(files.stream().map(File::toPath).filter(path -> path.toString().endsWith(".java")).toList())
                .withTargetClassesDir(javaClasses)
                .withGeneratedSourcesDir(javaSourcesDir)
                .compile();
        }
        var compilation = new KotlinCompilation();
        for (var file : files) {
            if (file.getName().endsWith(".kt")) {
                var target = compilation.getBaseDir().resolve("sources").resolve(openapiSourcesDir.relativize(file.toPath()));
                Files.createDirectories(target.getParent());
                Files.copy(file.toPath(), target);
                compilation.withSrc(target);
            }
        }
        return compilation.withProcessors(List.of(new JsonSymbolProcessorProvider(), new HttpClientSymbolProcessorProvider())).compile();
    }

    @Test
    void mapResponseWithTypedValuesIsAJsonMap() throws Exception {
        var files = generate(
            "petstoreV3_map_response_java_client",
            "java-client",
            getClass().getResource("/example/petstoreV3_map_response.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var mappers = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("DefaultApiClientResponseMappers.java"))
            .findFirst()
            .orElseThrow());
        var responses = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("DefaultApiResponses.java"))
            .findFirst()
            .orElseThrow());

        // a map with typed additionalProperties is a JSON map, not a raw body
        assertTrue(responses.contains("record GetInventoryApiResponse(Map<String, Integer> content)"), responses);
        assertTrue(mappers.contains("@Json HttpClientResponseMapper<Map<String, Integer>> delegate"), mappers);
    }

    @Test
    void authorizationHeaderCarriesItsScheme() throws Exception {
        var files = generate(
            "petstoreV3_security_all_scheme",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_all.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("b.header(\"authorization\", \"Bearer \" + bearerAuth);"), content);
        assertTrue(content.contains("b.header(\"authorization\", \"Basic \" + basicAuth);"), content);
        assertTrue(content.contains("b.header(\"authorization\", \"Bearer \" + oAuth);"), content);
        assertTrue(content.contains("b.header(\"X-API-KEY\", apiKeyAuth);"), content);
    }

    @Test
    void objectQueryParameterFailsWithClearError() {
        var e = assertThrows(Exception.class, () -> generate(
            "petstoreV3_deep_object_query",
            "java-client",
            getClass().getResource("/example/petstoreV3_deep_object_query.yaml").toExternalForm(),
            new SwaggerParams.Options()
        ));
        var message = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            message.append(t.getMessage()).append('\n');
        }

        assertTrue(message.toString().contains("listPeople"), message.toString());
        assertTrue(message.toString().contains("relationship"), message.toString());
        assertTrue(message.toString().contains("not supported"), message.toString());
    }

    @Test
    void enumNamesCollidingBySignSpellOutPlus() throws Exception {
        var files = generate(
            "petstoreV3_enum_sign_collision_names",
            "java-client",
            getClass().getResource("/example/petstoreV3_enum_sign_collision.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("Tz.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("String ETC_GMT_PLUS_1 = \"Etc/GMT+1\";"), content);
        assertTrue(content.contains("String ETC_GMT_1 = \"Etc/GMT-1\";"), content);
        assertTrue(content.contains("String ETC_GMT_PLUS_12 = \"Etc/GMT+12\";"), content);
        assertTrue(content.contains("String ETC_GMT_12 = \"Etc/GMT-12\";"), content);
    }

    @Test
    void onlyFinalOrIncompatibleObjectMethodNamesArePrefixed() throws Exception {
        var files = generate(
            "petstoreV3_operation_notify_names",
            "java-client",
            getClass().getResource("/example/petstoreV3_operation_notify.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("IssuesApi.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains(" callNotify("), content);
        assertTrue(content.contains(" clone("), content);
        assertTrue(content.contains(" finalize("), content);
    }

    @ParameterizedTest
    @ValueSource(strings = {"java-client", "kotlin-client"})
    void clientConfigOperationNamesAreRenamedWithoutCollisions(String mode) throws Exception {
        var spec = "petstoreV3_client_config_operation_names";
        var files = generate(spec, mode, getClass().getResource("/example/" + spec + ".yaml").toExternalForm(), new SwaggerParams.Options());
        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().matches("IssuesApi\\.(java|kt)"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains(" callUrl("), content);
        assertTrue(content.contains(" callUrl2("), content);
        assertTrue(content.contains(" callTelemetry("), content);
        assertTrue(content.contains(" callRequestTimeout("), content);
    }

    @Test
    void urlEncodedObjectWithNestedObjectFailsWithClearError() {
        var e = assertThrows(Exception.class, () -> generate(
            "petstoreV3_form_object_unsupported",
            "java-client",
            getClass().getResource("/example/petstoreV3_form_object_unsupported.yaml").toExternalForm(),
            new SwaggerParams.Options()
        ));
        var message = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            message.append(t.getMessage()).append('\n');
        }

        assertTrue(message.toString().contains("Unsupported OpenAPI form field `profile` in operation `submitProfile`"), message.toString());
        assertTrue(message.toString().contains("property `contact` is not a scalar or an array of scalars"), message.toString());
        assertTrue(message.toString().contains("contentType: application/json"), message.toString());
    }

    @Test
    void urlEncodedObjectIsJsonFieldWhenOptionIsEnabled() throws Exception {
        var files = generate(
            "petstoreV3_form_object_as_json",
            "java-client",
            getClass().getResource("/example/petstoreV3_form_object_unsupported.yaml").toExternalForm(),
            new SwaggerParams.Options().setUrlEncodedFormObjectsAsJson(true)
        );

        var mappers = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("DefaultApiClientRequestMappers.java"))
            .findFirst()
            .orElseThrow()).replaceAll("\\s+", " ");
        // the option sends an object as a JSON value of a single field, whatever its properties are
        assertTrue(mappers.contains("@Json HttpClientParameterWriter<Profile> profileConverter"), mappers);
        assertTrue(mappers.contains("b.add(\"profile\", profileConverter.convert(value.profile()));"), mappers);
    }

    @Test
    void objectQueryParameterErrorNamesGeneratedOperationId() {
        var e = assertThrows(Exception.class, () -> generate(
            "petstoreV3_deep_object_query_no_operation_id",
            "java-client",
            getClass().getResource("/example/petstoreV3_deep_object_query_no_operation_id.yaml").toExternalForm(),
            new SwaggerParams.Options()
        ));
        var message = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            message.append(t.getMessage()).append('\n');
        }

        assertTrue(message.toString().contains("in operation `peopleGet`"), message.toString());
    }

    @Test
    void modelEnumsAreTyped() throws Exception {
        var files = generate(
            "petstoreV3_model_enums_defaults_types",
            "java-client",
            getClass().getResource("/example/petstoreV3_model_enums_defaults.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        java.util.function.Function<String, String> read = name -> {
            try {
                return Files.readString(files.stream().map(java.io.File::toPath).filter(p -> p.getFileName().toString().equals(name)).findFirst().orElseThrow());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        var accountStatus = read.apply("AccountStatus.java");
        assertTrue(accountStatus.contains("public enum AccountStatus "), accountStatus);

        var holder = read.apply("Holder.java");
        assertTrue(holder.contains("@Nullable List<List<Holder.SignersEnum>> signers"), holder);
    }

    @Test
    void oneOfSubtypeKeepsInlineEnumDiscriminatorWhenParentDoesNotDeclareIt() throws Exception {
        var files = generate(
            "petstoreV3_discriminator_inline_enum_one_of",
            "java-client",
            getClass().getResource("/example/petstoreV3_discriminator.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("InlineEnumOneOfCat.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("InlineEnumOneOfCat.PetTypeEnum petType"), content);
        assertTrue(content.contains("enum PetTypeEnum"), content);
        assertTrue(files.stream().anyMatch(f -> f.getName().startsWith("InlineEnumOneOfCat__NestedEnumMapperModule")), files::toString);
    }

    @Test
    void sealedSubtypesShareInlineEnumsOfParent() throws Exception {
        var name = "petstoreV3_discriminator_inline_enum_shared";
        var files = generate(
            name,
            "java-client",
            getClass().getResource("/example/petstoreV3_discriminator_inline_enum.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var sources = new ArrayList<Path>();
        for (var file : files) {
            if (file.getName().endsWith(".java")) {
                sources.add(file.toPath().toAbsolutePath());
            }
        }
        assertTrue(files.stream().anyMatch(f -> f.getName().equals("Shape__NestedEnumMapperModule.java")), files::toString);
        assertTrue(files.stream().anyMatch(f -> f.getName().equals("Animal__NestedEnumMapperModule.java")), files::toString);
        assertTrue(files.stream().noneMatch(f -> f.getName().startsWith("ShapeCircle__") || f.getName().startsWith("ShapeSquare__")
            || f.getName().startsWith("EventCreated__") || f.getName().startsWith("AnimalCat__")), files::toString);

        var mappers = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("DefaultApiClientRequestMappers.java"))
            .findFirst()
            .orElseThrow());
        // a form object property converter is over the enum of the parent, the subtype has none
        assertTrue(mappers.contains("HttpClientParameterWriter<Animal.SpeciesEnum> catSpeciesConverter"), mappers);

        var packageName = "io.koraframework.openapi.generator." + name + ".java_client";
        var app = javaSourcesDir.resolve("app").resolve("TestApp.java");
        Files.createDirectories(app.getParent());
        Files.writeString(app, """
            package %s.api;

            import %s.model.*;
            import io.koraframework.json.common.JsonReader;
            import io.koraframework.json.common.JsonWriter;

            @io.koraframework.common.annotation.KoraApp
            public interface TestApp extends io.koraframework.json.common.JsonModule {
                @io.koraframework.common.annotation.Root
                default String root(
                    JsonReader<Shape> shapeReader, JsonWriter<Shape> shapeWriter,
                    JsonReader<Event> eventReader, JsonWriter<Event> eventWriter,
                    JsonReader<Animal> animalReader, JsonWriter<Animal> animalWriter,
                    DefaultApiClientRequestMappers.PostAnimalFormFormParamRequestMapper formMapper) {
                    return "";
                }
            }
            """.formatted(packageName, packageName));
        sources.add(app);

        var cl = new JavaCompilation()
            .withProcessor(new JsonAnnotationProcessor(), new HttpClientAnnotationProcessor(), new KoraAppProcessor())
            .withSources(sources)
            .withTargetClassesDir(javaClasses)
            .withGeneratedSourcesDir(javaSourcesDir.resolve("generated"))
            .compile();

        var model = packageName + ".model.";
        var kind = cl.loadClass(model + "Shape$KindEnum");
        var unit = cl.loadClass(model + "Shape$UnitEnum");
        // the shared enum has the values of the parent, the values a subtype adds and the mapping names the parent misses
        assertEquals("[CIRCLE, SQUARE, ROUND, TRIANGLE]", java.util.Arrays.toString(kind.getEnumConstants()).toUpperCase(Locale.ROOT));
        assertEquals("[MM, CM, INCH]", java.util.Arrays.toString(unit.getEnumConstants()).toUpperCase(Locale.ROOT));

        var circle = cl.loadClass(model + "ShapeCircle");
        assertEquals(0, circle.getDeclaredClasses().length);
        assertEquals(kind, circle.getMethod("kind").getReturnType());
        assertEquals(unit, circle.getMethod("unit").getReturnType());
        assertEquals(String.class, cl.loadClass(model + "EventCreated").getMethod("type").getReturnType());
        var species = cl.loadClass(model + "Animal$SpeciesEnum");
        assertEquals(species, cl.loadClass(model + "AnimalCat").getMethod("species").getReturnType());
        assertEquals(species, cl.loadClass(model + "AnimalDog").getMethod("species").getReturnType());

        // a subtype accepts only its own discriminator values
        var circleConstructor = circle.getConstructor(kind, unit, Integer.class);
        var mm = unit.getEnumConstants()[0];
        assertDoesNotThrow(() -> circleConstructor.newInstance(kind.getEnumConstants()[0], mm, 1));
        var e = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> circleConstructor.newInstance(kind.getEnumConstants()[1], mm, 1));
        assertInstanceOf(IllegalArgumentException.class, e.getCause());
        assertEquals("Discriminator field 'kind' of ShapeCircle must be 'circle' or 'round', but was 'square'", e.getCause().getMessage());
        // the mapping takes precedence over the enum a subtype declares for the discriminator
        assertDoesNotThrow(() -> circleConstructor.newInstance(kind.getEnumConstants()[2], mm, 1));
        var triangleConstructor = cl.loadClass(model + "ShapeTriangle").getConstructor(kind, unit, Integer.class);
        assertDoesNotThrow(() -> triangleConstructor.newInstance(kind.getEnumConstants()[3], mm, 1));

        // an enum shared with the parent has the values of every subtype, a subtype accepts only the ones it declares
        var inch = unit.getEnumConstants()[2];
        e = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> circleConstructor.newInstance(kind.getEnumConstants()[0], inch, 1));
        assertEquals("Field 'unit' of ShapeCircle must be 'mm' or 'cm', but was 'inch'", e.getCause().getMessage());
        var squareConstructor = cl.loadClass(model + "ShapeSquare").getConstructor(kind, unit, Integer.class);
        assertDoesNotThrow(() -> squareConstructor.newInstance(kind.getEnumConstants()[1], inch, 1));

        // a string discriminator and a discriminator of an enum schema are checked too
        var eventDeletedConstructor = cl.loadClass(model + "EventDeleted").getConstructor(String.class, String.class);
        assertDoesNotThrow(() -> eventDeletedConstructor.newInstance("deleted", "1"));
        e = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> eventDeletedConstructor.newInstance("created", "1"));
        assertEquals("Discriminator field 'type' of EventDeleted must be 'deleted', but was 'created'", e.getCause().getMessage());
        e = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> eventDeletedConstructor.newInstance(null, "1"));
        assertEquals("Discriminator field 'type' of EventDeleted must be 'deleted', but was 'null'", e.getCause().getMessage());
        var vehicleType = cl.loadClass(model + "VehicleType");
        var carConstructor = cl.loadClass(model + "VehicleCar").getConstructor(vehicleType, String.class, Integer.class);
        assertDoesNotThrow(() -> carConstructor.newInstance(vehicleType.getEnumConstants()[0], "n", 4));
        e = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> carConstructor.newInstance(vehicleType.getEnumConstants()[1], "n", 4));
        assertDoesNotThrow(() -> carConstructor.newInstance(vehicleType.getEnumConstants()[2], "n", 4));
        assertEquals("Discriminator field 'type' of VehicleCar must be 'automobile' or 'car', but was 'bike'", e.getCause().getMessage());

        // a property the parent does not allow to be null is not nullable in a subtype that declares it nullable
        var vehicleBike = Files.readString(files.stream().map(java.io.File::toPath).filter(p -> p.getFileName().toString().equals("VehicleBike.java")).findFirst().orElseThrow());
        assertTrue(vehicleBike.replaceAll("\\s+", " ").contains("record VehicleBike(VehicleType type, String name, @Nullable Integer gears)"), vehicleBike);

        // the discriminator is always there, though the schema does not require it
        var eventDeleted = Files.readString(files.stream().map(java.io.File::toPath).filter(p -> p.getFileName().toString().equals("EventDeleted.java")).findFirst().orElseThrow());
        assertTrue(eventDeleted.replaceAll("\\s+", " ").contains("record EventDeleted(String type, @Nullable String id)"), eventDeleted);
    }

    @Test
    void requiredNullableFieldAcceptsNullLiteralInCanonicalConstructor() throws Exception {
        var name = "petstoreV3_required_nullable";
        var files = generate(
            name,
            "java-client",
            getClass().getResource("/example/petstoreV3_required_nullable.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var sources = new ArrayList<Path>();
        for (var file : files) {
            if (file.getName().endsWith(".java")) {
                sources.add(file.toPath().toAbsolutePath());
            }
        }
        var modelPackage = "io.koraframework.openapi.generator." + name + ".java_client.model";
        var caller = javaSourcesDir.resolve("caller").resolve("Caller.java");
        Files.createDirectories(caller.getParent());
        Files.writeString(caller, """
            package caller;

            public final class Caller {
                public static %s.Holder holder() {
                    return new %s.Holder("n", null, "e");
                }
            }
            """.formatted(modelPackage, modelPackage));
        sources.add(caller);

        assertDoesNotThrow(() -> new JavaCompilation()
            .withProcessor(new JsonAnnotationProcessor())
            .withSources(sources)
            .withTargetClassesDir(javaClasses)
            .withGeneratedSourcesDir(javaSourcesDir.resolve("generated"))
            .compile());
    }

    @Test
    void subtypePropertyOfAnotherTypeThanParentFailsWithClearError() {
        var e = assertThrows(Exception.class, () -> generate(
            "petstoreV3_discriminator_property_mismatch",
            "java-client",
            getClass().getResource("/example/petstoreV3_discriminator_property_mismatch.yaml").toExternalForm(),
            new SwaggerParams.Options()
        ));
        var message = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            message.append(t.getMessage()).append('\n');
        }

        assertTrue(message.toString().contains("Invalid OpenAPI schema `NodeLeaf`: property `weight` differs from the same property of its discriminator parent `Node`"), message.toString());
        assertTrue(message.toString().contains("Parent `Node` declares: java.lang.Integer"), message.toString());
        assertTrue(message.toString().contains("Subtype `NodeLeaf` declares: java.lang.String"), message.toString());
    }

    @Test
    void allOfMemberWithOnlyRequiredMakesInheritedPropertiesRequired() throws Exception {
        var files = generate(
            "petstoreV3_allof_required_members",
            "java-client",
            getClass().getResource("/example/petstoreV3_allof_required.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        java.util.function.Function<String, String> read = name -> {
            try {
                return Files.readString(files.stream().map(java.io.File::toPath).filter(p -> p.getFileName().toString().equals(name)).findFirst().orElseThrow()).replaceAll("\\s+", " ");
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        // a member without a type that only lists `required` is not dropped with its list
        assertTrue(read.apply("RequiredOnly.java").contains("record RequiredOnly(String id, String name, @Nullable String note)"), read.apply("RequiredOnly.java"));
        assertTrue(read.apply("RequiredTyped.java").contains("record RequiredTyped(String id, String name, @Nullable String note)"), read.apply("RequiredTyped.java"));
        assertTrue(read.apply("RequiredTopLevel.java").contains("record RequiredTopLevel(String id, String name, @Nullable String note)"), read.apply("RequiredTopLevel.java"));
        assertTrue(read.apply("RequiredWithProps.java").contains("record RequiredWithProps(String id, String name, @Nullable String note, String extra)"), read.apply("RequiredWithProps.java"));
        var withOwn = read.apply("RequiredOnlyWithOwnProperties.java");
        assertTrue(withOwn.contains("String id") && withOwn.contains(" String name") && !withOwn.contains("@Nullable String name"), withOwn);
    }

    @Test
    void anyOfWithDiscriminatorWithoutMappingMapsMembersBySchemaName() throws Exception {
        var files = generate(
            "petstoreV3_anyof_discriminator_implicit",
            "java-client",
            getClass().getResource("/example/petstoreV3_anyof_discriminator.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        java.util.function.Function<String, String> read = name -> {
            try {
                return Files.readString(files.stream().map(java.io.File::toPath).filter(p -> p.getFileName().toString().equals(name)).findFirst().orElseThrow());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        var parent = read.apply("ImplicitAnyRecord.java");
        assertTrue(parent.contains("sealed interface ImplicitAnyRecord permits"), parent);
        assertTrue(parent.contains("ImplicitRecordA") && parent.contains("ImplicitRecordMx"), parent);
        var subtype = read.apply("ImplicitRecordA.java");
        assertTrue(subtype.contains("@JsonDiscriminatorValue({\"ImplicitRecordA\"})"), subtype);
        assertTrue(subtype.contains("implements ImplicitAnyRecord"), subtype);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void anyOfWithoutDiscriminatorIsReadAndWrittenByJsonValueKind() throws Exception {
        var name = "petstoreV3_anyof_plain_runtime";
        var files = generate(
            name,
            "java-client",
            getClass().getResource("/example/petstoreV3_anyof_plain.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        java.util.function.Function<String, String> source = fileName -> {
            try {
                return Files.readString(files.stream().map(java.io.File::toPath).filter(p -> p.getFileName().toString().equals(fileName)).findFirst().orElseThrow()).replaceAll("\\s+", " ");
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };
        // object schemas only: a single class, a property is required when every member requires it, a property with a type per member is a sealed interface
        assertTrue(source.apply("PetOrRecord.java").contains("record PetOrRecord(@Nullable String name, @Nullable Integer id)"), source.apply("PetOrRecord.java"));
        var catOrDog = source.apply("CatOrDog.java");
        assertTrue(catOrDog.contains("record CatOrDog(@Nullable String name, CatOrDog.CodeValue code, String kind, @Nullable Boolean bark)"), catOrDog);
        assertTrue(catOrDog.contains("sealed interface CodeValue permits CodeValue.IntegerValue, CodeValue.StringValue"), catOrDog);
        // a member that is not an object schema: a sealed interface
        assertTrue(source.apply("PetOrName.java").contains("sealed interface PetOrName permits Pet, PetOrName.StringValue"), source.apply("PetOrName.java"));
        assertTrue(source.apply("Pet.java").contains("implements PetOrName"), source.apply("Pet.java"));
        // both members are read from a JSON string: only a writer is generated
        var textOrId = source.apply("TextOrId.java");
        assertTrue(textOrId.contains("a {@code JsonReader<TextOrId>} is not generated and has to be provided by an application"), textOrId);
        assertTrue(textOrId.contains("class TextOrIdJsonWriter") && !textOrId.contains("class TextOrIdJsonReader"), textOrId);

        var sources = new ArrayList<Path>();
        for (var file : files) {
            if (file.getName().endsWith(".java")) {
                sources.add(file.toPath().toAbsolutePath());
            }
        }
        var packageName = "io.koraframework.openapi.generator." + name + ".java_client";
        var app = javaSourcesDir.resolve("app").resolve("TestApp.java");
        Files.createDirectories(app.getParent());
        Files.writeString(app, """
            package %s.api;

            import %s.model.*;
            import io.koraframework.json.common.JsonReader;
            import io.koraframework.json.common.JsonWriter;

            @io.koraframework.common.annotation.KoraApp
            public interface TestApp extends io.koraframework.json.common.JsonModule {
                @io.koraframework.common.annotation.Root
                default String root(
                    JsonReader<GetValue200Response> valueReader, JsonWriter<GetValue200Response> valueWriter,
                    JsonReader<CatOrDog> catOrDogReader, JsonWriter<CatOrDog> catOrDogWriter,
                    JsonReader<PetOrName> petOrNameReader, JsonWriter<PetOrName> petOrNameWriter,
                    JsonReader<IntegerOrNumber> integerOrNumberReader, JsonReader<NumberOrFlag> numberOrFlagReader,
                    JsonReader<PetOrRecord> petOrRecordReader,
                    JsonWriter<TextOrId> textOrIdWriter, JsonWriter<Holder> holderWriter) {
                    return "";
                }
            }
            """.formatted(packageName, packageName));
        sources.add(app);
        var cl = new JavaCompilation()
            .withProcessor(new JsonAnnotationProcessor(), new HttpClientAnnotationProcessor(), new KoraAppProcessor())
            .withSources(sources)
            .withTargetClassesDir(javaClasses)
            .withGeneratedSourcesDir(javaSourcesDir.resolve("generated"))
            .compile();

        io.koraframework.json.common.JsonReader<String> strings = tools.jackson.core.JsonParser::getString;
        io.koraframework.json.common.JsonReader<Integer> ints = tools.jackson.core.JsonParser::getIntValue;
        io.koraframework.json.common.JsonReader<Long> longs = tools.jackson.core.JsonParser::getLongValue;
        io.koraframework.json.common.JsonReader<Double> doubles = tools.jackson.core.JsonParser::getDoubleValue;
        io.koraframework.json.common.JsonReader<Boolean> booleans = tools.jackson.core.JsonParser::getBooleanValue;
        io.koraframework.json.common.JsonReader<java.util.List<String>> lists = parser -> {
            parser.skipChildren();
            return java.util.List.of("skipped");
        };
        java.util.function.BiFunction<io.koraframework.json.common.JsonReader, String, String> read = (reader, json) -> String.valueOf(reader.read(json.getBytes(StandardCharsets.UTF_8)));
        var model = packageName + ".model.";

        var valueReader = (io.koraframework.json.common.JsonReader) cl.loadClass(model + "GetValue200Response$GetValue200ResponseJsonReader").getConstructors()[0].newInstance(strings, ints);
        assertEquals("StringValue[value=abc]", read.apply(valueReader, "\"abc\""));
        assertEquals("IntegerValue[value=5]", read.apply(valueReader, "5"));
        assertEquals("null", read.apply(valueReader, "null"));
        assertThrows(tools.jackson.core.exc.StreamReadException.class, () -> read.apply(valueReader, "true"));

        var codeReader = (io.koraframework.json.common.JsonReader) cl.loadClass(model + "CatOrDog$CodeValue$CodeValueJsonReader").getConstructors()[0].newInstance(ints, strings);
        assertEquals("IntegerValue[value=1]", read.apply(codeReader, "1"));
        assertEquals("StringValue[value=x]", read.apply(codeReader, "\"x\""));

        // an integer and a number are told apart by the token
        var integerOrNumberReader = (io.koraframework.json.common.JsonReader) cl.loadClass(model + "IntegerOrNumber$IntegerOrNumberJsonReader").getConstructors()[0].newInstance(longs, doubles);
        assertEquals("LongValue[value=1]", read.apply(integerOrNumberReader, "1"));
        assertEquals("DoubleValue[value=1.5]", read.apply(integerOrNumberReader, "1.5"));

        // a number alone is read from an integer too
        var numberOrFlagReader = (io.koraframework.json.common.JsonReader) cl.loadClass(model + "NumberOrFlag$NumberOrFlagJsonReader").getConstructors()[0].newInstance(doubles, booleans, lists);
        assertEquals("DoubleValue[value=1.0]", read.apply(numberOrFlagReader, "1"));
        assertEquals("DoubleValue[value=1.5]", read.apply(numberOrFlagReader, "1.5"));
        assertEquals("BooleanValue[value=true]", read.apply(numberOrFlagReader, "true"));
        assertEquals("ListStringValue[value=[skipped]]", read.apply(numberOrFlagReader, "[\"a\"]"));

        // an object schema implements the interface itself and is read by its own reader
        var petReader = cl.loadClass(model + "$Pet_JsonReader").getConstructors()[0].newInstance();
        var petOrNameReader = (io.koraframework.json.common.JsonReader) cl.loadClass(model + "PetOrName$PetOrNameJsonReader").getConstructors()[0].newInstance(petReader, strings);
        assertEquals("Pet[name=n]", read.apply(petOrNameReader, "{\"name\":\"n\"}"));
        assertEquals("StringValue[value=x]", read.apply(petOrNameReader, "\"x\""));

        // a wrapped value is written as is, without an object around it
        io.koraframework.json.common.JsonWriter<String> stringWriter = (gen, value) -> gen.writeString(value);
        io.koraframework.json.common.JsonWriter<Integer> intWriter = (gen, value) -> gen.writeNumber(value);
        var valueWriter = (io.koraframework.json.common.JsonWriter) cl.loadClass(model + "GetValue200Response$GetValue200ResponseJsonWriter").getConstructors()[0].newInstance(stringWriter, intWriter);
        var stringValue = cl.loadClass(model + "GetValue200Response$StringValue").getConstructors()[0].newInstance("abc");
        assertEquals("\"abc\"", valueWriter.toString(stringValue));

        assertThrows(ClassNotFoundException.class, () -> cl.loadClass(model + "TextOrId$TextOrIdJsonReader"));
    }

    @ParameterizedTest
    @MethodSource("generateClientParams")
    void test(SwaggerParams params) throws Exception {
        process(
            params.name(),
            "java-client",
            params.spec(),
            params.options()
        );
    }

    @Test
    void jsonSuffixMediaTypesUseJsonMappers() throws Exception {
        var files = generate(
            "petstoreV3_json_media_types",
            "java-client",
            getClass().getResource("/example/petstoreV3_json_media_types.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        // application/problem+json response
        var responseMappers = readFile(files, "PetsApiClientResponseMappers.java");
        assertTrue(responseMappers.contains("GetPet404ApiResponseMapper(@Json HttpClientResponseMapper<Problem> delegate)"), responseMappers);
        // application/merge-patch+json request body
        var api = readFile(files, "PetsApi.java");
        assertTrue(api.contains("patchPet(@Path(\"petId\") String petId, @Json Pet pet)"), api);
    }

    @Test
    void propertyNamesAreValidAndUniqueRecordComponents() throws Exception {
        var files = generate(
            "petstoreV3_property_names",
            "java-client",
            getClass().getResource("/example/petstoreV3_property_names.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var model = readFile(files, "Pet.java");
        assertTrue(model.contains("@JsonField(\"true\") @Nullable Boolean _true"), model);
        assertTrue(model.contains("@JsonField(\"notify\") @Nullable Boolean _notify"), model);
        assertTrue(model.contains("@JsonField(\"wait\") @Nullable Integer _wait"), model);
        assertTrue(model.contains("@JsonField(\"hashCode\") @Nullable Integer _hashCode"), model);
        assertTrue(model.contains("@JsonField(\"toString\") @Nullable String _toString"), model);
        assertTrue(model.contains("@JsonField(\"created_at\") @Nullable String createdAt,"), model);
        assertTrue(model.contains("@JsonField(\"createdAt\") @Nullable String createdAt2"), model);
    }

    @Test
    void tagsAndOperationIdsAreSanitized() throws Exception {
        var files = generate(
            "petstoreV3_operation_names",
            "java-client",
            getClass().getResource("/example/petstoreV3_operation_names.yaml").toExternalForm(),
            new SwaggerParams.Options()
                .setClientConfig(null)
                .setClientConfigPrefix("httpClient")
                .setTags("""
                    {
                      "pets": {"httpClientTag": "java.lang.Integer"},
                      "Pet Store": {"httpClientTag": "java.lang.Long"}
                    }
                    """)
        );

        // tags `pets` and `Pets` are one api
        var pets = readFile(files, "PetsApi.java");
        assertTrue(pets.contains("listPets()"), pets);
        assertTrue(pets.contains("getPet(@Path(\"petId\") String petId)"), pets);
        // options keyed by the tag name still apply to the sanitized tag
        assertTrue(pets.contains("httpClientTag = java.lang.Integer.class"), pets);

        var petStore = readFile(files, "PetStoreApi.java");
        assertTrue(petStore.contains("interface PetStoreApi"), petStore);
        assertTrue(petStore.contains("value = \"httpClient.petStoreApi\""), petStore);
        assertTrue(petStore.contains("httpClientTag = java.lang.Long.class"), petStore);

        // a run of capitals is one word of the api name and of its client config path
        var stores = readFile(files, "StoreApi.java");
        assertTrue(stores.contains("interface StoreApi"), stores);
        assertTrue(stores.contains("@HttpClient(\"httpClient.storeApi\")"), stores);
        var keys = readFile(files, "ApiKeysApi.java");
        assertTrue(keys.contains("interface ApiKeysApi"), keys);
        assertTrue(keys.contains("@HttpClient(\"httpClient.apiKeysApi\")"), keys);

        var thirdParty = readFile(files, "Class3rdPartyApi.java");
        assertTrue(thirdParty.contains("interface Class3rdPartyApi"), thirdParty);

        // cyrillic operationId is transliterated
        var owners = readFile(files, "OwnersApi.java");
        assertTrue(owners.contains("poluchitVladeltsa()"), owners);
    }

    @Test
    void optionalArgumentsDefaultsAreTypedLiterals() throws Exception {
        var files = generate(
            "petstoreV3_defaults",
            "java-client",
            getClass().getResource("/example/petstoreV3_defaults.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var optArgs = readFile(files, "PetsApiListPetsOptArgs.java");
        assertTrue(optArgs.contains(
            "new PetsApiListPetsOptArgs(0.5f, 1d, 1.5d, java.util.UUID.fromString(\"00000000-0000-0000-0000-000000000001\"), Status.ACTIVE, Priority.NUMBER_2, Score.NUMBER_1_5)"
        ), optArgs);
    }

    @Test
    void requestMappersAreNotGeneratedWhenEmpty() throws Exception {
        var files = generate(
            "petstoreV3_discriminator_no_request_mappers",
            "java-client",
            getClass().getResource("/example/petstoreV3_discriminator.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        assertTrue(files.stream().noneMatch(file -> file.getName().endsWith("ClientRequestMappers.java")));
    }

    @Test
    void multipartFormWritesArraysAsRepeatedParts() throws Exception {
        var files = generate(
            "petstoreV3_form_multipart_client_types",
            "java-client",
            getClass().getResource("/example/petstoreV3_form.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("DefaultApiClientRequestMappers.java"))
            .findFirst()
            .orElseThrow());

        // a string array is written as one part per element, using the raw element, no converter
        var stringArray = nestedClass(content, "FormMultipartFormDataWithStringArrayPatchFormParamRequestMapper");
        assertFalse(stringArray.contains("tagsConverter"));
        assertTrue(stringArray.contains("for (var item : value.tags())"));
        assertTrue(stringArray.contains("l.add(FormMultipart.data(\"tags\", item))"));

        // an int array is written one part per element through an element-typed writer
        var intArray = nestedClass(content, "FormMultipartFormDataWithIntArrayPatchFormParamRequestMapper");
        assertTrue(intArray.contains("HttpClientParameterWriter<Integer> countsConverter"));
        assertTrue(intArray.contains("for (var item : value.counts())"));
        assertTrue(intArray.contains("l.add(FormMultipart.data(\"counts\", countsConverter.convert(item)))"));

        // an enum array likewise writes one part per element
        var enumArray = nestedClass(content, "FormMultipartFormDataWithEnumArrayPatchFormParamRequestMapper");
        assertTrue(enumArray.contains("HttpClientParameterWriter<CurrencyType> typesConverter"));
        assertTrue(enumArray.contains("for (var item : value.types())"));
        assertTrue(enumArray.contains("l.add(FormMultipart.data(\"types\", typesConverter.convert(item)))"));

        // the whole-list single-part form must be gone
        assertFalse(content.contains("countsConverter.convert(value.counts())"));
    }

    private static String nestedClass(String content, String name) {
        var start = content.indexOf("class " + name);
        assertTrue(start > 0, () -> name + " was not generated");
        var end = content.indexOf("class ", start + 1);
        return end < 0 ? content.substring(start) : content.substring(start, end);
    }

    @Test
    void clientConfigIsUsedAsSingleConfigPath() throws Exception {
        var files = generate(
            "petstoreV3_single_config",
            "java-client",
            getClass().getResource("/example/petstoreV3.yaml").toExternalForm(),
            new SwaggerParams.Options().setClientConfig("httpClient.petstoreV3")
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().endsWith("Api.java"))
            .filter(path -> {
                try {
                    return Files.readString(path).contains("@HttpClient");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            })
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("value = \"httpClient.petstoreV3\""));
        assertFalse(content.contains("httpClient.petstoreV3."));
    }

    /**
     * The generated client interface is meant to be injected into application code, which almost
     * always lives in another package, so it has to be public. Without an explicit modifier
     * JavaPoet emits a package-private interface and any usage fails with
     * "PetApi is not public in ...; cannot be accessed from outside package".
     */
    @Test
    void clientApiInterfaceIsPublic() throws Exception {
        var files = generate(
            "petstoreV3_public_api",
            "java-client",
            getClass().getResource("/example/petstoreV3.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().endsWith("Api.java"))
            .filter(path -> {
                try {
                    return Files.readString(path).contains("@HttpClient");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            })
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("public interface "), content);
    }

    @Test
    void clientConfigPrefixAppendsLowerCamelClientName() throws Exception {
        var files = generate(
            "petstoreV3_prefix_config",
            "java-client",
            getClass().getResource("/example/petstoreV3.yaml").toExternalForm(),
            new SwaggerParams.Options()
                .setClientConfig(null)
                .setClientConfigPrefix("httpClient")
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().endsWith("Api.java"))
            .filter(path -> {
                try {
                    return Files.readString(path).contains("@HttpClient");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            })
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("value = \"httpClient.petsApi\""));
    }

    @Test
    void securityConfigUsesDedicatedNamesComponentAndPrefix() throws Exception {
        var files = generate(
            "petstoreV3_security_config_contract",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_all.yaml").toExternalForm(),
            new SwaggerParams.Options()
                .setClientConfigPrefix("clients")
                .setSecurityConfigPrefix("security")
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("default SecurityConfig securityConfig("));
        assertTrue(content.indexOf("@DefaultComponent") < content.indexOf("default SecurityConfig securityConfig("));
        assertTrue(content.contains("record SecurityConfig("));
        assertTrue(content.contains("@Generated(\"io.koraframework.openapi.generator.javagen.ClientSecuritySchemaGenerator\")\n  record SecurityConfig("));
        assertTrue(content.contains("SecurityBasicAuthConfig(@Nullable String username,"));
        assertTrue(content.contains("@Nullable String password)"));
        assertTrue(content.contains("record SecurityConfig(@Nullable String apiKeyAuth,"));
        assertTrue(content.contains("@Nullable SecurityBasicAuthConfig basicAuth"));
        assertTrue(content.contains("@Nullable String cookieAuth)"));
        assertTrue(content.contains("mapper.map(config.get(\"security.apiKeyAuth\"))"));
        assertFalse(content.contains("mapper.mapOrThrow"));
        assertTrue(content.contains("config.get(\"security.apiKeyAuth\")"));
        assertTrue(content.contains("config.get(\"security.basicAuth.username\")"));
        assertTrue(content.contains("config.get(\"security.cookieAuth\")"));
        assertFalse(content.contains("config.get(\"clients."));
        assertFalse(content.contains("@ConfigSource"));
        assertFalse(content.contains("default Config config("));
    }

    @Test
    void openIdConnectSecuritySendsBearerAuthorizationHeader() throws Exception {
        var spec = getClass().getResource("/example/petstoreV3_security_openid.yaml").toExternalForm();
        process("petstoreV3_security_openid", "java-client", spec, new SwaggerParams.Options());

        var files = generate("petstoreV3_security_openid", "java-client", spec, new SwaggerParams.Options());
        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("b.header(\"authorization\", \"Bearer \" + openIdAuth);"), content);
    }

    @Test
    void cookieSecurityIsAddedToRequest() throws Exception {
        var files = generate(
            "petstoreV3_security_cookie_client_interceptor",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_cookie.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("_securityCookieHeader = _securityCookieHeader == null || _securityCookieHeader.isBlank() ? \"X-COOKIE-KEY=\" + CookieAuth"));
        assertTrue(content.contains("b.header(\"Cookie\", _securityCookieHeader)"));
        assertFalse(content.contains("Cookies are not supported yet"));
    }

    @Test
    void multipleCookieSecuritySchemesAreCombinedWithExistingCookies() throws Exception {
        var files = generate(
            "petstoreV3_security_cookie_and_client_interceptor",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_cookie_and.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("var _securityCookieHeader = request.headers().getFirst(\"Cookie\")"));
        assertTrue(content.contains("\"X-COOKIE-KEY-1=\" + cookieAuth1"));
        assertTrue(content.contains("_securityCookieHeader + \"; \" + \"X-COOKIE-KEY-2=\" + cookieAuth2"));
        assertTrue(content.contains("b.header(\"Cookie\", _securityCookieHeader)"));
    }

    @Test
    void securityConfigFallsBackToClientConfigPrefix() throws Exception {
        var files = generate(
            "petstoreV3_security_client_prefix_fallback",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_all.yaml").toExternalForm(),
            new SwaggerParams.Options().setClientConfigPrefix("clients")
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("config.get(\"clients.security.apiKeyAuth\")"));
        assertTrue(content.contains("config.get(\"clients.security.basicAuth.username\")"));
    }

    @Test
    void securityConfigFallsBackToClientConfig() throws Exception {
        var files = generate(
            "petstoreV3_security_client_config_fallback",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_all.yaml").toExternalForm(),
            new SwaggerParams.Options().setClientConfig("clients.petstore")
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("config.get(\"clients.petstore.security.apiKeyAuth\")"));
        assertTrue(content.contains("config.get(\"clients.petstore.security.basicAuth.username\")"));
    }

    @Test
    void clientConfigIsRequiredWhenPrefixIsMissing() {
        var e = assertThrows(IllegalArgumentException.class, () -> generate(
            "petstoreV3_missing_config",
            "java-client",
            getClass().getResource("/example/petstoreV3.yaml").toExternalForm(),
            new SwaggerParams.Options().setClientConfig(null)
        ));

        assertTrue(e.getMessage().contains("Missing OpenAPI generator `clientConfig`"));
        assertTrue(e.getMessage().contains("Generation mode `java-client`"));
        assertTrue(e.getMessage().contains("httpClient.petstoreV3"));
    }

    @Test
    void mapOfArraysResponsesAreTypedWithJsonMapper() throws Exception {
        var files = generate(
            "petstoreV3_map_of_arrays_response_types",
            "java-client",
            getClass().getResource("/example/petstoreV3_map_of_arrays_response.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var content = new StringBuilder();
        for (var file : files) {
            content.append(Files.readString(file.toPath()));
        }

        assertTrue(content.toString().contains("Map<String, List<String>> content"), content.toString());
        assertTrue(content.toString().contains("Map<String, List<Item>> content"), content.toString());
        assertFalse(content.toString().contains("byte[] content"), content.toString());
    }

    @Test
    void discriminatorMappingToNonObjectSchemaIsRejected() {
        var e = assertThrows(Exception.class, () -> generate(
            "petstoreV3_discriminator_array_mapping",
            "java-client",
            getClass().getResource("/example/petstoreV3_discriminator_array_mapping.yaml").toExternalForm(),
            new SwaggerParams.Options()
        ));

        var message = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            message.append(t.getMessage()).append('\n');
        }
        assertTrue(message.toString().contains("discriminator mapping `array` -> `ContentDirectory` does not point to an object schema"), message.toString());
    }

    @Test
    void successfulResponseMappersBuildIntoAGraph() throws Exception {
        var name = "petstoreV3_client_successful_response_graph";
        var files = generate(
            name,
            "java-client",
            getClass().getResource("/example/petstoreV3_client_successful_response.yaml").toExternalForm(),
            new SwaggerParams.Options().setClientResponseMode("SUCCESSFUL")
        );
        var sources = new ArrayList<Path>();
        for (var file : files) {
            if (file.getName().endsWith(".java")) {
                sources.add(file.toPath().toAbsolutePath());
            }
        }
        var apiPackage = "io.koraframework.openapi.generator." + name + ".java_client.api";
        var app = javaSourcesDir.resolve("app").resolve("TestApp.java");
        Files.createDirectories(app.getParent());
        Files.writeString(app, """
            package %s;

            @io.koraframework.common.annotation.KoraApp
            public interface TestApp {
                @io.koraframework.common.annotation.Root
                default String root(
                    PetsApiClientResponseMappers.CreatePetSuccessfulResponseMapper createPet,
                    PetsApiClientResponseMappers.FindPetSuccessfulResponseMapper findPet,
                    PetsApiClientResponseMappers.PartialPetSuccessfulResponseMapper partialPet,
                    PetsApiClientResponseMappers.AmbiguousPetSuccessfulResponseMapper ambiguousPet) {
                    return "";
                }
            }
            """.formatted(apiPackage));
        sources.add(app);

        assertDoesNotThrow(() -> new JavaCompilation()
            .withProcessor(new JsonAnnotationProcessor(), new HttpClientAnnotationProcessor(), new KoraAppProcessor())
            .withSources(sources)
            .withTargetClassesDir(javaClasses)
            .withGeneratedSourcesDir(javaSourcesDir.resolve("generated"))
            .compile());
    }

    @ParameterizedTest
    @ValueSource(strings = {"petstoreV3", "petstoreV3_client_successful_response"})
    void successfulResponseModeCompilesWithXlintAllWerror(String spec) throws Exception {
        var files = generate(
            spec + "_successful_xlint",
            "java-client",
            getClass().getResource("/example/" + spec + ".yaml").toExternalForm(),
            new SwaggerParams.Options().setClientResponseMode("SUCCESSFUL")
        );
        var sources = files.stream().map(java.io.File::toPath).map(Path::toAbsolutePath)
            .filter(p -> p.getFileName().toString().endsWith(".java")).toList();
        var compilation = new JavaCompilation()
            .withProcessor(new JsonAnnotationProcessor(), new HttpClientAnnotationProcessor(), new ValidAnnotationProcessor(), new AopAnnotationProcessor())
            .withSources(sources)
            .withTargetClassesDir(javaClasses)
            .withGeneratedSourcesDir(javaSourcesDir)
            .withOption("-Xlint:all")
            .withOption("-Xlint:-processing")
            .withOption("-Werror");
        try {
            compilation.compile();
        } catch (TestUtils.CompilationErrorException ignore) {
        }
        var problems = compilation.diagnostics().stream()
            .filter(d -> d.getKind() == Diagnostic.Kind.ERROR || d.getKind() == Diagnostic.Kind.WARNING || d.getKind() == Diagnostic.Kind.MANDATORY_WARNING)
            .map(d -> d.getSource() + ":" + d.getLineNumber() + " [" + d.getCode() + "] " + d.getMessage(Locale.ENGLISH))
            .toList();
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    @Test
    void byteArrayFormPartOfJsonSuffixTypeHasDefaultWriter() throws Exception {
        var spec = openapiSourcesDir.resolve("bytes.yaml");
        Files.writeString(spec, Files.readString(Path.of(getClass().getResource("/example/petstoreV3_form_parts.yaml").toURI()))
            .replace("contentType: application/base64", "contentType: application/problem+json"));
        var files = generate("petstoreV3_form_parts_bytes", "java-client", spec.toUri().toURL().toExternalForm(), new SwaggerParams.Options());
        var formParts = Files.readString(files.stream()
            .map(File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiFormPartsModule.java"))
            .findFirst()
            .orElseThrow()).replaceAll("\\s+", " ");
        assertTrue(formParts.contains("default HttpClientParameterWriter<byte[]> byteArrayApplicationProblemJsonFormPartWriter("), formParts);
    }

    @Test
    void formRequestMappersBuildIntoAGraph() throws Exception {
        var name = "petstoreV3_form_parts_graph";
        var files = generate(
            name,
            "java-client",
            getClass().getResource("/example/petstoreV3_form_parts.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var sources = new ArrayList<Path>();
        for (var file : files) {
            if (file.getName().endsWith(".java")) {
                sources.add(file.toPath().toAbsolutePath());
            }
        }
        var mappers = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("DefaultApiClientRequestMappers.java"))
            .findFirst()
            .orElseThrow());
        // an inline enum is a plain String field and is written as is
        assertFalse(mappers.contains("kindConverter"), mappers);
        // a $ref enum keeps its own untagged writer
        assertTrue(mappers.contains("HttpClientParameterWriter<Status> statusConverter"), mappers);
        assertFalse(mappers.contains("@Json HttpClientParameterWriter<Status>"), mappers);
        // a model part is written as JSON
        assertTrue(mappers.contains("@Json HttpClientParameterWriter<Meta> metaConverter"), mappers);
        assertTrue(mappers.contains("@Json HttpClientParameterWriter<Meta> metasConverter"), mappers);
        var flat = mappers.replaceAll("\\s+", " ");
        // a JSON media type is recognised whatever its case, parameters and position in a list are, a string with it is written as JSON too
        assertTrue(flat.contains("@Json HttpClientParameterWriter<Meta> jsonMetaConverter"), mappers);
        assertTrue(flat.contains("@Json HttpClientParameterWriter<Meta> listMetaConverter"), mappers);
        assertTrue(flat.contains("@Json HttpClientParameterWriter<String> jsonNoteConverter"), mappers);
        // any other media type of a model part has a tag of its own
        assertTrue(flat.contains("@Tag(ApiFormPartsModule.TextPlain.class) HttpClientParameterWriter<Meta> plainMetaConverter"), mappers);
        assertTrue(flat.contains("@Tag(ApiFormPartsModule.TextXml.class) HttpClientParameterWriter<Meta> xmlMetasConverter"), mappers);
        assertTrue(flat.contains("@Tag(ApiFormPartsModule.ApplicationProblemJson.class) HttpClientParameterWriter<Meta> problemMetaConverter"), mappers);
        // a scalar with a text type keeps the stock conversion
        assertFalse(flat.contains("plainCountConverter"), mappers);
        // a part is sent with its media type, a part without one stays plain text
        assertTrue(flat.contains("FormMultipart.file(\"meta\", null, \"application/json\", metaConverter.convert(value.meta()).getBytes(StandardCharsets.UTF_8))"), mappers);
        assertTrue(flat.contains("FormMultipart.file(\"jsonMeta\", null, \"Application/JSON; charset=utf-8\", jsonMetaConverter.convert(value.jsonMeta()).getBytes(StandardCharsets.UTF_8))"), mappers);
        assertTrue(flat.contains("FormMultipart.file(\"listMeta\", null, \"application/json\", listMetaConverter.convert(value.listMeta()).getBytes(StandardCharsets.UTF_8))"), mappers);
        assertTrue(flat.contains("FormMultipart.file(\"xmlMetas\", null, \"text/xml\", xmlMetasConverter.convert(item).getBytes(StandardCharsets.UTF_8))"), mappers);
        assertTrue(flat.contains("FormMultipart.file(\"plainCount\", null, \"text/plain\", Objects.toString(value.plainCount()).getBytes(StandardCharsets.UTF_8))"), mappers);
        assertTrue(flat.contains("FormMultipart.data(\"kind\", Objects.toString(value.kind()))"), mappers);
        // a `format: byte` part is base64 text, sent with its media type when one is declared
        assertTrue(flat.contains("FormMultipart.data(\"plainBytes\", Base64.getEncoder().encodeToString(value.plainBytes()))"), mappers);
        assertTrue(flat.contains("FormMultipart.file(\"typedBytes\", null, \"application/base64\", Base64.getEncoder().encodeToString(value.typedBytes()).getBytes(StandardCharsets.UTF_8))"), mappers);
        // an element of an array of arrays is a JSON part
        assertTrue(flat.contains("@Json HttpClientParameterWriter<List<Meta>> nestedMetasConverter"), mappers);
        assertTrue(flat.contains("FormMultipart.file(\"nestedMetas\", null, \"application/json\", nestedMetasConverter.convert(item).getBytes(StandardCharsets.UTF_8))"), mappers);
        // a url-encoded array is repeated fields, `explode: false` joins the values by the delimiter of the style
        assertTrue(flat.contains("for (var item : value.tags()) { b.add(\"tags\", item); }"), mappers);
        assertTrue(flat.contains("if (!value.csv().isEmpty()) { b.add(\"csv\", \",\", value.csv().stream().map(this.csvConverter::convert).toList()); }"), mappers);
        assertTrue(flat.contains("b.add(\"pipes\", \"|\", value.pipes());"), mappers);
        assertTrue(flat.contains("b.add(\"spaces\", \" \", value.spaces());"), mappers);
        // a url-encoded object is a field per property, each written by its type, unless it declares a JSON media type
        assertTrue(flat.contains("HttpClientParameterWriter<Integer> ownerAgeConverter"), mappers);
        assertTrue(flat.contains("HttpClientParameterWriter<Owner.ModeEnum> ownerModeConverter"), mappers);
        assertFalse(flat.contains("HttpClientParameterWriter<Owner> ownerConverter"), mappers);
        assertTrue(flat.contains("var _owner = value.owner(); b.add(\"ownerName\", _owner.ownerName());"), mappers);
        assertTrue(flat.contains("if (_owner.age() != null) { b.add(\"age\", ownerAgeConverter.convert(_owner.age())); }"), mappers);
        assertTrue(flat.contains("if (_owner.nick().isDefined() && _owner.nick().value() != null) { b.add(\"nick\", _owner.nick().value()); }"), mappers);
        assertTrue(flat.contains("for (var item : _owner.scores()) { b.add(\"scores\", ownerScoresConverter.convert(item)); }"), mappers);
        assertTrue(flat.contains("b.add(\"zip\", addressZipConverter.convert(_address.zip()));"), mappers);
        assertTrue(flat.contains("@Json HttpClientParameterWriter<Owner> jsonOwnerConverter"), mappers);
        assertTrue(flat.contains("b.add(\"jsonOwner\", jsonOwnerConverter.convert(value.jsonOwner()));"), mappers);
        // a JSON-like type has a default writer that delegates to the @Json one, a writer of a non-JSON type is provided by an application
        var formParts = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiFormPartsModule.java"))
            .findFirst()
            .orElseThrow()).replaceAll("\\s+", " ");
        assertTrue(formParts.contains("@Tag(ApplicationProblemJson.class) @DefaultComponent default HttpClientParameterWriter<Meta> metaApplicationProblemJsonFormPartWriter( @Json HttpClientParameterWriter<Meta> jsonWriter)"), formParts);
        assertTrue(formParts.contains("uploadPet.problemMeta (application/problem+json)"), formParts);
        assertTrue(formParts.contains("final class TextPlain"), formParts);
        assertTrue(formParts.contains("final class TextXml"), formParts);
        assertFalse(formParts.contains("TextPlainFormPartWriter"), formParts);
        assertFalse(formParts.contains("TextXmlFormPartWriter"), formParts);

        var apiPackage = "io.koraframework.openapi.generator." + name + ".java_client.api";
        var meta = "io.koraframework.openapi.generator." + name + ".java_client.model.Meta";
        var app = javaSourcesDir.resolve("app").resolve("TestApp.java");
        Files.createDirectories(app.getParent());
        Files.writeString(app, """
            package %s;

            @io.koraframework.common.annotation.KoraApp
            public interface TestApp extends io.koraframework.http.client.common.request.mapper.HttpClientParameterWriterModule, io.koraframework.json.common.JsonModule {
                @io.koraframework.common.annotation.Root
                default String root(
                    DefaultApiClientRequestMappers.SubmitPetFormParamRequestMapper submitPet,
                    DefaultApiClientRequestMappers.UploadPetFormParamRequestMapper uploadPet) {
                    return "";
                }

                @io.koraframework.common.annotation.Tag(ApiFormPartsModule.TextPlain.class)
                default io.koraframework.http.client.common.request.HttpClientParameterWriter<%2$s> plainMetaWriter() {
                    return value -> "plain";
                }

                @io.koraframework.common.annotation.Tag(ApiFormPartsModule.TextXml.class)
                default io.koraframework.http.client.common.request.HttpClientParameterWriter<%2$s> xmlMetaWriter() {
                    return value -> "<meta/>";
                }
            }
            """.formatted(apiPackage, meta));
        sources.add(app);

        assertDoesNotThrow(() -> new JavaCompilation()
            .withProcessor(new JsonAnnotationProcessor(), new HttpClientAnnotationProcessor(), new KoraAppProcessor())
            .withSources(sources)
            .withTargetClassesDir(javaClasses)
            .withGeneratedSourcesDir(javaSourcesDir.resolve("generated"))
            .compile());
    }

    @Test
    void successfulClientResponseModeReturnsSuccessAndThrowsTypedException() throws Exception {
        var files = generate(
            "petstoreV3_client_successful_response",
            "java-client",
            getClass().getResource("/example/petstoreV3_client_successful_response.yaml").toExternalForm(),
            new SwaggerParams.Options().setClientResponseMode("SUCCESSFUL")
        );

        var apiContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetsApi.java"))
            .findFirst()
            .orElseThrow());
        var mapperContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetsApiClientResponseMappers.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(apiContent.contains("@Mapping(PetsApiClientResponseMappers.CreatePetSuccessfulResponseMapper.class)"));
        assertTrue(apiContent.contains("CreatePet200ApiResponse createPet("));
        assertTrue(apiContent.contains("FindPetPetApiResponse findPet("));
        assertTrue(apiContent.contains("AmbiguousPetApiResponse ambiguousPet("));
        assertTrue(apiContent.contains("@Mapping(PetsApiClientResponseMappers.AmbiguousPetSuccessfulResponseMapper.class)"));
        assertTrue(apiContent.contains("class PetsApiModelErrorHttpClientResponseException extends HttpClientResponseException"));
        assertTrue(apiContent.contains("private final ModelError content"));
        assertTrue(apiContent.contains("ModelError getContent()"));
        assertTrue(apiContent.contains("byte[] body"));
        assertTrue(apiContent.contains("super(code, headers, body)"));
        assertFalse(apiContent.contains("PetsApiCreatePetHttpClientResponseException"));
        assertFalse(apiContent.contains("PetsApiFindPetHttpClientResponseException"));
        assertFalse(apiContent.contains("PetsApiAmbiguousPetHttpClientResponseException"));
        assertTrue(mapperContent.contains("class CreatePetSuccessfulResponseMapper implements HttpClientResponseMapper<"));
        assertTrue(mapperContent.contains("CreatePet200ApiResponse"));
        assertTrue(mapperContent.contains("case 400 ->"));
        assertTrue(mapperContent.contains("var _bufferedResponse = bufferedResponse(response)"));
        assertTrue(mapperContent.contains("this.createPet400ResponseMapper.apply(_bufferedResponse.response())"));
        assertTrue(mapperContent.contains("throw responseException(response, _bufferedResponse.body(), e)"));
        assertTrue(mapperContent.contains("throw new PetsApi.PetsApiModelErrorHttpClientResponseException"));
        assertTrue(mapperContent.contains("((PetsApiResponses.CreatePetApiResponse.CreatePet400ApiResponse) _response).content()"));
        assertTrue(mapperContent.contains("new SimpleHttpClientResponse(response.code(), response.headers(), HttpBody.of(contentType, bytes))"));
        assertTrue(mapperContent.contains("class FindPetSuccessfulResponseMapper implements HttpClientResponseMapper<"));
        assertTrue(mapperContent.contains("FindPetPetApiResponse"));
        assertTrue(mapperContent.contains("class AmbiguousPetSuccessfulResponseMapper implements HttpClientResponseMapper<"));
        assertTrue(mapperContent.contains("((PetsApiResponses.AmbiguousPetApiResponse.AmbiguousPet400ApiResponse) _response).content()"));
    }

    @Test
    void successfulClientResponseModeReturnsSuccessOfDefaultOnlyOperation() throws Exception {
        var name = "petstoreV3_client_successful_response_default_only";
        var files = generate(
            name,
            "java-client",
            getClass().getResource("/example/petstoreV3_client_successful_response_default_only.yaml").toExternalForm(),
            new SwaggerParams.Options().setClientResponseMode("SUCCESSFUL")
        );
        var sources = files.stream()
            .map(file -> file.toPath().toAbsolutePath())
            .filter(path -> path.getFileName().toString().endsWith(".java"))
            .toList();
        var cl = new JavaCompilation()
            .withProcessor(new JsonAnnotationProcessor(), new HttpClientAnnotationProcessor())
            .withSources(sources)
            .withTargetClassesDir(javaClasses)
            .withGeneratedSourcesDir(javaSourcesDir)
            .compile();

        var packageName = "io.koraframework.openapi.generator." + name + ".java_client";
        var pet = cl.loadClass(packageName + ".model.Pet").getConstructors()[0].newInstance(1L, "Rex");
        HttpClientResponseMapper<Object> petMapper = response -> pet;
        var mappers = packageName + ".api.PetsApiClientResponseMappers$";
        var defaultMapper = cl.loadClass(mappers + "GetPet0ApiResponseMapper").getConstructors()[0].newInstance(petMapper);
        var mapper = (HttpClientResponseMapper<?>) cl.loadClass(mappers + "GetPetSuccessfulResponseMapper").getConstructors()[0].newInstance(defaultMapper);

        var ok = mapper.apply(new SimpleHttpClientResponse(200, HttpHeaders.of(), HttpBody.of("application/json", "{}".getBytes(StandardCharsets.UTF_8))));
        assertEquals(packageName + ".api.PetsApiResponses$GetPetApiResponse", ok.getClass().getName());

        var error = assertThrows(HttpClientResponseException.class, () -> mapper.apply(new SimpleHttpClientResponse(500, HttpHeaders.of(), HttpBody.of("application/json", "{}".getBytes(StandardCharsets.UTF_8)))));
        assertEquals(500, error.getCode());
    }

    @Test
    void sameResponseModelGetsSharedInterface() throws Exception {
        var files = generate(
            "petstoreV3_same_response_model",
            "java-client",
            getClass().getResource("/example/petstoreV3_same_response_model.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().endsWith("ApiResponses.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("sealed interface GetErrorsModelErrorApiResponse extends GetErrorsApiResponse"));
        assertTrue(content.contains("ModelError content()"));
        assertFalse(content.contains("default String message()"));
        assertFalse(content.contains("default @Nullable String details()"));
        assertTrue(content.contains("int statusCode()"));
        assertTrue(content.contains("record GetErrors400ApiResponse(ModelError content) implements GetErrorsModelErrorApiResponse"));
        assertTrue(content.contains("return 400"));
        assertFalse(content.contains("return this.content().details()"));
    }

    @Test
    void javadocsIncludeOpenapiModelAndOperationMetadata() throws Exception {
        var files = generate(
            "petstoreV2_javadocs",
            "java-client",
            getClass().getResource("/example/petstoreV2.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var petContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("Pet.java"))
            .findFirst()
            .orElseThrow());
        var apiContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetApi.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(petContent.contains("* Pet - A pet for sale in the pet store"));
        assertTrue(petContent.contains("* @param status pet status in the store"));
        assertTrue(petContent.contains("* @param name name (example: doggie)"));
        assertTrue(apiContent.contains("* POST /pet : Add a new pet to the store"));
        assertTrue(apiContent.contains("* @param body Pet object that needs to be added to the store (required)"));
        assertTrue(apiContent.contains("* @return Invalid input (status code 405)"));
    }

    @Test
    void enumMappersAreGeneratedAsModuleFactories() throws Exception {
        var files = generate(
            "petstoreV3_filter",
            "java-client",
            getClass().getResource("/example/petstoreV3_filter.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var petDogContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetDog.java"))
            .findFirst()
            .orElseThrow());

        var moduleContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetDog__NestedEnumMapperModule.java"))
            .findFirst()
            .orElseThrow());

        assertFalse(petDogContent.contains("MapperModule"));
        assertTrue(petDogContent.contains("DINGO_DON(Constants.DINGO_DON)"));
        assertTrue(petDogContent.contains("NUMBER_5(Constants.NUMBER_5)"));
        assertTrue(petDogContent.contains("public static final class Constants"));
        assertTrue(petDogContent.contains("public static final String DINGO_DON = \"Dingo-Don\""));
        assertTrue(petDogContent.contains("public static final Integer NUMBER_5 = 5"));
        assertFalse(petDogContent.contains("public static final class JsonWriter"));
        assertFalse(petDogContent.contains("public static final class JsonReader"));
        assertFalse(petDogContent.contains("public static final class StringParameterConverter"));
        assertTrue(petDogContent.contains("* Dingo breed"));
        assertTrue(petDogContent.contains("* enum with int value"));

        assertTrue(moduleContent.contains("public interface PetDog__NestedEnumMapperModule"));
        assertTrue(moduleContent.contains("@DefaultComponent"));
        assertTrue(moduleContent.contains("default JsonWriter<PetDog.BreedEnum> breedEnumJsonWriter()"));
        assertTrue(moduleContent.contains("default JsonReader<PetDog.BreedEnum> breedEnumJsonReader()"));
        assertTrue(moduleContent.contains("default HttpClientParameterWriter<PetDog.BreedEnum> breedEnumStringParameterConverter()"));
        assertTrue(moduleContent.contains("default JsonWriter<PetDog.IntBreedEnum> intBreedEnumJsonWriter()"));
        assertTrue(moduleContent.contains("default JsonReader<PetDog.IntBreedEnum> intBreedEnumJsonReader()"));
        assertTrue(moduleContent.contains("default HttpClientParameterWriter<PetDog.IntBreedEnum> intBreedEnumStringParameterConverter()"));
        assertTrue(moduleContent.contains("new EnumJsonWriter<>(PetDog.BreedEnum.values(), PetDog.BreedEnum::getValue, (gen, object) ->"));
        assertTrue(moduleContent.contains("new EnumJsonReader<>(PetDog.BreedEnum.values(), PetDog.BreedEnum::getValue, parser -> switch (parser.currentToken())"));
    }

    @Test
    void enumMappersUseJsonDelegateForNonInlineValueTypes() throws Exception {
        var files = generate(
            "petstoreV3_enum",
            "java-client",
            getClass().getResource("/example/petstoreV3_enum.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var moduleContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("Pet__NestedEnumMapperModule.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(moduleContent.contains("default JsonWriter<Pet.NonReqDoubleEnum> nonReqDoubleEnumJsonWriter(JsonWriter<Double> delegate)"));
        assertTrue(moduleContent.contains("return new EnumJsonWriter<>(Pet.NonReqDoubleEnum.values(), Pet.NonReqDoubleEnum::getValue, delegate)"));
        assertTrue(moduleContent.contains("default JsonReader<Pet.NonReqDoubleEnum> nonReqDoubleEnumJsonReader(JsonReader<Double> delegate)"));
        assertTrue(moduleContent.contains("return new EnumJsonReader<>(Pet.NonReqDoubleEnum.values(), Pet.NonReqDoubleEnum::getValue, delegate)"));
    }

    @Test
    void nestedEnumMappersAreAggregatedByModel() throws Exception {
        var files = generate(
            "petstoreV3_validation_nested_enum",
            "java-client",
            getClass().getResource("/example/petstoreV3_validation.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var moduleContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetTO__NestedEnumMapperModule.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(moduleContent.contains("public interface PetTO__NestedEnumMapperModule"));
        assertTrue(moduleContent.contains("JsonWriter<PetTO.StatusEnum> statusEnumJsonWriter()"));
        assertTrue(moduleContent.contains("JsonReader<PetTO.StatusEnum> statusEnumJsonReader()"));
        assertTrue(moduleContent.contains("JsonWriter<PetTO.AvailabilityEnum> availabilityEnumJsonWriter()"));
        assertTrue(moduleContent.contains("JsonReader<PetTO.AvailabilityEnum> availabilityEnumJsonReader()"));
        assertEquals(1, files.stream()
            .filter(file -> file.getName().startsWith("PetTO") && file.getName().endsWith("NestedEnumMapperModule.java"))
            .count());
    }

    @Test
    void recordsGetWithBuilderMethods() throws Exception {
        var files = generate(
            "petstoreV3_enum",
            "java-client",
            getClass().getResource("/example/petstoreV3_enum.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("Pet.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("public Pet withId(long id)"));
        assertTrue(content.contains("return (this.id == id) ? this : new Pet(id, this.nullableType"));
        assertTrue(content.contains("public Pet withNonReqDouble(@Nullable NonReqDoubleEnum nonReqDouble)"));
        assertTrue(content.contains("return (Objects.equals(this.nonReqDouble, nonReqDouble)) ? this : new Pet(this.id, this.nullableType"));
        assertFalse(content.contains("* (nonReqDouble)"));

        var filesWithDefaults = generate(
            "petstoreV3_types",
            "java-client",
            getClass().getResource("/example/petstoreV3_types.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var contentWithDefaults = Files.readString(filesWithDefaults.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("Pet.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(contentWithDefaults.contains("* (default: 1)"));
    }

    @Test
    void optionalArgsAreGeneratedAsMutableClasses() throws Exception {
        var files = generate(
            "petstoreV3_request_parameters",
            "java-client",
            getClass().getResource("/example/petstoreV3_request_parameters.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var apiContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetsApi.java"))
            .findFirst()
            .orElseThrow());
        var optionalArgsContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetsApiListPetsOptArgs.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(apiContent.contains("PetsApiListPetsOptArgs optionalArguments"));
        assertFalse(apiContent.contains("final class ListPetsOptArgs"));
        assertTrue(optionalArgsContent.contains("public final class PetsApiListPetsOptArgs"));
        assertFalse(optionalArgsContent.contains("record PetsApiListPetsOptArgs"));
        assertTrue(optionalArgsContent.contains("public static PetsApiListPetsOptArgs empty()"));
        assertTrue(optionalArgsContent.contains("public static PetsApiListPetsOptArgs defaults()"));
        assertTrue(optionalArgsContent.contains("private PetsApiListPetsOptArgs("));
        assertTrue(optionalArgsContent.contains("private @Nullable Integer intOptional;"));
        assertTrue(optionalArgsContent.contains("public @Nullable Integer intOptional()"));
        assertTrue(optionalArgsContent.contains("this.intOptional = intOptional;"));
        assertTrue(optionalArgsContent.contains("public PetsApiListPetsOptArgs withIntOptional(Integer intOptional)"));
        assertTrue(optionalArgsContent.contains("return this;"));
    }

    @Test
    void anonymousSecurityDoesNotRequireClientInterceptor() throws Exception {
        var files = generate(
            "petstoreV3_security_anonymous",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_anonymous.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var apiContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PublicApi.java"))
            .findFirst()
            .orElseThrow());
        var securityContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(apiContent.indexOf("tag = ApiSecurity.Sec1_Anonymous.class") < apiContent.indexOf("optionalAccess("));
        assertTrue(apiContent.indexOf("tag = ApiSecurity.Sec1.class") < apiContent.indexOf("requiredAccess("));
        assertTrue(securityContent.contains("final class Sec1_Anonymous"));
        assertTrue(securityContent.contains("final class Sec1"));
        assertTrue(apiContent.lastIndexOf("OperationSecuritySchemaTag") < apiContent.indexOf("publicAccess("));
        assertFalse(securityContent.contains("if ()"));
        assertTrue(securityContent.contains("return chain.process(request);"));
    }

    @Test
    void securityDeclarationOrderCanBePreservedForClientInterceptors() throws Exception {
        var defaultFiles = generate(
            "petstoreV3_security_order_default",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_order.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var orderedFiles = generate(
            "petstoreV3_security_order_ordered",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_order.yaml").toExternalForm(),
            new SwaggerParams.Options().setUseSecurityDeclarationOrder(true)
        );

        var defaultApiContent = Files.readString(defaultFiles.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetsApi.java"))
            .findFirst()
            .orElseThrow());
        var orderedApiContent = Files.readString(orderedFiles.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("PetsApi.java"))
            .findFirst()
            .orElseThrow());
        var orderedSecurityContent = Files.readString(orderedFiles.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(defaultApiContent.contains("ApiSecurity.Sec1AndSec2.class"));
        assertFalse(defaultApiContent.contains("ApiSecurity.Sec2AndSec1.class"));
        assertTrue(orderedApiContent.contains("ApiSecurity.Sec1AndSec2.class"));
        assertTrue(orderedApiContent.contains("ApiSecurity.Sec2AndSec1.class"));
        assertTrue(orderedSecurityContent.contains("Sec1AndSec2HttpClientInterceptor"));
        assertTrue(orderedSecurityContent.contains("Sec2AndSec1HttpClientInterceptor"));
    }

    @Test
    void securityTagsUseSchemeNames() throws Exception {
        var files = generate(
            "petstoreV3_security_all_named_tags",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_all.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var securityContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("ApiSecurity.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(securityContent.contains("final class BearerAuth"));
        assertTrue(securityContent.contains("final class ApiKeyAuth"));
        assertTrue(securityContent.contains("final class BasicAuth"));
        assertTrue(securityContent.contains("final class CookieAuth"));
        assertTrue(securityContent.contains("final class OAuth"));
        assertFalse(securityContent.contains("final class bearerAuth"));
        assertTrue(securityContent.contains("final class BearerAuth_ApiKeyAuth_BasicAuth_CookieAuth_OAuth"));
        assertFalse(securityContent.contains("ReadPets"));
        assertFalse(securityContent.contains("WritePets"));
        assertFalse(securityContent.contains("OperationSecuritySchemaTag"));
    }

    @Test
    void bareObjectPropertiesAreGeneratedAsObject() throws Exception {
        var files = generate(
            "petstoreV3_bare_object_bytes_default",
            "java-client",
            getClass().getResource("/example/petstoreV3_bare_object.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("Pet.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(content.contains("public record Pet(long id, Object metadata, @Nullable Object optionalMetadata)"));
        assertTrue(content.contains("public Pet withMetadata(Object metadata)"));
        assertTrue(content.contains("public Pet withOptionalMetadata(@Nullable Object optionalMetadata)"));
    }

    @Test
    void bareObjectRequestAndResponseAreGeneratedAsHttpBodyTypes() throws Exception {
        var files = generate(
            "petstoreV3_bare_object_body",
            "java-client",
            getClass().getResource("/example/petstoreV3_bare_object.yaml").toExternalForm(),
            new SwaggerParams.Options().setRawBodyMode("BODY")
        );

        var apiContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_body"))
            .filter(path -> path.getFileName().toString().equals("DefaultApi.java"))
            .findFirst()
            .orElseThrow());
        var responsesContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_body"))
            .filter(path -> path.getFileName().toString().equals("DefaultApiResponses.java"))
            .findFirst()
            .orElseThrow());
        var responseMapperContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_body"))
            .filter(path -> path.getFileName().toString().equals("DefaultApiClientResponseMappers.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(apiContent.contains("Either<HttpResponseEntity<InputStream>, DefaultApiResponses.StoreInventoryApiResponse> storeInventory("), apiContent);
        assertTrue(apiContent.contains("Either<HttpResponseEntity<InputStream>, DefaultApiResponses.RawObjectApiResponse> rawObject("), apiContent);
        assertTrue(apiContent.contains("@Header HttpHeaders additionalHeaders, HttpBodyOutput body)"));
        assertEquals(3, countJavadocReturnTags(apiContent));
        assertTrue(containsMultilineStoreInventoryReturn(apiContent));
        assertTrue(responsesContent.contains("sealed interface StoreInventoryApiResponse"));
        assertFalse(responsesContent.contains("record StoreInventory200ApiResponse("));
        assertTrue(responsesContent.contains("StoreInventory400ApiResponse"));
        assertTrue(responsesContent.contains("ErrorMessage"));
        assertTrue(responsesContent.contains("implements StoreInventory"));
        assertTrue(responsesContent.contains("record StoreInventory500ApiResponse("));
        assertTrue(responsesContent.contains("byte[] content) implements StoreInventoryApiResponse"));
        assertFalse(responsesContent.contains("record RawObject200ApiResponse("));
        assertTrue(responsesContent.contains("record RawObject400ApiResponse("));
        assertTrue(responseMapperContent.contains("private final HttpClientResponseMapper<InputStream> delegate"));
        assertTrue(responseMapperContent.contains("private final HttpClientResponseMapper<ErrorMessage> delegate"));
        assertFalse(responseMapperContent.contains("@Json HttpClientResponseMapper<InputStream>"));
        assertTrue(responseMapperContent.contains("@DefaultComponent"));
        assertTrue(responseMapperContent.contains("class StoreInventory200ApiResponseMapper"));
        assertFalse(responseMapperContent.contains("public static final class StoreInventory200ApiResponseMapper"));
    }

    @Test
    void bareObjectRequestAndResponseAreGeneratedAsObjectTypes() throws Exception {
        var files = generate(
            "petstoreV3_bare_object_object",
            "java-client",
            getClass().getResource("/example/petstoreV3_bare_object.yaml").toExternalForm(),
            new SwaggerParams.Options().setRawBodyMode("OBJECT")
        );

        var apiContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_object"))
            .filter(path -> path.getFileName().toString().equals("DefaultApi.java"))
            .findFirst()
            .orElseThrow());
        var responsesContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_object"))
            .filter(path -> path.getFileName().toString().equals("DefaultApiResponses.java"))
            .findFirst()
            .orElseThrow());
        var responseMapperContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_object"))
            .filter(path -> path.getFileName().toString().equals("DefaultApiClientResponseMappers.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(apiContent.contains("StoreInventoryApiResponse storeInventory(@Json Object body)"));
        assertTrue(apiContent.contains("RawObjectApiResponse rawObject(@Json Object body)"));
        assertFalse(apiContent.contains("HttpHeaders additionalHeaders"));
        assertTrue(responsesContent.contains("record StoreInventory200ApiResponse(Object content)"));
        assertTrue(responsesContent.contains("record StoreInventory500ApiResponse(Object content)"));
        assertTrue(responsesContent.contains("record RawObject200ApiResponse(Object content)"));
        assertTrue(responsesContent.contains("record RawObject400ApiResponse(Object content)"));
        assertTrue(responsesContent.contains("record RawObject500ApiResponse(Object content)"));
        assertTrue(responseMapperContent.contains("@Tag(DefaultApiResponses.StoreInventoryApiResponse.class) HttpClientResponseMapper<Object> delegate"), responseMapperContent);
        assertEquals(3, responseMapperContent.split("@Tag\\(DefaultApiResponses\\.RawObjectApiResponse\\.class\\)", -1).length - 1, responseMapperContent);
        assertTrue(responseMapperContent.contains("@Json HttpClientResponseMapper<ErrorMessage> delegate"), responseMapperContent);
        assertFalse(responseMapperContent.contains("@Json HttpClientResponseMapper<Object> delegate"), responseMapperContent);
    }

    @Test
    void bareObjectRequestAndResponseUseByteArrayByDefault() throws Exception {
        var files = generate(
            "petstoreV3_bare_object_bytes_default",
            "java-client",
            getClass().getResource("/example/petstoreV3_bare_object.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var apiContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_bytes_default"))
            .filter(path -> path.getFileName().toString().equals("DefaultApi.java"))
            .findFirst()
            .orElseThrow());
        var responsesContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_bytes_default"))
            .filter(path -> path.getFileName().toString().equals("DefaultApiResponses.java"))
            .findFirst()
            .orElseThrow());
        var responseMapperContent = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.toString().contains("petstoreV3_bare_object_bytes_default"))
            .filter(path -> path.getFileName().toString().equals("DefaultApiClientResponseMappers.java"))
            .findFirst()
            .orElseThrow());

        assertTrue(apiContent.contains("StoreInventoryApiResponse storeInventory("));
        assertTrue(apiContent.contains("RawObjectApiResponse rawObject(@Header HttpHeaders additionalHeaders,"));
        assertTrue(apiContent.contains("@Header HttpHeaders additionalHeaders, byte[] body)"));
        assertTrue(responsesContent.contains("record StoreInventory200ApiResponse(byte[] content)"));
        assertTrue(responsesContent.contains("record StoreInventory500ApiResponse(byte[] content)"));
        assertTrue(responsesContent.contains("record RawObject200ApiResponse(byte[] content)"));
        assertTrue(responsesContent.contains("record RawObject400ApiResponse(byte[] content)"));
        assertTrue(responsesContent.contains("record RawObject500ApiResponse(byte[] content)"));
        assertTrue(responseMapperContent.contains("private final HttpClientResponseMapper<byte[]> delegate"));
    }

    @Test
    void base64JsonBodiesBuildIntoAGraph() throws Exception {
        var name = "petstoreV3_byte_json_body_client_graph";
        var files = generate(
            name,
            "java-client",
            getClass().getResource("/example/petstoreV3_byte_json_body.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
        var sources = new ArrayList<Path>();
        for (var file : files) {
            if (file.getName().endsWith(".java")) {
                sources.add(file.toPath().toAbsolutePath());
            }
        }
        var api = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("BytesApi.java"))
            .findFirst()
            .orElseThrow());
        assertTrue(api.contains("postInlineBytes(@Json byte[] body)"), api);
        assertTrue(api.contains("postRefBytes(@Json byte[] body)"), api);

        var app = javaSourcesDir.resolve("app").resolve("TestApp.java");
        Files.createDirectories(app.getParent());
        Files.writeString(app, """
            package io.koraframework.openapi.generator.%s.java_client.api;

            @io.koraframework.common.annotation.KoraApp
            public interface TestApp extends io.koraframework.json.common.JsonModule {
                @io.koraframework.common.annotation.Root
                default String root(
                    BytesApiClientResponseMappers.PostInlineBytes200ApiResponseMapper inline,
                    BytesApiClientResponseMappers.PostRefBytes200ApiResponseMapper ref) {
                    return "";
                }
            }
            """.formatted(name));
        sources.add(app);

        assertDoesNotThrow(() -> new JavaCompilation()
            .withProcessor(new JsonAnnotationProcessor(), new HttpClientAnnotationProcessor(), new KoraAppProcessor())
            .withSources(sources)
            .withTargetClassesDir(javaClasses)
            .withGeneratedSourcesDir(javaSourcesDir.resolve("generated"))
            .compile());
    }

    @Test
    void securedOperationsWithNonCamelCaseOrMissingOperationIdAreIntercepted() throws Exception {
        var files = generate(
            "petstoreV3_security_operation_id",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_operation_id.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("DefaultApi.java"))
            .findFirst()
            .orElseThrow());

        // list_admin_users, get-admin-opsec, adminCamel and two operations without operationId; ping has `security: []`
        assertEquals(5, content.split("ApiSecurity.BearerAuth.class", -1).length - 1, content);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void securitySchemeNamesAreSanitizedToIdentifiers(boolean authAsArg) throws Exception {
        process(
            "petstoreV3_security_scheme_names",
            "java-client",
            getClass().getResource("/example/petstoreV3_security_scheme_names.yaml").toExternalForm(),
            new SwaggerParams.Options().setAuthAsArg(authAsArg)
        );

        if (authAsArg) {
            var apiContent = readGenerated("PetsApi.java");
            assertTrue(apiContent.contains("\"X-API-KEY\""), apiContent);
            assertTrue(apiContent.contains("partnerToken"), apiContent);
            assertTrue(apiContent.contains("jwtBearer"), apiContent);
        } else {
            var securityContent = readGenerated("ApiSecurity.java");
            assertTrue(securityContent.contains("\"X-API-KEY\""), securityContent);
            assertTrue(securityContent.contains("\"test.security.api-key\""), securityContent);
            assertTrue(securityContent.contains("\"test.security.partner.token\""), securityContent);
            assertTrue(securityContent.contains("partnerTokenTokenProvider"), securityContent);
        }
    }

    @Test
    void optionalArgsOverloadsPassFormParam() throws Exception {
        process(
            "petstoreV3_form_optional_args",
            "java-client",
            getClass().getResource("/example/petstoreV3_form_optional_args.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );
    }

    @Test
    void defaultTagWithOnlyHttpClientTag() throws Exception {
        process(
            "petstoreV3_only_http_client_tag",
            "java-client",
            getClass().getResource("/example/petstoreV3_request_parameters.yaml").toExternalForm(),
            new SwaggerParams.Options().setTags("""
                {"*": {"httpClientTag": "java.lang.String"}}
                """)
        );

        var apiContent = readGenerated("PetsApi.java");
        assertTrue(apiContent.contains("httpClientTag"), apiContent);
        assertFalse(apiContent.contains("telemetryTag"), apiContent);
    }

    @Test
    void defaultTagWithOnlyTelemetryTag() throws Exception {
        process(
            "petstoreV3_only_telemetry_tag",
            "java-client",
            getClass().getResource("/example/petstoreV3_request_parameters.yaml").toExternalForm(),
            new SwaggerParams.Options().setTags("""
                {"*": {"telemetryTag": "java.lang.String"}}
                """)
        );

        var apiContent = readGenerated("PetsApi.java");
        assertTrue(apiContent.contains("telemetryTag"), apiContent);
        assertFalse(apiContent.contains("httpClientTag"), apiContent);
    }

    private String readGenerated(String fileName) throws Exception {
        try (var files = Files.walk(openapiSourcesDir)) {
            return Files.readString(files
                .filter(path -> path.getFileName().toString().equals(fileName))
                .findFirst()
                .orElseThrow());
        }
    }

    @Test
    void uppercaseResponseHeaderNamesAreCamelCase() throws Exception {
        var files = generate(
            "petstoreV3_responses_uppercase_headers",
            "java-client",
            getClass().getResource("/example/petstoreV3_responses.yaml").toExternalForm(),
            new SwaggerParams.Options()
        );

        var content = Files.readString(files.stream()
            .map(java.io.File::toPath)
            .filter(path -> path.getFileName().toString().equals("DefaultApiResponses.java"))
            .findFirst()
            .orElseThrow());

        // X-API-VERSION and X-RATE-LIMIT
        assertTrue(content.contains("xApiVersion"), content);
        assertTrue(content.contains("xRateLimit"), content);
        assertFalse(content.contains("X_API_VERSION"), content);
        assertFalse(content.contains("xAPIVERSION"), content);
    }
}
