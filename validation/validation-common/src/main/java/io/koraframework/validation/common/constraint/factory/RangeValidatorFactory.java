package io.koraframework.validation.common.constraint.factory;

import io.koraframework.validation.common.RangeBoundary;
import io.koraframework.validation.common.Validator;
import io.koraframework.validation.common.ValidatorFactory;


public interface RangeValidatorFactory<T> extends ValidatorFactory<T> {

    @Override
    default Validator<T> create() {
        return create(Double.MIN_VALUE, Double.MAX_VALUE, RangeBoundary.INCLUSIVE_INCLUSIVE);
    }

    default Validator<T> create(double from, double to) {
        return create(from, to, RangeBoundary.INCLUSIVE_INCLUSIVE);
    }

    Validator<T> create(double from, double to, RangeBoundary boundary);
}
