package io.koraframework.http.server.common.router;

record PrefixRadix<V>(String[] edgeSource, int[] edgeStart, int[] edgeLength, int[] childOffset, int[] childCount, char[] childChars, int[] childNodes,
                      V[] values, int[] fallback) {

    int deepestCandidate(String path) {
        int node = 0;
        int pathIndex = 0;
        int candidate = -1;
        while (pathIndex < path.length()) {
            int child = this.child(node, path.charAt(pathIndex));
            if (child < 0) {
                break;
            }

            int edgeLength = this.edgeLength[child];
            if (edgeLength > path.length() - pathIndex
                || (edgeLength > 1 && !path.regionMatches(
                pathIndex + 1, this.edgeSource[child], this.edgeStart[child] + 1, edgeLength - 1
            ))) {
                break;
            }

            pathIndex += edgeLength;
            node = child;
            if (this.values[node] != null) {
                candidate = node;
            }
        }
        return candidate;
    }

    private int child(int node, char value) {
        int offset = this.childOffset[node];
        int count = this.childCount[node];
        if (count <= 4) {
            int limit = offset + count;
            for (int i = offset; i < limit; i++) {
                if (this.childChars[i] == value) {
                    return this.childNodes[i];
                }
            }
            return -1;
        }

        int low = offset;
        int high = offset + count - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            char current = this.childChars[middle];
            if (current < value) {
                low = middle + 1;
            } else if (current > value) {
                high = middle - 1;
            } else {
                return this.childNodes[middle];
            }
        }
        return -1;
    }
}
