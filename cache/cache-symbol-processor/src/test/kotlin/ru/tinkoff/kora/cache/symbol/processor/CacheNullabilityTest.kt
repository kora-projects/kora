package ru.tinkoff.kora.cache.symbol.processor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.tinkoff.kora.ksp.common.AbstractSymbolProcessorTest

class CacheNullabilityTest : AbstractSymbolProcessorTest() {

    override fun commonImports(): String {
        return super.commonImports() + """
            import ru.tinkoff.kora.cache.annotation.*
            import ru.tinkoff.kora.cache.caffeine.CaffeineCache
            import ru.tinkoff.kora.cache.redis.RedisCache
            """.trimIndent()
    }

    @Test
    fun redisCompositeKeyIsAssertedOnce() {
        compile0(
            """
            @Cache("composite")
            interface CompositeCache : RedisCache<CompositeCache.Key, String> {
                data class Key(val first: String, val second: Int, val third: Long)
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()
        assertThat(compileResult.messages).noneMatch { it.contains("non-null assertion", ignoreCase = true) }
    }

    @Test
    fun multiCacheableBackfillWithNullableKey() {
        compile0(
            """
            @Cache("first")
            interface FirstCache : CaffeineCache<String, String>
            """.trimIndent(),
            """
            @Cache("second")
            interface SecondCache : CaffeineCache<String, String>
            """.trimIndent(),
            """
            open class CacheableService {
                @Cacheable(FirstCache::class)
                @Cacheable(SecondCache::class)
                open fun get(id: String?): String = "value"
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun cachePutWithNullableResult() {
        compile0(
            """
            @Cache("first")
            interface FirstCache : CaffeineCache<String, String>
            """.trimIndent(),
            """
            open class CachePutService {
                @CachePut(FirstCache::class)
                open fun put(id: String): String? = null

                @CachePut(FirstCache::class)
                open suspend fun putSuspend(id: String): String? = null
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun cacheableWithNullableResult() {
        compile0(
            """
            @Cache("first")
            interface FirstCache : CaffeineCache<String, String>
            """.trimIndent(),
            """
            @Cache("second")
            interface SecondCache : CaffeineCache<String, String>
            """.trimIndent(),
            """
            open class CacheableNullableService {
                @Cacheable(FirstCache::class)
                @Cacheable(SecondCache::class)
                open fun get(id: String): String? = null

                @Cacheable(FirstCache::class)
                open suspend fun getSuspend(id: String): String? = null
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun nonNullParameterOnNullableKeyCacheHasNoSenselessNullCheck() {
        compile0(
            """
            @Cache("nullable")
            interface NullableKeyCache : CaffeineCache<String?, String>
            """.trimIndent(),
            """
            open class NullableKeyService {
                @Cacheable(NullableKeyCache::class)
                open fun get(id: String): String = "value"
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()
        assertThat(compileResult.messages).noneMatch { it.contains("always 'true'") }
    }
}
