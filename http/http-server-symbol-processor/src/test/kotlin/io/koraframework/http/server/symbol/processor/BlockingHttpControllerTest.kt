package io.koraframework.http.server.symbol.processor

import io.koraframework.http.server.common.request.HttpServerRequestHandler
import io.koraframework.http.server.common.response.mapper.HttpServerResponseEntityMapper
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Paths

class BlockingHttpControllerTest : AbstractHttpControllerTest() {
    @Test
    fun testReturnBlockingResponse() {
        val module = this.compile(
            """
            @HttpController
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                fun test(): HttpServerResponse {
                    return HttpServerResponse.of(200)
                }
            }
            
            """.trimIndent()
        )
        val handler: HttpServerRequestHandler = module.getHandler("get_test")
        assertThat(handler, "GET", "/test")
            .hasStatus(200)
            .hasBody(ByteArray(0))
    }

    @Test
    fun testReturnBlockingResponseWithQueryParameter() {
        val module = this.compile(
            """
            @HttpController
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                fun test(@Query queryParameter: String): HttpServerResponse {
                    return HttpServerResponse.of(200)
                }
            }
            
            """.trimIndent()
        )
        val handler: HttpServerRequestHandler = module.getHandler("get_test")
        assertThat(handler, "GET", "/test?queryParameter=test")
            .hasStatus(200)
            .hasBody(ByteArray(0))
        assertThat(handler, "GET", "/test?queryParameter")
            .hasStatus(400)
            .hasBody("Query parameter 'queryParameter' is required")
    }

    @Test
    fun testReturnBlockingResponseWithRequestParameter() {
        val module = this.compile(
            """
            @HttpController
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                fun test(bodyParameter: String): HttpServerResponse {
                    return HttpServerResponse.of(200, HttpBody.plaintext(bodyParameter))
                }
            }
            
            """.trimIndent()
        )
        val handler: HttpServerRequestHandler = module.getHandler("get_test", stringRequestMapper())
        assertThat(handler, "POST", "/test", "test")
            .hasStatus(200)
            .hasBody("test")
    }

    @Test
    fun testReturnBlockingVoid() {
        val module = this.compile(
            """
            @HttpController
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                fun test() {
                }
            }
            
            """.trimIndent()
        )
        val handler: HttpServerRequestHandler = module.getHandler("get_test")
        assertThat(handler, "GET", "/test")
            .hasStatus(200)
            .hasBody(ByteArray(0))
    }

    @Test
    fun testReturnBlockingObject() {
        val module = this.compile(
            """
            @HttpController
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                fun test(): String {
                    return "test"
                }
            }
            
            """.trimIndent()
        )
        val handler: HttpServerRequestHandler = module.getHandler("get_test", strResponseMapper())
        assertThat(handler, "GET", "/test")
            .hasStatus(200)
            .hasBody("test")
    }

    @Test
    fun testReturnBlockingResponseEntityObject() {
        val module = this.compile(
            """
            @HttpController
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                fun test(): HttpResponseEntity<String> {
                    return HttpResponseEntity.of(403, HttpHeaders.of("test-header", "test-value"), "test")
                }
            }
            
            """.trimIndent()
        )
        val handler: HttpServerRequestHandler = module.getHandler("get_test",
            HttpServerResponseEntityMapper(
                strResponseMapper()
            )
        )
        assertThat(handler, "GET", "/test")
            .hasStatus(403)
            .hasBody("test")
            .hasHeader("test-header", "test-value")
    }

    @Test
    fun testWithInterceptor() {
        val module = this.compile(
            """
            @HttpController
            @InterceptWith(TestInterceptor1::class)
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                @InterceptWith(TestInterceptor2::class)
                fun test(): HttpServerResponse {
                    return HttpServerResponse.of(200)
                }
            }
            
            """.trimIndent(), """
            class TestInterceptor1 : HttpServerInterceptor {
                override fun intercept(request: HttpServerRequest, chain: HttpServerInterceptor.InterceptChain) : HttpServerResponse {
                    if (request.queryParams().isEmpty()) return HttpServerResponse.of(400)
                    return chain.process(request)
                }
            }
            
            """.trimIndent(), """
            class TestInterceptor2 : HttpServerInterceptor {
                override fun intercept(request: HttpServerRequest, chain: HttpServerInterceptor.InterceptChain) : HttpServerResponse {
                    if (request.queryParams().isEmpty()) return HttpServerResponse.of(400)
                    return chain.process(request)
                }
            }
            
            """.trimIndent()
        )
        val handler: HttpServerRequestHandler = module.getHandler("get_test", new("TestInterceptor1"), new("TestInterceptor2"))
        assertThat(handler, "GET", "/test?test")
            .hasStatus(200)
            .hasBody(ByteArray(0))
        assertThat(handler, "POST", "/test")
            .hasStatus(400)
            .hasBody(ByteArray(0))
    }

    @Test
    fun testWithInterceptorWithParameters() {
        val module = this.compile(
            """
            @HttpController
            @InterceptWith(TestInterceptor1::class)
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                @InterceptWith(TestInterceptor2::class)
                fun test(@Query queryParameter: String): HttpServerResponse {
                    return HttpServerResponse.of(200)
                }
            }
            """.trimIndent(), """
            class TestInterceptor1 : HttpServerInterceptor {
                override fun intercept(request: HttpServerRequest, chain: HttpServerInterceptor.InterceptChain) : HttpServerResponse {
                    if (request.queryParams().isEmpty()) return HttpServerResponse.of(400)
                    return chain.process(request)
                }
            }
            """.trimIndent(), """
            class TestInterceptor2 : HttpServerInterceptor {
                override fun intercept(request: HttpServerRequest, chain: HttpServerInterceptor.InterceptChain) : HttpServerResponse {
                    if (request.queryParams().isEmpty()) return HttpServerResponse.of(400)
                    return chain.process(request)
                }
            }
            """.trimIndent()
        )

        val handler: HttpServerRequestHandler = module.getHandler("get_test", new("TestInterceptor1"), new("TestInterceptor2"))
        assertThat(handler, "GET", "/test?queryParameter=test")
            .hasStatus(200)
            .hasBody(ByteArray(0))
        assertThat(handler, "POST", "/test")
            .hasStatus(400)
            .hasBody(ByteArray(0))
    }

    @Test
    fun testDeprecatedRouteCompilesWithAllWarningsAsErrors() {
        allWarningsAsErrors = true
        this.compile(
            """
            @HttpController
            class Controller {
                @Deprecated("x")
                @HttpRoute(method = "GET", path = "/test")
                fun test(): String = "x"

                @Deprecated("x")
                @HttpRoute(method = "POST", path = "/body")
                fun body(body: String): String = body
            }
            """.trimIndent()
        )
    }

    @Test
    fun testDeprecatedControllerCompilesWithAllWarningsAsErrors() {
        allWarningsAsErrors = true
        this.compile(
            """
            @Deprecated("x")
            @HttpController
            class Controller {
                @HttpRoute(method = "GET", path = "/test")
                fun test(): String = "x"
            }
            """.trimIndent()
        )
    }

    @Test
    fun testDeprecatedMapperHandledWithoutDeprecationWarnings() {
        allWarningsAsErrors = true
        this.compile(
            """
            @Suppress("DEPRECATION")
            @HttpController
            class Controller {
                @HttpRoute(method = "POST", path = "/v1")
                fun v1(@io.koraframework.common.annotation.Mapping(Mapper::class) body: String): HttpServerResponse = HttpServerResponse.of(200)
            }
            """.trimIndent(), """
            @Deprecated("legacy")
            class Mapper : io.koraframework.http.server.common.request.HttpServerRequestMapper<String> {
                override fun apply(request: io.koraframework.http.server.common.request.HttpServerRequest): String = "x"
            }
            """.trimIndent()
        )

        org.assertj.core.api.Assertions.assertThat(generatedModuleSource()).contains("@Suppress(\"DEPRECATION\")")
    }

    @Test
    fun testControllerWithoutDeprecatedDoesNotSuppressDeprecation() {
        this.compile(
            """
            @HttpController
            class Controller {
                @HttpRoute(method = "GET", path = "/v1")
                fun v1(): HttpServerResponse = HttpServerResponse.of(200)
            }
            """.trimIndent()
        )

        org.assertj.core.api.Assertions.assertThat(generatedModuleSource()).doesNotContain("DEPRECATION")
    }

    private fun generatedModuleSource() = Files.readString(
        Paths.get(".", "build", "in-test-generated-ksp", "sources")
            .resolve(testPackage().replace('.', '/'))
            .resolve("ControllerModule.kt")
    )
}
