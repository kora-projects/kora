# Writing framework code

Follow the shape of the closest existing module; the classes named below are the references.

## Components and modules

- A feature exposes its components from a `*Module` interface through `default` factory methods, and anything a user may replace is `@DefaultComponent` (`GrpcServerModule`).
- A feature with several configured instances goes through a factory module: a `@FactoryModule` method returns `new XFactoryModule("<config path>")`, and what each instance produces and consumes is tagged `@Tag(Tag.Factory.class)` (`JdbcDatabaseModule`, `JdbcDatabaseFactoryModule`).
- Long-lived servers are `@Root` and take their config and handlers as `ValueOf<T>`, so a config refresh does not recreate them (`UndertowHttpServerFactoryModule`, `GrpcServerFactoryModule`). Collections of user components are taken as `All<ValueOf<T>>`, so refreshing one item does not recreate the others (`QuartzModule`).
- A component that owns a resource implements `Lifecycle`, creating it in `init()` and closing it in `release()`, plus `Wrapped<T>` when users need the underlying client (`OkHttpClientWrapper`, `JdbcDataSource`). A third-party object without a Kora class is returned as `LifecycleWrapper<T>` (`NettyModule`).
- Users reach the builder of an underlying library through an optional `@Nullable Configurer<Builder>`, applied after Kora's own settings (`OkHttpClientWrapper`).
- Servers and connection pools implement `ReadinessProbe`, stop within the configured `shutdownWait()`, and log start and stop with `TimeUtils.tookForLogging` (`UndertowHttpServer`, `GrpcServer`).
- Contracts are synchronous and blocking, and work runs on virtual threads. Coroutines lose the context Kora keeps in `ScopedValue`, so new code adds no `suspend` support; repositories, HTTP clients and controllers, S3 clients and scheduled jobs already reject `suspend` with an error.
- Errors of an underlying library reach users as the module's own unchecked exceptions (`HttpClientException` and its subclasses).

## Configuration

- A module's config is an interface annotated `@ConfigMapper`, bound in the module from a literal camelCase path such as `scheduling.jdk` or `httpServer.system` (`SchedulingJdkModule`).
- A default value is a `default` method, a required key is abstract, and an optional key without a default is `@Nullable`. Time is `Duration` and byte sizes are `Size` (`HttpServerConfig`).
- Config values are validated in code with an `IllegalArgumentException` that names the component and the property (`CircuitBreakerConfig`).

## Telemetry

- A module has an `XTelemetryFactory` interface in its `telemetry` package and a `DefaultXTelemetryFactory` in `telemetry.impl`. The factory decides at creation which signals are on (the dependency is present and the config says `enabled()`), and returns the module's no-op telemetry when none is (`DefaultDatabaseTelemetryFactory`). The module's telemetry config extends `TelemetryConfig`.
- Metric, span and attribute names come from the OpenTelemetry semantic conventions (`io.opentelemetry.semconv` constants); Kora-specific names carry the module prefix (`resilient.`, `cache.`). Tag values have bounded cardinality: a route template, an exception class name.
- Logs give a summary at INFO, headers at DEBUG and bodies at TRACE, with the level checked before the message is built; sensitive headers and query parameters are masked through the telemetry config.

## Public API and style

- Comments in Kora are documentation: Javadoc and KDoc on classes and methods. The code itself shows what it does, so it carries no comments that narrate it. The history of a bug and the reasoning behind a fix go in the commit message and the PR description.
- Modules are `@NullMarked` (on `module-info.java`, or on `package-info.java` where a module has none), and nullable types carry jspecify `@Nullable`.
- An interface `X` comes with `DefaultX`, `NoopX` and `XFactory`; implementation details live in a non-exported `internal` package (`GraphImpl`). Value types are records, alternatives are sealed interfaces, static factories are named `of(...)`, and the slf4j logger field is `logger`.

## Processors

- A Java processor extends `AbstractKoraProcessor`; a KSP processor extends `BaseSymbolProcessor` and implements `processRound` and, for the last round, `finishProcessing`.
- A user error is a `ProcessingErrorException` that points at the element, and its message ends with a `Fix:` block saying what to change.
- Generated type names come from `NameUtils.generatedType` (Java) and `generatedClass` (KSP), and every generated type carries `@Generated` through `AnnotationUtils.generated(...)` or `TypeSpec.Builder.generated(...)`.
- A type that does not resolve yet is deferred to the next round rather than reported.
- KSP code resolves type references with `resolveToUnderlying()`, so typealiases work.
- An aspect is a `KoraAspect` with a `KoraAspectFactory` registered through `ServiceLoader`, in both the annotation processor and the symbol processor.
