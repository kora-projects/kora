package io.koraframework.validation.common.constraint;

import io.koraframework.validation.common.annotation.Range;

import java.util.function.Predicate;

final class RangeBounds {

    private RangeBounds() {}

    static void requireOrdered(double from, double to) {
        if (to < from)
            throw new IllegalArgumentException("Invalid range bounds: to must be >= from, got from=" + from + ", to=" + to);
    }

    static <T> Predicate<T> fromPredicate(Range.Boundary boundary, Predicate<T> inclusive, Predicate<T> exclusive) {
        return switch (boundary) {
            case INCLUSIVE_INCLUSIVE, INCLUSIVE_EXCLUSIVE -> inclusive;
            case EXCLUSIVE_INCLUSIVE, EXCLUSIVE_EXCLUSIVE -> exclusive;
        };
    }

    static <T> Predicate<T> toPredicate(Range.Boundary boundary, Predicate<T> inclusive, Predicate<T> exclusive) {
        return switch (boundary) {
            case EXCLUSIVE_INCLUSIVE, INCLUSIVE_INCLUSIVE -> inclusive;
            case INCLUSIVE_EXCLUSIVE, EXCLUSIVE_EXCLUSIVE -> exclusive;
        };
    }
}
