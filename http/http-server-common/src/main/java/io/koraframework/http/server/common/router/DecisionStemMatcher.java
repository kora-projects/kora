package io.koraframework.http.server.common.router;

import io.koraframework.http.server.common.router.HybridPathTemplateMatcher.PathTemplateHolder;
import io.koraframework.http.server.common.router.HybridPathTemplateMatcher.PathTemplateMatch;
import org.jspecify.annotations.Nullable;

import java.util.*;

final class DecisionStemMatcher<T> {

    /**
     * Largest wildcard bucket kept as a priority-ordered linear scan inside a decision node.
     *
     * <p>Focused JMH measurements covered 1, 4, 16, and 64 suffix routes sharing one stem. Linear
     * matching remained cheaper for the small buckets, while reverse suffix lookup removed the
     * route-count-dependent cost at 16 and 64 routes. Eight is the conservative midpoint between
     * the measured 4-route linear case and 16-route trie win. The threshold affects build-time
     * representation only: both strategies preserve identical rank and capture semantics.</p>
     */
    private static final int WILDCARD_SUFFIX_TRIE_THRESHOLD = 8;

    private final int startPosition;
    private final DecisionTrie<T> trie;

    DecisionStemMatcher(String stem, List<PathTemplateHolder<T>> holders) {
        this.startPosition = stem.length();
        int completedSegments = 0;
        for (int i = 1; i < stem.length(); i++) {
            if (stem.charAt(i) == '/') {
                completedSegments++;
            }
        }
        var builder = new DecisionTrieBuilder<T>(completedSegments);
        int rank = 0;
        for (var holder : holders) {
            builder.put(new DecisionRoute<>(holder, rank++));
        }
        this.trie = builder.build();
    }

    PathTemplateMatch<T> match(String path) {
        return this.trie.match(path, this.startPosition);
    }

    private static final class DecisionRoute<T> {
        private final PathTemplateHolder<T> holder;
        private final int rank;
        private final @Nullable String wildcardLiteralPrefix;
        private final @Nullable String wildcardLiteralSuffix;

        private DecisionRoute(PathTemplateHolder<T> holder, int rank) {
            this.holder = holder;
            this.rank = rank;
            var segments = holder.template().decisionSegments();
            if (segments.length == 0) {
                this.wildcardLiteralPrefix = null;
                this.wildcardLiteralSuffix = null;
            } else {
                var segment = segments[segments.length - 1];
                this.wildcardLiteralPrefix = segment.kind() == HybridPathTemplate.SegmentKind.WILDCARD
                    ? holder.template().wildcardPrefix() == null ? segment.value() : ""
                    : null;
                this.wildcardLiteralSuffix = segment.kind() == HybridPathTemplate.SegmentKind.WILDCARD
                    ? segment.wildcardSuffix()
                    : null;
            }
        }

        private int wildcardLiteralPrefixLength() {
            return this.wildcardLiteralPrefix == null ? 0 : this.wildcardLiteralPrefix.length();
        }

        private boolean wildcardMatches(String path, int position) {
            var suffix = this.wildcardLiteralSuffix;
            int suffixLength = suffix == null ? 0 : suffix.length();
            int captureEnd = path.length() - suffixLength;
            return this.wildcardPrefixMatches(path, position, captureEnd)
                && (suffixLength == 0 || path.regionMatches(captureEnd, suffix, 0, suffixLength));
        }

        private boolean wildcardPrefixMatches(String path, int position, int captureEnd) {
            var prefix = this.wildcardLiteralPrefix;
            return prefix != null
                && captureEnd >= position + prefix.length()
                && path.regionMatches(position, prefix, 0, prefix.length());
        }

        private String wildcardLiteralSuffix() {
            return this.wildcardLiteralSuffix;
        }

        private int wildcardCaptureEnd(String path) {
            var suffix = this.wildcardLiteralSuffix;
            return path.length() - (suffix == null ? 0 : suffix.length());
        }
    }

    private record DecisionTrie<T>(int[] staticOffset, int[] staticCount, String[] staticSegments, int[] staticHashes, int[] staticChildren, int[] parameterChild,
                                   DecisionRoute<T>[] terminalWithoutSlash, DecisionRoute<T>[] terminalWithSlash, WildcardRoutes<T>[] wildcards, int[] minimumRank) {

        @Nullable
            private PathTemplateMatch<T> match(String path, int startPosition) {
                return this.match(0, path, startPosition, startPosition == path.length(), 0, 0, 0);
            }

            @Nullable
            private PathTemplateMatch<T> match(int node,
                                               String path,
                                               int position,
                                               boolean endedWithSlash,
                                               long firstCapture,
                                               long secondCapture,
                                               int captureCount) {
                int length = path.length();
                if (position == length) {
                    var terminal = endedWithSlash ? this.terminalWithSlash[node] : this.terminalWithoutSlash[node];
                    var wildcard = node == 0 || endedWithSlash ? this.wildcard(node, path, position) : null;
                    if (terminal == null || wildcard != null && wildcard.rank < terminal.rank) {
                        return wildcard == null
                            ? null
                            : materialize(wildcard, path, firstCapture, secondCapture, captureCount, position);
                    }
                    return materialize(terminal, path, firstCapture, secondCapture, captureCount, -1);
                }

                int end = position;
                int hash = 0;
                while (end < length && path.charAt(end) != '/') {
                    hash = 31 * hash + path.charAt(end++);
                }
                int nextPosition = end == length ? end : end + 1;
                boolean nextEndedWithSlash = end < length && nextPosition == length;
                int staticChild = this.staticChild(node, hash, path, position, end);
                int parameter = end > position || end < length ? this.parameterChild[node] : -1;
                var wildcard = this.wildcard(node, path, position);

                boolean staticTried = staticChild < 0;
                boolean parameterTried = parameter < 0;
                boolean wildcardTried = wildcard == null;
                for (int attempt = 0; attempt < 3; attempt++) {
                    int staticRank = staticTried ? Integer.MAX_VALUE : this.minimumRank[staticChild];
                    int parameterRank = parameterTried ? Integer.MAX_VALUE : this.minimumRank[parameter];
                    int wildcardRank = wildcardTried ? Integer.MAX_VALUE : wildcard.rank;
                    int bestRank = Math.min(staticRank, Math.min(parameterRank, wildcardRank));
                    if (bestRank == Integer.MAX_VALUE) {
                        return null;
                    }

                    final PathTemplateMatch<T> match;
                    if (staticRank == bestRank) {
                        staticTried = true;
                        match = this.match(
                            staticChild, path, nextPosition, nextEndedWithSlash,
                            firstCapture, secondCapture, captureCount
                        );
                    } else if (parameterRank == bestRank) {
                        parameterTried = true;
                        long range = range(position, end);
                        long nextFirst = captureCount == 0 ? range : firstCapture;
                        long nextSecond = captureCount == 1 ? range : secondCapture;
                        match = this.match(
                            parameter, path, nextPosition, nextEndedWithSlash,
                            nextFirst, nextSecond, captureCount + 1
                        );
                    } else {
                        wildcardTried = true;
                        match = materialize(wildcard, path, firstCapture, secondCapture, captureCount, position);
                    }
                    if (match != null) {
                        return match;
                    }
                }
                return null;
            }

            private int staticChild(int node, int hash, String path, int start, int end) {
                int offset = this.staticOffset[node];
                int count = this.staticCount[node];
                if (count <= 4) {
                    int limit = offset + count;
                    for (int i = offset; i < limit; i++) {
                        if (this.staticHashes[i] == hash && segmentEquals(path, start, end, this.staticSegments[i])) {
                            return this.staticChildren[i];
                        }
                    }
                    return -1;
                }
                int low = offset;
                int high = offset + count - 1;
                while (low <= high) {
                    int middle = (low + high) >>> 1;
                    int current = this.staticHashes[middle];
                    if (current < hash) {
                        low = middle + 1;
                    } else if (current > hash) {
                        high = middle - 1;
                    } else {
                        int first = middle;
                        while (first > offset && this.staticHashes[first - 1] == hash) {
                            first--;
                        }
                        int limit = offset + count;
                        for (int i = first; i < limit && this.staticHashes[i] == hash; i++) {
                            if (segmentEquals(path, start, end, this.staticSegments[i])) {
                                return this.staticChildren[i];
                            }
                        }
                        return -1;
                    }
                }
                return -1;
            }

            private static boolean segmentEquals(String path, int start, int end, String expected) {
                return expected.length() == end - start && path.regionMatches(start, expected, 0, end - start);
            }

            @Nullable
            private DecisionRoute<T> wildcard(int node, String path, int position) {
                var routes = this.wildcards[node];
                if (routes == null) {
                    return null;
                }
                return routes.match(path, position);
            }

            private static long range(int start, int end) {
                return (long) start << 32 | end & 0xffffffffL;
            }

            @Nullable
            private static <T> PathTemplateMatch<T> materialize(DecisionRoute<T> route,
                                                                String path,
                                                                long firstCapture,
                                                                long secondCapture,
                                                                int captureCount,
                                                                int wildcardStart) {
                var holder = route.holder;
                if (wildcardStart >= 0) {
                    var wildcardPrefix = holder.template().wildcardPrefix();
                    long wildcardRange = range(
                        wildcardPrefix == null
                            ? wildcardStart + route.wildcardLiteralPrefixLength()
                            : wildcardPrefix.length(),
                        route.wildcardCaptureEnd(path)
                    );
                    if (wildcardPrefix != null) {
                        firstCapture = wildcardRange;
                        captureCount = 1;
                    } else {
                        if (captureCount == 0) {
                            firstCapture = wildcardRange;
                        } else if (captureCount == 1) {
                            secondCapture = wildcardRange;
                        }
                        captureCount++;
                    }
                }

                var parameters = holder.template().materializeCaptured(
                    path, firstCapture, secondCapture, captureCount
                );
                if (parameters != null) {
                    return new PathTemplateMatch<>(holder.template(), parameters, holder.value());
                }
                return HybridPathTemplateMatcher.matchHolder(holder, path, null);
            }
        }

    /**
         * Keeps small wildcard buckets linear and compiles larger buckets into a reverse suffix trie.
         * Suffix traversal starts at the end of the request path, so matching is allocation-free and
         * does not scan possible positions of {@code *}. Empty suffixes stay at the trie root and
         * therefore preserve trailing-catch-all behavior.
         */
        private record WildcardRoutes<T>(int minimumRank, DecisionRoute<T> firstRoute, @Nullable List<DecisionRoute<T>> linear, @Nullable SuffixNode<T> suffixRoot) {

        private static <T> WildcardRoutes<T> create(List<DecisionRoute<T>> routes) {
                if (routes.size() <= WILDCARD_SUFFIX_TRIE_THRESHOLD) {
                    return new WildcardRoutes<>(
                        routes.get(0).rank, routes.get(0), List.copyOf(routes), null
                    );
                }
                var root = new SuffixBuilderNode<T>();
                for (var route : routes) {
                    var node = root;
                    var suffix = route.wildcardLiteralSuffix();
                    for (int i = suffix.length() - 1; i >= 0; i--) {
                        node = node.children.computeIfAbsent(
                            suffix.charAt(i), ignored -> new SuffixBuilderNode<>()
                        );
                    }
                    node.routes.add(route);
                }
                return new WildcardRoutes<>(
                    routes.get(0).rank, routes.get(0), null, SuffixNode.freeze(root)
                );
            }

            @Nullable
            private DecisionRoute<T> match(String path, int position) {
                var routes = this.linear;
                if (routes != null) {
                    for (DecisionRoute<T> route : routes) {
                        if (route.wildcardMatches(path, position)) {
                            return route;
                        }
                    }
                    return null;
                }
                if (this.firstRoute.wildcardMatches(path, position)) {
                    return this.firstRoute;
                }

                var node = this.suffixRoot;
                if (node == null) {
                    return null;
                }
                var best = node.firstPrefixMatch(path, position, path.length());
                for (int i = path.length() - 1; i >= position; i--) {
                    node = node.child(path.charAt(i));
                    if (node == null) {
                        break;
                    }
                    var route = node.firstPrefixMatch(path, position, i);
                    if (route != null && (best == null || route.rank < best.rank)) {
                        best = route;
                        if (best.rank == this.minimumRank) {
                            break;
                        }
                    }
                }
                return best;
            }
        }

    private static final class SuffixBuilderNode<T> {
        private final TreeMap<Character, SuffixBuilderNode<T>> children = new TreeMap<>();
        private final List<DecisionRoute<T>> routes = new ArrayList<>();
    }

    private record SuffixNode<T>(char[] childChars, SuffixNode<T>[] children, List<DecisionRoute<T>> routes) {

        private static <T> SuffixNode<T> freeze(SuffixBuilderNode<T> source) {
                int size = source.children.size();
                var childChars = new char[size];
                @SuppressWarnings("unchecked")
                SuffixNode<T>[] children = (SuffixNode<T>[]) new SuffixNode<?>[size];
                int index = 0;
                for (var entry : source.children.entrySet()) {
                    childChars[index] = entry.getKey();
                    children[index] = freeze(entry.getValue());
                    index++;
                }
                return new SuffixNode<>(childChars, children, List.copyOf(source.routes));
            }

            @Nullable
            private SuffixNode<T> child(char value) {
                if (this.childChars.length <= 4) {
                    for (int i = 0; i < this.childChars.length; i++) {
                        if (this.childChars[i] == value) {
                            return this.children[i];
                        }
                    }
                    return null;
                }
                int index = Arrays.binarySearch(this.childChars, value);
                return index < 0 ? null : this.children[index];
            }

            @Nullable
            private DecisionRoute<T> firstPrefixMatch(String path, int position, int captureEnd) {
                for (DecisionRoute<T> route : this.routes) {
                    if (route.wildcardPrefixMatches(path, position, captureEnd)) {
                        return route;
                    }
                }
                return null;
            }
        }

    private static final class DecisionTrieBuilder<T> {
        private final int segmentOffset;
        private final DecisionBuilderNode<T> root = new DecisionBuilderNode<>();

        private DecisionTrieBuilder(int segmentOffset) {
            this.segmentOffset = segmentOffset;
        }

        private void put(DecisionRoute<T> route) {
            var node = this.root;
            var segments = route.holder.template().decisionSegments();
            for (int i = this.segmentOffset; i < segments.length; i++) {
                var segment = segments[i];
                switch (segment.kind()) {
                    case LITERAL ->
                        node = node.staticChildren.computeIfAbsent(segment.value(), ignored -> new DecisionBuilderNode<>());
                    case PARAMETER -> {
                        if (node.parameterChild == null) {
                            node.parameterChild = new DecisionBuilderNode<>();
                        }
                        node = node.parameterChild;
                    }
                    case WILDCARD -> {
                        node.wildcards.add(route);
                        return;
                    }
                }
            }
            if (route.holder.template().trailingSlash()) {
                node.terminalWithSlash = route;
            } else {
                node.terminalWithoutSlash = route;
            }
        }

        private DecisionTrie<T> build() {
            var nodes = new ArrayList<DecisionBuilderNode<T>>();
            this.root.id = 0;
            nodes.add(this.root);
            for (int i = 0; i < nodes.size(); i++) {
                var node = nodes.get(i);
                node.orderedStaticChildren = new ArrayList<>(node.staticChildren.entrySet());
                node.orderedStaticChildren.sort(
                    Comparator.<Map.Entry<String, DecisionBuilderNode<T>>>comparingInt(e -> e.getKey().hashCode())
                        .thenComparing(Map.Entry::getKey)
                );
                for (var entry : node.orderedStaticChildren) {
                    entry.getValue().id = nodes.size();
                    nodes.add(entry.getValue());
                }
                if (node.parameterChild != null) {
                    node.parameterChild.id = nodes.size();
                    nodes.add(node.parameterChild);
                }
            }

            int nodeCount = nodes.size();
            int edgeCount = nodes.stream().mapToInt(node -> node.orderedStaticChildren.size()).sum();
            var staticOffset = new int[nodeCount];
            var staticCount = new int[nodeCount];
            var staticSegments = new String[edgeCount];
            var staticHashes = new int[edgeCount];
            var staticChildren = new int[edgeCount];
            var parameterChild = new int[nodeCount];
            Arrays.fill(parameterChild, -1);
            @SuppressWarnings("unchecked")
            DecisionRoute<T>[] terminalWithoutSlash = (DecisionRoute<T>[]) new DecisionRoute<?>[nodeCount];
            @SuppressWarnings("unchecked")
            DecisionRoute<T>[] terminalWithSlash = (DecisionRoute<T>[]) new DecisionRoute<?>[nodeCount];
            @SuppressWarnings("unchecked")
            WildcardRoutes<T>[] wildcards = (WildcardRoutes<T>[]) new WildcardRoutes<?>[nodeCount];
            var minimumRank = new int[nodeCount];
            Arrays.fill(minimumRank, Integer.MAX_VALUE);

            int edge = 0;
            for (int i = 0; i < nodeCount; i++) {
                var node = nodes.get(i);
                staticOffset[i] = edge;
                staticCount[i] = node.orderedStaticChildren.size();
                for (var entry : node.orderedStaticChildren) {
                    staticSegments[edge] = entry.getKey();
                    staticHashes[edge] = entry.getKey().hashCode();
                    staticChildren[edge++] = entry.getValue().id;
                }
                if (node.parameterChild != null) {
                    parameterChild[i] = node.parameterChild.id;
                }
                terminalWithoutSlash[i] = node.terminalWithoutSlash;
                terminalWithSlash[i] = node.terminalWithSlash;
                if (!node.wildcards.isEmpty()) {
                    node.wildcards.sort(Comparator.comparingInt(route -> route.rank));
                    wildcards[i] = WildcardRoutes.create(node.wildcards);
                }
            }

            for (int i = nodeCount - 1; i >= 0; i--) {
                if (terminalWithoutSlash[i] != null) {
                    minimumRank[i] = Math.min(minimumRank[i], terminalWithoutSlash[i].rank);
                }
                if (terminalWithSlash[i] != null) {
                    minimumRank[i] = Math.min(minimumRank[i], terminalWithSlash[i].rank);
                }
                if (wildcards[i] != null) {
                    minimumRank[i] = Math.min(minimumRank[i], wildcards[i].minimumRank);
                }
                int limit = staticOffset[i] + staticCount[i];
                for (int j = staticOffset[i]; j < limit; j++) {
                    minimumRank[i] = Math.min(minimumRank[i], minimumRank[staticChildren[j]]);
                }
                if (parameterChild[i] >= 0) {
                    minimumRank[i] = Math.min(minimumRank[i], minimumRank[parameterChild[i]]);
                }
            }
            return new DecisionTrie<>(
                staticOffset, staticCount, staticSegments, staticHashes, staticChildren,
                parameterChild, terminalWithoutSlash, terminalWithSlash, wildcards, minimumRank
            );
        }
    }

    private static final class DecisionBuilderNode<T> {
        private final Map<String, DecisionBuilderNode<T>> staticChildren = new HashMap<>();
        private @Nullable DecisionBuilderNode<T> parameterChild;
        private final List<DecisionRoute<T>> wildcards = new ArrayList<>();
        private @Nullable DecisionRoute<T> terminalWithoutSlash;
        private @Nullable DecisionRoute<T> terminalWithSlash;
        private List<Map.Entry<String, DecisionBuilderNode<T>>> orderedStaticChildren = List.of();
        private int id;
    }
}
