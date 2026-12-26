package io.koraframework.cache.symbol.processor

import io.koraframework.aop.symbol.processor.AopSymbolProcessorProvider
import io.koraframework.ksp.common.AbstractSymbolProcessorTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class CacheMixedAnnotationsTest : AbstractSymbolProcessorTest() {

    @ParameterizedTest
    @CsvSource(
        "Cacheable, CachePut",
        "Cacheable, CacheInvalidate",
        "Cacheable, CacheInvalidateAll",
        "CachePut, CacheInvalidate",
        "CachePut, CacheInvalidateAll",
        "CacheInvalidate, CacheInvalidateAll",
    )
    fun differentCacheOperationsOnOneMethodAreRejected(first: String, second: String) {
        val result = compile0(
            listOf(AopSymbolProcessorProvider(), CacheSymbolProcessorProvider()),
            """
            @io.koraframework.cache.annotation.Cache("first")
            interface FirstCache : io.koraframework.cache.caffeine.CaffeineCache<String, String>
            """.trimIndent(),
            """
            @io.koraframework.cache.annotation.Cache("second")
            interface SecondCache : io.koraframework.cache.caffeine.CaffeineCache<String, String>
            """.trimIndent(),
            """
            open class Service {
              @io.koraframework.cache.annotation.$first(FirstCache::class)
              @io.koraframework.cache.annotation.$second(SecondCache::class)
              open fun load(key: String): String = key
            }
            """.trimIndent()
        )

        assertThat(result.assertFailure().messages.joinToString("\n"))
            .contains("A method can use only one cache operation type at a time.")
            .contains("Found annotation types: [$first, $second]")
    }
}
