package io.koraframework.http.client.symbol.processor.parameters

import io.koraframework.http.client.common.request.HttpClientParameterWriter
import io.koraframework.http.client.symbol.processor.AbstractHttpClientTest
import io.koraframework.http.common.header.HttpHeaders
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.kotlin.argThat
import org.mockito.kotlin.verify

class HttpClientHeaderParametersTest : AbstractHttpClientTest() {
    @Test
    fun testQueryParam() {
        val client = compile(listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header("some-header-param") hParam: String)
            }
            
            """.trimIndent())
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", "test1")
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("some-header-param") == "test1" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", "test2")
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("some-header-param") == "test2" })
    }

    @Test
    fun testIntParam() {
        val client = compile(listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header("some-header-param") hParam: Int)
            }
            
            """.trimIndent())
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", 10)
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("some-header-param") == "10" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", 20)
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("some-header-param") == "20" })
    }

    @Test
    fun testListQueryParam() {
        val client = compile(listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header("some-header-param") hParam: List<String>)
            }
            
            """.trimIndent())
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", listOf("test1"))
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("some-header-param") == "test1" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", listOf("test1", "test2"))
        verify(httpClient).execute(argThat { it -> it.headers().getAll("some-header-param") == listOf("test1", "test2") })
    }

    @Test
    fun testIntListQueryParam() {
        val client = compile(listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header("some-header-param") hParam: List<Int>)
            }
            
            """.trimIndent())
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", listOf(10))
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("some-header-param") == "10" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", listOf(10, 20))
        verify(httpClient).execute(argThat { it -> it.headers().getAll("some-header-param") == listOf("10", "20") })
    }

    @Test
    fun testSetQueryParam() {
        val client = compile(listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header("some-header-param") hParam: Set<String>)
            }
            
            """.trimIndent())
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", linkedSetOf("test1"))
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("some-header-param") == "test1" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", linkedSetOf("test10", "test20"))
        verify(httpClient).execute(argThat { it -> it.headers().getAll("some-header-param") == listOf("test10", "test20") })
    }

    @Test
    fun testMapHeaderParam() {
        val client = compile(listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header params: Map<String, String>)
            }
            """.trimIndent())

        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mapOf("h1" to "test1"))
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("h1") == "test1" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mapOf("h1" to "test1", "h2" to "test2"))
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h1") == listOf("test1") })
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h2") == listOf("test2") })
    }

    @Test
    fun testMapHeaderParamWithConverter() {
        val client = compile(listOf<Any>(HttpClientParameterWriter<Any> { it.toString() }), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header params: Map<String, Any>)
            }
            """.trimIndent())

        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mapOf("h1" to "test1"))
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("h1") == "test1" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mapOf("h1" to "test1", "h2" to "test2"))
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h1") == listOf("test1") })
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h2") == listOf("test2") })
    }

    @Test
    fun testMapHeaderParamNullable() {
        val client = compile(listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header params: Map<String, String?>)
            }
            """.trimIndent())

        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mapOf("h1" to "test1"))
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("h1") == "test1" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mapOf("h1" to "test1", "h2" to "test2"))
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h1") == listOf("test1") })
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h2") == listOf("test2") })
    }

    @Test
    fun testMapHeaderParamWithConverterNullable() {
        val client = compile(listOf<Any>(HttpClientParameterWriter<Any> { it.toString() }), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header params: Map<String, Any?>)
            }
            """.trimIndent())

        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mapOf("h1" to "test1"))
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("h1") == "test1" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mapOf("h1" to "test1", "h2" to "test2"))
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h1") == listOf("test1") })
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h2") == listOf("test2") })
    }

    @Test
    fun testHttpHeaderParam() {
        val client = compile(listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header params: HttpHeaders)
            }
            """.trimIndent())

        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", HttpHeaders.of("h1", "test1"))
        verify(httpClient).execute(argThat { it -> it.headers().getFirst("h1") == "test1" })

        Mockito.reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", HttpHeaders.of("h1", "test1", "h2", "test2"))
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h1") == listOf("test1") })
        verify(httpClient).execute(argThat { it -> it.headers().getAll("h2") == listOf("test2") })
    }

    @Test
    fun testTypealiasHeaderParams() {
        val client = compile(listOf<Any>(), """
            typealias HeaderValue = String
            typealias HeaderValues = List<String>
            typealias HeaderMap = Map<String, String>
            
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header("h-single") single: HeaderValue, @Header("h-list") list: HeaderValues, @Header map: HeaderMap, @Header("h-nullable") nullable: HeaderValue?)
            }
            """.trimIndent())

        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", "test1", listOf("test2", "test3"), mapOf("h-map" to "test4"), null)
        verify(httpClient).execute(argThat { it ->
            it.headers().getFirst("h-single") == "test1"
                && it.headers().getAll("h-list") == listOf("test2", "test3")
                && it.headers().getFirst("h-map") == "test4"
                && !it.headers().has("h-nullable")
        })
    }

    @Test
    fun testMutableCollectionHeaderParams() {
        val client = compile(
            listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(@Header list: MutableList<Int>, @Header set: MutableSet<String>, @Header collection: MutableCollection<String>, @Header map: MutableMap<String, String>)
            }
            """.trimIndent()
        )

        onRequest("POST", "http://test-url:8080/test") { rs -> rs }
        client.invoke<Unit>("request", mutableListOf(1, 2), mutableSetOf("a", "b"), mutableListOf("c"), mutableMapOf("key" to "value"))
        verify(httpClient).execute(argThat { it ->
            it.headers().getAll("list") == listOf("1", "2")
                && it.headers().getAll("set") == listOf("a", "b")
                && it.headers().getAll("collection") == listOf("c")
                && it.headers().getAll("key") == listOf("value")
        })
    }
}
