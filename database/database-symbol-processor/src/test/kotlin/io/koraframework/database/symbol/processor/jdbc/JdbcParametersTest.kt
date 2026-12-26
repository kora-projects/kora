package io.koraframework.database.symbol.processor.jdbc

import io.koraframework.common.annotation.Tag
import io.koraframework.database.common.telemetry.`$DatabaseTelemetryConfig_ConfigValueMapper`
import io.koraframework.database.common.telemetry.`$DatabaseTelemetryConfig_DatabaseLoggingConfig_ConfigValueMapper`
import io.koraframework.database.common.telemetry.`$DatabaseTelemetryConfig_DatabaseMetricsConfig_ConfigValueMapper`
import io.koraframework.database.common.telemetry.`$DatabaseTelemetryConfig_DatabaseTracingConfig_ConfigValueMapper`
import io.koraframework.database.jdbc.`$JdbcDatabaseConfig_ConfigValueMapper`.JdbcDatabaseConfig_Impl
import io.koraframework.database.jdbc.mapper.parameter.JdbcParameterColumnMapper
import io.koraframework.database.symbol.processor.RepositorySymbolProcessorProvider
import io.koraframework.database.symbol.processor.entity.TestEntity
import io.koraframework.kora.app.ksp.KoraAppProcessorProvider
import io.koraframework.ksp.common.GraphUtil.toGraph
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.kotlin.verify
import java.time.Duration
import java.util.*
import kotlin.reflect.full.findAnnotations
import kotlin.reflect.jvm.jvmErasure

class JdbcParametersTest : AbstractJdbcRepositoryTest() {
    @Test
    fun testConnectionParameter() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(test) VALUES ('test')")
                fun test(connection: Connection)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", executor.mockConnection)

        verify(executor.preparedStatement).execute()
    }

    @Test
    fun testAbstractClassRepository() {
        val config = JdbcDatabaseConfig_Impl(
            "1",
            "2",
            "3",
            "testPool",
            null,
            Duration.ofMillis(1000L),
            Duration.ofMillis(1000L),
            Duration.ofMillis(1000L),
            Duration.ofMillis(1000L),
            Duration.ofMillis(1000L),
            1,
            0,
            Duration.ofMillis(1000L),
            false,
            Properties(),
            `$DatabaseTelemetryConfig_ConfigValueMapper`.DatabaseTelemetryConfig_Impl(
                `$DatabaseTelemetryConfig_DatabaseLoggingConfig_ConfigValueMapper`.DatabaseLoggingConfig_Impl(true),
                `$DatabaseTelemetryConfig_DatabaseMetricsConfig_ConfigValueMapper`.DatabaseMetricsConfig_Impl(true, true, arrayOf<Duration>(), mapOf<String, String>()),
                `$DatabaseTelemetryConfig_DatabaseTracingConfig_ConfigValueMapper`.DatabaseTracingConfig_Impl(true, mapOf())
            )
        )
        val repository = compileForArgs(
            arrayOf(config, executor),
            """
            @Repository
            abstract class TestRepository(val config: JdbcDatabaseConfig) : JdbcRepository {
                @Query("INSERT INTO test(test) VALUES ('test')")
                abstract fun test(connection: Connection)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", executor.mockConnection)

        verify(executor.preparedStatement).execute()
    }

    @Test
    fun testNativeParameter() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(test) VALUES (:value)")
                fun test(value: Int)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", 42)

        verify(executor.preparedStatement).setInt(1, 42)
    }

    @Test
    fun testParametersWithSimilarNames() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(value1, value2) VALUES (:value, :valueTest)")
                fun test(value: String?, valueTest: Int)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", "test", 42)

        verify(executor.mockConnection).prepareStatement("INSERT INTO test(value1, value2) VALUES (?, ?)")
        verify(executor.preparedStatement).setString(1, "test")
        verify(executor.preparedStatement).setInt(2, 42)
    }

    @Test
    fun testEntityFieldMapping() {
        val repository = compile(
            listOf<Any>(), """
            class StringToJsonbParameterMapper: JdbcParameterColumnMapper<String?> {
                override fun set(stmt: PreparedStatement, index: Int, value: String?) {
                    stmt.setObject(index, mapOf("test" to value))
                }
            }
            """.trimIndent(), """
            public data class SomeEntity(val id: Long, @Mapping(StringToJsonbParameterMapper::class) val value: String)
            """.trimIndent(), """
            @Repository
            interface TestRepository: JdbcRepository {
                @Query("INSERT INTO test(id, value) VALUES (:entity.id, :entity.value)")
                fun test(entity: SomeEntity)
            }

            """.trimIndent()
        )

        repository.invoke<Any>("test", new("SomeEntity", 42L, "test-value"))

        verify(executor.preparedStatement).setLong(1, 42L)
        verify(executor.preparedStatement).setObject(2, mapOf("test" to "test-value"))
    }

    @Test
    fun testNativeParameterWithMapping() {
        val repository = compile(
            listOf<Any>(), """
            class StringToJsonbParameterMapper: JdbcParameterColumnMapper<String?> {
                override fun set(stmt: PreparedStatement, index: Int, value: String?) {
                    stmt.setObject(index, mapOf("test" to value))
                }
            }
            """.trimIndent(), """
            @Repository
            interface TestRepository: JdbcRepository {
                @Query("INSERT INTO test(id, value) VALUES (:id, :value)")
                fun test(id: Long, @Mapping(StringToJsonbParameterMapper::class) value: String);
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", 42L, "test-value")

        verify(executor.preparedStatement).setLong(1, 42L)
        verify(executor.preparedStatement).setObject(2, mapOf("test" to "test-value"))
    }

    @Test
    fun testUnknownTypeParameter() {
        val mapper = Mockito.mock(JdbcParameterColumnMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(id, value) VALUES (:id, :value)")
                fun test(id: Long, value: UnknownType)
            }
            
            """.trimIndent(), """
            class UnknownType {}
            
            """.trimIndent()
        )

        repository.invoke<Any>("test", 42L, new("UnknownType"))

        verify(executor.preparedStatement).setLong(1, 42L)
        verify(mapper).set(ArgumentMatchers.same(executor.preparedStatement), ArgumentMatchers.eq(2), ArgumentMatchers.any())
    }

    @Test
    fun testUnknownTypeEntityField() {
        val mapper = Mockito.mock(JdbcParameterColumnMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(id, value) VALUES (:id, :value0.f)")
                fun test(id: Long, value0: TestEntity)
            }
            
            """.trimIndent(), """
            class UnknownType {}
            """.trimIndent(), """
            data class TestEntity (val f: UnknownType)
            """.trimIndent()
        )

        repository.invoke<Any>("test", 42L, new("TestEntity", new("UnknownType")))

        verify(executor.preparedStatement).setLong(1, 42L)
        verify(mapper).set(ArgumentMatchers.same(executor.preparedStatement), ArgumentMatchers.eq(2), ArgumentMatchers.any())
    }

    @Test
    fun testNativeParameterNonFinalMapper() {
        val repository = compile(
            listOf(newGenerated("TestMapper")), """
            open class TestMapper : JdbcParameterColumnMapper<String> {
                override fun set(stmt: PreparedStatement, index: Int, value0: String?) {
                    stmt.setObject(index, mapOf("test" to value0))
                }
            }
            
            """.trimIndent(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(id, value) VALUES (:id, :value0)")
                fun test(id: Long, @Mapping(TestMapper::class) value0: String);
            }
            
            """.trimIndent()
        )
        repository.invoke<Any>("test", 42L, "test-value")
        Mockito.verify(executor.preparedStatement).setLong(1, 42L)
        Mockito.verify(executor.preparedStatement).setObject(2, mapOf("test" to "test-value"))
    }

    @Test
    fun testMultipleParametersWithSameMapper() {
        val repository = compile(
            listOf(newGenerated("TestMapper")), """
            open class TestMapper : JdbcParameterColumnMapper<String> {
                override fun set(stmt: PreparedStatement, index: Int, value0: String?) {
                    stmt.setObject(index, mapOf("test" to value0))
                }
            }
            """.trimIndent(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(id, value) VALUES (:id, :value0)")
                fun test1(id: Long, @Mapping(TestMapper::class) value0: String);
                @Query("INSERT INTO test(id, value) VALUES (:id, :value0)")
                fun test(id: Long, @Mapping(TestMapper::class) value0: String);
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testMultipleParameterFieldsWithSameMapper() {
        val repository = compile(
            listOf(newGenerated("TestMapper")), """
            open class TestMapper : JdbcParameterColumnMapper<TestRecord> {
                override fun set(stmt: PreparedStatement, index: Int, value0: TestRecord?) {
                    stmt.setObject(index, mapOf("test" to value0.toString()))
                }
            }
            """.trimIndent(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(id, value) VALUES (:id, :value0.f1)")
                fun test1(id: Long, value0: TestRecord);
                @Query("INSERT INTO test(id, value) VALUES (:id, :value0.f1)")
                fun test2(id: Long, value0: TestRecord);
                @Query("INSERT INTO test(id, value1, value2) VALUES (:id, :value1.f1, :value2.f1)")
                fun test2(id: Long, value1: TestRecord, value2: TestRecord);
            }
            
            """.trimIndent(), """
            data class TestRecord(@Mapping(TestMapper::class) val f1: TestRecord, @Mapping(TestMapper::class) val f2: TestRecord){}
            
            """.trimIndent()
        )
    }

    @Test
    fun testTagOnParameter() {
        val mapper = Mockito.mock(JdbcParameterColumnMapper::class.java) as JdbcParameterColumnMapper<Int>
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(test) VALUES (:value)")
                fun test(@Tag(TestRepository::class) value: Int)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", 42)

        verify(mapper).set(ArgumentMatchers.same(executor.preparedStatement), ArgumentMatchers.eq(1), ArgumentMatchers.eq(42))

        val mapperConstructorParameter = repository.objectClass.constructors.first().parameters[1]
        Assertions.assertThat(mapperConstructorParameter.type.jvmErasure).isEqualTo(JdbcParameterColumnMapper::class)
        val tag = mapperConstructorParameter.findAnnotations(Tag::class).first()
        Assertions.assertThat(tag).isNotNull()
        Assertions.assertThat(tag.value.java).isEqualTo(loadClass("TestRepository"))
    }

    @Test
    fun testTagOnDataClassParameter() {
        val mapper = Mockito.mock(JdbcParameterColumnMapper::class.java) as JdbcParameterColumnMapper<Int>
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(test) VALUES (:value)")
                fun test(@Tag(TestRepository::class) value: TestEntity)
            }
            """.trimIndent(), """
            data class TestEntity(val value: String)    
            """.trimIndent()
        )

        val mapperConstructorParameter = repository.objectClass.constructors.first().parameters[1]
        Assertions.assertThat(mapperConstructorParameter.type.jvmErasure).isEqualTo(JdbcParameterColumnMapper::class)
        val tag = mapperConstructorParameter.findAnnotations(Tag::class).first()
        Assertions.assertThat(tag).isNotNull()
        Assertions.assertThat(tag.value.java).isEqualTo(loadClass("TestRepository"))
    }

    @Test
    fun testRecordFullParameterMapping() {
        val mapper = Mockito.mock(JdbcParameterColumnMapper::class.java) as JdbcParameterColumnMapper<TestEntity>
        val repository = compile(
            listOf(mapper),
            """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(id, value) VALUES (:rec.field1, :rec)")
                fun test(rec: io.koraframework.database.symbol.processor.entity.TestEntity)
            }
            """.trimIndent()
        )

        val defaultData = TestEntity.defaultData()
        repository.invoke<Any>("test", defaultData)

        verify(executor.preparedStatement).setString(1, "field1")
        verify(mapper).set(ArgumentMatchers.same(executor.preparedStatement), ArgumentMatchers.eq(2), ArgumentMatchers.refEq(defaultData))
    }

    @Test
    fun testTagOnEntityField() {
        val mapper = Mockito.mock(JdbcParameterColumnMapper::class.java) as JdbcParameterColumnMapper<String>
        val repository = compile(
            listOf(mapper), """
        @Repository
        interface TestRepository: JdbcRepository {
            @Query("INSERT INTO test(id, value) VALUES (:entity.id, :entity.value)")
            fun test(entity: TestEntity)
        }
        """.trimIndent(), """
        data class TestEntity(val id: Long, @field:Tag(TestRepository::class) val value: String?)    
        """.trimIndent()
        )

        repository.invoke<Any>("test", new("TestEntity", 42, "test-value"))
        verify(executor.preparedStatement).setLong(1, 42)
        verify(mapper).set(ArgumentMatchers.same(executor.preparedStatement), ArgumentMatchers.eq(2), ArgumentMatchers.eq("test-value"))

        val mapperConstructorParameter = repository.objectClass.constructors.first().parameters[1]
        Assertions.assertThat(mapperConstructorParameter.type.jvmErasure).isEqualTo(JdbcParameterColumnMapper::class)
        val tag = mapperConstructorParameter.findAnnotations(Tag::class).first()
        Assertions.assertThat(tag).isNotNull()
        Assertions.assertThat(tag.value.java).isEqualTo(loadClass("TestRepository"))
    }

    @Test
    fun testSamePrefixParameterNameMapping() {
        val repository = compile(
            listOf<Any>(), """            
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT * FROM test WHERE user_status = 'CREATED'::status_type AND status = :status")
                fun test(status: String)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", "someStatus")
        Mockito.verify(executor.mockConnection).prepareStatement("SELECT * FROM test WHERE user_status = 'CREATED'::status_type AND status = ?")
    }

    @Test
    fun testSamePrefixMultiParameterNameMapping() {
        val repository = compile(
            listOf<Any>(), """            
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT * FROM test WHERE some_status = :status AND user_status = 'CREATED'::status_type AND diff_status = :statusDiff AND other_status = :status AND status = :status")
                fun test(status: String, statusDiff: String)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", "someStatus", "otherStatus")
        Mockito.verify(executor.mockConnection).prepareStatement("SELECT * FROM test WHERE some_status = ? AND user_status = 'CREATED'::status_type AND diff_status = ? AND other_status = ? AND status = ?")
    }

    @Test
    fun testSamePrefixParameterNameMappingNoSpaces() {
        val repository = compile(
            listOf<Any>(), """            
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT * FROM test WHERE user_status='CREATED'::status_type AND status=:status")
                fun test(status: String)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", "someStatus")
        Mockito.verify(executor.mockConnection).prepareStatement("SELECT * FROM test WHERE user_status='CREATED'::status_type AND status=?")
    }

    @Test
    fun testSamePrefixMultiParameterNameMappingNoSpaces() {
        val repository = compile(
            listOf<Any>(), """            
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT * FROM test WHERE some_status=:status AND user_status='CREATED'::status_type AND diff_status=:statusDiff AND other_status=:status AND status=:status")
                fun test(status: String, statusDiff: String)
            }
            """.trimIndent()
        )

        repository.invoke<Any>("test", "someStatus", "otherStatus")
        Mockito.verify(executor.mockConnection).prepareStatement("SELECT * FROM test WHERE some_status=? AND user_status='CREATED'::status_type AND diff_status=? AND other_status=? AND status=?")
    }

    @Test
    fun testNullableEntityFieldsCompileWithoutWarnings() {
        allWarningsAsErrors = true
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(id, value, mapped, inner_value) VALUES (:entity.id, :entity.value, :entity.mapped, :entity.inner.innerValue)")
                fun insertBatch(@Batch entity: List<TestEntity>)

                @Query("INSERT INTO test(id, value, mapped, inner_value) VALUES (:entity.id, :entity.value, :entity.mapped, :entity.inner.innerValue)")
                fun insert(entity: TestEntity)

                @Query("INSERT INTO test(id, value, mapped, inner_value) VALUES (:entity.id, :entity.value, :entity.mapped, :entity.inner.innerValue)")
                fun insertNullable(entity: TestEntity?)
            }
            """.trimIndent(), """
            data class TestEntity(val id: Long, val value: String?, @Mapping(TestValueMapper::class) val mapped: String?, @Embedded val inner: Inner) {
                data class Inner(val innerValue: String?)
            }
            """.trimIndent(), """
            class TestValueMapper : io.koraframework.database.jdbc.mapper.parameter.JdbcParameterColumnMapper<String?> {
                override fun set(stmt: java.sql.PreparedStatement, index: Int, value: String?) {
                    stmt.setString(index, value)
                }
            }
            """.trimIndent()
        )

        repository.invoke<Any>("insertBatch", listOf(new("TestEntity", 1L, null, "m", loadClass("TestEntity\$Inner").constructors[0].newInstance("i"))))
        verify(executor.preparedStatement).setLong(1, 1L)
        verify(executor.preparedStatement).setNull(2, java.sql.Types.VARCHAR)
        verify(executor.preparedStatement).setString(3, "m")
        verify(executor.preparedStatement).setString(4, "i")
    }

    @Test
    fun testMappingWithTagUsesTaggedMapper() {
        compile0(
            listOf(KoraAppProcessorProvider(), RepositorySymbolProcessorProvider()), """
            @KoraApp
            interface Application {
                @Root
                fun root(repository: TestRepository): Any = repository

                fun executor(): JdbcExecutor = io.koraframework.database.symbol.processor.jdbc.MockJdbcExecutor()

                fun mapper(): TestMapper = TestMapper("untagged")

                @Tag(TestMapper::class)
                fun taggedMapper(): TestMapper = TestMapper("tagged")
            }
            """.trimIndent(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(value) VALUES (:value)")
                fun test(@Mapping(TestMapper::class) @Tag(TestMapper::class) value: String)

                @Query("INSERT INTO test(id, value) VALUES (:entity.id, :entity.value)")
                fun testEntity(entity: SomeEntity)
            }
            """.trimIndent(), """
            data class SomeEntity(val id: Long, @Mapping(TestMapper::class) @Tag(TestMapper::class) val value: String)
            """.trimIndent(), """
            open class TestMapper(private val name: String) : JdbcParameterColumnMapper<String?> {
                override fun set(stmt: PreparedStatement, index: Int, value: String?) {
                    stmt.setString(index, name + ":" + value)
                }
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()
        val graph = loadClass("ApplicationGraph").toGraph()
        val executor = graph.findByType(MockJdbcExecutor::class.java)!!
        val repository = graph.findByType(loadClass("TestRepository"))!!
        val testObject = TestObject(repository.javaClass.kotlin, repository)

        testObject.invoke<Any>("test", "a")
        verify(executor.preparedStatement).setString(1, "tagged:a")

        testObject.invoke<Any>("testEntity", new("SomeEntity", 42L, "b"))
        verify(executor.preparedStatement).setString(2, "tagged:b")
    }
}
