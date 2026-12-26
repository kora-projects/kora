# OpenAPI generator

The `kora` generator (`KoraCodegen`) has four modes, listed in `CodegenMode`: `java-client`, `java-server`, `kotlin-client` and `kotlin-server`. Java generators live in `src/main/java/.../generator/javagen`, Kotlin generators in `src/main/kotlin/.../generator/kotlingen`, and the two sets mirror each other.

- A change covers every mode it applies to. Models, naming and schema handling reach all four modes; a client or server change reaches both languages. Say which modes you checked and why any mode is left out.
- Logic both languages need (type mapping, naming, media types, discriminators, forms) lives in `AbstractGenerator` and `KoraCodegen`. Search there before writing a helper inside one generator.
- Options are declared and parsed in `CodegenParams`. A new option is public API: its PR explains why the option is needed, its default, and why the default behaviour alone is not enough.

## Tests

- Specs live in `src/test/resources/example/`. The matrix, where every spec is generated and compiled in every mode, is the `files` array in `BaseOpenapiTest.generateParams()`; option variants are added there by spec name. Specs outside the array serve focused tests only.
- Java matrix tests compile one spec per test. Kotlin matrix tests compile the whole matrix in batches and recompile a failing batch spec by spec; a Kotlin matrix test fails when its spec is missing from the array. Each spec in the matrix costs one generate-and-compile run per mode.
- Focused tests live in `HttpClientJavaOpenapiTest`, `HttpServerJavaOpenapiTest`, `HttpClientKotlinOpenapiTest` and `HttpServerKotlinOpenapiTest`. Add a case for the changed behaviour to the class of every mode the change touches. Asserting on generated source text is common here; compiling and loading the generated classes proves more.
- Kotlin tests check generated sources for warnings with `assertNoWarningsInGeneratedSources`.
- Test output lands in `build/out/<name>/<mode>`, where `<name>` is the matrix entry or the name a focused test passes, and the `testGenerated` source set lets an IDE open it.
