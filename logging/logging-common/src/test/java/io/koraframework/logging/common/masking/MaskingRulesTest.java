package io.koraframework.logging.common.masking;

import io.koraframework.logging.common.masking.raw.DataMasker;
import io.koraframework.logging.common.masking.raw.FormUrlencodedDataMasker;
import io.koraframework.logging.common.masking.raw.JsonDataMasker;
import io.koraframework.logging.common.masking.raw.XmlDataMasker;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MaskingRulesTest {

    private final MaskingFull full = new MaskingFull();
    private final MaskingKeepLast keepLast = new MaskingKeepLast();

    @Test
    void unmatchedRuleAppliesOnlyWhenNoOtherRuleMatches() {
        var rules = MaskingRules.builder(Object.class)
            .maskUnmatched(List.of("card", "number"), this.full)
            .maskUnmatched(List.of("card", "holder"), this.full)
            .mask("card.number", this.keepLast)
            .build();

        assertThat(rules.strategy(List.of("card", "number"), "number")).isSameAs(this.keepLast);
        assertThat(rules.strategy(List.of("card", "holder"), "holder")).isSameAs(this.full);
        assertThat(rules.strategy(List.of("card", "id"), "id")).isNull();
        assertThat(mask(new JsonDataMasker(rules), "{\"card\":{\"number\":\"12345678\",\"holder\":\"12345678\",\"id\":\"1\"}}"))
            .isEqualTo("{\"card\":{\"number\":\"***5678\",\"holder\":\"***\",\"id\":\"1\"}}");
    }

    @Test
    void firstOfOtherRulesWins() {
        var rules = MaskingRules.builder(Object.class)
            .mask("number", this.keepLast)
            .mask("number", this.full)
            .build();

        assertThat(rules.strategy(List.of("number"), "number")).isSameAs(this.keepLast);
        assertThat(mask(new JsonDataMasker(rules), "{\"number\":\"12345678\"}")).isEqualTo("{\"number\":\"***5678\"}");
    }

    @Test
    void unmatchedRulesWithDifferentStrategiesMaskCompletely() {
        var rules = MaskingRules.builder(Object.class)
            .maskUnmatched(List.of("data", "*", "number"), this.keepLast)
            .maskUnmatched(List.of("data", "main", "number"), new MaskingKeepFirst())
            .maskUnmatched(List.of("holder"), this.keepLast)
            .maskUnmatched(List.of("data", "holder"), this.full)
            .build();

        assertThat(rules.strategy(List.of("data", "main", "number"), "number")).isInstanceOf(MaskingFull.class);
        assertThat(rules.strategy(List.of("data", "other", "number"), "number")).isSameAs(this.keepLast);
        assertThat(rules.strategy(List.of("data", "holder"), "holder")).isInstanceOf(MaskingFull.class);
        assertThat(rules.strategy(List.of("data", "other", "holder"), "holder")).isSameAs(this.keepLast);
        assertThat(mask(new JsonDataMasker(rules), "{\"data\":{\"main\":{\"number\":\"12345678\"},\"other\":{\"number\":\"12345678\"},\"holder\":\"12345678\"}}"))
            .isEqualTo("{\"data\":{\"main\":{\"number\":\"***\"},\"other\":{\"number\":\"***5678\"},\"holder\":\"***\"}}");
        assertThat(mask(new XmlDataMasker(rules), "<data><main><number>12345678</number></main><other><number>12345678</number></other></data>"))
            .isEqualTo("<data><main><number>***</number></main><other><number>***5678</number></other></data>");
    }

    @Test
    void unmatchedRulesInOtherLetterCaseOfRawPayload() {
        var rules = MaskingRules.builder(Object.class)
            .mask("number", this.full)
            .maskUnmatched(List.of("payment", "Number"), this.keepLast)
            .maskUnmatched(List.of("holder"), this.full)
            .maskUnmatched(List.of("Holder"), this.keepLast)
            .maskUnmatched(List.of("Ключ"), this.full)
            .maskUnmatched(List.of("ключ"), this.keepLast)
            .build();

        assertThat(rules.strategy(List.of("payment", "Number"), "Number")).isSameAs(this.keepLast);
        assertThat(mask(new JsonDataMasker(rules), "{\"payment\":{\"Number\":\"12345678\"},\"Holder\":\"12345678\",\"Ключ\":\"12345678\",\"ключ\":\"12345678\"}"))
            .isEqualTo("{\"payment\":{\"Number\":\"***\"},\"Holder\":\"***\",\"Ключ\":\"***\",\"ключ\":\"***\"}");
        assertThat(mask(new FormUrlencodedDataMasker(rules), "Number=12345678&HOLDER=12345678")).isEqualTo("Number=***&HOLDER=***");
    }

    @Test
    void unmatchedRuleTakesNamesLiterally() {
        var rules = MaskingRules.builder(Object.class)
            .maskUnmatched(List.of("payment", "card.number"), this.full)
            .build();

        assertThat(rules.strategy(List.of("payment", "card.number"), "card.number")).isSameAs(this.full);
        assertThat(rules.strategy(List.of("payment", "card", "number"), "number")).isNull();
        assertThat(rules.strategy(List.of("id"), "id")).isNull();
        assertThat(mask(new JsonDataMasker(rules), "{\"id\":\"1\",\"payment\":{\"card.number\":\"12345678\",\"card\":{\"number\":\"12345678\"}}}"))
            .isEqualTo("{\"id\":\"1\",\"payment\":{\"card.number\":\"***\",\"card\":{\"number\":\"12345678\"}}}");
    }

    @Test
    void unmatchedWildcardMasksEverythingElse() {
        var rules = MaskingRules.builder(Object.class)
            .mask("number", this.keepLast)
            .maskUnmatched(List.of("*"), this.full)
            .build();

        assertThat(rules.strategy(List.of("card", "number"), "number")).isSameAs(this.keepLast);
        assertThat(rules.strategy(List.of("card", "holder"), "holder")).isSameAs(this.full);
        assertThat(mask(new JsonDataMasker(rules), "{\"number\":\"12345678\",\"holder\":\"12345678\"}")).isEqualTo("{\"number\":\"***5678\",\"holder\":\"***\"}");
    }

    @Test
    void unmatchedRuleWithoutNamesIsRejected() {
        var builder = MaskingRules.builder(Object.class);

        assertThatThrownBy(() -> builder.maskUnmatched(List.of(), this.full)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pathOfOneNameMatchesOnlyInRoot() {
        var rules = new RootRules().root("number", this.keepLast).root("*", this.keepLast).mask("number", this.full).build();

        assertThat(rules.strategy(List.of("number"), "number")).isSameAs(this.keepLast);
        assertThat(rules.strategy(List.of("card", "number"), "number")).isSameAs(this.full);
        assertThat(mask(new JsonDataMasker(rules), "{\"number\":\"12345678\",\"id\":\"12345678\",\"card\":{\"number\":\"12345678\"}}"))
            .isEqualTo("{\"number\":\"***5678\",\"id\":\"***5678\",\"card\":\"***\"}");
    }

    private static final class RootRules extends MaskingPathRules.Builder<RootRules> {

        private RootRules root(String name, MaskingStrategy strategy) {
            this.paths.add(new MaskingPathRules.Rule(List.of(name), strategy));
            return this;
        }
    }

    private static String mask(DataMasker masker, String payload) {
        return masker.mask(payload.getBytes(StandardCharsets.UTF_8));
    }
}
