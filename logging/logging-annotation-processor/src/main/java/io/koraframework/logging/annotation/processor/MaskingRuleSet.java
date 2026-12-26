package io.koraframework.logging.annotation.processor;

import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collects the rules of a masked type, one strategy for a path and one for a field name.
 * <p>
 * When a path or a name gets different strategies the value is masked completely. Rules matched by name go last.
 */
final class MaskingRuleSet {

    /** Keeps the generated method far below the 64 KB that the JVM allows. */
    private static final int MAX_INFERRED_PATHS = 1000;

    private final TypeMirror maskingFull;
    private final Map<List<String>, PathRule> paths = new LinkedHashMap<>();
    private final Map<String, TypeMirror> names = new LinkedHashMap<>();
    private final Set<String> typesByName = new HashSet<>();

    MaskingRuleSet(TypeMirror maskingFull) {
        this.maskingFull = maskingFull;
    }

    /**
     * @param inferred whether the path leads through a subtype, a type argument or a wrapper: a rule of the logged type
     *                 for the same field name also applies there and can only be made stricter
     */
    void addPath(List<String> path, TypeMirror strategy, boolean inferred) {
        this.paths.merge(List.copyOf(path), new PathRule(strategy, inferred), (a, b) -> new PathRule(this.strictest(a.strategy(), b.strategy()), a.inferred() && b.inferred()));
    }

    void addName(String name, TypeMirror strategy) {
        this.names.merge(name, strategy, this::strictest);
    }

    /**
     * @return whether the type is seen for the first time
     */
    boolean addTypeByName(String type) {
        return this.typesByName.add(type);
    }

    /**
     * @return whether a type behind an inferred path is matched by name: it already is, or there are too many paths
     */
    boolean isMatchedByName(String type) {
        return this.paths.size() >= MAX_INFERRED_PATHS || this.typesByName.contains(type);
    }

    List<Rule> rules() {
        var byName = new LinkedHashMap<>(this.names);
        var result = new ArrayList<Rule>();
        this.paths.forEach((path, rule) -> {
            var strategy = rule.strategy();
            if (path.size() == 1) {
                var sameName = byName.remove(path.getFirst());
                result.add(new Rule(path, sameName == null ? strategy : this.strictest(strategy, sameName)));
                return;
            }
            var rootRule = this.paths.get(List.of(path.getLast()));
            result.add(new Rule(path, rule.inferred() && rootRule != null ? this.strictest(strategy, rootRule.strategy()) : strategy));
        });
        byName.forEach((name, strategy) -> result.add(new Rule(List.of(name), strategy)));
        return result;
    }

    private TypeMirror strictest(TypeMirror first, TypeMirror second) {
        return first.toString().equals(second.toString()) ? first : this.maskingFull;
    }

    record Rule(List<String> path, TypeMirror strategy) {}

    private record PathRule(TypeMirror strategy, boolean inferred) {}
}
