package io.koraframework.validation.common.constraint;

import io.koraframework.validation.common.ValidationContext;
import io.koraframework.validation.common.Validator;
import io.koraframework.validation.common.Violation;
import io.koraframework.validation.common.annotation.Range;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

final class RangeBigDecimalValidator implements Validator<BigDecimal> {

    private final String expectation;

    private final Predicate<BigDecimal> fromPredicate;
    private final Predicate<BigDecimal> toPredicate;

    RangeBigDecimalValidator(double fromDouble, double toDouble, Range.Boundary boundary) {
        if (toDouble < fromDouble)
            throw new IllegalArgumentException("Invalid range bounds: to must be >= from, got from=" + fromDouble + ", to=" + toDouble);

        var from = BigDecimal.valueOf(fromDouble);
        var to = BigDecimal.valueOf(toDouble);
        this.expectation = RangeExpectation.of(from, to, boundary);
        this.fromPredicate = switch (boundary) {
            case INCLUSIVE_INCLUSIVE, INCLUSIVE_EXCLUSIVE -> (v -> v.compareTo(from) >= 0);
            case EXCLUSIVE_INCLUSIVE, EXCLUSIVE_EXCLUSIVE -> (v -> v.compareTo(from) > 0);
        };

        this.toPredicate = switch (boundary) {
            case INCLUSIVE_EXCLUSIVE, EXCLUSIVE_EXCLUSIVE -> (v -> v.compareTo(to) < 0);
            case EXCLUSIVE_INCLUSIVE, INCLUSIVE_INCLUSIVE -> (v -> v.compareTo(to) <= 0);
        };
    }

    @Override
    public List<Violation> validate(BigDecimal value, ValidationContext context) {
        if (value == null) {
            return List.of(context.violates(expectation + ", but was null"));
        }

        if (!fromPredicate.test(value)) {
            return List.of(context.violates(expectation + ", but was smaller: " + value));
        } else if (!toPredicate.test(value)) {
            return List.of(context.violates(expectation + ", but was greater: " + value));
        }

        return Collections.emptyList();
    }
}
