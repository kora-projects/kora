package io.koraframework.validation.common.constraint;

import io.koraframework.validation.common.annotation.Range;

final class RangeBounds {

    private RangeBounds() {}

    static String describe(Object from, Object to, Range.Boundary boundary) {
        return switch (boundary) {
            case INCLUSIVE_INCLUSIVE -> "from '" + from + "' to '" + to + "'";
            case EXCLUSIVE_INCLUSIVE -> "from '" + from + "' (exclusive) to '" + to + "'";
            case INCLUSIVE_EXCLUSIVE -> "from '" + from + "' to '" + to + "' (exclusive)";
            case EXCLUSIVE_EXCLUSIVE -> "from '" + from + "' (exclusive) to '" + to + "' (exclusive)";
        };
    }
}
