package io.koraframework.logging.common.masking;

import org.jspecify.annotations.Nullable;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Masking rules that are not bound to a logged type, the matching engine behind {@link MaskingRules} and the rules a
 * {@link io.koraframework.logging.common.masking.raw.DataMasker} is configured with.
 * <p>
 * A rule targets either a field name or a path from the root of the payload:
 * <ul>
 *     <li>{@code password} masks every field named {@code password} wherever it appears;</li>
 *     <li>{@code user.password} masks only {@code password} reached through {@code user} from the root;</li>
 *     <li>{@code users.*.password} matches one dynamic segment with {@code *}.</li>
 * </ul>
 * Elements of an array or a collection do not add a segment of their own, so {@code items.password} matches
 * {@code {"items":[{"password":"secret"}]}}.
 */
public class MaskingPathRules {

    private static final MaskingStrategy CONFLICT = new MaskingFull();

    private final List<Rule> fields;
    private final List<Rule> paths;
    private final List<Rule> unmatched;
    private final Map<Charset, Encoded> encoded = new ConcurrentHashMap<>();

    protected MaskingPathRules(List<Rule> fields, List<Rule> paths) {
        this(fields, paths, List.of());
    }

    /**
     * @param unmatched rules for the values that neither {@code fields} nor {@code paths} match, see
     *                  {@link MaskingRules.Builder#maskUnmatched(List, MaskingStrategy)}
     */
    MaskingPathRules(List<Rule> fields, List<Rule> paths, List<Rule> unmatched) {
        this.fields = List.copyOf(fields);
        this.paths = List.copyOf(paths);
        this.unmatched = List.copyOf(unmatched);
    }

    public static Builder<?> builder() {
        return new Builder<>();
    }

    /**
     * Matching against names that have already been decoded, used when writing a logged object.
     *
     * @param path      segments from the root, the last one being the field being written
     * @param fieldName name of the field being written
     * @return strategy to replace the value with, or {@code null} when it must be written as is
     */
    @Nullable
    public MaskingStrategy strategy(List<String> path, String fieldName) {
        for (var rule : this.paths) {
            if (rule.matches(path)) {
                return rule.strategy();
            }
        }
        for (var rule : this.fields) {
            if (rule.matchesField(fieldName)) {
                return rule.strategy();
            }
        }
        MaskingStrategy result = null;
        for (var rule : this.unmatched) {
            if (rule.matches(rule.path().size() == 1 ? List.of(fieldName) : path)) {
                result = merge(result, rule.strategy());
            }
        }
        return result;
    }

    private static MaskingStrategy merge(@Nullable MaskingStrategy matched, MaskingStrategy strategy) {
        return matched == null || matched == strategy ? strategy : CONFLICT;
    }

    /**
     * Encodes the rules once per charset, so that a masker walking raw bytes never has to decode a name to match it.
     */
    public Encoded encoded(Charset charset) {
        return this.encoded.computeIfAbsent(charset, c -> new Encoded(this.fields, this.paths, this.unmatched, c));
    }

    protected List<Rule> fields() {
        return this.fields;
    }

    protected List<Rule> paths() {
        return this.paths;
    }

    List<Rule> unmatched() {
        return this.unmatched;
    }

    /**
     * Rules encoded for a single charset, matched against ranges of a payload instead of extracted names.
     * <p>
     * Names are compared case insensitively for ASCII letters. A payload walked as bytes is untrusted and its field
     * names are whatever the sender chose, so {@code Password} must not slip past a rule spelled {@code password},
     * while case folding beyond ASCII would depend on an encoding a damaged payload may not even honour. A name with
     * letters beyond ASCII matches in lower case and as spelled in the rule.
     */
    public static final class Encoded {

        private final EncodedRule[] rules;
        private final EncodedRule[] unmatched;

        private Encoded(List<Rule> fields, List<Rule> paths, List<Rule> unmatched, Charset charset) {
            this.rules = encode(Stream.concat(
                paths.stream().map(rule -> new Target(rule, false, true)),
                fields.stream().map(rule -> new Target(new Rule(List.of(rule.path().getFirst()), rule.strategy()), true, false))
            ).toList(), charset);
            this.unmatched = encode(unmatched.stream().map(rule -> new Target(rule, rule.path().size() == 1, true)).toList(), charset);
        }

        private static EncodedRule[] encode(List<Target> targets, Charset charset) {
            var lowerCase = targets.stream()
                .map(target -> encode(target, name -> name.toLowerCase(Locale.ROOT).getBytes(charset)));
            var asSpelled = targets.stream()
                .filter(target -> target.rule().path().stream().anyMatch(name -> name.chars().anyMatch(c -> c > 0x7F)))
                .map(target -> encode(target, name -> toLowerAscii(name.getBytes(charset))));
            return Stream.concat(lowerCase, asSpelled).toArray(EncodedRule[]::new);
        }

        private static EncodedRule encode(Target target, Function<String, byte[]> encoder) {
            var path = target.rule().path();
            var names = new byte[path.size()][];
            for (int i = 0; i < names.length; i++) {
                // a wildcard matches without comparing, and is kept as a null to say so
                names[i] = target.hasWildcards() && "*".equals(path.get(i)) ? null : encoder.apply(path.get(i));
            }
            return new EncodedRule(names, target.atAnyDepth(), target.rule().strategy());
        }

        public boolean isEmpty() {
            return this.rules.length == 0 && this.unmatched.length == 0;
        }

        /**
         * @param source payload being walked
         * @param starts index of the first byte of every name in {@code source}
         * @param ends   index past the last byte of every name in {@code source}
         * @param depth  number of meaningful segments, the last one being the field being written
         * @return strategy to replace the value with, or {@code null} when it must be written as is
         */
        @Nullable
        public MaskingStrategy strategy(byte[] source, int[] starts, int[] ends, int depth) {
            if (depth <= 0) {
                return null;
            }
            for (var rule : this.rules) {
                if (rule.matches(source, starts, ends, depth)) {
                    return rule.strategy();
                }
            }
            MaskingStrategy result = null;
            for (var rule : this.unmatched) {
                if (rule.matches(source, starts, ends, depth)) {
                    result = merge(result, rule.strategy());
                }
            }
            return result;
        }

        private static boolean regionMatches(byte[] source, int start, int end, byte[] token) {
            if (end - start != token.length) {
                return false;
            }
            for (int i = 0; i < token.length; i++) {
                if (toLowerAscii(source[start + i]) != token[i]) {
                    return false;
                }
            }
            return true;
        }

        private static byte[] toLowerAscii(byte[] name) {
            for (int i = 0; i < name.length; i++) {
                name[i] = toLowerAscii(name[i]);
            }
            return name;
        }

        private static byte toLowerAscii(byte b) {
            return b >= 'A' && b <= 'Z' ? (byte) (b + ('a' - 'A')) : b;
        }

        /**
         * @param atAnyDepth   whether the rule is matched against the field being written and not against the path from the root
         * @param hasWildcards whether {@code *} in the rule matches any name
         */
        private record Target(Rule rule, boolean atAnyDepth, boolean hasWildcards) {}

        private record EncodedRule(byte[][] names, boolean atAnyDepth, MaskingStrategy strategy) {

            boolean matches(byte[] source, int[] starts, int[] ends, int depth) {
                if (!this.atAnyDepth && this.names.length != depth) {
                    return false;
                }
                var offset = depth - this.names.length;
                for (int i = 0; i < this.names.length; i++) {
                    if (this.names[i] != null && !regionMatches(source, starts[offset + i], ends[offset + i], this.names[i])) {
                        return false;
                    }
                }
                return true;
            }
        }
    }

    public static class Builder<B extends Builder<B>> {

        protected final List<Rule> fields = new ArrayList<>();
        protected final List<Rule> paths = new ArrayList<>();

        protected Builder() { }

        /**
         * Adds a masking rule for a field name or a dotted path.
         * <p>
         * A single segment such as {@code password} is matched by field name globally. A multi segment value such as
         * {@code user.password} is matched from the root of the payload. The {@code *} segment matches exactly one
         * segment, which is useful for map values whose field names are not known ahead of time.
         *
         * @param fieldOrPath field name or dotted path
         * @param strategy    strategy used to replace matched values
         */
        @SuppressWarnings("unchecked")
        public B mask(String fieldOrPath, MaskingStrategy strategy) {
            var segments = List.of(fieldOrPath.split("\\."));
            if (segments.size() == 1) {
                this.fields.add(new Rule(segments, strategy));
            } else {
                this.paths.add(new Rule(segments, strategy));
            }
            return (B) this;
        }

        public MaskingPathRules build() {
            return new MaskingPathRules(this.fields, this.paths);
        }
    }

    protected record Rule(List<String> path, MaskingStrategy strategy) {

        boolean matches(List<String> path) {
            if (this.path.size() != path.size()) {
                return false;
            }
            for (int i = 0; i < this.path.size(); i++) {
                var segment = this.path.get(i);
                if (!segment.equals("*") && !segment.equals(path.get(i))) {
                    return false;
                }
            }
            return true;
        }

        boolean matchesField(String field) {
            return this.path.size() == 1 && this.path.getFirst().equals(field);
        }
    }
}
