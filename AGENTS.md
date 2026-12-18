# Kora: guide for contributors and coding agents

Kora is a compile-time framework for Java and Kotlin. Java annotation processors and Kotlin KSP symbol processors generate the code an application runs; there is no runtime reflection. Every change ships to every application built on Kora, so a change here is narrow, proven by a test or a stated check, and explains why its solution was chosen.

## Build and test

- The build needs JDK 25 (the Gradle toolchain in `build.gradle`); use the Gradle wrapper.
- Modules are listed in `settings.gradle`, and a Gradle path follows the directory: `./gradlew :json:json-annotation-processor:test --tests '*EnumTest'`.
- CI splits modules into buckets in `gradle/ci-tests.gradle` and runs `classes-<bucket>`, `javadoc-<bucket>`, `testClasses-<bucket>` and `test-<bucket>`. Annotation processors go to `codegen-java`, symbol processors and KSP extensions to `codegen-kotlin`, and modules not listed by name to `other`. Javadoc is part of CI, so run `javadoc-<bucket>` for every bucket you touch.
- Database, Kafka and Redis tests start containers through the JUnit extensions in `internal/test-*`, so Docker must be running.
- Generated code compiles without warnings in both languages. The processor test kits let warnings pass and do not print them, so check for them in your test: `compileResult.warnings()` in an `AbstractAnnotationProcessorTest`, and `allWarningsAsErrors = true` in an `AbstractSymbolProcessorTest`, where it is off by default.

## Java and Kotlin are one feature

Each compile-time feature exists twice: a Java annotation processor (`*-annotation-processor`) and a KSP symbol processor (`*-symbol-processor`). Users of either language see the same behaviour.

- A fix in one processor goes into its pair in the same PR, with a test on each side the PR changes. When one side is unaffected, the PR description says why.
- When the two processors disagree, decide which behaviour is correct and fix the other one; the PR description explains why that side is the reference.

## Shape of a change

- Start from a reproduction on current master: the smallest input that shows the problem. It tells you whether the problem still exists, and it becomes the test.
- One problem per PR. Before opening one, check that no open PR already changes the same code.
- Any problem may be solved in a PR, as long as the PR explains why its solution was chosen over the alternatives and what that means for users. This reasoning matters most when the change:
  - adds or removes public API, a configuration key or a generator option;
  - changes the application graph, component lifecycle or refresh;
  - turns a valid input into an error, or narrows a generated type, where correct generated code for that input is the alternative to beat.
- Reuse what exists: shared helpers in the module, the test kits and fixtures, existing config types. Search before adding a helper.
- When a processor or generator has to ignore part of its input, it logs a warning that names what is ignored and why.
- A change in behaviour that breaks existing users carries a `Breaking:` sentence in its commit message and PR description.

## Tests

Tests protect behaviour that users rely on and nothing else covers yet.

- Before writing a test, find the tests that already exercise the code path. Add a case only for behaviour they leave uncovered, next to the tests of the same feature.
- A test compiles user source with the processor, runs the generated code or calls the runtime API, and asserts the result. It fails without the fix.
- Build it from what the module's tests already use: the test kits (`AbstractAnnotationProcessorTest`, `AbstractSymbolProcessorTest`), fixtures and test dependencies.
- The maintainers remove tests that repeat existing coverage, that pin implementation details (a modifier in generated code, the method list of a config interface, a compiler flag), that break on an unrelated change, or that need new test dependencies or hand-written fakes of a third-party client. When a behaviour test for a small fix would need such scaffolding, ship the fix and state in the PR how it was verified.

## Writing framework code

Follow the shape of the closest existing module; the classes named below are the references.

### Components and modules

- A feature exposes its components from a `*Module` interface through `default` factory methods, and anything a user may replace is `@DefaultComponent` (`GrpcServerModule`).
- A feature with several configured instances goes through a factory module: a `@FactoryModule` method returns `new XFactoryModule("<config path>")`, and what each instance produces and consumes is tagged `@Tag(Tag.Factory.class)` (`JdbcDatabaseModule`, `JdbcDatabaseFactoryModule`).
- Long-lived servers are `@Root` and take their config and handlers as `ValueOf<T>`, so a config refresh does not recreate them (`UndertowHttpServerFactoryModule`, `GrpcServerFactoryModule`). Collections of user components are taken as `All<ValueOf<T>>`, so refreshing one item does not recreate the others (`QuartzModule`).
- A component that owns a resource implements `Lifecycle`, creating it in `init()` and closing it in `release()`, plus `Wrapped<T>` when users need the underlying client (`OkHttpClientWrapper`, `JdbcDataSource`). A third-party object without a Kora class is returned as `LifecycleWrapper<T>` (`NettyModule`).
- Users reach the builder of an underlying library through an optional `@Nullable Configurer<Builder>`, applied after Kora's own settings (`OkHttpClientWrapper`).
- Servers and connection pools implement `ReadinessProbe`, stop within the configured `shutdownWait()`, and log start and stop with `TimeUtils.tookForLogging` (`UndertowHttpServer`, `GrpcServer`).
- Contracts are synchronous and blocking, and work runs on virtual threads. Coroutines lose the context Kora keeps in `ScopedValue`, so new code adds no `suspend` support; repositories, HTTP clients and controllers, S3 clients and scheduled jobs already reject `suspend` with an error.
- Errors of an underlying library reach users as the module's own unchecked exceptions (`HttpClientException` and its subclasses).

### Configuration

- A module's config is an interface annotated `@ConfigMapper`, bound in the module from a literal camelCase path such as `scheduling.jdk` or `httpServer.system` (`SchedulingJdkModule`).
- A default value is a `default` method, a required key is abstract, and an optional key without a default is `@Nullable`. Time is `Duration` and byte sizes are `Size` (`HttpServerConfig`).
- Config values are validated in code with an `IllegalArgumentException` that names the component and the property (`CircuitBreakerConfig`).

### Telemetry

- A module has an `XTelemetryFactory` interface in its `telemetry` package and a `DefaultXTelemetryFactory` in `telemetry.impl`. The factory decides at creation which signals are on (the dependency is present and the config says `enabled()`), and returns the module's no-op telemetry when none is (`DefaultDatabaseTelemetryFactory`). The module's telemetry config extends `TelemetryConfig`.
- Metric, span and attribute names come from the OpenTelemetry semantic conventions (`io.opentelemetry.semconv` constants); Kora-specific names carry the module prefix (`resilient.`, `cache.`). Tag values have bounded cardinality: a route template, an exception class name.
- Logs give a summary at INFO, headers at DEBUG and bodies at TRACE, with the level checked before the message is built; sensitive headers and query parameters are masked through the telemetry config.

### Public API and style

- Comments in Kora are documentation: Javadoc and KDoc on classes and methods. The code itself shows what it does, so it carries no comments that narrate it. The history of a bug and the reasoning behind a fix go in the commit message and the PR description.
- Modules are `@NullMarked` (on `module-info.java`, or on `package-info.java` where a module has none), and nullable types carry jspecify `@Nullable`.
- An interface `X` comes with `DefaultX`, `NoopX` and `XFactory`; implementation details live in a non-exported `internal` package (`GraphImpl`). Value types are records, alternatives are sealed interfaces, static factories are named `of(...)`, and the slf4j logger field is `logger`.

### Processors

- A Java processor extends `AbstractKoraProcessor`; a KSP processor extends `BaseSymbolProcessor` and implements `processRound` and, for the last round, `finishProcessing`.
- A user error is a `ProcessingErrorException` that points at the element, and its message ends with a `Fix:` block saying what to change.
- Generated type names come from `NameUtils.generatedType` (Java) and `generatedClass` (KSP), and every generated type carries `@Generated` through `AnnotationUtils.generated(...)` or `TypeSpec.Builder.generated(...)`.
- A type that does not resolve yet is deferred to the next round rather than reported.
- KSP code resolves type references with `resolveToUnderlying()`, so typealiases work.
- An aspect is a `KoraAspect` with a `KoraAspectFactory` registered through `ServiceLoader`, in both the annotation processor and the symbol processor.

## Commits and pull requests

Pull requests are squash-merged: the PR title becomes the commit subject, and the messages of the branch commits become its body. Every commit message in the branch has the form `Type(scope): description`.

- `Type(scope): what works after the change`, one sentence, with code identifiers in backticks: ``Fixed(mapstruct): `@Tag` on a MapStruct `@Mapper` is honored when injecting the mapper``.
- Types: `Added`, `Fixed`, `Improved`, `Removed`, `Refactored`, `Optimized`, `Updated`.
- In the PR title, the scope is the area of the change, and a processor module takes the scope of its area: `database`, not `database-annotation-processor`. Several areas are separated by commas. Branch commits may name the exact module.
- The PR description gives the problem as a user sees it (a minimal input and what happens), the cause, the fix and why it was chosen over the alternatives, how it is tested, and `Breaking:` when it applies.
- CI is green before review is requested.
