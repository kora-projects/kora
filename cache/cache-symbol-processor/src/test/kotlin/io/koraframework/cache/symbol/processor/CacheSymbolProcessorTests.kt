package io.koraframework.cache.symbol.processor

import io.koraframework.aop.symbol.processor.AopSymbolProcessorProvider
import io.koraframework.cache.symbol.processor.testcache.DummyCacheTagged
import io.koraframework.cache.symbol.processor.testcache.DummyInheritFinal
import io.koraframework.cache.symbol.processor.testcache.DummyInheritMediator
import io.koraframework.cache.symbol.processor.testdata.*
import io.koraframework.ksp.common.AbstractSymbolProcessorTest
import io.koraframework.ksp.common.CompilationErrorException
import io.koraframework.ksp.common.symbolProcess
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import kotlin.reflect.KClass

class CacheSymbolProcessorTests : AbstractSymbolProcessorTest() {

    fun processClass(clazz: KClass<*>) = symbolProcess(listOf(AopSymbolProcessorProvider(), CacheSymbolProcessorProvider()), listOf(clazz))

    @Test
    fun cacheKeyArgumentMissing() {
        assertThrows(
            CompilationErrorException::class.java
        ) { processClass(CacheableArgumentMissing::class) }
    }

    @Test
    fun cacheKeyMapper() {
        assertDoesNotThrow { processClass(CacheableMapper::class) }
    }

    @Test
    fun cacheAsyncMode() {
        assertDoesNotThrow { processClass(CacheableAsync::class) }
    }

    @Test
    fun cacheRedisKeyMapperTagged() {
        assertDoesNotThrow { processClass(DummyCacheTagged::class) }
    }

    @Test
    fun cacheInheritFinalCacheScanner() {
        assertDoesNotThrow { processClass(DummyInheritFinal::class) }
    }

    @Test
    fun cacheInheritMediatorCacheScanner() {
        assertDoesNotThrow { processClass(DummyInheritMediator::class) }
    }

    @Test
    fun cacheKeyArgumentWrongOrderMapper() {
        assertDoesNotThrow { processClass(CacheableArgumentWrongOrderMapper::class) }
    }

    @Test
    fun cacheKeyArgumentWrongTypeMapper() {
        assertDoesNotThrow { processClass(CacheableArgumentWrongTypeMapper::class) }
    }

    @Test
    fun cacheNamePatternMismatch() {
        assertThrows(
            CompilationErrorException::class.java
        ) { processClass(CacheableNameInvalid::class) }
    }

    @Test
    fun cacheGetForVoidSignature() {
        assertThrows(
            CompilationErrorException::class.java
        ) { processClass(CacheableGetVoid::class) }
    }

    @Test
    fun cachePutForVoidSignature() {
        assertThrows(
            CompilationErrorException::class.java
        ) { processClass(CacheablePutVoid::class) }
    }

    @Test
    fun testInnerTypeCache() {
        compile0(listOf(AopSymbolProcessorProvider(), CacheSymbolProcessorProvider()), """
        interface OuterType {
          @io.koraframework.cache.annotation.Cache("test")
          interface MyCache : io.koraframework.cache.caffeine.CaffeineCache<String, String>
        }
        """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun keywordParameterNameAsKey() {
        compile0(listOf(AopSymbolProcessorProvider(), CacheSymbolProcessorProvider()), """
        @io.koraframework.cache.annotation.Cache("test")
        interface MyCache : io.koraframework.cache.caffeine.CaffeineCache<String, String>
        """.trimIndent(), """
        open class CacheTarget {
          @io.koraframework.cache.annotation.Cacheable(MyCache::class)
          open fun get(`in`: String): String = `in`

          @io.koraframework.cache.annotation.CachePut(MyCache::class, args = ["in"])
          open fun put(`in`: String, `object`: String): String = `in` + `object`

          @io.koraframework.cache.annotation.CacheInvalidate(MyCache::class)
          open fun invalidate(`in`: String) {}

          @io.koraframework.cache.annotation.CacheInvalidateAll(MyCache::class)
          open fun invalidateAll(`in`: String) {}
        }
        """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun keywordParameterNamesAsCompositeKey() {
        compile0(listOf(AopSymbolProcessorProvider(), CacheSymbolProcessorProvider()), """
        @io.koraframework.cache.annotation.Cache("test")
        interface MyCache : io.koraframework.cache.caffeine.CaffeineCache<Key, String>
        """.trimIndent(), """
        data class Key(val first: String, val second: Long)

        open class CacheTarget {
          @io.koraframework.cache.annotation.Cacheable(MyCache::class)
          open fun get(`in`: String, `object`: Long): String = `in` + `object`
        }
        """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun keywordParameterNamesWithKeyMapper() {
        compile0(listOf(AopSymbolProcessorProvider(), CacheSymbolProcessorProvider()), """
        @io.koraframework.cache.annotation.Cache("test")
        interface MyCache : io.koraframework.cache.caffeine.CaffeineCache<String, String>
        """.trimIndent(), """
        open class CacheTarget {
          @io.koraframework.cache.annotation.Cacheable(MyCache::class)
          open fun get(`in`: String, `object`: Long): String = `in` + `object`
        }
        """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun keywordParameterNamesWithCustomKeyMapper() {
        compile0(listOf(AopSymbolProcessorProvider(), CacheSymbolProcessorProvider()), """
        @io.koraframework.cache.annotation.Cache("test")
        interface MyCache : io.koraframework.cache.caffeine.CaffeineCache<String, String>
        """.trimIndent(), """
        class KeyMapper : io.koraframework.cache.CacheKeyMapper.CacheKeyMapper2<String, String, Long> {
          override fun map(first: String, second: Long): String = first + second
        }

        open class CacheTarget {
          @io.koraframework.common.annotation.Mapping(KeyMapper::class)
          @io.koraframework.cache.annotation.Cacheable(MyCache::class)
          open fun get(`in`: String, `object`: Long): String = `in` + `object`
        }
        """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun keywordFunctionName() {
        compile0(listOf(AopSymbolProcessorProvider(), CacheSymbolProcessorProvider()), """
        @io.koraframework.cache.annotation.Cache("test")
        interface MyCache : io.koraframework.cache.caffeine.CaffeineCache<String, String>
        """.trimIndent(), """
        open class CacheTarget {
          @io.koraframework.cache.annotation.Cacheable(MyCache::class)
          open fun `in`(key: String): String = key
        }
        """.trimIndent()
        )
        compileResult.assertSuccess()
    }
}
