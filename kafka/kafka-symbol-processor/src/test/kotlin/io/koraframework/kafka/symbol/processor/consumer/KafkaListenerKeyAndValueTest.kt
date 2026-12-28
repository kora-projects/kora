package io.koraframework.kafka.symbol.processor.consumer

import org.apache.kafka.common.serialization.Deserializer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import io.koraframework.application.graph.ValueOf
import io.koraframework.common.annotation.Tag
import io.koraframework.kafka.common.consumer.ConsumerAwareRebalanceListener
import io.koraframework.kafka.common.consumer.KafkaListenerConfig
import io.koraframework.kafka.common.consumer.containers.handlers.KafkaRecordHandler
import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerTelemetryFactory

class KafkaListenerKeyAndValueTest : AbstractKafkaListenerAnnotationProcessorTest() {
    @Test
    fun testProcessValue() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(value: String) {
                }
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testProcessValueWithTaggedListener() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener(value = "test.config.path", tag = String::class)
                fun process(value: String) {
                }
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testProcessValueSuspend() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                suspend fun process(value: String) {
                }
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testProcessValueWithTag() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(@Tag(KafkaListenerClass::class) value: String) {
                }
            }
            
            """.trimIndent()
        )
        compileResult.assertSuccess()
        val module = loadClass("KafkaListenerClassModule")
        val container = module.getMethod(
            "kafkaListenerClassProcessContainer",
            KafkaListenerConfig::class.java,
            ValueOf::class.java,
            Deserializer::class.java,
            Deserializer::class.java,
            KafkaConsumerTelemetryFactory::class.java,
            ConsumerAwareRebalanceListener::class.java
        )
        val valueDeserializer = container.parameters[3]

        val valueTag = valueDeserializer.getAnnotation(Tag::class.java)

        assertThat(valueTag).isNotNull()
        assertThat(valueTag.value.java).isEqualTo(loadClass("KafkaListenerClass"))
    }

    @Test
    fun testProcessKeyAndValue() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(key: String, value: String) {
                }
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testProcessKeyAndValueWithTag() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(@Tag(KafkaListenerClass::class) key: String, @Tag(String::class) value: String) {
                }
            }
            
            """.trimIndent()
        )
        val module = loadClass("KafkaListenerClassModule")
        val container = module.getMethod(
            "kafkaListenerClassProcessContainer",
            KafkaListenerConfig::class.java,
            ValueOf::class.java,
            Deserializer::class.java,
            Deserializer::class.java,
            KafkaConsumerTelemetryFactory::class.java,
            ConsumerAwareRebalanceListener::class.java
        )
        val keyDeserializer = container.parameters[2]
        val valueDeserializer = container.parameters[3]

        val keyTag = keyDeserializer.getAnnotation(Tag::class.java)
        val valueTag = valueDeserializer.getAnnotation(Tag::class.java)

        assertThat(keyTag).isNotNull()
        assertThat(keyTag.value.java).isEqualTo(loadClass("KafkaListenerClass"))
        assertThat(valueTag).isNotNull()
        assertThat(valueTag.value.java).isEqualTo(String::class.java)
    }

    @Test
    fun testProcessValueAndValueException() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(value: String?, exception: RecordValueDeserializationException?) {
                }
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testProcessValueAndException() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(value: String?, exception: Exception?) {
                }
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testProcessValueAndConsumer() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(consumer: Consumer<*,*>, value: String?, exception: Exception?) {
                }
            }

            """.trimIndent()
        )
    }

    @Test
    fun testProcessKeyValueAndException() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(key: String?, value: String?, exception: Exception?) {
                }
            }

            """.trimIndent()
        )
    }

    @Test
    fun testProcessValueAndHeaders() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(value: String, headers: Headers) {
                }
            }

            """.trimIndent()
        )
    }

    @Test
    fun testProcessKeyAndValueAndHeaders() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(key: String, value: String, headers: Headers) {
                }
            }

            """.trimIndent()
        )
    }

    @Test
    fun testProcessKeyValueHeaderAndException() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(key: String?, value: String?, headers: Headers, exception: Exception?) {
                }
            }

            """.trimIndent()
        )
    }

    @Test
    fun testProcessKeyValueHeadersAndConsumer() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(consumer: Consumer<*,*>, key: String?, value: String?, headers: Headers, exception: Exception?) {
                }
            }

            """.trimIndent()
        )
    }

    @Test
    fun testProcessKeyValueAndHeadersTypeAliases() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(key: OrderId, value: Payload, headers: RecordHeaders) {
                }
            }

            typealias OrderId = String
            typealias Payload = String
            typealias RecordHeaders = Headers
            """.trimIndent()
        )
    }

    @Test
    fun testProcessKeyValueConsumerAndExceptionsTypeAliases() {
        compile(
            """
            class KafkaListenerClass {
                @KafkaListener("test.config.path")
                fun process(key: String?, value: Long?, consumer: RecordConsumer<Long>, keyError: KeyError?, error: AnyError?) {
                }
            }

            typealias RecordConsumer<V> = Consumer<String, V>
            typealias KeyError = RecordKeyDeserializationException
            typealias AnyError = Exception
            """.trimIndent()
        )

        val handler = loadClass("KafkaListenerClassModule").methods.first { it.name == "kafkaListenerClassProcessHandler" }
        assertThat(handler.genericReturnType.typeName).isEqualTo("${KafkaRecordHandler::class.java.name}<java.lang.String, java.lang.Long>")
    }
}
