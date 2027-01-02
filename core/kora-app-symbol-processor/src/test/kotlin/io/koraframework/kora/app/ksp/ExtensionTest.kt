package io.koraframework.kora.app.ksp

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.isConstructor
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSType
import io.koraframework.kora.app.ksp.extension.ExtensionFactory
import io.koraframework.kora.app.ksp.extension.ExtensionResult
import io.koraframework.kora.app.ksp.extension.KoraExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ExtensionTest : AbstractKoraAppProcessorTest() {

    /**
     * Answers a dependency on type `X` with the object or the class `XFactory` that lies next to it:
     * with its only function, with its constructor if there are no functions, or with the object itself if there is neither
     */
    class FactoryMethodExtensionFactory : ExtensionFactory {
        override fun create(resolver: Resolver, kspLogger: KSPLogger, codeGenerator: CodeGenerator) = FactoryMethodExtension()
    }

    class FactoryMethodExtension : KoraExtension {
        override fun getDependencyGenerator(resolver: Resolver, type: KSType, tag: String?): (() -> ExtensionResult)? {
            val typeName = type.declaration.qualifiedName?.asString() ?: return null
            val factory = resolver.getClassDeclarationByName(typeName + "Factory") ?: return null
            val factoryType = factory.asType(listOf())
            val function = factory.getDeclaredFunctions().firstOrNull { !it.isConstructor() || factory.classKind == ClassKind.CLASS }
                ?: return { ExtensionResult.CodeBlockResult(factory, { it }, factoryType, null, listOf(), listOf()) }
            return { ExtensionResult.fromExecutable(function, function.asMemberOf(factoryType)) }
        }
    }

    @Test
    fun componentOfAnotherType() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested
            object RequestedFactory {
                fun create() = ""
            }
            """.trimIndent()
        )

        assertExtensionComponentDoesNotMatch(message, "Requested", "kotlin.String (no tags) from extension  ${testPackage()}.RequestedFactory.create")
    }

    @Test
    fun codeBlockOfAnotherType() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested
            object RequestedFactory
            """.trimIndent()
        )

        assertExtensionComponentDoesNotMatch(message, "Requested", "${testPackage()}.RequestedFactory (no tags) from extension  ${testPackage()}.RequestedFactory")
    }

    @Test
    fun componentDeclaredWithTypeAlias() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested
            typealias RequestedAlias = Requested
            object RequestedFactory {
                fun create(): RequestedAlias = object : Requested {}
            }
            """.trimIndent()
        )
        assertThat(draw.nodes).hasSize(2)
        draw.init()
    }

    @Test
    fun componentWithAnotherTag() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested
            object RequestedFactory {
                @Tag(RequestedFactory::class)
                fun create(): Requested = object : Requested {}
            }
            """.trimIndent()
        )

        assertThat(message)
            .startsWith(
                """
                No component found for dependency:
                  ${testPackage()}.Requested (no tags)
                """.trimIndent()
            )
            .contains(
                """
                Found component(s) of the same type with other tags. Maybe the tag was forgotten or mixed up:
                  - ${testPackage()}.Requested with @Tag(${testPackage()}.RequestedFactory::class) from extension  ${testPackage()}.RequestedFactory.create
                """.trimIndent()
            )
            .doesNotContain("Extension generated a component that does not match this dependency")
    }

    @Test
    fun templateDeclaredWithTypeAlias() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested<String>): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested<T>
            typealias RequestedAlias<T> = Requested<T>
            object RequestedFactory {
                fun <T> create(): RequestedAlias<T> = object : Requested<T> {}
            }
            """.trimIndent()
        )
        assertThat(draw.nodes).hasSize(2)
        draw.init()
    }

    @Test
    fun templateOfAnotherType() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested<String>): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested<T>
            object RequestedFactory {
                fun <T> create(): Lazy<T> = throw IllegalStateException()
            }
            """.trimIndent()
        )

        assertExtensionComponentDoesNotMatch(message, "Requested<kotlin.String>", "kotlin.Lazy<T> (no tags) from extension  ${testPackage()}.RequestedFactory.create")
    }

    @Test
    fun templateWithAnotherTypeArgument() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested<Int, Any>): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested<A, B>
            object RequestedFactory {
                fun <T> create(): Requested<T, String> = object : Requested<T, String> {}
            }
            """.trimIndent()
        )

        assertExtensionComponentDoesNotMatch(message, "Requested<kotlin.Int, kotlin.Any>", "${testPackage()}.Requested<T, kotlin.String> (no tags) from extension  ${testPackage()}.RequestedFactory.create")
    }

    @Test
    fun templateWithUnboundTypeParameter() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested<String>): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested<T>
            class RequestedImpl<A, B> : Requested<A>
            object RequestedFactory {
                fun <A, B> create(): RequestedImpl<A, B> = RequestedImpl()
            }
            """.trimIndent()
        )

        assertExtensionComponentDoesNotMatch(message, "Requested<kotlin.String>", "${testPackage()}.RequestedImpl<A, B> (no tags) from extension  ${testPackage()}.RequestedFactory.create")
    }

    @Test
    fun templateOfClassWithUnboundTypeParameter() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested<String>): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested<T>
            class RequestedFactory<A, B> : Requested<A>
            """.trimIndent()
        )

        assertThat(message).startsWith(
            """
            No component found for dependency:
              ${testPackage()}.Requested<kotlin.String> (no tags)
            """.trimIndent()
        )
    }

    @Test
    fun templateWithAnotherTag() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(requested: Requested<String>): Any = requested
            }
            """.trimIndent(),
            """
            interface Requested<T>
            object RequestedFactory {
                @Tag(RequestedFactory::class)
                fun <T> create(): Requested<T> = object : Requested<T> {}
            }
            """.trimIndent()
        )

        assertExtensionComponentDoesNotMatch(message, "Requested<kotlin.String>", "${testPackage()}.Requested<T> with @Tag(${testPackage()}.RequestedFactory::class) from extension  ${testPackage()}.RequestedFactory.create")
    }

    @Test
    fun templateCandidateWithUnsuitableExtensionComponentIsSkipped() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                class Holder<T>

                fun <T> holder1(requested: Requested): Holder<T> = throw IllegalStateException()

                fun <T> holder2() = Holder<T>()

                @Root
                fun root(holder: Holder<String>): Any = holder
            }
            """.trimIndent(),
            """
            interface Requested
            object RequestedFactory {
                fun create() = ""
            }
            """.trimIndent()
        )
        assertThat(draw.nodes).hasSize(2)
        draw.init()
    }

    private fun assertExtensionComponentDoesNotMatch(message: String, requestedType: String, component: String) {
        assertThat(message)
            .startsWith(
                """
                No component found for dependency:
                  ${testPackage()}.$requestedType (no tags)
                """.trimIndent()
            )
            .contains(
                """
                Note:
                  Extension generated a component that does not match this dependency:
                  - $component
                """.trimIndent() + "\n"
            )
    }
}
