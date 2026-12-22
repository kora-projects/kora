package ru.tinkoff.kora.validation.symbol.processor.fixture;

import ru.tinkoff.kora.validation.common.annotation.ValidatedBy;
import ru.tinkoff.kora.validation.common.constraint.factory.SizeValidatorFactory;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.CLASS)
@Target({ElementType.METHOD, ElementType.FIELD, ElementType.PARAMETER})
@ValidatedBy(SizeValidatorFactory.class)
public @interface JavaSizeWithConstant {
    int DEFAULT_MIN = 0;

    int min() default DEFAULT_MIN;

    int max();
}
