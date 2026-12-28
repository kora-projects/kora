package io.koraframework.logging.symbol.processor.aop

import com.google.devtools.ksp.processing.SymbolProcessorProvider
import io.koraframework.json.ksp.JsonSymbolProcessorProvider
import io.koraframework.logging.common.masking.MaskingFull
import io.koraframework.logging.common.masking.MaskingKeepFirst
import io.koraframework.logging.common.masking.MaskingKeepLast
import io.koraframework.logging.common.masking.MaskingRules
import io.koraframework.logging.symbol.processor.MaskingRulesSymbolProcessorProvider
import org.assertj.core.api.Assertions.assertThat
import org.intellij.lang.annotations.Language
import org.junit.jupiter.api.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

class MaskingRulesTest : AbstractLogAspectTest() {
    private val withJson = listOf(JsonSymbolProcessorProvider(), MaskingRulesSymbolProcessorProvider())
    private val rulesOnly = listOf(MaskingRulesSymbolProcessorProvider())

    override fun commonImports() = super.commonImports() + """
        import io.koraframework.json.common.annotation.JsonDiscriminatorField
        
        """.trimIndent()

    @Test
    fun recursiveTypeDoesNotWeakenOtherRules() {
        compileRules(
            withJson,
            """
            @Json
            data class Item(@Mask(MaskingKeepLast::class) val number: String)
            """.trimIndent(),
            """
            @Json
            data class Node(@Mask(MaskingKeepLast::class) val number: String, val next: Node?)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val node: Node, val item: Item, @Mask val number: String)
            """.trimIndent()
        )

        assertThat(strategy("Order", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "node", "next", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "node", "number")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "item", "number")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun sealedSubtypesWithDifferentStrategiesAreMaskedCompletely() {
        compileRules(
            withJson,
            """
            @Json
            @JsonDiscriminatorField("@type")
            sealed interface Payment
            """.trimIndent(),
            """
            @Json
            data class Card(@Mask(MaskingKeepLast::class) val number: String, @Mask(MaskingKeepLast::class) val holder: String, @Mask(MaskingKeepLast::class) val code: String) : Payment
            """.trimIndent(),
            """
            @Json
            data class Account(@Mask(MaskingKeepFirst::class) val number: String) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(@Mask val code: String, val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "payment", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "payment", "holder")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "payment", "code")).isEqualTo(MaskingFull::class.java)
    }

    @Test
    fun growingTypeArgument() {
        compileRules(
            rulesOnly,
            """
            @Json
            data class Credentials(@Mask(MaskingKeepLast::class) val secret: String)
            """.trimIndent(),
            """
            @Json
            data class Nested<T>(val value: T, val next: Nested<List<T>>?)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val nested: Nested<Credentials>)
            """.trimIndent()
        )

        assertThat(strategy("Order", "nested", "value", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "nested", "next", "value", "secret")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun sealedTypesInsideSealedTypes() {
        val sources = ArrayList<String>()
        for (type in listOf("Outer", "Inner")) {
            sources += "@Json\n@JsonDiscriminatorField(\"@type\")\nsealed interface $type"
        }
        for (i in 0 until 20) {
            sources += "@Json\ndata class Outer$i(val inner$i: Inner) : Outer"
            sources += "@Json\ndata class Inner$i(@Mask(MaskingKeepLast::class) val same: String, @Mask val a$i: String, @Mask val b$i: String, @Mask val c$i: String, @Mask val d$i: String) : Inner"
        }
        sources += "@Mask\n@Json\ndata class Order(val outer: Outer)"
        compileRules(rulesOnly, *sources.toTypedArray())

        assertThat(strategy("Order", "outer", "inner0", "same")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "outer", "inner0", "a0")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "outer", "inner19", "d19")).isEqualTo(MaskingFull::class.java)
    }

    @Test
    fun sealedTypesThatReferToEachOther() {
        val sources = ArrayList<String>()
        for (type in 0 until 6) {
            sources += "@Json\n@JsonDiscriminatorField(\"@type\")\nsealed interface Type$type"
            for (i in 0 until 20) {
                sources += "@Json\ndata class Type${type}Sub$i(@Mask(MaskingKeepLast::class) val secret$type: String, val next: Type${(type + 1) % 6}, val other: Type${(type + 2) % 6}) : Type$type"
            }
        }
        sources += "@Mask\n@Json\ndata class Order(val root: Type0)"
        compileRules(rulesOnly, *sources.toTypedArray())

        assertThat(strategy("Order", "root", "secret0")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "root", "other", "other", "next", "secret5")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun containersAndGenericTypealias() {
        compileRules(
            rulesOnly,
            """
            @Json
            data class Credentials(@Mask(MaskingKeepLast::class) val secret: String)
            typealias Items<T> = List<T>
            """.trimIndent(),
            """
            @Json
            data class Holder(val array: Array<Credentials>, val iterable: Iterable<Credentials>, val list: MutableList<Credentials>, val set: MutableSet<Credentials>, val map: MutableMap<String, Credentials>)
            """.trimIndent(),
            """
            @Json
            data class Aliases(val arrayList: ArrayList<Credentials>, val linkedMap: LinkedHashMap<String, Credentials>, val items: Items<Credentials>?)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val holder: Holder, val aliases: Aliases, val secret: String)
            """.trimIndent()
        )

        for (field in listOf("array", "iterable", "list", "set")) {
            assertThat(strategy("Order", "holder", field, "secret")).`as`(field).isEqualTo(MaskingKeepLast::class.java)
        }
        assertThat(strategy("Order", "holder", "map", "key", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "aliases", "arrayList", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "aliases", "linkedMap", "key", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "aliases", "items", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "secret")).isNull()
    }

    @Test
    fun typeArgumentsThatHaveNoPath() {
        compileRules(
            rulesOnly,
            """
            @Json
            data class Credentials(@Mask(MaskingKeepLast::class) val secret: String)
            """.trimIndent(),
            """
            @Json
            data class Token(@Mask(MaskingKeepFirst::class) val token: String)
            """.trimIndent(),
            """
            @Json
            sealed interface Result<T>
            """.trimIndent(),
            """
            @Json
            data class Ok<T>(val value: T) : Result<List<T>>
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val optional: java.util.Optional<Credentials>, val result: Result<List<Token>>)
            """.trimIndent()
        )

        assertThat(strategy("Order", "optional", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "result", "value", "token")).isEqualTo(MaskingKeepFirst::class.java)
    }

    @Test
    fun maskOnAccessorOfSealedType() {
        compileRules(
            withJson,
            """
            @Json
            @JsonDiscriminatorField("@type")
            sealed interface Payment {
                @get:Mask(MaskingKeepLast::class)
                val number: String
            }
            """.trimIndent(),
            """
            @Json
            data class Card(@JsonField("pan") override val number: String) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "payment", "pan")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun javaRecord() {
        compile0(
            rulesOnly,
            listOf(
                """
                import io.koraframework.json.common.annotation.*;
                import io.koraframework.logging.common.annotation.Mask;
                import io.koraframework.logging.common.masking.MaskingKeepLast;
                
                @Json
                public record Credentials(@Mask(MaskingKeepLast.class) @JsonField("key") String secret, String login) {}
                """.trimIndent(),
                """
                import io.koraframework.json.common.annotation.*;
                
                @Json
                public record Page<T>(T item) {}
                """.trimIndent()
            ),
            """
            @Mask
            @Json
            data class Order(val credentials: Credentials, val page: Page<Credentials>)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Refund(@Mask val key: String, val credentials: Credentials)
            """.trimIndent()
        ).assertSuccess()

        assertThat(strategy("Order", "credentials", "key")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "page", "item", "key")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "credentials", "login")).isNull()
        assertThat(strategy("Refund", "credentials", "key")).isEqualTo(MaskingFull::class.java)
    }

    @Test
    fun jsonFieldWithoutValueIgnoresNamingStrategy() {
        compileRules(
            withJson,
            """
            @Mask
            @Json
            @io.koraframework.common.annotation.NamingStrategy(io.koraframework.common.naming.SnakeCaseNameConverter::class)
            data class Order(@Mask(MaskingKeepLast::class) @JsonField val userToken: String, @Mask val userName: String)
            """.trimIndent()
        )

        assertThat(strategy("Order", "userToken")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "user_name")).isEqualTo(MaskingFull::class.java)
    }

    @Test
    fun rulesOfLoggedTypeComeBeforeMaskOnGetter() {
        compileRules(
            withJson,
            """
            interface HasNumber {
                @get:Mask(MaskingKeepLast::class)
                val number: String
            }
            """.trimIndent(),
            """
            @Json
            data class Payment(override val number: String) : HasNumber
            """.trimIndent(),
            """
            @Json
            data class Card(@get:Mask(MaskingKeepLast::class) val number: String)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(@Mask val number: String, val payment: Payment, val card: Card)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Refund(val payment: Payment, val card: Card)
            """.trimIndent()
        )

        assertThat(strategy("Order", "payment", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "card", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Refund", "payment", "number")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Refund", "card", "number")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun rulesOfLoggedTypeComeBeforeJsonFieldWithoutValue() {
        compileRules(
            withJson,
            """
            @Json
            @io.koraframework.common.annotation.NamingStrategy(io.koraframework.common.naming.SnakeCaseNameConverter::class)
            data class Session(@Mask(MaskingKeepLast::class) @JsonField val userToken: String)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(@Mask val userToken: String, val session: Session)
            """.trimIndent()
        )

        assertThat(strategy("Order", "session", "userToken")).isEqualTo(MaskingFull::class.java)
    }

    @Test
    fun convertedNameOfJsonFieldWithoutValueStaysMasked() {
        compileRules(
            rulesOnly,
            """
            data class Session(@Mask(MaskingKeepLast::class) val userToken: String)
            """.trimIndent(),
            """
            @Mask
            @Json
            @io.koraframework.common.annotation.NamingStrategy(io.koraframework.common.naming.SnakeCaseNameConverter::class)
            data class Order(@Mask @JsonField val userToken: String, val session: Session)
            """.trimIndent()
        )

        assertThat(strategy("Order", "userToken")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "session", "user_token")).isEqualTo(MaskingFull::class.java)
    }

    @Test
    fun nameWithDotIsNotPath() {
        compileRules(
            withJson,
            """
            @Json
            data class Card(val number: String)
            """.trimIndent(),
            """
            @Json
            @JsonDiscriminatorField("@type")
            sealed interface Payment
            """.trimIndent(),
            """
            @Json
            data class CardPayment(val card: Card) : Payment
            """.trimIndent(),
            """
            @Json
            data class TokenPayment(@Mask(MaskingKeepLast::class) @JsonField("card.number") val token: String) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(@Mask val number: String, val payment: Payment)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Refund(val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "payment", "card", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "payment", "card.number")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Refund", "payment", "card", "number")).isNull()
    }

    @Test
    fun rulesByNameAndByPathWithDifferentStrategiesMaskCompletely() {
        compileRules(
            withJson,
            """
            @Json
            data class Account(@Mask val number: String, val parent: Account?)
            """.trimIndent(),
            """
            @Json
            @JsonDiscriminatorField("@type")
            sealed interface Payment
            """.trimIndent(),
            """
            @Json
            data class Card(@Mask(MaskingKeepLast::class) val number: String) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val account: Account, val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "account", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "account", "parent", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "payment", "number")).isEqualTo(MaskingFull::class.java)
    }

    @Test
    fun ruleForMapValuesDoesNotWeakenRuleForField() {
        compileRules(
            withJson,
            """
            @Json
            data class Partial(@Mask(MaskingKeepLast::class) val number: String)
            """.trimIndent(),
            """
            @Json
            data class Complete(@Mask val number: String)
            """.trimIndent(),
            """
            @Json
            data class Main(val main: Complete)
            """.trimIndent(),
            """
            @Json
            @JsonDiscriminatorField("@type")
            sealed interface Payment
            """.trimIndent(),
            """
            @Json
            data class ManyCards(val data: Map<String, Partial>) : Payment
            """.trimIndent(),
            """
            @Json
            data class OneCard(val data: Main) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "payment", "data", "main", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "payment", "data", "other", "number")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun sealedTypesInsideSealedTypesWithoutMask() {
        val sources = ArrayList<String>()
        for (type in 0 until 6) {
            val next = if (type < 5) "Type${type + 1}" else "String"
            sources += "@Json\nsealed interface Type$type"
            for (i in 0 until 20) {
                sources += "@Json\ndata class Type${type}Sub$i(val next: $next) : Type$type"
            }
        }
        sources += "@Mask\n@Json\ndata class Order(val root: Type0)"
        compileRules(rulesOnly, *sources.toTypedArray())

        assertThat(strategy("Order", "root", "next", "next", "next", "next", "next", "next")).isNull()
    }

    @Test
    fun maskInTypeWithoutJson() {
        compileRules(
            rulesOnly,
            """
            interface HasToken {
                @get:Mask(MaskingKeepLast::class)
                val token: String
            }
            """.trimIndent(),
            """
            data class Info(@Mask(MaskingKeepLast::class) val secret: String, override val token: String, val login: String) : HasToken
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val info: Info)
            """.trimIndent()
        )

        assertThat(strategy("Order", "info", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "info", "token")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "info", "login")).isNull()
    }

    @Test
    fun fieldsThatAreNotWrittenAddNoRules() {
        compileRules(
            rulesOnly,
            """
            class Outer {
                @Mask
                fun compute(): String = ""

                @Mask
                @Json
                data class Nested(@Mask val nested: String)
            }
            """.trimIndent(),
            """
            @Json
            data class Node(@Mask @field:io.koraframework.json.common.annotation.JsonSkip val id: String, val next: Node?)
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val id: String, val nested: String, val outer: Outer, val optional: java.util.Optional<Outer>, val node: Node)
            """.trimIndent()
        )

        assertThat(strategy("Order", "id")).isNull()
        assertThat(strategy("Order", "nested")).isNull()
    }

    @Test
    fun strategyThatGeneratedCodeCanNotUse() {
        compileRules(
            withJson,
            """
            @Json
            @JsonDiscriminatorField("@type")
            sealed interface Payment
            """.trimIndent(),
            """
            internal class Hidden : MaskingStrategy {
                override fun mask(value: Any): String = "hidden"
            }
            """.trimIndent(),
            """
            @Json
            data class Card(@Mask(Hidden::class) val number: String) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "payment", "number")).isEqualTo(MaskingFull::class.java)
    }

    @Test
    fun strategyOfFieldComesBeforeStrategyOfItsType() {
        compileRules(
            withJson,
            """
            @Json
            @JsonDiscriminatorField("@type")
            sealed interface Payment
            """.trimIndent(),
            """
            @Mask(MaskingKeepLast::class)
            @Json
            data class Card(@Mask(MaskingFull::class) val number: String, @Mask val holder: String) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "payment", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "payment", "holder")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun selfBoundedTypeParameterBehindStarProjection() {
        compileRules(
            rulesOnly,
            """
            @Json
            data class Credentials(@Mask(MaskingKeepLast::class) val secret: String)
            """.trimIndent(),
            """
            @Json
            data class Range<T : Comparable<T>>(val from: T, val owner: Credentials)
            """.trimIndent(),
            """
            @Json
            data class Pair<T : Comparable<T>, V>(val from: T, val value: V)
            """.trimIndent(),
            """
            @Json
            sealed interface Limit
            """.trimIndent(),
            """
            @Json
            data class Bounded<T : Enum<T>>(val from: T, val owner: Credentials) : Limit
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val range: Range<*>, val pair: Pair<*, Credentials>, val limit: Limit)
            """.trimIndent()
        )

        assertThat(strategy("Order", "range", "owner", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "pair", "value", "secret")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "limit", "owner", "secret")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun strategyBehindTypealias() {
        compileRules(
            rulesOnly,
            """
            typealias Full = MaskingFull
            typealias Last = MaskingKeepLast

            @Json
            sealed interface Payment
            """.trimIndent(),
            """
            @Json
            data class Card(@Mask(Full::class) val number: String, @Mask(Last::class) val holder: String) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(@Mask(Full::class) val id: String, @Mask(Last::class) val code: String, val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "id")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "code")).isEqualTo(MaskingKeepLast::class.java)
        assertThat(strategy("Order", "payment", "number")).isEqualTo(MaskingFull::class.java)
        assertThat(strategy("Order", "payment", "holder")).isEqualTo(MaskingKeepLast::class.java)
    }

    @Test
    fun deprecatedStrategy() {
        allWarningsAsErrors = true
        compileRules(
            rulesOnly,
            """
            @Deprecated("use another")
            class Old : MaskingStrategy {
                override fun mask(value: Any): String = "old"
            }
            """.trimIndent(),
            """
            @Json
            sealed interface Payment
            """.trimIndent(),
            """
            @Suppress("DEPRECATION")
            @Json
            data class Card(@Mask(Old::class) val number: String) : Payment
            """.trimIndent(),
            """
            @Mask
            @Json
            data class Order(val payment: Payment)
            """.trimIndent()
        )

        assertThat(strategy("Order", "payment", "number")?.simpleName).isEqualTo("Old")
    }

    private fun compileRules(processors: List<SymbolProcessorProvider>, @Language("kotlin") vararg sources: String) {
        compile0(processors, *sources).assertSuccess()
    }

    private fun strategy(type: String, vararg path: String): Class<*>? {
        val module = loadClass("$${type}_MaskingRulesModule")
        val proxy = Proxy.newProxyInstance(module.classLoader, arrayOf(module)) { p, method, args -> InvocationHandler.invokeDefault(p, method, *(args ?: emptyArray())) }
        val factory = module.methods.first { it.returnType == MaskingRules::class.java }
        val strategies = factory.parameterTypes.map { it.getConstructor().newInstance() }
        val rules = factory.invoke(proxy, *strategies.toTypedArray()) as MaskingRules<*>
        return rules.strategy(path.toList(), path.last())?.javaClass
    }
}
