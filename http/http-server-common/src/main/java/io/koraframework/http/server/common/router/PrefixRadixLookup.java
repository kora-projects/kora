package io.koraframework.http.server.common.router;

final class PrefixRadixLookup {

    private PrefixRadixLookup() { }

    static int child(int[] childOffset, int[] childCount, char[] childChars, int[] childNodes, int node, char value) {
        int offset = childOffset[node];
        int count = childCount[node];
        if (count <= 4) {
            int limit = offset + count;
            for (int i = offset; i < limit; i++) {
                if (childChars[i] == value) {
                    return childNodes[i];
                }
            }
            return -1;
        }

        int low = offset;
        int high = offset + count - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            char current = childChars[middle];
            if (current < value) {
                low = middle + 1;
            } else if (current > value) {
                high = middle - 1;
            } else {
                return childNodes[middle];
            }
        }
        return -1;
    }

    static int commonPrefixLength(String first, int firstStart, String second, int secondStart, int secondEnd) {
        int limit = Math.min(first.length() - firstStart, secondEnd - secondStart);
        int common = 0;
        while (common < limit && first.charAt(firstStart + common) == second.charAt(secondStart + common)) {
            common++;
        }
        return common;
    }
}
