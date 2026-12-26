package io.koraframework.test.extension.junit5;

import io.koraframework.application.graph.ApplicationGraphDraw;
import io.koraframework.application.graph.Graph;
import io.koraframework.common.annotation.Tag;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtensionConfigurationException;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.platform.commons.util.ReflectionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class TestMetadataReader {

    private static final Logger logger = LoggerFactory.getLogger(KoraJUnit5Extension.class);

    private TestMetadataReader() {}

    enum InitializeOrigin {
        CONSTRUCTOR,
        METHOD
    }

    record TestMethodMetadata(TestClassMetadata classMetadata,
                              String methodName,
                              Set<GraphCandidate> parameterComponents,
                              Set<GraphModification> parameterMocks) {

        Set<GraphCandidate> getComponents() {
            final Set<GraphCandidate> roots = new HashSet<>();
            roots.addAll(classMetadata.annotationComponents);
            roots.addAll(classMetadata.annotationComponentsFromModules);
            roots.addAll(classMetadata.fieldComponents);
            roots.addAll(parameterComponents);
            roots.addAll(classMetadata.constructorComponents);
            return roots;
        }

        Set<GraphCandidate> getMocks() {
            return getGraphMockCandidates(m -> m instanceof GraphMockitoMock || m instanceof GraphMockkMock);
        }

        Set<GraphCandidate> getSpy() {
            return getGraphMockCandidates(m -> m instanceof GraphMockitoSpy || m instanceof GraphMockkSpyk);
        }

        Set<GraphCandidate> getGraphMockCandidates(Predicate<GraphModification> predicate) {
            return Stream.of(
                    classMetadata.fieldMocks,
                    parameterMocks,
                    classMetadata.constructorMocks
                )
                .flatMap(Collection::stream)
                .filter(predicate)
                .map(GraphModification::candidate)
                .collect(Collectors.toSet());
        }
    }

    record TestClassMetadata(Class<?> testClass,
                             List<Field> fieldsForInjection,
                             @Nullable
                             Class<?> outerTestClass,
                             List<Field> outerFieldsForInjection,
                             KoraAppTest annotation,
                             TestInstance.Lifecycle lifecycle,
                             InitializeOrigin initializeOrigin,
                             Config config,
                             Set<GraphCandidate> annotationComponents,
                             Set<GraphCandidate> annotationComponentsFromModules,
                             Set<GraphCandidate> fieldComponents,
                             Set<GraphModification> fieldMocks,
                             Set<GraphCandidate> constructorComponents,
                             Set<GraphModification> constructorMocks) {

        interface Config {

            Config NONE = new Config() {

                @Override
                public Map<String, String> systemProperties() {
                    return Map.of();
                }

                @Override
                public void setup(ApplicationGraphDraw graphDraw) {
                    // do nothing
                }

                @Override
                public void cleanup() {
                    // do nothing
                }
            };

            Map<String, String> systemProperties();

            void setup(ApplicationGraphDraw graphDraw) throws IOException;

            void cleanup();
        }

        static class FileConfig implements Config {

            private final KoraConfigModification config;
            private final Map<String, String> systemProperties;

            @Nullable
            private Properties prevProperties;

            FileConfig(KoraConfigModification config) {
                this.config = config;
                this.systemProperties = config.systemProperties();
            }

            @Override
            public Map<String, String> systemProperties() {
                return systemProperties;
            }

            @Override
            public void setup(ApplicationGraphDraw graphDraw) throws IOException {
                prevProperties = (Properties) System.getProperties().clone();

                if (config instanceof KoraConfigFile kf) {
                    System.setProperty("config.resource", kf.configFile());
                } else if (config instanceof KoraConfigString ks) {
                    final String configFileName = "kora-app-test-config-" + UUID.randomUUID();
                    logger.trace("Preparing config setup with file name: {}", configFileName);
                    var tmpFile = Files.createTempFile(configFileName, ".txt");
                    Files.writeString(tmpFile, ks.config(), StandardCharsets.UTF_8);
                    var configPath = tmpFile.toAbsolutePath().toString();
                    System.setProperty("config.file", configPath);
                }

                if (!systemProperties.isEmpty()) {
                    systemProperties.forEach(System::setProperty);
                }
            }

            @Override
            public void cleanup() {
                if (prevProperties != null) {
                    logger.trace("Cleaning up after config setup");
                    System.setProperties(prevProperties);
                    prevProperties = null;
                }
            }
        }
    }

    static TestClassMetadata readClass(KoraAppTest annotation,
                                       TestInstance.Lifecycle lifecycle,
                                       InitializeOrigin initializeOrigin,
                                       ExtensionContext context) {
        var testClass = context.getTestClass()
            .orElseThrow(() -> new ExtensionConfigurationException("Cannot resolve test class from JUnit ExtensionContext for @KoraAppTest"));

        if (initializeOrigin == InitializeOrigin.CONSTRUCTOR) {
            if (KoraAppTestGraphModifier.class.isAssignableFrom(testClass)) {
                throw constructorModifierError(testClass, KoraAppTestGraphModifier.class);
            } else if (KoraAppTestConfigModifier.class.isAssignableFrom(testClass)) {
                throw constructorModifierError(testClass, KoraAppTestConfigModifier.class);
            }
        }

        final Set<GraphCandidate> annotationCandidates = Arrays.stream(annotation.components())
            .map(GraphCandidate::new)
            .collect(Collectors.toSet());

        final Set<GraphCandidate> koraModulesCandidates = getKoraModulesCandidates(annotation);

        final TestClassMetadata.Config koraAppConfig = context.getTestInstance()
            .filter(inst -> inst instanceof KoraAppTestConfigModifier)
            .map(inst -> {
                final KoraConfigModification configModification = ((KoraAppTestConfigModifier) inst).config();
                return ((TestClassMetadata.Config) new TestClassMetadata.FileConfig(configModification));
            })
            .orElseGet(() -> {
                if (testClass.isAnnotationPresent(Nested.class)) {
                    return context.getTestInstance()
                        .map(TestMetadataReader::getOuterClassFromNested)
                        .filter(inst -> inst instanceof KoraAppTestConfigModifier)
                        .map(inst -> {
                            final KoraConfigModification configModification = ((KoraAppTestConfigModifier) inst).config();
                            return ((TestClassMetadata.Config) new TestClassMetadata.FileConfig(configModification));
                        })
                        .orElse(TestClassMetadata.Config.NONE);
                } else {
                    return TestClassMetadata.Config.NONE;
                }
            });


        final List<Field> fieldsForInjection = ReflectionUtils.findFields(testClass,
            TestMetadataReader::isFieldInjectionCandidate,
            ReflectionUtils.HierarchyTraversalMode.TOP_DOWN);

        final Class<?> outerTestClass;
        final List<Field> outerFieldsForInjection;
        if (testClass.isAnnotationPresent(Nested.class)) {
            outerTestClass = testClass.getDeclaringClass();
            outerFieldsForInjection = ReflectionUtils.findFields(outerTestClass,
                TestMetadataReader::isFieldInjectionCandidate,
                ReflectionUtils.HierarchyTraversalMode.TOP_DOWN);
        } else {
            outerTestClass = null;
            outerFieldsForInjection = List.of();
        }

        final Set<GraphCandidate> fieldComponents = Stream.concat(fieldsForInjection.stream(), outerFieldsForInjection.stream())
            .filter(TestMetadataReader::isComponent)
            .map(field -> {
                final Class<?> tags = parseTag(field);
                return new GraphCandidate(field.getGenericType(), tags);
            })
            .collect(Collectors.toSet());

        final GraphMockitoContext mockitoContext = GraphMockitoContext.get(context);
        final Set<GraphModification> fieldMocks = Stream.concat(fieldsForInjection.stream(), outerFieldsForInjection.stream())
            .filter(TestMetadataReader::isMock)
            .map(f -> {
                Object fieldValue = null;
                if (isMockitoSpy(f) || isMockKSpyk(f)) {
                    fieldValue = context.getTestInstance()
                        .map(inst -> {
                            try {
                                f.setAccessible(true);
                                return f.get(inst);
                            } catch (IllegalAccessException e) {
                                final Class<?> tags = parseTag(f);
                                final GraphCandidate candidate = new GraphCandidate(f.getGenericType(), tags);
                                throw new ExtensionConfigurationException("Cannot read @Spy field: %s#%s (component: %s)"
                                    .formatted(f.getDeclaringClass().getName(), f.getName(), candidate), e);
                            }
                        })
                        .orElse(null);
                }

                return mockField(f, fieldValue, mockitoContext);
            })
            .collect(Collectors.toSet());

        final Set<GraphCandidate> constructorComponents = new HashSet<>();
        final Set<GraphModification> constructorMocks = new HashSet<>();
        if (initializeOrigin == InitializeOrigin.CONSTRUCTOR) {
            var constructor = testClass.getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            for (Parameter parameter : constructor.getParameters()) {
                if (isComponent(parameter)) {
                    var tag = parseTag(parameter);
                    var type = parameter.getParameterizedType();
                    constructorComponents.add(new GraphCandidate(type, tag));
                } else if (isMock(parameter)) {
                    constructorMocks.add(mockParameter(parameter, mockitoContext));
                }
            }
        }

        return new TestClassMetadata(testClass, fieldsForInjection, outerTestClass, outerFieldsForInjection,
            annotation, lifecycle, initializeOrigin, koraAppConfig,
            annotationCandidates, koraModulesCandidates,
            fieldComponents, fieldMocks,
            constructorComponents, constructorMocks);
    }

    static TestMethodMetadata readMethod(TestClassMetadata classMetadata, ExtensionContext context) {
        if (classMetadata.initializeOrigin() == InitializeOrigin.CONSTRUCTOR) {
            context.getTestMethod().ifPresent(method -> {
                if (Arrays.stream(method.getParameters()).anyMatch(TestMetadataReader::isCandidate)) {
                    throw new ExtensionConfigurationException("""
                        Cannot use @TestComponent or mock annotations on test method parameters after constructor injection initialized @KoraAppTest.

                        Fix:
                          Move these dependencies to constructor parameters or use field/method initialization instead.
                        """);
                }
            });
        }

        final GraphMockitoContext mockitoContext = GraphMockitoContext.get(context);
        final Set<GraphModification> parameterMocks = context.getTestMethod()
            .filter(method -> !method.isSynthetic())
            .stream()
            .flatMap(m -> Stream.of(m.getParameters()))
            .filter(TestMetadataReader::isMock)
            .map(p -> mockParameter(p, mockitoContext))
            .collect(Collectors.toSet());

        if (classMetadata.lifecycle() == TestInstance.Lifecycle.PER_CLASS && !parameterMocks.isEmpty()) {
            throw new ExtensionConfigurationException("""
                Cannot inject mocks through test method parameters with TestInstance.Lifecycle.PER_CLASS.

                Problem:
                  One application graph is shared by all test methods, but method parameter mocks are method-specific.

                Fix:
                  Use TestInstance.Lifecycle.PER_METHOD or declare mocks as fields/constructor parameters.
                """);
        }

        final Set<GraphCandidate> parameterComponents = new HashSet<>();
        if (classMetadata.lifecycle() == TestInstance.Lifecycle.PER_METHOD) {
            if (classMetadata.initializeOrigin() == InitializeOrigin.METHOD) {
                for (var parameter : context.getRequiredTestMethod().getParameters()) {
                    if (isComponent(parameter)) {
                        var tag = parseTag(parameter);
                        var type = parameter.getParameterizedType();
                        parameterComponents.add(new GraphCandidate(type, tag));
                    }
                }
            }
        } else if (classMetadata.lifecycle() == TestInstance.Lifecycle.PER_CLASS) {
            for (var method : context.getRequiredTestClass().getDeclaredMethods()) {
                for (var parameter : method.getParameters()) {
                    if (isComponent(parameter)) {
                        var tag = parseTag(parameter);
                        var type = parameter.getParameterizedType();
                        parameterComponents.add(new GraphCandidate(type, tag));
                    }
                }
            }
        }

        final String methodName = context.getTestMethod().map(Method::getName).orElse(null);
        return new TestMethodMetadata(classMetadata, methodName, parameterComponents, parameterMocks);
    }

    private static Set<GraphCandidate> getKoraModulesCandidates(KoraAppTest annotation) {
        final Set<Class<?>> moduleInterfaces = Arrays.stream(annotation.modules())
            .filter(c -> {
                if (c.isInterface()) {
                    return true;
                } else {
                    throw new ExtensionConfigurationException("""
                        Invalid @KoraAppTest module:
                          %s

                        Problem:
                          Entries in @KoraAppTest(modules = ...) must be interfaces.

                        Fix:
                          Convert this module to an interface or remove it from modules.
                        """.formatted(c.getName()));
                }
            })
            .collect(Collectors.toSet());

        final Set<GraphCandidate> factoryCandidates = new HashSet<>();
        for (Class<?> module : moduleInterfaces) {
            final Method[] declaredMethods = module.getDeclaredMethods();
            final List<Method> factoryMethods;
            if (Arrays.stream(module.getAnnotations()).anyMatch(a -> a.annotationType().getName().equals("kotlin.Metadata"))) {
                // assume all kotlin interface methods are factories
                factoryMethods = Arrays.stream(declaredMethods).toList();
            } else {
                factoryMethods = Arrays.stream(declaredMethods)
                    .filter(Method::isDefault)
                    .toList();
            }

            for (Method factoryMethod : factoryMethods) {
                Type returnType = factoryMethod.getGenericReturnType();
                Tag tag = factoryMethod.getAnnotation(Tag.class);
                if (tag == null) {
                    factoryCandidates.add(new GraphCandidate(returnType));
                } else {
                    factoryCandidates.add(new GraphCandidate(returnType, tag.value()));
                }
            }
        }

        return factoryCandidates;
    }

    private static ExtensionConfigurationException constructorModifierError(Class<?> testClass, Class<?> modifierClass) {
        return new ExtensionConfigurationException("""
            Cannot use %s with @KoraAppTest constructor injection in:
              %s

            Problem:
              The application graph is created while resolving constructor parameters, before the test instance exists.
              %s requires that test instance.

            Fix:
              Use field or test method injection, or remove %s.
            """.formatted(modifierClass.getSimpleName(), testClass.getName(), modifierClass.getSimpleName(), modifierClass.getSimpleName()));
    }

    static Object getOuterClassFromNested(Object nestedInstance) {
        var nestedClass = nestedInstance.getClass();
        return Arrays.stream(nestedClass.getDeclaredFields())
            .filter(f -> f.getType().equals(nestedClass.getDeclaringClass()))
            .findFirst()
            .map(f -> {
                try {
                    f.setAccessible(true);
                    return f.get(nestedInstance);
                } catch (IllegalAccessException e) {
                    throw new ExtensionConfigurationException("Cannot access parent test instance for @Nested class: " + nestedClass.getName(), e);
                }
            })
            .orElseThrow(() -> new ExtensionConfigurationException("Cannot find parent test instance field for @Nested class: " + nestedClass.getName()));
    }

    @Nullable
    static Class<?> parseTag(AnnotatedElement object) {
        final Annotation[] annotations = object.getDeclaredAnnotations();
        for (Annotation annotation : annotations) {
            if (annotation.annotationType().equals(Tag.class)) {
                return ((Tag) annotation).value();
            }
        }

        for (Annotation annotation : annotations) {
            final Tag metaTag = annotation.annotationType().getAnnotation(Tag.class);
            if (metaTag != null) {
                return metaTag.value();
            }
        }
        return null;
    }

    static boolean isCandidate(AnnotatedElement element) {
        return element.getAnnotation(TestComponent.class) != null;
    }

    static boolean isFieldInjectionCandidate(Field field) {
        return !field.isSynthetic()
               && isCandidate(field)
               && !isKotlinConstructorParameterField(field);
    }

    private static boolean isKotlinConstructorParameterField(Field field) {
        if (!Modifier.isFinal(field.getModifiers())
            || !Arrays.stream(field.getDeclaringClass().getAnnotations()).anyMatch(a -> a.annotationType().getName().equals("kotlin.Metadata"))) {
            return false;
        }

        return Arrays.stream(field.getDeclaringClass().getDeclaredConstructors())
            .flatMap(c -> Arrays.stream(c.getParameters()))
            .filter(TestMetadataReader::isCandidate)
            .anyMatch(p -> p.isNamePresent()
                           && p.getName().equals(field.getName())
                           && p.getType().equals(field.getType()));
    }

    private static boolean isComponent(AnnotatedElement element) {
        return isCandidate(element) && !isAnnotatedAsMock(element);
    }

    private static boolean isMock(AnnotatedElement element) {
        return isCandidate(element) && isAnnotatedAsMock(element);
    }

    private static boolean isAnnotatedAsMock(AnnotatedElement element) {
        return isMockitoMock(element) || isMockitoSpy(element) || isMockKMock(element) || isMockKSpyk(element);
    }

    private static boolean isMockitoMock(AnnotatedElement element) {
        return getAnnotation(element, "org.mockito.Mock").isPresent();
    }

    private static boolean isMockitoSpy(AnnotatedElement element) {
        return getAnnotation(element, "org.mockito.Spy").isPresent();
    }

    private static boolean isMockKMock(AnnotatedElement element) {
        return getAnnotation(element, "io.mockk.impl.annotations.MockK").isPresent();
    }

    private static boolean isMockKSpyk(AnnotatedElement element) {
        return getAnnotation(element, "io.mockk.impl.annotations.SpyK").isPresent();
    }

    private static Optional<Annotation> getAnnotation(AnnotatedElement element, String annotationName) {
        Stream<Annotation> annotations = Arrays.stream(element.getAnnotations());

        // if kotlin.reflect is in classpath and the given element is a field,
        // then we should also check property annotations
        if (MockUtils.haveKotlinReflect()) {
            if (element instanceof Field field) {
                var prop = kotlin.reflect.jvm.ReflectJvmMapping.getKotlinProperty(field);
                if (prop != null) {
                    annotations = Stream.concat(annotations, prop.getAnnotations().stream());
                }
            }
        }

        return annotations
            .filter(a -> a.annotationType().getCanonicalName().equals(annotationName))
            .findFirst();
    }

    private static GraphModification mockField(Field field, Object fieldValue, GraphMockitoContext mockitoContext) {
        if (KoraAppGraph.class.isAssignableFrom(field.getType())) {
            throw graphMockError("field " + field.getDeclaringClass().getName() + "#" + field.getName(), KoraAppGraph.class);
        }
        if (Graph.class.isAssignableFrom(field.getType())) {
            throw graphMockError("field " + field.getDeclaringClass().getName() + "#" + field.getName(), Graph.class);
        }

        final Class<?> tags = parseTag(field);
        final GraphCandidate candidate = new GraphCandidate(field.getGenericType(), tags);

        if (isMockitoMock(field)) {
            return GraphMockitoMock.ofAnnotated(candidate, mockitoContext, field, field.getName());
        } else if (isMockitoSpy(field)) {
            return GraphMockitoSpy.ofField(candidate, mockitoContext, field, fieldValue);
        } else if (isMockKMock(field)) {
            return GraphMockkMock.ofAnnotated(candidate, field, field.getName());
        } else if (isMockKSpyk(field)) {
            return GraphMockkSpyk.ofField(candidate, field, fieldValue);
        } else {
            throw new ExtensionConfigurationException("Unsupported mocking annotation on field: "
                + field.getDeclaringClass().getName() + "#" + field.getName());
        }
    }

    private static GraphModification mockParameter(Parameter parameter, GraphMockitoContext mockitoContext) {
        if (KoraAppGraph.class.isAssignableFrom(parameter.getType())) {
            throw graphMockError("parameter " + parameter, KoraAppGraph.class);
        }
        if (Graph.class.isAssignableFrom(parameter.getType())) {
            throw graphMockError("parameter " + parameter, Graph.class);
        }

        final Class<?> tag = parseTag(parameter);
        final GraphCandidate candidate = new GraphCandidate(parameter.getParameterizedType(), tag);

        if (isMockitoMock(parameter)) {
            return GraphMockitoMock.ofAnnotated(candidate, mockitoContext, parameter, parameter.getName());
        } else if (isMockitoSpy(parameter)) {
            return GraphMockitoSpy.ofAnnotated(candidate, mockitoContext, parameter);
        } else if (isMockKMock(parameter)) {
            return GraphMockkMock.ofAnnotated(candidate, parameter, parameter.getName());
        } else if (isMockKSpyk(parameter)) {
            return GraphMockkSpyk.ofAnnotated(candidate, parameter, parameter.getName());
        } else {
            throw new ExtensionConfigurationException("Unsupported mocking annotation on parameter: " + parameter);
        }
    }

    private static ExtensionConfigurationException graphMockError(String declaration, Class<?> graphType) {
        return new ExtensionConfigurationException("""
            Cannot mock Kora graph object:
              %s

            Declaration:
              %s

            Fix:
              Inject %s directly without a mock annotation.
            """.formatted(graphType.getName(), declaration, graphType.getSimpleName()));
    }
}
