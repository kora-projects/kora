package io.koraframework.http.client.symbol.processor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import io.koraframework.common.annotation.Component
import io.koraframework.http.client.common.request.HttpClientRequestMapper
import io.koraframework.http.client.common.response.HttpClientResponseMapper
import io.koraframework.logging.common.annotation.Log
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.reflect.full.declaredFunctions

class HttpClientCommonTest : AbstractHttpClientTest() {

    @Test
    fun testMethodAopAnnotationPreserved() {
        val mapper = Mockito.mock(HttpClientResponseMapper::class.java)
        val client = compile(
            listOf<Any>(mapper), """
            @Component
            @HttpClient
            interface TestClient {
            
              @io.koraframework.logging.common.annotation.Log
              @HttpRoute(method = "POST", path = "/test")
              fun request(): String
            }
            """.trimIndent()
        )

        assertThat(client.objectClass.annotations.any { a -> a is Component }).isTrue
        assertThat(client.objectClass.declaredFunctions.first().annotations.any { a -> a is Log }).isTrue
    }

    @Test
    fun testMethodArgumentsAnnotationPreserved() {
        val requestMapper = Mockito.mock(HttpClientRequestMapper::class.java)
        val responseMapper = Mockito.mock(HttpClientResponseMapper::class.java)
        val client = compile(
            listOf<Any>(requestMapper, responseMapper), """
            @Component
            @HttpClient
            interface TestClient {
            
              @HttpRoute(method = "POST", path = "/test")
              fun request(@io.koraframework.logging.common.annotation.Log.off arg: String): String
            }
            """.trimIndent()
        )

        assertThat(client.objectClass.annotations.any { a -> a is Component }).isTrue
        assertThat(client.objectClass.declaredFunctions.first().parameters.last().annotations.any { a -> a is Log.off }).isTrue
    }

    @Test
    fun testDeprecatedMethodImplementedWithoutDeprecationWarnings() {
        allWarningsAsErrors = true
        compile(listOf<Any?>(), """
            @HttpClient
            interface TestClient {
              @Deprecated("use v2")
              @HttpRoute(method = "GET", path = "/v1")
              fun v1()
            }
            """.trimIndent())
    }

    @Test
    fun testDeprecatedClientImplementedWithoutDeprecationWarnings() {
        allWarningsAsErrors = true
        compile(listOf<Any?>(), """
            @Deprecated("legacy")
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/v1")
              fun v1()
            }
            """.trimIndent())
    }

    @Test
    fun testDeprecatedReturnTypeImplementedWithoutDeprecationWarnings() {
        allWarningsAsErrors = true
        compile(listOf<Any?>(), """
            @HttpClient
            interface TestClient {
              @Suppress("DEPRECATION")
              @Mapping(TestMapper::class)
              @HttpRoute(method = "GET", path = "/v1")
              fun v1(): LegacyDto
            }
            """.trimIndent(), """
            @Deprecated("legacy")
            data class LegacyDto(val value: String)
            """.trimIndent(), """
            @Suppress("DEPRECATION")
            class TestMapper : HttpClientResponseMapper<LegacyDto> {
              override fun apply(rs: HttpClientResponse): LegacyDto = LegacyDto("x")
            }
            """.trimIndent())

        assertThat(generatedClientSource()).contains("@Suppress(\"DEPRECATION\")")
    }

    @Test
    fun testClientWithoutDeprecatedDoesNotSuppressDeprecation() {
        compile(listOf<Any?>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/v1")
              fun v1()
            }
            """.trimIndent())

        assertThat(generatedClientSource()).doesNotContain("DEPRECATION")
    }

    private fun generatedClientSource() = Files.readString(
        Paths.get(".", "build", "in-test-generated-ksp", "sources")
            .resolve(testPackage().replace('.', '/'))
            .resolve("\$TestClient_ClientImpl.kt")
    )
}
