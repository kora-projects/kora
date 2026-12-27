package io.koraframework.config.symbol.processor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import io.koraframework.config.common.Config
import io.koraframework.config.ksp.processor.ConfigSourceSymbolProcessorProvider
import io.koraframework.config.common.mapper.ConfigValueMapper
import io.koraframework.config.common.util.ConfigMappingUtils
import io.koraframework.validation.common.Validator
import org.mockito.Mockito
import org.mockito.Mockito.verify

class ConfigSourceAnnotationTest : AbstractConfigTest() {
    @Test
    fun testConfigSourceGeneratesConfigExtractor() {
        val mapper = compileConfig(
            listOf<Any>(), """
            @ConfigSource("test.path")
            interface TestConfig {
              fun value() : Int
            }
            
            """.trimIndent()
        )
        assertThat(mapper.map(ConfigMappingUtils.fromMap(mapOf("value" to 42)).root()))
            .isEqualTo(new($$"$TestConfig_ConfigValueMapper$TestConfig_Impl", 42))
    }

    @Test
    fun testValidConfigSourceValidatedAfterParse() {
        val validator = Mockito.mock(Validator::class.java) as Validator<Any?>
        val mapper = compileConfig(
            listOf(validator), """
            @ConfigSource("test.path")
            @io.koraframework.validation.common.annotation.Valid
            interface TestConfig {
              @io.koraframework.validation.common.annotation.NotBlank
              fun value(): String
            }
            """.trimIndent()
        )

        val result = mapper.map(ConfigMappingUtils.fromMap(mapOf("value" to "test")).root())

        assertThat(result)
            .isEqualTo(new($$"$TestConfig_ConfigValueMapper$TestConfig_Impl", "test"))
        verify(validator).validateAndThrow(result)
    }

    @Test
    fun testConfigSourceGeneratesModule() {
        compileConfig(
            listOf<Any>(), """
            @ConfigSource("test.path")
            interface TestConfig {
              fun value() : Int
            }
            
            """.trimIndent()
        )
        val moduleClass = loadClass("TestConfigModule")
        assertThat(moduleClass)
            .isNotNull()
            .isInterface()
            .hasMethods("testConfig")

        val method = moduleClass.getMethod("testConfig", Config::class.java, ConfigValueMapper::class.java)
        assertThat(method).isNotNull()
        assertThat(method.returnType).isEqualTo(loadClass("TestConfig"))
        assertThat(method.isDefault).isTrue()
    }

    @Test
    fun testNestedConfigSourcesWithSameSimpleNameGenerateDistinctModules() {
        compile0(
            listOf(ConfigSourceSymbolProcessorProvider()), """
            class FooService {
              @ConfigSource("foo")
              interface Config {
                fun a(): String
              }
            }
            """.trimIndent(), """
            object BarService {
              @ConfigSource("bar")
              interface Config {
                fun b(): String
              }
            }
            """.trimIndent(), """
            @ConfigSource("top")
            interface FooServiceConfig {
              fun c(): String
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val fooModule = loadClass("\$FooService_Config_Module")
        assertThat(fooModule.getMethod("fooServiceConfig", Config::class.java, ConfigValueMapper::class.java).returnType)
            .isEqualTo(loadClass("FooService\$Config"))
        val barModule = loadClass("\$BarService_Config_Module")
        assertThat(barModule.methods.map { it.returnType }).containsExactly(loadClass("BarService\$Config"))
        val topLevelModule = loadClass("FooServiceConfigModule")
        assertThat(topLevelModule.getMethod("fooServiceConfig", Config::class.java, ConfigValueMapper::class.java).returnType)
            .isEqualTo(loadClass("FooServiceConfig"))
    }

    @Test
    fun testInternalConfigSource() {
        val mapper = compileConfig(
            listOf<Any>(), """
            @ConfigSource("test.path")
            internal data class TestConfig(val value: Int)
            """.trimIndent()
        )
        val moduleClass = loadClass("TestConfigModule")
        val module = java.lang.reflect.Proxy.newProxyInstance(moduleClass.classLoader, arrayOf(moduleClass)) { proxy, method, args ->
            java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, *args)
        }
        val config = ConfigMappingUtils.fromMap(mapOf("test" to mapOf("path" to mapOf("value" to 42))))
        val provider = moduleClass.getMethod("testConfig", Config::class.java, ConfigValueMapper::class.java)
        assertThat(provider.invoke(module, config, mapper)).isEqualTo(new("TestConfig", 42))
    }
}
