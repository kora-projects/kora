package io.koraframework.logging.aspect;

import io.koraframework.json.annotation.processor.JsonAnnotationProcessor;
import io.koraframework.logging.annotation.processor.LoggingAnnotationProcessor;
import io.koraframework.logging.common.masking.MaskingFull;
import io.koraframework.logging.common.masking.MaskingKeepFirst;
import io.koraframework.logging.common.masking.MaskingKeepLast;
import io.koraframework.logging.common.masking.MaskingRules;
import org.intellij.lang.annotations.Language;
import org.junit.jupiter.api.Test;

import javax.tools.Diagnostic;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class MaskingRulesTest extends AbstractLogAspectTest {

    @Override
    protected String commonImports() {
        return super.commonImports() + """
            import io.koraframework.json.common.JsonNullable;
            import io.koraframework.json.common.annotation.JsonDiscriminatorField;
            import java.util.List;
            """;
    }

    @Test
    void recursiveTypeDoesNotWeakenOtherRules() throws Exception {
        this.compileRules("""
            @Json
            public record Item(@Mask(MaskingKeepLast.class) String number) {}
            """, """
            @Json
            public record Node(@Mask(MaskingKeepLast.class) String number, Node next) {}
            """, """
            @Mask
            @Json
            public record Order(Node node, Item item, @Mask String number) {}
            """);

        assertThat(this.strategy("Order", "number")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "node", "next", "number")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "node", "number")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "item", "number")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void sealedSubtypesWithDifferentStrategiesAreMaskedCompletely() throws Exception {
        this.compileRules("""
            @Json
            @JsonDiscriminatorField("@type")
            public sealed interface Payment permits Card, Account {}
            """, """
            @Json
            public record Card(@Mask(MaskingKeepLast.class) String number, @Mask(MaskingKeepLast.class) String holder, @Mask(MaskingKeepLast.class) String code) implements Payment {}
            """, """
            @Json
            public record Account(@Mask(MaskingKeepFirst.class) String number) implements Payment {}
            """, """
            @Mask
            @Json
            public record Order(@Mask String code, Payment payment) {}
            """);

        assertThat(this.strategy("Order", "payment", "number")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "payment", "holder")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "payment", "code")).isEqualTo(MaskingFull.class);
    }

    @Test
    void rawGenericType() throws Exception {
        this.compileRules("""
            @Json
            public record Credentials(@Mask(MaskingKeepLast.class) String secret) {}
            """, """
            @Json
            public record Page<T>(String title, List<Credentials> items) {}
            """, """
            public class PageWriter implements io.koraframework.json.common.JsonWriter<Page> {
              @Override
              public void write(tools.jackson.core.JsonGenerator generator, Page page) {}
            }
            """, """
            @Mask
            @Json
            public record Order(@Mapping(PageWriter.class) Page page) {}
            """);

        assertThat(this.strategy("Order", "page", "items", "secret")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void subtypeOfRawSealedType() throws Exception {
        super.compile(List.of(new LoggingAnnotationProcessor()), """
            @Json
            public record Credentials(@Mask(MaskingKeepLast.class) String secret) {}
            """, """
            @Json
            public sealed interface Result<T> permits Ok {}
            """, """
            @Json
            public record Ok(Credentials value) implements Result {}
            """, """
            @Mask
            @Json
            public record Order(Result<Credentials> result) {}
            """).assertSuccess();

        assertThat(this.strategy("Order", "result", "value", "secret")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void maskOnMethodNamedGet() throws Exception {
        super.compile(List.of(new LoggingAnnotationProcessor()), """
            public interface Holder {
              @Mask
              String get();
            }
            """, """
            @Json
            public record Card(@Mask(MaskingKeepLast.class) String number) implements Holder {
              @Override
              public String get() { return number; }
            }
            """, """
            @Mask
            @Json
            public record Order(java.util.Optional<Card> card) {}
            """).assertSuccess();

        assertThat(this.strategy("Order", "card", "number")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void deprecatedStrategy() throws Exception {
        super.compile(List.of(new LoggingAnnotationProcessor()), """
            @Deprecated(forRemoval = true)
            public class Old implements MaskingStrategy {
              @Override
              public String mask(Object value) { return "old"; }
            }
            """, """
            @Json
            public sealed interface Payment permits Card {}
            """, """
            @SuppressWarnings("removal")
            @Json
            public record Card(@Mask(Old.class) String number) implements Payment {}
            """, """
            @Mask
            @Json
            public record Order(Payment payment) {}
            """).assertSuccess();

        assertThat(this.compileResult.diagnostic()).noneMatch(d -> d.getKind() == Diagnostic.Kind.MANDATORY_WARNING);
        assertThat(this.strategy("Order", "payment", "number").getSimpleName()).isEqualTo("Old");
    }

    @Test
    void growingTypeArgument() throws Exception {
        super.compile(List.of(new LoggingAnnotationProcessor()), """
            @Json
            public record Credentials(@Mask(MaskingKeepLast.class) String secret) {}
            """, """
            @Json
            public record Nested<T>(T value, Nested<List<T>> next) {}
            """, """
            @Mask
            @Json
            public record Order(Nested<Credentials> nested) {}
            """).assertSuccess();

        assertThat(this.strategy("Order", "nested", "value", "secret")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "nested", "next", "value", "secret")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void sealedTypesInsideSealedTypes() throws Exception {
        var sources = new ArrayList<String>();
        for (var type : List.of("Outer", "Inner")) {
            sources.add("""
                @Json
                @JsonDiscriminatorField("@type")
                public sealed interface %s permits %s {}
                """.formatted(type, IntStream.range(0, 20).mapToObj(i -> type + i).collect(Collectors.joining(", "))));
        }
        for (int i = 0; i < 20; i++) {
            sources.add("""
                @Json
                public record Outer%d(Inner inner%d) implements Outer {}
                """.formatted(i, i));
            sources.add("""
                @Json
                public record Inner%d(@Mask(MaskingKeepLast.class) String same, @Mask String a%d, @Mask String b%d, @Mask String c%d, @Mask String d%d) implements Inner {}
                """.formatted(i, i, i, i, i));
        }
        sources.add("""
            @Mask
            @Json
            public record Order(Outer outer) {}
            """);
        this.compileRules(sources.toArray(String[]::new));

        assertThat(this.strategy("Order", "outer", "inner0", "same")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "outer", "inner0", "a0")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "outer", "inner19", "d19")).isEqualTo(MaskingFull.class);
    }

    @Test
    void sealedTypesThatReferToEachOther() throws Exception {
        var sources = new ArrayList<String>();
        for (int type = 0; type < 6; type++) {
            var name = "Type" + type;
            sources.add("""
                @Json
                @JsonDiscriminatorField("@type")
                public sealed interface %s permits %s {}
                """.formatted(name, IntStream.range(0, 20).mapToObj(i -> name + "Sub" + i).collect(Collectors.joining(", "))));
            for (int i = 0; i < 20; i++) {
                sources.add("""
                    @Json
                    public record %sSub%d(@Mask(MaskingKeepLast.class) String secret%d, Type%d next, Type%d other) implements %s {}
                    """.formatted(name, i, type, (type + 1) % 6, (type + 2) % 6, name));
            }
        }
        sources.add("""
            @Mask
            @Json
            public record Order(Type0 root) {}
            """);
        this.compileRules(sources.toArray(String[]::new));

        assertThat(this.strategy("Order", "root", "secret0")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "root", "other", "other", "next", "secret5")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void typeArgumentsThatHaveNoPath() throws Exception {
        super.compile(List.of(new LoggingAnnotationProcessor()), """
            @Json
            public record Credentials(@Mask(MaskingKeepLast.class) String secret) {}
            """, """
            @Json
            public record Token(@Mask(MaskingKeepFirst.class) String token) {}
            """, """
            @Json
            public sealed interface Result<T> permits Ok {}
            """, """
            @Json
            public record Ok<T>(T value) implements Result<List<T>> {}
            """, """
            @Mask
            @Json
            public record Order(java.util.Optional<Credentials> optional, List<? extends Credentials> wildcard, Result<List<Token>> result) {}
            """).assertSuccess();

        assertThat(this.strategy("Order", "optional", "secret")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "wildcard", "secret")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "result", "value", "token")).isEqualTo(MaskingKeepFirst.class);
    }

    @Test
    void maskOnAccessorOfSealedType() throws Exception {
        this.compileRules("""
            @Json
            @JsonDiscriminatorField("@type")
            public sealed interface Payment permits Card {
              @Mask(MaskingKeepLast.class)
              String number();
            }
            """, """
            @Json
            public record Card(@JsonField("pan") String number) implements Payment {}
            """, """
            @Mask
            @Json
            public record Order(Payment payment) {}
            """);

        assertThat(this.strategy("Order", "payment", "pan")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void jsonFieldWithoutValueIgnoresNamingStrategy() throws Exception {
        this.compileRules("""
            @Mask
            @Json
            @io.koraframework.common.annotation.NamingStrategy(io.koraframework.common.naming.SnakeCaseNameConverter.class)
            public record Order(@Mask(MaskingKeepLast.class) @JsonField String userToken, @Mask String userName) {}
            """);

        assertThat(this.strategy("Order", "userToken")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "user_name")).isEqualTo(MaskingFull.class);
    }

    @Test
    void rulesOfLoggedTypeComeBeforeMaskOnParentAccessor() throws Exception {
        this.compileRules("""
            public interface HasNumber {
              @Mask(MaskingKeepLast.class)
              String number();
            }
            """, """
            @Json
            public record Payment(String number) implements HasNumber {}
            """, """
            @Mask
            @Json
            public record Order(@Mask String number, Payment payment) {}
            """, """
            @Mask
            @Json
            public record Refund(Payment payment) {}
            """);

        assertThat(this.strategy("Order", "payment", "number")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Refund", "payment", "number")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void rulesOfLoggedTypeComeBeforeJsonFieldWithoutValue() throws Exception {
        this.compileRules("""
            @Json
            @io.koraframework.common.annotation.NamingStrategy(io.koraframework.common.naming.SnakeCaseNameConverter.class)
            public record Session(@Mask(MaskingKeepLast.class) @JsonField String userToken) {}
            """, """
            @Mask
            @Json
            public record Order(@Mask String userToken, Session session) {}
            """);

        assertThat(this.strategy("Order", "session", "userToken")).isEqualTo(MaskingFull.class);
    }

    @Test
    void convertedNameOfJsonFieldWithoutValueStaysMasked() throws Exception {
        super.compile(List.of(new LoggingAnnotationProcessor()), """
            public record Session(@Mask(MaskingKeepLast.class) String userToken) {}
            """, """
            @Mask
            @Json
            @io.koraframework.common.annotation.NamingStrategy(io.koraframework.common.naming.SnakeCaseNameConverter.class)
            public record Order(@Mask @JsonField String userToken, Session session) {}
            """).assertSuccess();

        assertThat(this.strategy("Order", "userToken")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "session", "user_token")).isEqualTo(MaskingFull.class);
    }

    @Test
    void nameWithDotIsNotPath() throws Exception {
        this.compileRules("""
            @Json
            public record Card(String number) {}
            """, """
            @Json
            @JsonDiscriminatorField("@type")
            public sealed interface Payment permits CardPayment, TokenPayment {}
            """, """
            @Json
            public record CardPayment(Card card) implements Payment {}
            """, """
            @Json
            public record TokenPayment(@Mask(MaskingKeepLast.class) @JsonField("card.number") String token) implements Payment {}
            """, """
            @Mask
            @Json
            public record Order(@Mask String number, Payment payment) {}
            """, """
            @Mask
            @Json
            public record Refund(Payment payment) {}
            """);

        assertThat(this.strategy("Order", "payment", "card", "number")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "payment", "card.number")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Refund", "payment", "card", "number")).isNull();
    }

    @Test
    void rulesByNameAndByPathWithDifferentStrategiesMaskCompletely() throws Exception {
        this.compileRules("""
            @Json
            public record Account(@Mask String number, Account parent) {}
            """, """
            @Json
            @JsonDiscriminatorField("@type")
            public sealed interface Payment permits Card {}
            """, """
            @Json
            public record Card(@Mask(MaskingKeepLast.class) String number) implements Payment {}
            """, """
            @Mask
            @Json
            public record Order(Account account, Payment payment) {}
            """);

        assertThat(this.strategy("Order", "account", "number")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "account", "parent", "number")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "payment", "number")).isEqualTo(MaskingFull.class);
    }

    @Test
    void ruleForMapValuesDoesNotWeakenRuleForField() throws Exception {
        this.compileRules("""
            @Json
            public record Partial(@Mask(MaskingKeepLast.class) String number) {}
            """, """
            @Json
            public record Complete(@Mask String number) {}
            """, """
            @Json
            public record Main(Complete main) {}
            """, """
            @Json
            @JsonDiscriminatorField("@type")
            public sealed interface Payment permits ManyCards, OneCard {}
            """, """
            @Json
            public record ManyCards(java.util.Map<String, Partial> data) implements Payment {}
            """, """
            @Json
            public record OneCard(Main data) implements Payment {}
            """, """
            @Mask
            @Json
            public record Order(Payment payment) {}
            """);

        assertThat(this.strategy("Order", "payment", "data", "main", "number")).isEqualTo(MaskingFull.class);
        assertThat(this.strategy("Order", "payment", "data", "other", "number")).isEqualTo(MaskingKeepLast.class);
    }

    @Test
    void sealedTypesInsideSealedTypesWithoutMask() throws Exception {
        var sources = new ArrayList<String>();
        for (int type = 0; type < 6; type++) {
            var name = "Type" + type;
            var next = type < 5 ? "Type" + (type + 1) : "String";
            sources.add("""
                @Json
                public sealed interface %s permits %s {}
                """.formatted(name, IntStream.range(0, 20).mapToObj(i -> name + "Sub" + i).collect(Collectors.joining(", "))));
            for (int i = 0; i < 20; i++) {
                sources.add("""
                    @Json
                    public record %sSub%d(%s next) implements %s {}
                    """.formatted(name, i, next, name));
            }
        }
        sources.add("""
            @Mask
            @Json
            public record Order(Type0 root) {}
            """);
        super.compile(List.of(new LoggingAnnotationProcessor()), sources.toArray(String[]::new)).assertSuccess();

        assertThat(this.strategy("Order", "root", "next", "next", "next", "next", "next", "next")).isNull();
    }

    @Test
    void maskInTypeWithoutJson() throws Exception {
        super.compile(List.of(new LoggingAnnotationProcessor()), """
            public interface HasToken {
              @Mask(MaskingKeepLast.class)
              String token();
            }
            """, """
            public record Info(@Mask(MaskingKeepLast.class) String secret, String token, String login) implements HasToken {}
            """, """
            @Mask
            @Json
            public record Order(Info info) {}
            """).assertSuccess();

        assertThat(this.strategy("Order", "info", "secret")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "info", "token")).isEqualTo(MaskingKeepLast.class);
        assertThat(this.strategy("Order", "info", "login")).isNull();
    }

    @Test
    void fieldsThatAreNotWrittenAddNoRulesAndNoWarnings() throws Exception {
        super.compile(List.of(new LoggingAnnotationProcessor()), """
            public class Outer {
              private String id;

              @Mask
              public String compute() {
                return this.id;
              }

              @Mask
              @Json
              public record Nested(@Mask String nested) {}
            }
            """, """
            @Json
            public record Node(@Mask @io.koraframework.json.common.annotation.JsonSkip String id, Node next) {}
            """, """
            @Mask
            @Json
            public record Order(String id, String nested, Outer outer, java.util.Optional<Outer> optional, Node node) {}
            """).assertSuccess();

        assertThat(this.strategy("Order", "id")).isNull();
        assertThat(this.strategy("Order", "nested")).isNull();
        assertThat(this.strategy("Order", "outer", "id")).isNull();
        assertThat(this.compileResult.warnings()).noneMatch(warning -> warning.getMessage(null).contains("Mask"));
    }

    @Test
    void strategyThatGeneratedCodeCanNotUse() throws Exception {
        this.compileRules("""
            @Json
            @JsonDiscriminatorField("@type")
            public sealed interface Payment permits Card {}
            """, """
            @Json
            public record Card(@Mask(Card.Hidden.class) String number) implements Payment {
              private static final class Hidden implements MaskingStrategy {
                @Override
                public String mask(Object value) {
                  return "hidden";
                }
              }
            }
            """, """
            @Mask
            @Json
            public record Order(Payment payment) {}
            """);

        assertThat(this.strategy("Order", "payment", "number")).isEqualTo(MaskingFull.class);
    }

    private void compileRules(@Language("java") String... sources) {
        super.compile(List.of(new JsonAnnotationProcessor(), new LoggingAnnotationProcessor()), sources).assertSuccess();
    }

    private Class<?> strategy(String type, String... path) throws Exception {
        var module = this.compileResult.loadClass("$" + type + "_MaskingRulesModule");
        var proxy = Proxy.newProxyInstance(module.getClassLoader(), new Class<?>[]{module}, InvocationHandler::invokeDefault);
        var factory = Arrays.stream(module.getMethods()).filter(m -> m.getReturnType().equals(MaskingRules.class)).findFirst().orElseThrow();
        var strategies = new ArrayList<>();
        for (var strategy : factory.getParameterTypes()) {
            strategies.add(strategy.getConstructor().newInstance());
        }
        var rules = (MaskingRules<?>) factory.invoke(proxy, strategies.toArray());
        var strategy = rules.strategy(List.of(path), path[path.length - 1]);
        return strategy == null ? null : strategy.getClass();
    }
}
