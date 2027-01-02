package io.koraframework.http.client.symbol.processor

import io.koraframework.common.annotation.Component
import io.koraframework.common.Either
import io.koraframework.common.annotation.Tag
import io.koraframework.http.client.common.exception.HttpClientDecoderException
import io.koraframework.http.client.common.exception.HttpClientEncoderException
import io.koraframework.http.client.common.exception.HttpClientResponseException
import io.koraframework.http.client.common.request.HttpClientRequestMapper
import io.koraframework.http.client.common.response.HttpClientResponse
import io.koraframework.http.client.common.response.HttpClientResponseMapper
import io.koraframework.http.common.HttpResponseEntity
import io.koraframework.http.common.body.HttpBody
import io.koraframework.http.common.body.HttpBodyInput
import io.koraframework.http.client.common.response.HttpClientResponseMapperModule
import io.koraframework.http.common.header.HttpHeaders
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.Mockito.reset
import org.mockito.kotlin.whenever
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.InputStream
import kotlin.reflect.full.hasAnnotation
import kotlin.reflect.full.primaryConstructor

class BlockingApiTest : AbstractHttpClientTest() {

    @Test
    fun sharedResponseMapperAcrossOperations() {
        val mapper = HttpClientResponseMapper<String> { "mapped" }
        val client = compile(listOf(mapper), """
            @HttpClient
            interface TestClient {
                @HttpRoute(method = "GET", path = "/first")
                fun first(): String

                @HttpRoute(method = "GET", path = "/second")
                fun second(): String
            }
        """.trimIndent())

        Assertions.assertThat(client.invoke<String>("first")).isEqualTo("mapped")
        Assertions.assertThat(client.invoke<String>("second")).isEqualTo("mapped")
    }

    @Test
    fun testSuspendMethodIsRejected() {
        val result = compile0(
            listOf(HttpClientSymbolProcessorProvider()),
            """
            @HttpClient
            interface TestClient {
                @HttpRoute(method = "GET", path = "/test")
                suspend fun request(): String
            }
            """.trimIndent()
        ).assertFailure()

        Assertions.assertThat(result.messages).anySatisfy {
            Assertions.assertThat(it)
                .contains("Suspend methods are not supported by the HTTP client generator")
                .contains("--enable-preview")
                .contains("StructuredTaskScope.open")
                .contains("Remove suspend from the method")
        }
    }

    @Test
    fun testComponentAnnotationPreserved() {
        val client = compile(
            listOf<Any>(), """
            @Component
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request()
            }
            
            """.trimIndent()
        )

        Assertions.assertThat(client.objectClass.annotations.any { a -> a is Component }).isTrue

        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        client.invoke<Unit>("request")
    }

    @Test
    fun testBlockingVoid() {
        val client = compile(
            listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request()
            }
            
            """.trimIndent()
        )
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        client.invoke<Unit>("request")

        reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(201) }
        client.invoke<Unit>("request")

        reset(httpClient)
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThatThrownBy { client.invoke<Unit>("request") }.isInstanceOf(HttpClientResponseException::class.java)
    }

    @Test
    fun testBlockingNonVoid() {
        val mapper = Mockito.mock(HttpClientResponseMapper::class.java)
        compile(
            listOf(mapper), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(): String
            }
            
            """.trimIndent()
        )

        reset(httpClient, mapper)

        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn("test")
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test")

        reset(httpClient, mapper)

        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn("test")
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(201) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test")

        reset(httpClient, mapper)

        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThatThrownBy { client.invoke<String>("request") }.isInstanceOf(HttpClientResponseException::class.java)
        Mockito.verify(mapper, Mockito.never()).apply(ArgumentMatchers.any())
    }

    @Test
    fun testBlockingEitherMapsAllStatuses() {
        val mapper = Mockito.mock(HttpClientResponseMapper::class.java)
        compile(
            listOf(mapper), """
            import io.koraframework.common.Either

            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(): Either<String, String>
            }
            
            """.trimIndent()
        )

        reset(httpClient, mapper)
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(Either.right<String, String>("error"))
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThat(client.invoke<Either<*, *>>("request")).isInstanceOf(Either.Right::class.java)
        Mockito.verify(mapper).apply(ArgumentMatchers.any())
    }

    @Test
    fun testBlockingHttpResponseEntityEitherMapsAllStatuses() {
        val mapper = Mockito.mock(HttpClientResponseMapper::class.java)
        compile(
            listOf(mapper), """
            import io.koraframework.common.Either
            import io.koraframework.http.common.HttpResponseEntity

            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(): HttpResponseEntity<Either<String, String>>
            }
            
            """.trimIndent()
        )

        reset(httpClient, mapper)
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(HttpResponseEntity.of(500, HttpHeaders.of(), Either.right<String, String>("error")))
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThat(client.invoke<HttpResponseEntity<*>>("request")!!.body()).isInstanceOf(Either.Right::class.java)
        Mockito.verify(mapper).apply(ArgumentMatchers.any())
    }

    @Test
    fun testBlockingEitherJsonTagsCompile() {
        val mapper1 = Mockito.mock(HttpClientResponseMapper::class.java)
        compile(
            listOf(mapper1), """
            import io.koraframework.common.Either
            import io.koraframework.json.common.annotation.Json

            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/top")
              fun top(): @Json Either<String, String>

              @HttpRoute(method = "GET", path = "/nested")
              fun nested(): Either<@Json String, @Json String>
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testBlockingHttpResponseEntityEitherJsonTagsCompile() {
        val mapper1 = Mockito.mock(HttpClientResponseMapper::class.java)
        compile(
            listOf(mapper1), """
            import io.koraframework.common.Either
            import io.koraframework.http.common.HttpResponseEntity
            import io.koraframework.json.common.annotation.Json

            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/top")
              fun top(): @Json HttpResponseEntity<Either<String, String>>

              @HttpRoute(method = "GET", path = "/nested")
              fun nested(): HttpResponseEntity<Either<@Json String, @Json String>>
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testBlockingCustomFinalMapper() {
        compile(
            listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @Mapping(TestMapper::class)
              @HttpRoute(method = "GET", path = "/test")
              fun request(): String
            }
            """.trimIndent(), """
            class TestMapper: HttpClientResponseMapper<String> {
              override fun apply(rs: HttpClientResponse): String {
                  return "test-string-from-mapper";
              }
            }
            """.trimIndent()
        )

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test-string-from-mapper")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test-string-from-mapper")
    }

    @Test
    fun testBlockingCustomMapper() {
        compile(
            listOf(newGenerated("TestMapper", "test")), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/test")
              @Mapping(TestMapper::class)
              fun request(): String
            }
            
            """.trimIndent(), """
            class TestMapper(str: String) : AbstractTestMapper<String>(str) {
              override fun apply(rs: HttpClientResponse): String {
                  return "test-string-from-mapper"
              }
              override fun value() = "test"
            }
            
            """.trimIndent(), """
            abstract class AbstractTestMapper<T>(str: String) : HttpClientResponseMapper<T> {
              override fun apply(rs: HttpClientResponse): T {
                  return value()
              }
            abstract fun value(): T

            }
            
            """.trimIndent()

        )

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test-string-from-mapper")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test-string-from-mapper")
    }

    @Test
    fun testAbstractClassMapper() {
        compile(
            listOf(newGenerated("TestMapper", "test")), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/test")
              @Mapping(TestMapper::class)
              fun request(): String
            }
            
            """.trimIndent(), """
            class TestMapper(str: String) : AbstractTestMapper<String>(str) {
              override fun apply(rs: HttpClientResponse): String {
                  return "test-string-from-mapper"
              }
            }
            
            """.trimIndent(), """
            abstract class AbstractTestMapper<T>(str: String) : HttpClientResponseMapper<T>
            """.trimIndent()

        )

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test-string-from-mapper")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test-string-from-mapper")
    }

    @Test
    fun testBlockingCustomMapperByTag() {
        compile(
            listOf(newGenerated("TestMapper")), """
            @HttpClient
            interface TestClient {
              @Tag(TestMapper::class)
              @HttpRoute(method = "GET", path = "/test")
              fun request(): String
            }
            
            """.trimIndent(), """
            class TestMapper : HttpClientResponseMapper<String> {
              override fun apply(rs: HttpClientResponse): String {
                  return "test-string-from-mapper";
              }
            }
            
            """.trimIndent()
        )
        Assertions.assertThat(client.objectClass.primaryConstructor!!.parameters[3].hasAnnotation<Tag>())

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThat(client.invoke<String>("request"))
            .isEqualTo("test-string-from-mapper")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThatThrownBy { client.invoke<String>("request") }
            .isInstanceOf(HttpClientResponseException::class.java)
    }

    @Test
    fun testBlockingFinalCodeMapper() {
        compile(
            listOf<Any>(), """
            @HttpClient
            interface TestClient {
              @ResponseCodeMapper(code = 201, mapper = TestMapper::class)
              @HttpRoute(method = "GET", path = "/test")
              fun test(): String
            }
            """.trimIndent(), """
            class TestMapper : HttpClientResponseMapper<String> {
              override fun apply(rs: HttpClientResponse): String  {
                  return "test-string-from-mapper";
              }
            }
            """.trimIndent()
        )

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(201) }
        Assertions.assertThat(client.invoke<String>("test"))
            .isEqualTo("test-string-from-mapper")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThatThrownBy { client.invoke<String>("test") }.isInstanceOf(HttpClientResponseException::class.java)

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThatThrownBy { client.invoke<String>("test") }.isInstanceOf(HttpClientResponseException::class.java)
    }

    @Test
    fun testBlockingCodeMapper() {
        compile(
            listOf(newGenerated("TestMapper")), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 201, mapper = TestMapper::class)
              @HttpRoute(method = "GET", path = "/test")
              fun test(): String
            }
            
            """.trimIndent(), """
            open class TestMapper : HttpClientResponseMapper<String> {
              override fun apply(rs: HttpClientResponse): String {
                  return "test-string-from-mapper";
              }
            }
            
            """.trimIndent()
        )

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(201) }
        Assertions.assertThat(client.invoke<String>("test"))
            .isEqualTo("test-string-from-mapper")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThatThrownBy { client.invoke<String>("test") }.isInstanceOf(HttpClientResponseException::class.java)

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        Assertions.assertThatThrownBy { client.invoke<String>("test") }.isInstanceOf(HttpClientResponseException::class.java)
    }

    @Test
    fun testCodeMapperByType() {
        compile(
            listOf(newGenerated("Test200Mapper"), newGenerated("Test500Mapper")), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 200, type = TestResponse.Rs200::class)
              @ResponseCodeMapper(code = 500, type = TestResponse.Rs500::class)
              @HttpRoute(method = "GET", path = "/test")
              fun test(): TestResponse
            }
            
            """.trimIndent(), """
            open class Test200Mapper : HttpClientResponseMapper<TestResponse.Rs200> {
              override fun apply(rs: HttpClientResponse) = TestResponse.Rs200()
            }
            """.trimIndent(), """
            open class Test500Mapper : HttpClientResponseMapper<TestResponse.Rs500> {
              override fun apply(rs: HttpClientResponse) = TestResponse.Rs500()
            }
            """.trimIndent(), """
            sealed interface TestResponse {
              class Rs200(): TestResponse { override fun toString() = "Rs200" }
              class Rs500(): TestResponse { override fun toString() = "Rs500" }
            }
            
            """.trimIndent()
        )

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        var result = client.invoke<Any>("test")
        Assertions.assertThat(result).hasToString("Rs500")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        result = client.invoke<Any>("test")
        Assertions.assertThat(result).hasToString("Rs200")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(201) }
        Assertions.assertThatThrownBy { client.invoke<Any>("test") }.isInstanceOf(HttpClientResponseException::class.java)
    }

    @Test
    fun testCodeMapperNoType() {
        compile(
            listOf(newGenerated("TestMapper")), """
            @HttpClient
            interface TestClient {
              @ResponseCodeMapper(code = 200)
              @ResponseCodeMapper(code = 500)
              @HttpRoute(method = "GET", path = "/test")
              fun test(): TestResponse
            }
            
            """.trimIndent(), """
            open class TestMapper : HttpClientResponseMapper<TestResponse> {
              override fun apply(rs: HttpClientResponse) = if (rs.code() == 200) TestResponse.Rs200() else TestResponse.Rs500()
            }
            """.trimIndent(), """
            sealed interface TestResponse {
              class Rs200(): TestResponse { override fun toString() = "Rs200" }
              class Rs500(): TestResponse { override fun toString() = "Rs500" }
            }
            
            """.trimIndent()
        )

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(500) }
        var result = client.invoke<Any>("test")
        Assertions.assertThat(result).hasToString("Rs500")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        result = client.invoke<Any>("test")
        Assertions.assertThat(result).hasToString("Rs200")

        reset(httpClient)
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(201) }
        Assertions.assertThatThrownBy { client.invoke<Any>("test") }.isInstanceOf(HttpClientResponseException::class.java)
    }

    @Test
    @SuppressWarnings("unchecked")
    fun testBlockingRequestBody() {
        val mapper = Mockito.mock(HttpClientRequestMapper::class.java) as HttpClientRequestMapper<String>
        val client = compile(
            listOf(mapper), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              fun request(body: String)
            }
            """.trimIndent()
        )
        whenever(mapper.apply(ArgumentMatchers.any()))
            .thenAnswer { HttpBody.plaintext("test-value") }
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        client.invoke<Unit>("request", "test-value")
        Mockito.verify(mapper).apply(ArgumentMatchers.eq("test-value"))

        reset(httpClient, mapper)
        Assertions.setMaxStackTraceElementsDisplayed(1000)
        whenever(mapper.apply(ArgumentMatchers.any()))
            .thenAnswer { throw Exception() }
        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThatThrownBy { client.invoke<Unit>("request", "test-value") }.isInstanceOf(HttpClientEncoderException::class.java)
        Mockito.verify(mapper).apply(ArgumentMatchers.eq("test-value"))
    }

    @Test
    @SuppressWarnings("unchecked")
    fun testBlockingResponseBodyDecoderException() {
        val mapper = Mockito.mock(HttpClientResponseMapper::class.java) as HttpClientResponseMapper<String>
        val client = compile(
            listOf(mapper), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/test")
              fun request(): String
            }
            """.trimIndent()
        )

        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn("test-value")
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThat(client.invoke<String>("request")).isEqualTo("test-value")

        reset(httpClient, mapper)
        whenever(mapper.apply(ArgumentMatchers.any())).thenAnswer { throw RuntimeException() }
        onRequest("GET", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        Assertions.assertThatThrownBy { client.invoke<String>("request") }.isInstanceOf(HttpClientDecoderException::class.java)
    }

    @Test
    fun testSuperinterfacesSupported() {
        val client = compile(
            listOf<Any>(), """
            @HttpClient
            interface TestClient: TestBase {
              @HttpRoute(method = "POST", path = "/test")
              fun request()
            }
            
            """.trimIndent(), """
            interface TestBase {
              @HttpRoute(method = "POST", path = "/test1")
              fun request1()
            }
            
            """.trimIndent()
        )

        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        client.invoke<Unit>("request")
        reset(httpClient)

        onRequest("POST", "http://test-url:8080/test1") { rs -> rs.withCode(200) }
        client.invoke<Unit>("request1")
    }

    @Test
    fun testSuperOverrideInterfacesSupported() {
        val client = compile(
            listOf<Any>(), """
            @HttpClient
            interface TestClient: TestBase {
              @HttpRoute(method = "POST", path = "/test")
              fun request()
              
              @HttpRoute(method = "POST", path = "/test2")
              override fun request1()
            }
            
            """.trimIndent(), """
            interface TestBase {
              @HttpRoute(method = "POST", path = "/test1")
              fun request1()
            }
            
            """.trimIndent()
        )

        onRequest("POST", "http://test-url:8080/test") { rs -> rs.withCode(200) }
        client.invoke<Unit>("request")
        reset(httpClient)

        onRequest("POST", "http://test-url:8080/test2") { rs -> rs.withCode(200) }
        client.invoke<Unit>("request1")
    }

    @Test
    fun testNullableTypealiasReturnsNull() {
        val client = compile(
            listOf(HttpClientResponseMapper<String> { null }), """
            typealias Body = String

            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/test")
              fun request(): Body?
            }
            """.trimIndent()
        )

        onRequest("GET", "http://test-url:8080/test") { rs -> rs }
        Assertions.assertThat(client.invoke<String>("request")).isNull()
    }

    @Test
    fun testHttpBodyInputTransfersResponse() {
        val mappers = object : HttpClientResponseMapperModule {}
        val bodyMapper = mappers.httpClientResponseBodyInputMapper()
        val eitherMapper = mappers.httpClientEitherResponseMapper(bodyMapper) { "error" }
        for ((type, mapper) in listOf(
            "Body" to bodyMapper,
            "Either<Body, String>" to eitherMapper,
            "HttpResponseEntity<Either<Body, String>>" to mappers.httpClientResponseEntityResponseMapper(eitherMapper)
        )) {
            compile(
                listOf(mapper), """
                import io.koraframework.common.Either
                import io.koraframework.http.common.HttpResponseEntity
                import io.koraframework.http.common.body.HttpBodyInput

                typealias Body = HttpBodyInput

                @HttpClient
                interface TestClient {
                  @HttpRoute(method = "GET", path = "/download")
                  fun download(): $type
                }
                """.trimIndent()
            )
            val payload = "file-content".toByteArray()
            val response = Mockito.mock(HttpClientResponse::class.java)
            whenever(response.code()).thenReturn(200)
            whenever(response.headers()).thenReturn(HttpHeaders.empty())
            whenever(response.body()).thenReturn(HttpBody.octetStream(payload))
            whenever(httpClient.execute(ArgumentMatchers.any())).thenReturn(response)
            val result = client.invoke<Any>("download")
            val value = if (result is HttpResponseEntity<*>) result.body() else result
            ((if (value is Either.Left<*, *>) value.value() else value) as HttpBodyInput).use { body ->
                Mockito.verify(response, Mockito.never()).close()
                Assertions.assertThat(body.contentType()).isEqualTo("application/octet-stream")
                Assertions.assertThat(body.contentLength()).isEqualTo(payload.size.toLong())
                Assertions.assertThat(body.asInputStream().readAllBytes()).isEqualTo(payload)
            }
            Mockito.verify(response).close()
        }
    }

    @Test
    fun testBlockingInputStreamTransfersResponse() {
        val mapper = (object : HttpClientResponseMapperModule {}).httpClientResponseInputStreamMapper()
        compile(
            listOf(mapper), """
            import java.io.InputStream

            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/download")
              fun download(): InputStream
            }
            """.trimIndent()
        )

        val body = HttpBody.octetStream("file-content".toByteArray())
        val response = Mockito.mock(HttpClientResponse::class.java)
        whenever(response.code()).thenReturn(200)
        whenever(response.headers()).thenReturn(HttpHeaders.of())
        whenever(response.body()).thenReturn(body)
        whenever(httpClient.execute(ArgumentMatchers.any())).thenReturn(response)
        client.invoke<InputStream>("download")!!.use { stream ->
            Mockito.verify(response, Mockito.never()).close()
            Assertions.assertThat(stream.readAllBytes()).isEqualTo("file-content".toByteArray())
        }
        Mockito.verify(response).close()

        reset(response)
        whenever(response.code()).thenReturn(500)
        whenever(response.headers()).thenReturn(HttpHeaders.of())
        whenever(response.body()).thenReturn(HttpBody.plaintext("error"))
        Assertions.assertThatThrownBy { client.invoke<InputStream>("download") }.isInstanceOf(HttpClientResponseException::class.java)
        Mockito.verify(response).close()
    }

    @Test
    fun testBlockingEntityInputStreamTransfersResponse() {

        val module = object : HttpClientResponseMapperModule {}
        val mapper = module.httpClientResponseEntityResponseMapper(module.httpClientResponseInputStreamMapper())
        compile(
            listOf(mapper), """
            import io.koraframework.http.common.HttpResponseEntity
            import java.io.InputStream

            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/download")
              fun download(): HttpResponseEntity<InputStream>
            }
            """.trimIndent()
        )

        val response = Mockito.mock(HttpClientResponse::class.java)
        whenever(response.code()).thenReturn(200)
        whenever(httpClient.execute(ArgumentMatchers.any())).thenReturn(response)
        val headers = HttpHeaders.of("content-type", "application/octet-stream")
        whenever(response.headers()).thenReturn(headers)
        whenever(response.body()).thenReturn(HttpBody.octetStream("file-content".toByteArray()))
        val entity = client.invoke<HttpResponseEntity<InputStream>>("download")!!
        Assertions.assertThat(entity.code()).isEqualTo(200)
        Assertions.assertThat(entity.headers()).isSameAs(headers)
        entity.body()!!.use { stream ->
            Mockito.verify(response, Mockito.never()).close()
            Assertions.assertThat(stream.readAllBytes()).isEqualTo("file-content".toByteArray())
        }
        Mockito.verify(response).close()
    }

    @Test
    fun testBlockingCloseableMapperOwnsResponseOnSuccess() {
        val mapper = Mockito.mock(HttpClientResponseMapper::class.java)
        compile(
            listOf(mapper), """
            import java.io.Closeable

            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/download")
              fun download(): Closeable
            }
            """.trimIndent()
        )

        val response = Mockito.mock(HttpClientResponse::class.java)
        whenever(response.code()).thenReturn(200)
        whenever(httpClient.execute(ArgumentMatchers.any())).thenReturn(response)
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(object : ByteArrayInputStream("file-content".toByteArray()) {
            override fun close() {
                response.close()
            }
        })
        client.invoke<Closeable>("download")!!.use { resource ->
            Mockito.verify(response, Mockito.never()).close()
            Assertions.assertThat((resource as InputStream).readAllBytes()).isEqualTo("file-content".toByteArray())
        }
        Mockito.verify(response).close()

        reset(mapper, response)
        whenever(response.code()).thenReturn(200)
        whenever(mapper.apply(ArgumentMatchers.any())).thenThrow(IllegalStateException("decode failed"))
        Assertions.assertThatThrownBy { client.invoke<InputStream>("download") }.isInstanceOf(HttpClientDecoderException::class.java)
        Mockito.verify(response).close()
    }

    @Test
    fun testBlockingNotCloseableReturnClosesResponse() {
        val mapper = HttpClientResponseMapper<String> { "result" }
        compile(
            listOf(mapper), """
            @HttpClient
            interface TestClient {
              @HttpRoute(method = "GET", path = "/test")
              fun request(): String
            }
            """.trimIndent()
        )

        val response = Mockito.mock(HttpClientResponse::class.java)
        whenever(response.code()).thenReturn(200)
        whenever(httpClient.execute(ArgumentMatchers.any())).thenReturn(response)
        Assertions.assertThat(client.invoke<String>("request")).isEqualTo("result")
        Mockito.verify(response).close()
    }
}
