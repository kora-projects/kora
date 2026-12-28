package io.koraframework.logging.common.masking;

import io.koraframework.common.annotation.Mapping;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Describes JSON field masking rules for values logged through {@code @Mask}.
 * <p>
 * The rule syntax and the matching are those of {@link MaskingPathRules}, this adds the logged type the rules were
 * written for, which is what lets the graph resolve them next to a {@code JsonWriter} of the same type.
 * <p>
 * Annotation processors generate a default {@code MaskingRules<T>} component for types annotated with {@code @Mask}.
 * A custom rules implementation may extend this class and be selected for a logged parameter or result with
 * {@code @Mapping(CustomRules.class)}.
 *
 * @param <T> root type these rules are intended for
 */
public class MaskingRules<T> extends MaskingPathRules implements Mapping.MappingFunction {

    private final Class<T> type;

    public MaskingRules(Class<T> type, Map<String, MaskingStrategy> strategyMap) {
        this(type, rulesOf(strategyMap));
    }

    private MaskingRules(Class<T> type, MaskingPathRules rules) {
        super(rules.fields(), rules.paths(), rules.unmatched());
        this.type = type;
    }

    private static MaskingPathRules rulesOf(Map<String, MaskingStrategy> strategyMap) {
        var builder = MaskingPathRules.builder();
        strategyMap.forEach(builder::mask);
        return builder.build();
    }

    public static <T> Builder<T> builder(Class<T> type) {
        return new Builder<>(type);
    }

    public Class<T> type() {
        return this.type;
    }

    public static final class Builder<T> extends MaskingPathRules.Builder<Builder<T>> {

        private final Class<T> type;
        private final List<Rule> unmatched = new ArrayList<>();

        private Builder(Class<T> type) {
            this.type = type;
        }

        /**
         * Adds a masking rule for the values that no rule added with {@link #mask(String, MaskingStrategy)} matches.
         * <p>
         * Annotation processors generate it for {@code @Mask} fields behind sealed, recursive and generic types. When
         * several of these rules match one value and their strategies differ, the value is masked completely.
         *
         * @param path     field names from the root, one element per name: a dot is a part of the name and {@code *}
         *                 matches any one name. A single name matches at any depth, so a single {@code *} matches every
         *                 value. An object or an array that a rule matches is masked as a whole
         * @param strategy strategy used to replace matched values
         * @throws IllegalArgumentException if {@code path} is empty
         */
        public Builder<T> maskUnmatched(List<String> path, MaskingStrategy strategy) {
            if (path.isEmpty()) {
                throw new IllegalArgumentException("Path of a masking rule must have at least one field name");
            }
            this.unmatched.add(new Rule(List.copyOf(path), strategy));
            return this;
        }

        @Override
        public MaskingRules<T> build() {
            return new MaskingRules<>(this.type, new MaskingPathRules(this.fields, this.paths, this.unmatched));
        }
    }
}
