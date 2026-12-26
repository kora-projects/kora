package io.koraframework.logging.symbol.processor.aop.mdc

import org.intellij.lang.annotations.Language
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNotNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import io.koraframework.aop.symbol.processor.AopSymbolProcessorProvider
import io.koraframework.ksp.common.TestUtils
import io.koraframework.logging.common.MDC
import java.util.*

class MdcKoraAspectTest : AbstractMdcAspectTest() {

    private val contextHolder = MDCContextHolder()

    private inline fun <T> withMdc(crossinline callback: () -> T): T {
        return ScopedValue.where(MDC.VALUE, MDC()).call<T, RuntimeException> { callback() }
    }

    @ParameterizedTest
    @MethodSource("provideTestCases")
    fun testMdc(source: String) {
        val aopProxy = compile0(listOf(AopSymbolProcessorProvider()), source.trimIndent())

        withMdc {
            invokeMethod(aopProxy)

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            assertEquals(mapOf("key" to "\"value\"", "key1" to "\"value2\"", "123" to "\"test\""), context)
            assertEquals(emptyMap<String, String>(), currentContext())
        }
    }

    @Test
    fun testMdcWithCode() {
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "key", value = "${UUID.randomUUID()}")
                open fun test(s: String): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """.trimIndent()
        )

        withMdc {
            invokeMethod(aopProxy)

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            val value = context?.get("key")
            assertNotNull(value)
            assertDoesNotThrow { UUID.fromString(value.substring(1, value.length - 1)) }
            assertEquals(emptyMap<String, String>(), currentContext())
        }
    }

    @Test
    fun testGlobalMdc() {
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "key", value = "value", global = true)
                @Mdc(key = "key1", value = "value2")
                open fun test(@Mdc(key = "123", global = true) s: String): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """.trimIndent()
        )

        withMdc {
            invokeMethod(aopProxy)

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            assertEquals(mapOf("key" to "\"value\"", "key1" to "\"value2\"", "123" to "\"test\""), context)
            assertEquals(mapOf("key" to "\"value\"", "123" to "\"test\""), currentContext())
        }
    }

    @ParameterizedTest
    @MethodSource("provideGlobalSuspendTestCases")
    fun testGlobalMdcWithCoroutines(source: String) {
        val aopProxy = compile0(listOf(AopSymbolProcessorProvider()), source.trimIndent())
        aopProxy.assertFailure()
    }

    @Test
    fun testMdcWithNotEmptyContext() {
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "key", value = "value")
                @Mdc(key = "key1", value = "value2")
                open fun test(@Mdc(key = "123") s: String): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """.trimIndent()
        )

        withMdc {
            MDC.put("key", "special-value")
            MDC.put("123", "special-123")
            invokeMethod(aopProxy)

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            assertEquals(mapOf("key" to "\"value\"", "key1" to "\"value2\"", "123" to "\"test\""), context)
            assertEquals(mapOf("key" to "\"special-value\"", "123" to "\"special-123\""), currentContext())
        }
    }

    @Test
    fun testMdcNonNativeParameterNonNull() {
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            import java.util.UUID

            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                open fun test(@Mdc(key = "subscriptionId") subscriptionId: UUID): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """.trimIndent()
        )

        aopProxy.assertSuccess()

        val subscriptionId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val generatedClass = loadClass("\$TestMdc__AopProxy")
        val constructor = generatedClass.constructors.first()
        val testObject = TestObject(generatedClass.kotlin, constructor.newInstance(contextHolder))

        withMdc {
            testObject.invoke<Int?>("test", subscriptionId)

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            assertEquals(mapOf("subscriptionId" to "\"$subscriptionId\""), context)
            assertEquals(emptyMap<String, String>(), currentContext())
        }
    }

    @Test
    fun testMdcNonNativeNullableParameterNull() {
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            import java.util.UUID

            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                open fun test(@Mdc(key = "subscriptionId") subscriptionId: UUID?): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """.trimIndent()
        )

        aopProxy.assertSuccess()

        val generatedClass = loadClass("\$TestMdc__AopProxy")
        val constructor = generatedClass.constructors.first()
        val testObject = TestObject(generatedClass.kotlin, constructor.newInstance(contextHolder))

        withMdc {
            testObject.invoke<Int?>("test", null)

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            assertEquals(emptyMap<String, String>(), context)
            assertEquals(emptyMap<String, String>(), currentContext())
        }
    }

    @Test
    fun testMdcNonNativePrimitiveParameter() {
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                open fun test(@Mdc(key = "amount") amount: Double): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """.trimIndent()
        )

        aopProxy.assertSuccess()

        val generatedClass = loadClass("\$TestMdc__AopProxy")
        val constructor = generatedClass.constructors.first()
        val testObject = TestObject(generatedClass.kotlin, constructor.newInstance(contextHolder))

        withMdc {
            testObject.invoke<Int?>("test", 1.5)

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            assertEquals(mapOf("amount" to "\"1.5\""), context)
            assertEquals(emptyMap<String, String>(), currentContext())
        }
    }

    @Test
    fun testMdcMethodLevelGeneratedValue() {
        // single literal dollar; used to emit a non-interpolated `${...}` into the compiled source
        val dollar = "$"
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "k", value = "\${dollar}{1 + 1}")
                open fun test(s: String): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """.trimIndent()
        )

        aopProxy.assertSuccess()

        val generatedClass = loadClass("\$TestMdc__AopProxy")
        val constructor = generatedClass.constructors.first()
        val testObject = TestObject(generatedClass.kotlin, constructor.newInstance(contextHolder))

        withMdc {
            testObject.invoke<Int?>("test", "x")

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            assertEquals(mapOf("k" to "2"), context)
            assertEquals(emptyMap<String, String>(), currentContext())
        }
    }

    @Test
    fun testMdcKeysThatAreNotIdentifiersAndRepeatedKey() {
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "request-id", value = "value")
                @Mdc(key = "k", value = "method")
                open fun test(@Mdc(key = "user.id") s: String, @Mdc(key = "k") k: String): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """.trimIndent()
        )

        aopProxy.assertSuccess()

        val generatedClass = loadClass("\$TestMdc__AopProxy")
        val constructor = generatedClass.constructors.first()
        val testObject = TestObject(generatedClass.kotlin, constructor.newInstance(contextHolder))

        withMdc {
            MDC.put("request-id", "special-value")
            MDC.put("k", "special-k")
            testObject.invoke<Int?>("test", "user", "param")

            val context = contextHolder.get()
                ?.mapValues { it.value.writeToString() }

            assertEquals(mapOf("request-id" to "\"value\"", "user.id" to "\"user\"", "k" to "\"param\""), context)
            assertEquals(mapOf("request-id" to "\"special-value\"", "k" to "\"special-k\""), currentContext())
        }
    }

    @Test
    fun testMdcWithoutBoundScope() {
        val aopProxy = compile0(
            listOf(AopSymbolProcessorProvider()),
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "op", value = "load")
                open fun test(@Mdc(key = "id") id: String): String = "c" + id

                @Mdc(key = "op", value = "run")
                open fun run(@Mdc(key = "id") id: String) {}
            }
            """.trimIndent()
        )
        aopProxy.assertSuccess()

        val generatedClass = loadClass("\$TestMdc__AopProxy")
        val testObject = TestObject(generatedClass.kotlin, generatedClass.constructors.first().newInstance(contextHolder))

        assertFalse(MDC.VALUE.isBound)
        assertEquals("c1", testObject.invoke<String>("test", "1"))
        assertDoesNotThrow { testObject.invoke<Unit>("run", "1") }
    }

    private fun invokeMethod(aopProxy: TestUtils.ProcessingResult) {
        aopProxy.assertSuccess()

        val generatedClass = loadClass("\$TestMdc__AopProxy")
        val constructor = generatedClass.constructors.first()

        val testObject = TestObject(generatedClass.kotlin, constructor.newInstance(contextHolder))

        testObject.invoke<Int?>("test", "test")
    }

    private fun currentContext() = MDC.get().values().mapValues { it.value.writeToString() }

    companion object {

        @JvmStatic
        @Language("kotlin")
        private fun provideTestCases() = listOf(
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "key", value = "value")
                @Mdc(key = "key1", value = "value2")
                open fun test(@Mdc(key = "123") s: String): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """,
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "key", value = "value")
                @Mdc(key = "key1", value = "value2")
                open fun test(@Mdc(key = "123") s: String) {
                    mdcContextHolder.set(MDC.get().values())
                }
            }
        """
        )


        @JvmStatic
        @Language("kotlin")
        private fun provideGlobalSuspendTestCases() = listOf(
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "key", value = "value", global = true)
                @Mdc(key = "key1", value = "value2")
                open suspend fun test(@Mdc(key = "123") s: String): Int? {
                    mdcContextHolder.set(MDC.get().values())
                    return null
                }
            }
        """,
            """
            open class TestMdc(
                private val mdcContextHolder: MDCContextHolder
            ) {
                @Mdc(key = "key", value = "value")
                @Mdc(key = "key1", value = "value2")
                open suspend fun test(@Mdc(key = "123", global = true) s: String) {
                    mdcContextHolder.set(MDC.get().values())
                }
            }
        """
        )
    }
}
