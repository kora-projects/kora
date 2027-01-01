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

    private final BigDecimal from;
    private final BigDecimal to;
    private final Range.Boundary boundary;

    private final Predicate<BigDecimal> fromPredicate;
    private final Predicate<BigDecimal> toPredicate;

    RangeBigDecimalValidator(double fromDouble, double toDouble, Range.Boundary boundary) {
        RangeBounds.requireOrdered(fromDouble, toDouble);

        this.from = BigDecimal.valueOf(fromDouble);
        this.to = BigDecimal.valueOf(toDouble);
        this.boundary = boundary;
        this.fromPredicate = RangeBounds.fromPredicate(boundary, v -> v.compareTo(from) >= 0, v -> v.compareTo(from) > 0);
        this.toPredicate = RangeBounds.toPredicate(boundary, v -> v.compareTo(to) <= 0, v -> v.compareTo(to) < 0);
    }

    @Override
    public List<Violation> validate(BigDecimal value, ValidationContext context) {
        if (value == null) {
            return List.of(context.violates("Should be in range from '" + from + "' to '" + to + "', but was null"));
        }

        if (!fromPredicate.test(value)) {
            return List.of(context.violates("Should be in range from '" + from + "' to '" + to + "', but was smaller: " + value));
        } else if (!toPredicate.test(value)) {
            return List.of(context.violates("Should be in range from '" + from + "' to '" + to + "', but was greater: " + value));
        }

        return Collections.emptyList();
    }
}
