package io.koraframework.test.extension.junit5;

import io.koraframework.application.graph.*;
import io.koraframework.common.util.TimeUtils;
import io.koraframework.test.extension.junit5.TestMetadataReader.InitializeOrigin;
import io.koraframework.test.extension.junit5.TestMetadataReader.TestClassMetadata;
import io.koraframework.test.extension.junit5.TestMetadataReader.TestMethodMetadata;
import io.koraframework.test.extension.junit5.mockito.MockitoStrictness;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.*;
import org.junit.platform.commons.support.AnnotationSupport;
import org.junit.platform.commons.util.ReflectionUtils;
import org.mockito.quality.Strictness;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.lang.annotation.Annotation;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class KoraJUnit5Extension implements BeforeAllCallback, BeforeEachCallback, AfterAllCallback, AfterEachCallback, ParameterResolver {

    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(KoraJUnit5Extension.class);
    private static final Logger logger = LoggerFactory.getLogger(KoraJUnit5Extension.class);

    // Application class -> graph supplier
    private static final Map<Class<?>, Supplier<ApplicationGraphDraw>> GRAPH_SUPPLIER_MAP = new ConcurrentHashMap<>();

    static class KoraTestContext {

        @Nullable
        volatile TestGraph graph;
        @Nullable
        volatile TestClassMetadata metadata;
        final KoraAppTest annotation;
        final TestInstance.Lifecycle lifecycle;

        KoraTestContext(KoraAppTest annotation, TestInstance.Lifecycle lifecycle) {
            this.annotation = annotation;
            this.lifecycle = lifecycle;
        }
    }

    private static KoraTestContext getKoraTestContext(ExtensionContext context) {
        var storage = context.getStore(NAMESPACE);
        return storage.computeIfAbsent(KoraAppTest.class, (k -> {
            final KoraAppTest koraAppTest = findKoraAppTest(context)
                .orElseThrow(() -> new ExtensionConfigurationException("@KoraAppTest not found for: " + context.getRequiredTestClass()));

            var lifecycle = getLifecycle(context);
            return new KoraTestContext(koraAppTest, lifecycle);
        }), KoraTestContext.class);
    }

    private static TestInstance.Lifecycle getLifecycle(ExtensionContext context) {
        return context.getTestInstanceLifecycle().orElse(TestInstance.Lifecycle.PER_METHOD);
    }

    private void resetMocks(TestGraphContext graphInitialized) {
        logger.debug("Resetting mocks...");
        if (MockUtils.haveAnyMockEngine()) {
            for (var node : graphInitialized.graphDraw().getNodes()) {
                if (GraphUtils.isConditionFailed(graphInitialized.initializedGraph(), node)) {
                    continue;
                }
                var mockCandidate = graphInitialized.initializedGraph().get(node);
                if (mockCandidate instanceof Wrapped<?> w) {
                    MockUtils.resetIfMock(w.value());
                } else {
                    MockUtils.resetIfMock(mockCandidate);
                }
            }
        }
    }

    private void injectComponentsToFields(TestClassMetadata metadata, TestGraphContext graph, ExtensionContext context) {
        if (metadata.fieldsForInjection().isEmpty() && metadata.outerFieldsForInjection().isEmpty()) {
            return;
        }

        var testInstance = context.getTestInstance()
            .map(inst -> inst.getClass().isAnnotationPresent(Nested.class) && metadata.outerTestClass() == null
                ? TestMetadataReader.getOuterClassFromNested(inst) // when per class lifecycle, we need to find outer class
                : inst)
            .orElseThrow(() -> missingTestInstanceError(context));
        injectToInstanceFields(testInstance, metadata.fieldsForInjection(), graph, context);

        if (metadata.outerTestClass() != null && context.getRequiredTestClass().isAnnotationPresent(Nested.class)) {
            var outerTestInstance = context.getTestInstance()
                .map(TestMetadataReader::getOuterClassFromNested)
                .orElseThrow(() -> missingTestInstanceError(context));

            injectToInstanceFields(outerTestInstance, metadata.outerFieldsForInjection(), graph, context);
        }
    }

    private static void injectToInstanceFields(Object testInstance,
                                               List<Field> fieldsForInjection,
                                               TestGraphContext graphInitialized,
                                               ExtensionContext context) {
        for (var field : fieldsForInjection) {
            final Class<?> tag = TestMetadataReader.parseTag(field);
            final GraphCandidate candidate = new GraphCandidate(field.getGenericType(), tag);
            logger.debug("Looking for test method '{}' field '{}' inject candidate: {}",
                getTestMethodName(context), field.getName(), candidate);

            final Object component = graphInitialized.getComponent(candidate,
                "field " + field.getDeclaringClass().getName() + "#" + field.getName());
            injectToField(testInstance, field, component);
        }
    }

    private static void injectToField(Object testInstance, Field field, Object value) {
        if (Modifier.isStatic(field.getModifiers())) {
            throw new ExtensionConfigurationException("""
                Cannot inject @TestComponent into field:
                  %s#%s

                Problem:
                  Injected fields cannot be static.

                Fix:
                  Remove static or use constructor/method parameter injection.
                """.formatted(field.getDeclaringClass().getName(), field.getName()));
        }

        if (Modifier.isFinal(field.getModifiers())) {
            throw new ExtensionConfigurationException("""
                Cannot inject @TestComponent into field:
                  %s#%s

                Problem:
                  Injected fields cannot be final.

                Fix:
                  Remove final or use constructor injection.
                """.formatted(field.getDeclaringClass().getName(), field.getName()));
        }

        try {
            field.setAccessible(true);
            field.set(testInstance, value);
        } catch (Exception e) {
            throw new ExtensionConfigurationException("Cannot inject @TestComponent into field: %s#%s"
                .formatted(field.getDeclaringClass().getName(), field.getName()), e);
        }
    }

    public static KoraTestContext getInitializedKoraTestContext(InitializeOrigin initializeOrigin, ExtensionContext context) {
        var started = TimeUtils.started();

        var koraTestContext = getKoraTestContext(context);
        final boolean haveMetadata = koraTestContext.metadata != null;
        final boolean haveGraph = koraTestContext.graph != null;
        final boolean isReady = haveMetadata && haveGraph;
        final String testTarget = (koraTestContext.lifecycle == TestInstance.Lifecycle.PER_METHOD)
            ? "method '" + getTestMethodName(context) + "'"
            : "class '" + getTestClassName(context) + "'";

        if (!isReady) {
            logger.info("@KoraAppTest test {} context setup started...", testTarget);
        }

        var startedMeta = TimeUtils.started();
        if (!haveMetadata) {
            synchronized (koraTestContext) {
                if (koraTestContext.metadata == null) {
                    logger.debug("@KoraAppTest test class '{}' metadata scan started...", getTestClassName(context));

                    koraTestContext.metadata = TestMetadataReader.readClass(
                        koraTestContext.annotation, koraTestContext.lifecycle, initializeOrigin, context);
                    logger.debug("@KoraAppTest test class '{}' metadata scan took: {}",
                        getTestClassName(context), TimeUtils.tookForLogging(startedMeta));
                }
            }
        }

        var startedGraph = TimeUtils.started();
        if (!haveGraph) {
            synchronized (koraTestContext) {
                if (koraTestContext.graph == null) {
                    logger.debug("@KoraAppTest test {} graph generation started...", testTarget);

                    var graph = generateTestGraph(Objects.requireNonNull(koraTestContext.metadata), context);
                    koraTestContext.graph = graph;
                    boolean isSubNodeGraph = !graph.getNodes().isEmpty();
                    boolean isSubMockGraph = !graph.getMocks().isEmpty();
                    if (isSubNodeGraph && isSubMockGraph) {
                        logger.debug("@KoraAppTest test {} graph initialization started in 'subgraph' mode...\nSubgraph consist of @Root nodes: {}\nSubgraph consist of mocks: {}",
                            testTarget, graph.getNodes(), graph.getMocks());
                    } else if (isSubNodeGraph) {
                        logger.debug("@KoraAppTest test {} graph initialization started in 'subgraph' mode...\nSubgraph consist of @Root nodes: {}",
                            testTarget, graph.getNodes());
                    } else if (isSubMockGraph) {
                        logger.debug("@KoraAppTest test {} graph initialization started in 'subgraph' mode...\nSubgraph consist of mocks: {}",
                            testTarget, graph.getMocks());
                    } else {
                        logger.debug("@KoraAppTest test {} graph initialization started in 'full graph' mode with all @Root nodes...", testTarget);
                    }

                    graph.initialize();

                    final String mode = isSubNodeGraph || isSubMockGraph
                        ? "subgraph"
                        : "full graph";

                    logger.debug("@KoraAppTest test {} graph initialization in '{}' mode took: {}",
                        testTarget, mode, TimeUtils.tookForLogging(startedGraph));
                }
            }
        }
        var graph = Objects.requireNonNull(koraTestContext.graph);

        if (!isReady) {
            List<Node<?>> nodes = graph.initialized().graphDraw().getNodes();
            if (!graph.getMocks().isEmpty() || !graph.getNodes().isEmpty()) {
                logger.info("@KoraAppTest test {} context setup in '{}' mode for '{}' nodes took: {}",
                    testTarget, "subgraph", nodes.size(), TimeUtils.tookForLogging(started));
            } else {
                logger.info("@KoraAppTest test {} context setup in '{}' mode for all '{}' nodes took: {}",
                    testTarget, "full graph", nodes.size(), TimeUtils.tookForLogging(started));
            }
        }

        return koraTestContext;
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        MDC.clear();

        Class<?> testClass = context.getRequiredTestClass();
        if (testClass.isAnnotationPresent(Nested.class)) {
            var storage = context.getStore(NAMESPACE);
            var koraTestContext = storage.get(KoraAppTest.class, KoraTestContext.class);
            if (koraTestContext != null) {
                final List<Field> fieldsForInjection = ReflectionUtils.findFields(testClass,
                    TestMetadataReader::isFieldInjectionCandidate,
                    ReflectionUtils.HierarchyTraversalMode.TOP_DOWN);

                if (!fieldsForInjection.isEmpty()) {
                    throw new ExtensionConfigurationException("""
                        Cannot inject @TestComponent fields into @Nested class:
                          %s

                        Problem:
                          Outer test uses TestInstance.Lifecycle.PER_CLASS and its application graph is already initialized.
                          Nested class fields cannot change that graph's initialization context.

                        Fix:
                          Use TestInstance.Lifecycle.PER_METHOD on the outer test or move injection fields to the outer class.
                        """.formatted(testClass.getName()));
                }
            }
        }

        var lifecycle = getLifecycle(context);
        if (lifecycle == TestInstance.Lifecycle.PER_CLASS) {
            // prepare and inject same context per class to share it across test methods
            getKoraTestContext(context);
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        MDC.clear();

        var koraTestContext = getInitializedKoraTestContext(InitializeOrigin.METHOD, context);
        if (koraTestContext.lifecycle == TestInstance.Lifecycle.PER_CLASS) {
            resetMocks(koraTestContext.graph.initialized()); // may be skip reset and pass it completely on user
        }
        injectComponentsToFields(koraTestContext.metadata, koraTestContext.graph.initialized(), context);
    }

    @Override
    public void afterEach(ExtensionContext context) {
        var koraTestContext = getKoraTestContext(context);
        var mockitoContext = GraphMockitoContext.remove(context);

        if (koraTestContext.lifecycle == TestInstance.Lifecycle.PER_METHOD) {
            if (koraTestContext.graph != null) {
                var lock = koraTestContext.graph;
                synchronized (lock) {
                    if (koraTestContext.graph.status() == TestGraph.Status.INITIALIZED) {
                        logger.debug("@KoraAppTest test method '{}' cleanup started...",
                            getTestMethodName(context));

                        var started = TimeUtils.started();
                        koraTestContext.graph.close();
                        koraTestContext.graph = null;
                        logger.info("@KoraAppTest test method '{}' cleanup took: {}",
                            getTestMethodName(context), TimeUtils.tookForLogging(started));
                    }
                }
            }
        }

        if (mockitoContext != null && !mockitoContext.isEmpty()) {
            var reporter = new MockitoUnusedStubbingReporter(mockitoContext, findStrictness(context));
            reporter.reportUnused(context);
        }
    }

    @Override
    public void afterAll(ExtensionContext context) {
        var koraTestContext = getKoraTestContext(context);
        if (koraTestContext.lifecycle == TestInstance.Lifecycle.PER_CLASS) {
            // check if created graph test class equal current test class (so nested class won't close upper class lifecycle graph)
            if (koraTestContext.graph != null
                && (koraTestContext.metadata.outerTestClass() == null && !context.getRequiredTestClass().isAnnotationPresent(Nested.class))
                && koraTestContext.metadata.testClass().equals(context.getRequiredTestClass())) {
                var lock = koraTestContext.graph;
                synchronized (lock) {
                    if (koraTestContext.graph.status() == TestGraph.Status.INITIALIZED) {
                        logger.debug("@KoraAppTest test class '{}' cleanup started...",
                            getTestClassName(context));

                        var started = TimeUtils.started();
                        koraTestContext.graph.close();
                        logger.info("@KoraAppTest test class '{}' cleanup took: {}",
                            getTestClassName(context), TimeUtils.tookForLogging(started));
                    }
                }
            }
        }
    }

    private static Optional<KoraAppTest> findKoraAppTest(ExtensionContext context) {
        return findAnnotation(context, KoraAppTest.class);
    }

    private static Optional<MockitoStrictness> findMockStrictness(ExtensionContext context) {
        return findAnnotation(context, MockitoStrictness.class);
    }

    private static <A extends Annotation> Optional<A> findAnnotation(ExtensionContext context, Class<A> annotationClass) {
        Optional<ExtensionContext> current = Optional.of(context);
        while (current.isPresent()) {
            var testClass = current.get().getTestClass();
            if (testClass.isEmpty()) {
                return Optional.empty();
            }
            var requiredTestClass = testClass.get();
            while (!requiredTestClass.equals(Object.class)) {
                final Optional<A> annotation = AnnotationSupport.findAnnotation(requiredTestClass, annotationClass);
                if (annotation.isPresent()) {
                    return annotation;
                }
                requiredTestClass = requiredTestClass.getSuperclass();
            }
            current = current.get().getParent();
        }
        return Optional.empty();
    }

    private Strictness findStrictness(ExtensionContext context) {
        return findMockStrictness(context).map(MockitoStrictness::value).orElse(Strictness.WARN);
    }

    @Override
    public boolean supportsParameter(ParameterContext parameterContext, ExtensionContext context) throws ParameterResolutionException {
        return TestMetadataReader.isCandidate(parameterContext.getParameter())
            || parameterContext.getParameter().getType().equals(KoraAppGraph.class)
            || parameterContext.getParameter().getType().equals(Graph.class);
    }

    @Override
    public Object resolveParameter(ParameterContext parameterContext, ExtensionContext context) throws ParameterResolutionException {
        var koraTestContext = getInitializedKoraTestContext(InitializeOrigin.CONSTRUCTOR, context);
        var graphCandidate = getGraphCandidate(parameterContext);

        if (parameterContext.getDeclaringExecutable() instanceof Constructor<?>) {
            logger.debug("Looking for test class '{}' constructor parameter '{}' inject candidate: {}",
                getTestClassName(context), parameterContext.getParameter().getName(), graphCandidate);
        } else {
            logger.debug("Looking for test method '{}' parameter '{}' inject candidate: {}",
                getTestMethodName(context), parameterContext.getParameter().getName(), graphCandidate);
        }

        var parameter = parameterContext.getParameter();
        var executable = parameterContext.getDeclaringExecutable();
        var injectionPoint = "parameter '" + parameter.getName() + "' of "
                             + executable.getDeclaringClass().getName() + "#" + executable.getName();
        return koraTestContext.graph.initialized().getComponent(graphCandidate, injectionPoint);
    }

    private static String getTestClassName(ExtensionContext context) {
        Class<?> testClass = context.getRequiredTestClass();
        String packageName = testClass.getPackageName();
        return (packageName.isBlank())
            ? testClass.getSimpleName()
            : testClass.getCanonicalName().substring(packageName.length() + 1);
    }

    private static String getTestMethodName(ExtensionContext context) {
        final String methodName = context.getTestMethod()
            .map(m -> m.getName() + Arrays.stream(m.getParameters())
                .map(p -> p.getType().getSimpleName())
                .collect(Collectors.joining(", ", "(", ")")))
            .orElse(context.getDisplayName());

        return getTestClassName(context) + "#" + methodName;
    }

    private static List<GraphModification> getGraphModifications(TestMethodMetadata metadata, ExtensionContext context) {
        var mockComponentFromParameters = metadata.parameterMocks();
        var mockComponentFromFields = metadata.classMetadata().fieldMocks();
        var mockComponentFromConstructor = metadata.classMetadata().constructorMocks();

        var mocks = new HashSet<>(mockComponentFromParameters);
        mocks.addAll(mockComponentFromFields);
        mocks.addAll(mockComponentFromConstructor);

        final KoraGraphModification koraGraphModification = context.getTestInstance()
            .filter(inst -> inst instanceof KoraAppTestGraphModifier)
            .map(inst -> ((KoraAppTestGraphModifier) inst).graph())
            .orElseGet(KoraGraphModification::create);

        var graphModifications = new ArrayList<>(koraGraphModification.getModifications());
        graphModifications.addAll(mocks);
        return graphModifications;
    }

    private static GraphCandidate getGraphCandidate(ParameterContext parameterContext) {
        final Type parameterType = parameterContext.getParameter().getParameterizedType();
        final Class<?> tag = TestMetadataReader.parseTag(parameterContext.getParameter());
        return new GraphCandidate(parameterType, tag);
    }

    private static Set<GraphCandidate> scanGraphRoots(TestMethodMetadata metadata) {
        final Set<GraphCandidate> components = metadata.getComponents();
        final Set<GraphCandidate> mocks = metadata.getMocks();
        final Set<GraphCandidate> spies = metadata.getSpy();

        for (GraphCandidate mock : mocks) {
            if (components.contains(mock)) {
                throw new ExtensionConfigurationException("@TestComponent cannot be declared as both component and mock: " + mock);
            }
        }

        for (GraphCandidate spy : spies) {
            if (components.contains(spy)) {
                throw new ExtensionConfigurationException("@TestComponent cannot be declared as both component and spy: " + spy);
            } else if (mocks.contains(spy)) {
                throw new ExtensionConfigurationException("@TestComponent cannot be declared as both mock and spy: " + spy);
            }
        }

        var mockGraphComponents = Stream.of(
                metadata.classMetadata().fieldMocks(),
                metadata.parameterMocks(),
                metadata.classMetadata().constructorMocks())
            .flatMap(Collection::stream)
            .filter(m -> {
                if (components.isEmpty() || components.stream().allMatch(KoraJUnit5Extension::isGraph)) {
                    return m instanceof GraphMockitoSpy spy && spy.isSpyGraph()
                        || m instanceof GraphMockkSpyk spyk && spyk.isSpyGraph();
                }

                return true;
            })
            .map(GraphModification::candidate)
            .collect(Collectors.toSet());

        var result = new HashSet<>(components);
        result.addAll(mockGraphComponents);
        return result;
    }

    private static boolean isGraph(GraphCandidate candidate) {
        return candidate.type() instanceof Class<?> cl
            && (KoraAppGraph.class.isAssignableFrom(cl) || Graph.class.isAssignableFrom(cl));
    }

    @SuppressWarnings("unchecked")
    private static TestGraph generateTestGraph(TestClassMetadata classMetadata, ExtensionContext context) {
        var applicationClass = classMetadata.annotation().value();
        long started = TimeUtils.started();
        var graphSupplier = GRAPH_SUPPLIER_MAP.computeIfAbsent(applicationClass, k -> {
            try {
                var clazz = applicationClass.getClassLoader().loadClass(applicationClass.getName() + "Graph");
                if (!Supplier.class.isAssignableFrom(clazz)) {
                    throw new ExtensionConfigurationException("Generated Kora application graph does not implement Supplier: " + clazz.getName());
                }
                var constructors = (Constructor<? extends Supplier<? extends ApplicationGraphDraw>>[]) clazz.getConstructors();
                if (constructors.length == 0) {
                    throw new ExtensionConfigurationException("Generated Kora application graph has no public constructor: " + clazz.getName());
                }
                var supplier = (Supplier<ApplicationGraphDraw>) constructors[0].newInstance();
                logger.info("@KoraApp application '{}' graph class loading took: {}", applicationClass.getSimpleName(), TimeUtils.tookForLogging(started));
                return supplier;
            } catch (ClassNotFoundException e) {
                throw new ExtensionConfigurationException(missingApplicationGraphMessage(applicationClass), e);
            } catch (ExtensionConfigurationException e) {
                throw e;
            } catch (LinkageError e) {
                throw new ExtensionConfigurationException("Cannot link generated Kora application graph: "
                    + applicationClass.getName() + "Graph. Check generated sources and runtime dependencies.", e);
            } catch (Exception e) {
                throw new ExtensionConfigurationException("Cannot instantiate generated Kora application graph: "
                    + applicationClass.getName() + "Graph", e);
            }
        });

        var methodMetadata = TestMetadataReader.readMethod(classMetadata, context);
        var graphDraw = graphSupplier.get().copy();

        var roots = scanGraphRoots(methodMetadata);
        var nodesForSubGraph = roots.stream()
            .flatMap(component -> GraphUtils.findNodeByTypeOrAssignable(graphDraw, component).stream())
            .collect(Collectors.toSet());

        var mockCandidates = methodMetadata.getGraphMockCandidates(m -> m instanceof GraphMockitoMock
            || m instanceof GraphMockkMock
            || m instanceof GraphMockitoSpy spy && !spy.isSpyGraph()
            || m instanceof GraphMockkSpyk spyk && !spyk.isSpyGraph());

        var mocks = new ArrayList<Node<?>>();
        for (GraphCandidate mockCandidate : mockCandidates) {
            var mockNodes = GraphUtils.findNodeByTypeOrAssignable(graphDraw, mockCandidate);
            mocks.addAll(mockNodes);
        }

        final ApplicationGraphDraw subGraph;
        if (nodesForSubGraph.isEmpty()) {
            if (mocks.isEmpty()) {
                subGraph = graphDraw;
            } else {
                subGraph = graphDraw.subgraph(mocks, graphDraw.getNodes());
            }
        } else {
            subGraph = graphDraw.subgraph(mocks, nodesForSubGraph);
        }

        var graphModifications = getGraphModifications(methodMetadata, context);
        for (GraphModification modification : graphModifications) {
            modification.accept(subGraph);
        }

        return new TestGraph(subGraph, methodMetadata, List.copyOf(nodesForSubGraph), mocks);
    }

    static String missingApplicationGraphMessage(Class<?> applicationClass) {
        var applicationClassName = applicationClass.getName();
        return """
            Cannot find generated Kora application graph for:
              %s

            The @KoraApp test application graph was not generated or cannot include its
            parent application.

            Check both processor configurations:

            1. Test application is declared in src/test.
               Enable the processor for the test source set:

               Kotlin:
                 kspTest("io.koraframework:symbol-processors:${property("koraVersion")}")

               Java:
                 testAnnotationProcessor("io.koraframework:annotation-processors")

            2. Test application extends the main application.
               Generate the main application as a Kora submodule:

               Kotlin:
                 ksp {
                     arg("kora.app.submodule.enabled", "true")
                 }

               Java:
                 compileJava {
                     options.compilerArgs += [
                         "-Akora.app.submodule.enabled=true"
                     ]
                 }

            Expected generated artifacts include:
              - %sGraph from the test processor;
              - the main application submodule implementation.

            Also inspect:
              - kspKotlin / compileJava;
              - kspTestKotlin / compileTestJava;
              - build/generated for the missing generated classes.
            """.formatted(applicationClassName, applicationClassName);
    }

    private static ExtensionConfigurationException missingTestInstanceError(ExtensionContext context) {
        return new ExtensionConfigurationException("Cannot access test instance for @TestComponent field injection: "
            + context.getRequiredTestClass().getName());
    }
}
