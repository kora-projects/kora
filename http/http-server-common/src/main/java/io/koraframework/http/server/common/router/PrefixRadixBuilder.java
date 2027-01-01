package io.koraframework.http.server.common.router;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.TreeMap;
import java.util.function.IntFunction;

final class PrefixRadixBuilder<V> {
    private final BuilderNode<V> root = new BuilderNode<>(null, 0, 0, null);

    void put(String prefix, V value) {
        var node = this.root;
        int prefixIndex = 0;
        while (prefixIndex < prefix.length()) {
            char first = prefix.charAt(prefixIndex);
            var child = node.children.get(first);
            if (child == null) {
                var leaf = new BuilderNode<V>(prefix, prefixIndex, prefix.length(), node);
                leaf.value = value;
                node.children.put(first, leaf);
                return;
            }

            int common = commonPrefixLength(prefix, prefixIndex, child.edgeSource, child.edgeStart, child.edgeEnd);
            int childLength = child.edgeEnd - child.edgeStart;
            if (common == childLength) {
                prefixIndex += common;
                node = child;
                continue;
            }

            var split = new BuilderNode<V>(child.edgeSource, child.edgeStart, child.edgeStart + common, node);
            node.children.put(first, split);

            child.edgeStart += common;
            child.parent = split;
            split.children.put(child.edgeSource.charAt(child.edgeStart), child);

            prefixIndex += common;
            if (prefixIndex == prefix.length()) {
                split.value = value;
            } else {
                var leaf = new BuilderNode<V>(prefix, prefixIndex, prefix.length(), split);
                leaf.value = value;
                split.children.put(prefix.charAt(prefixIndex), leaf);
            }
            return;
        }
        node.value = value;
    }

    private static int commonPrefixLength(String first,
                                          int firstStart,
                                          String second,
                                          int secondStart,
                                          int secondEnd) {
        int limit = Math.min(first.length() - firstStart, secondEnd - secondStart);
        int common = 0;
        while (common < limit && first.charAt(firstStart + common) == second.charAt(secondStart + common)) {
            common++;
        }
        return common;
    }

    PrefixRadix<V> build(IntFunction<V[]> valuesArray) {
        var nodes = new ArrayList<BuilderNode<V>>();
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
        var values = valuesArray.apply(size);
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
                childNodes[childIndex] = child.id;
                childIndex++;
            }
            values[i] = source.value;
            var parent = source.parent;
            while (parent != null && parent.value == null) {
                parent = parent.parent;
            }
            fallback[i] = parent == null ? -1 : parent.id;
        }
        return new PrefixRadix<>(edgeSource, edgeStart, edgeLength, childOffset, childCount,
            childChars, childNodes, values, fallback);
    }

    private static final class BuilderNode<V> {
        private final String edgeSource;
        private int edgeStart;
        private final int edgeEnd;
        private BuilderNode<V> parent;
        private final TreeMap<Character, BuilderNode<V>> children = new TreeMap<>();
        private @Nullable V value;
        private int id;

        private BuilderNode(String edgeSource, int edgeStart, int edgeEnd, BuilderNode<V> parent) {
            this.edgeSource = edgeSource;
            this.edgeStart = edgeStart;
            this.edgeEnd = edgeEnd;
            this.parent = parent;
        }
    }
}
