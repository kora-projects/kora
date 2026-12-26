package io.koraframework.http.server.common.router;

import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Hybrid matcher combining compressed radix stem lookup with per-stem decision compilation.
 *
 * <h2>Build algorithm</h2>
 * <ol>
 *   <li>A mutable {@link Builder} groups registrations by static stem and keeps candidates in
 *       semantic priority order without compiling lookup state after each registration.</li>
 *   <li>Store exact paths as cached match results.</li>
 *   <li>Compile dynamic stems into the same compressed, flat radix layout as
 *       {@link RadixPathTemplateMatcher}.</li>
 *   <li>Choose the terminal strategy from the number and shape of candidates:
 *     <ul>
 *       <li>one candidate: store its holder directly on the radix node, avoiding collection and
 *           strategy dispatch;</li>
 *       <li>fewer candidates than {@code decisionThreshold}, or a stem ending inside a segment:
 *           keep a priority-ordered linear bucket;</li>
 *       <li>otherwise: compile only the suffix after the already-matched stem into a segment
 *           decision trie.</li>
 *     </ul>
 *   </li>
 *   <li>{@link Builder#build()} publishes exact paths, radix arrays, and terminal strategies
 *       through one final {@code LookupState}; the resulting matcher is immutable.</li>
 * </ol>
 *
 * <h2>Lookup algorithm</h2>
 * <ol>
 *   <li>Check the exact map, then walk compressed radix edges to find the longest matching stem.</li>
 *   <li>For a direct terminal, run its template matcher immediately.</li>
 *   <li>For a decision terminal, begin segment matching at {@code stem.length()}; the static prefix
 *       is never parsed again. Literal, parameter, and wildcard branches use route ranks and
 *       backtracking exactly like the full decision matcher. A wildcard branch anchors its
 *       literal prefix at the current position and its suffix at the request-path end. Large
 *       wildcard buckets use a reverse suffix trie instead of a linear candidate scan.</li>
 *   <li>If the selected terminal produces no match, follow the radix fallback link to the next
 *       shorter terminal and repeat.</li>
 *   <li>Carry up to two captures as primitive ranges and allocate their substrings and map only
 *       when the winning route is known.</li>
 * </ol>
 *
 * <h2>Why the strategy is detectable at build time</h2>
 * <p>The registration map is already keyed by trimmed static stem, so the candidate count is simply
 * the size of that stem group. No runtime sampling or request-dependent heuristic is needed.
 * The default threshold is two: a unique stem keeps the radix direct path, while any genuine
 * collision uses a suffix decision trie.</p>
 *
 * <h2>Performance characteristics</h2>
 * <p>Ordinary unique-stem routes retain radix behavior. Collision-heavy groups replace linear
 * candidate scans with work proportional mainly to suffix segment depth and fanout. Exact hits and
 * misses allocate nothing; successful matches allocate only the public result and final captures.
 * The builder compiles the complete route table once, and lookup needs neither synchronization nor
 * a volatile snapshot read.</p>
 *
 * @param <T> matched value type
 */
class HybridPathTemplateMatcher<T> {

    /**
     * Default number of candidates in one static-stem group at which the group is compiled into a
     * suffix decision trie.
     *
     * <p>The value is based on JMH crossover measurements rather than an assumed heuristic.
     * Benchmarks kept the total route count fixed and varied candidates per stem across
     * {@code 1, 2, 4, 8, 16, 32, 64, 128}. They covered early literal fanout, deeper parameter and
     * literal chains, wildcard suffixes, successful lookup of the last-priority candidate, and
     * complete misses. A direct holder was consistently best for a unique stem. Starting with two
     * candidates, the suffix decision trie was already at least competitive and usually faster;
     * the advantage increased rapidly with group size. It also avoided allocations caused by
     * partially matched candidates in deeper routes.</p>
     *
     * <p>Therefore {@code 2} expresses the measured policy directly: keep the zero-dispatch radix
     * fast path when the stem identifies exactly one route, and compile every genuine stem
     * collision into a decision trie. {@link #builder(int)} accepts an explicit threshold for
     * route sets, JVMs, or memory constraints with a different measured crossover.</p>
     */
    static final int DEFAULT_DECISION_THRESHOLD = 2;

    private final LookupState<T> lookupState;

    private HybridPathTemplateMatcher(LookupState<T> lookupState) {
        this.lookupState = lookupState;
    }

    static <T> Builder<T> builder() {
        return new Builder<>(DEFAULT_DECISION_THRESHOLD);
    }

    static <T> Builder<T> builder(int decisionThreshold) {
        return new Builder<>(decisionThreshold);
    }

    record PathTemplateMatch<T>(HybridPathTemplate template, Map<String, String> parameters, T value) {
        String matchedTemplate() {
            return this.template.templateString();
        }

        Map<String, String> parameters(UnroutedHttpRequest request) {
            if (this.parameters.isEmpty()) {
                return this.parameters;
            }
            var extractor = request.pathParameterExtractor();
            if (extractor == null) {
                return this.parameters;
            }
            var extracted = new LinkedHashMap<String, String>(mapCapacity(this.parameters.size()));
            return this.template.matches(request.path(), extracted, extractor) ? extracted : this.parameters;
        }
    }

    @Nullable
    PathTemplateMatch<T> match(String path) {
        final String normalizedPath = path.isEmpty() ? "/" : path;
        var state = this.lookupState;
        var exact = state.exactPaths.get(normalizedPath);
        if (exact != null) {
            return exact;
        }

        var trie = state.prefixTrie;
        int node = 0;
        int pathIndex = 0;
        int candidate = -1;
        while (pathIndex < normalizedPath.length()) {
            int child = PrefixRadixLookup.child(
                trie.childOffset, trie.childCount, trie.childChars, trie.childNodes,
                node, normalizedPath.charAt(pathIndex)
            );
            if (child < 0) {
                break;
            }
            int edgeLength = trie.edgeLength[child];
            if (edgeLength > normalizedPath.length() - pathIndex
                || edgeLength > 1 && !normalizedPath.regionMatches(
                    pathIndex + 1, trie.edgeSource[child], trie.edgeStart[child] + 1, edgeLength - 1
                )) {
                break;
            }
            pathIndex += edgeLength;
            node = child;
            if (trie.singles[node] != null || trie.matchers[node] != null) {
                candidate = node;
            }
        }

        while (candidate >= 0) {
            var single = trie.singles[candidate];
            var match = single == null
                ? trie.matchers[candidate].match(normalizedPath)
                : matchHolder(single, normalizedPath, null);
            if (match != null) {
                return match;
            }
            candidate = trie.fallback[candidate];
        }
        return null;
    }

    private static String trimBase(HybridPathTemplate template) {
        var wildcardPrefix = template.wildcardPrefix();
        return wildcardPrefix == null ? template.base() : wildcardPrefix;
    }

    private static <T> LookupState<T> buildLookupState(
        Map<String, Set<PathTemplateHolder<T>>> pathTemplateMap,
        int decisionThreshold
    ) {
        var exactPaths = new HashMap<String, PathTemplateMatch<T>>(pathTemplateMap.size());
        var prefixTrie = new PrefixRadixBuilder<T>();

        for (var entry : pathTemplateMap.entrySet()) {
            ArrayList<PathTemplateHolder<T>> dynamic = null;
            for (var holder : entry.getValue()) {
                if (holder.template.exact()) {
                    exactPaths.put(
                        holder.template.templateString(),
                        new PathTemplateMatch<>(holder.template, Map.of(), holder.value)
                    );
                } else {
                    if (dynamic == null) {
                        dynamic = new ArrayList<>(entry.getValue().size());
                    }
                    dynamic.add(holder);
                }
            }
            if (dynamic == null) {
                continue;
            }

            var holders = List.copyOf(dynamic);
            if (holders.size() == 1) {
                prefixTrie.put(entry.getKey(), holders.get(0), null);
            } else if (holders.size() < decisionThreshold || !decisionCompatible(entry.getKey())) {
                prefixTrie.put(entry.getKey(), null, StemMatcher.linear(holders));
            } else {
                prefixTrie.put(entry.getKey(), null, StemMatcher.decision(entry.getKey(), holders));
            }
        }

        return new LookupState<>(Map.copyOf(exactPaths), prefixTrie.build());
    }

    private static boolean decisionCompatible(String stem) {
        return stem.equals("/") || stem.endsWith("/");
    }

    /**
     * Single-threaded mutable registration phase for producing immutable hybrid matchers.
     */
    static final class Builder<T> {
        private final int decisionThreshold;
        private final Map<String, Set<PathTemplateHolder<T>>> pathTemplateMap = new HashMap<>();

        private Builder(int decisionThreshold) {
            if (decisionThreshold < 2) {
                throw new IllegalArgumentException("decisionThreshold must be >= 2");
            }
            this.decisionThreshold = decisionThreshold;
        }

        Map.@Nullable Entry<HybridPathTemplate, T> add(HybridPathTemplate template, T value) {
            var base = trimBase(template);
            var values = this.pathTemplateMap.get(base);
            var newValues = values == null
                ? new TreeSet<PathTemplateHolder<T>>()
                : new TreeSet<>(values);
            var holder = new PathTemplateHolder<>(value, template);
            var equivalent = newValues.ceiling(holder);
            if (equivalent != null && equivalent.compareTo(holder) == 0) {
                return Map.entry(equivalent.template, equivalent.value);
            }
            newValues.add(holder);
            this.pathTemplateMap.put(base, newValues);
            return null;
        }

        Map.@Nullable Entry<HybridPathTemplate, T> add(String template, T value) {
            return this.add(HybridPathTemplate.create(template), value);
        }

        Builder<T> addAll(Builder<T> builder) {
            for (var entry : builder.pathTemplateMap.entrySet()) {
                for (var holder : entry.getValue()) {
                    this.add(holder.template, holder.value);
                }
            }
            return this;
        }

        Builder<T> remove(String template) {
            var pathTemplate = HybridPathTemplate.create(template);
            var base = trimBase(pathTemplate);
            var values = this.pathTemplateMap.get(base);
            if (values == null) {
                return this;
            }
            var newValues = new TreeSet<>(values);
            boolean removed = newValues.removeIf(
                holder -> holder.template.templateString().equals(pathTemplate.templateString())
            );
            if (!removed) {
                return this;
            }
            if (newValues.isEmpty()) {
                this.pathTemplateMap.remove(base);
            } else {
                this.pathTemplateMap.put(base, newValues);
            }
            return this;
        }

        @Nullable
        T get(String template) {
            var pathTemplate = HybridPathTemplate.create(template);
            var values = this.pathTemplateMap.get(trimBase(pathTemplate));
            if (values == null) {
                return null;
            }
            for (var holder : values) {
                if (holder.template.equals(pathTemplate)) {
                    return holder.value;
                }
            }
            return null;
        }

        Set<HybridPathTemplate> getPathTemplates() {
            var result = new HashSet<HybridPathTemplate>();
            for (var holders : this.pathTemplateMap.values()) {
                for (var holder : holders) {
                    result.add(holder.template);
                }
            }
            return result;
        }

        HybridPathTemplateMatcher<T> build() {
            return new HybridPathTemplateMatcher<>(
                buildLookupState(this.pathTemplateMap, this.decisionThreshold)
            );
        }
    }

    int singleStemCount() {
        return (int) Arrays.stream(this.lookupState.prefixTrie.singles).filter(Objects::nonNull).count();
    }

    int linearStemCount() {
        return this.matcherCount(StemMatcher.LINEAR);
    }

    int decisionStemCount() {
        return this.matcherCount(StemMatcher.DECISION);
    }

    private int matcherCount(int strategy) {
        return (int) Arrays.stream(this.lookupState.prefixTrie.matchers)
            .filter(matcher -> matcher != null && matcher.strategy == strategy)
            .count();
    }

    @Nullable
    static <T> PathTemplateMatch<T> matchHolder(PathTemplateHolder<T> holder,
                                                String path,
                                                @Nullable LinkedHashMap<String, String> reusable) {
        int count = holder.template.parameterCount();
        final Map<String, String> parameters;
        if (count == 1) {
            parameters = holder.template.matchSingleParameter(path);
        } else if (count == 2) {
            parameters = holder.template.matchTwoParameters(path);
        } else {
            var target = reusable == null ? new LinkedHashMap<String, String>(mapCapacity(count)) : reusable;
            if (!holder.template.matches(path, target)) {
                target.clear();
                return null;
            }
            parameters = target;
        }
        return parameters == null
            ? null
            : new PathTemplateMatch<>(holder.template, parameters, holder.value);
    }

    private static int mapCapacity(int size) {
        return size < 3 ? size + 1 : (int) (size / 0.75f) + 1;
    }

    private record StemMatcher<T>(int strategy, @Nullable List<PathTemplateHolder<T>> linear, @Nullable DecisionStemMatcher<T> decision) {

            private static final int LINEAR = 0;
            private static final int DECISION = 1;

        private static <T> StemMatcher<T> linear(List<PathTemplateHolder<T>> holders) {
                return new StemMatcher<>(LINEAR, holders, null);
            }

            private static <T> StemMatcher<T> decision(String stem, List<PathTemplateHolder<T>> holders) {
                return new StemMatcher<>(DECISION, null, new DecisionStemMatcher<>(stem, holders));
            }

            @Nullable
            private PathTemplateMatch<T> match(String path) {
                if (this.strategy == DECISION) {
                    return this.decision.match(path);
                }

                LinkedHashMap<String, String> reusable = null;
                for (var holder : this.linear) {
                    if (holder.template.parameterCount() > 2 && reusable == null) {
                        reusable = new LinkedHashMap<>(mapCapacity(holder.template.parameterCount()));
                    }
                    var match = matchHolder(holder, path, reusable);
                    if (match != null) {
                        return match;
                    }
                }
                return null;
            }
        }

    record PathTemplateHolder<T>(T value, HybridPathTemplate template) implements Comparable<PathTemplateHolder<T>> {

        @Override
            public int compareTo(PathTemplateHolder<T> other) {
                return this.template.compareTo(other.template);
            }

            @Override
            public boolean equals(Object o) {
                return this == o || o instanceof PathTemplateHolder<?> that && this.template.equals(that.template);
            }

            @Override
            public int hashCode() {
                return this.template.hashCode();
            }
        }

    private record LookupState<T>(Map<String, PathTemplateMatch<T>> exactPaths,
                                  PrefixRadix<T> prefixTrie) {}

    private record PrefixRadix<T>(String[] edgeSource, int[] edgeStart, int[] edgeLength, int[] childOffset, int[] childCount, char[] childChars, int[] childNodes, PathTemplateHolder<T>[] singles,
                                  StemMatcher<T>[] matchers, int[] fallback) {}

    private static final class PrefixRadixBuilder<T> {
        private final RadixBuilderNode<T> root = new RadixBuilderNode<>(null, 0, 0, null);

        private void put(String prefix,
                         @Nullable PathTemplateHolder<T> single,
                         @Nullable StemMatcher<T> matcher) {
            var node = this.root;
            int prefixIndex = 0;
            while (prefixIndex < prefix.length()) {
                char first = prefix.charAt(prefixIndex);
                var child = node.children.get(first);
                if (child == null) {
                    var leaf = new RadixBuilderNode<T>(prefix, prefixIndex, prefix.length(), node);
                    leaf.single = single;
                    leaf.matcher = matcher;
                    node.children.put(first, leaf);
                    return;
                }
                int common = PrefixRadixLookup.commonPrefixLength(prefix, prefixIndex, child.edgeSource, child.edgeStart, child.edgeEnd);
                int childLength = child.edgeEnd - child.edgeStart;
                if (common == childLength) {
                    prefixIndex += common;
                    node = child;
                    continue;
                }
                var split = new RadixBuilderNode<T>(child.edgeSource, child.edgeStart, child.edgeStart + common, node);
                node.children.put(first, split);
                child.edgeStart += common;
                child.parent = split;
                split.children.put(child.edgeSource.charAt(child.edgeStart), child);
                prefixIndex += common;
                if (prefixIndex == prefix.length()) {
                    split.single = single;
                    split.matcher = matcher;
                } else {
                    var leaf = new RadixBuilderNode<T>(prefix, prefixIndex, prefix.length(), split);
                    leaf.single = single;
                    leaf.matcher = matcher;
                    split.children.put(prefix.charAt(prefixIndex), leaf);
                }
                return;
            }
            node.single = single;
            node.matcher = matcher;
        }

        private PrefixRadix<T> build() {
            var nodes = new ArrayList<RadixBuilderNode<T>>();
            this.root.id = 0;
            nodes.add(this.root);
            for (int i = 0; i < nodes.size(); i++) {
                for (var child : nodes.get(i).children.values()) {
                    child.id = nodes.size();
                    nodes.add(child);
                }
            }

            int size = nodes.size();
            var edgeSource = new String[size];
            var edgeStart = new int[size];
            var edgeLength = new int[size];
            var childOffset = new int[size];
            var childCount = new int[size];
            var childChars = new char[Math.max(0, size - 1)];
            var childNodes = new int[Math.max(0, size - 1)];
            @SuppressWarnings("unchecked")
            PathTemplateHolder<T>[] singles = (PathTemplateHolder<T>[]) new PathTemplateHolder<?>[size];
            @SuppressWarnings("unchecked")
            StemMatcher<T>[] matchers = (StemMatcher<T>[]) new StemMatcher<?>[size];
            var fallback = new int[size];
            int childIndex = 0;
            for (int i = 0; i < size; i++) {
                var source = nodes.get(i);
                edgeSource[i] = source.edgeSource;
                edgeStart[i] = source.edgeStart;
                edgeLength[i] = source.edgeEnd - source.edgeStart;
                childOffset[i] = childIndex;
                childCount[i] = source.children.size();
                for (var child : source.children.values()) {
                    childChars[childIndex] = child.edgeSource.charAt(child.edgeStart);
                    childNodes[childIndex++] = child.id;
                }
                singles[i] = source.single;
                matchers[i] = source.matcher;
                var parent = source.parent;
                while (parent != null && parent.single == null && parent.matcher == null) {
                    parent = parent.parent;
                }
                fallback[i] = parent == null ? -1 : parent.id;
            }
            return new PrefixRadix<>(
                edgeSource, edgeStart, edgeLength, childOffset, childCount,
                childChars, childNodes, singles, matchers, fallback
            );
        }
    }

    private static final class RadixBuilderNode<T> {
        private final String edgeSource;
        private int edgeStart;
        private final int edgeEnd;
        private RadixBuilderNode<T> parent;
        private final TreeMap<Character, RadixBuilderNode<T>> children = new TreeMap<>();
        private @Nullable PathTemplateHolder<T> single;
        private @Nullable StemMatcher<T> matcher;
        private int id;

        private RadixBuilderNode(String edgeSource, int edgeStart, int edgeEnd, RadixBuilderNode<T> parent) {
            this.edgeSource = edgeSource;
            this.edgeStart = edgeStart;
            this.edgeEnd = edgeEnd;
            this.parent = parent;
        }
    }
}
