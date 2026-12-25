package io.koraframework.validation.common.constraint;

import io.koraframework.validation.common.annotation.Range;

final class RangeExpectation {

    private RangeExpectation() {}

    static String of(Object from, Object to, Range.Boundary boundary) {
        var fromSuffix = switch (boundary) {
            case INCLUSIVE_INCLUSIVE, INCLUSIVE_EXCLUSIVE -> "";
            case EXCLUSIVE_INCLUSIVE, EXCLUSIVE_EXCLUSIVE -> " (exclusive)";
        };
        var toSuffix = switch (boundary) {
            case INCLUSIVE_INCLUSIVE, EXCLUSIVE_INCLUSIVE -> "";
            case INCLUSIVE_EXCLUSIVE, EXCLUSIVE_EXCLUSIVE -> " (exclusive)";
        };
        return "Should be in range from '" + from + "'" + fromSuffix + " to '" + to + "'" + toSuffix;
    }
}
